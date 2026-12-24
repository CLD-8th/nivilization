package com.nivilization.server.admin;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 새 판의 기록을 RDS에 저장한다(ERD Games, Rules, Tiles). 판 번호(game_id)는 여기서 나온다.
 * Countries는 ERD의 country_id와 서버의 국가 번호가 맞지 않아 아직 저장하지 않는다.
 */
@Repository
public class GameRecordRepository {

    private final JdbcTemplate jdbc;

    public GameRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Redis가 반환한 실제 게임 시작 시각(epoch milliseconds)을 RDS에 기록한다. */
    public void markStartedAt(long gameId, long startedAtMillis) {
        int updated = jdbc.update(
                "UPDATE games SET started_at = FROM_UNIXTIME(? / 1000.0) WHERE game_id = ?",
                startedAtMillis,
                gameId);
        if (updated == 0) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM games WHERE game_id = ?",
                    Integer.class,
                    gameId);
            if (count == null || count != 1) {
                throw new IllegalStateException(
                        "게임 시작 시각을 저장할 게임을 찾을 수 없습니다: " + gameId);
            }
        }
    }

    /** Games, Rules, Tiles를 한 트랜잭션으로 저장하고 판 번호를 돌려준다. */
    @Transactional
    public long create(GameSettings settings) {
        return create(settings, "RUNNING");
    }

    private long create(GameSettings settings, String status) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO games (status) VALUES (?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, status);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("판 번호를 받지 못했습니다");
        }
        long gameId = key.longValue();

        jdbc.update("""
                INSERT INTO rules (game_id, threshold, initial_time, max_time, extend_k, map_width, map_height)
                VALUES (?, ?, ?, ?, ?, ?, ?)""",
                gameId, BigDecimal.valueOf(settings.threshold()), settings.initialTime(), settings.maxTime(),
                settings.extendK(), settings.width(), settings.height());

        Map<String, Long> initialOwner = new HashMap<>();
        for (StartGameRequest.CountryStart country : settings.countries()) {
            for (String cell : country.startCells()) {
                initialOwner.put(cell, Long.parseLong(country.countryId()));
            }
        }
        List<Object[]> rows = new ArrayList<>();
        for (int y = 0; y < settings.height(); y++) {
            for (int x = 0; x < settings.width(); x++) {
                rows.add(new Object[] {gameId, initialOwner.get(x + "-" + y), x, y});
            }
        }
        jdbc.batchUpdate("INSERT INTO tiles (game_id, initial_country_id, x, y) VALUES (?, ?, ?, ?)", rows);
        return gameId;
    }


    /**
     * 종료 게임에 대응하는 다음 게임을 한 번만 예약한다.
     * 관계 행과 READY 게임, Rules, Tiles를 하나의 RDS 트랜잭션으로 저장한다.
     */
    @Transactional
    public long reserveNextGame(long endedGameId, GameSettings settings) {
        jdbc.update(
                "UPDATE games SET status = 'ENDED', "
                        + "finished_at = COALESCE(finished_at, CURRENT_TIMESTAMP) "
                        + "WHERE game_id = ?",
                endedGameId);

        jdbc.update("""
                INSERT INTO game_transitions (ended_game_id, status)
                VALUES (?, 'PENDING')
                ON DUPLICATE KEY UPDATE ended_game_id = VALUES(ended_game_id)
                """,
                endedGameId);

        List<Long> reservedIds = jdbc.query(
                "SELECT next_game_id FROM game_transitions "
                        + "WHERE ended_game_id = ? FOR UPDATE",
                (rs, rowNum) -> {
                    long id = rs.getLong("next_game_id");
                    return rs.wasNull() ? null : id;
                },
                endedGameId);

        if (reservedIds.isEmpty()) {
            throw new IllegalStateException(
                    "다음 게임 예약 정보를 찾을 수 없습니다: " + endedGameId);
        }

        Long existingId = reservedIds.get(0);
        if (existingId != null) {
            return existingId;
        }

        long nextGameId = create(settings, "READY");
        int updated = jdbc.update(
                "UPDATE game_transitions SET next_game_id = ? "
                        + "WHERE ended_game_id = ? AND next_game_id IS NULL",
                nextGameId,
                endedGameId);

        if (updated != 1) {
            throw new IllegalStateException(
                    "다음 게임 ID 예약에 실패했습니다: " + endedGameId);
        }
        return nextGameId;
    }

    /** 예약된 게임의 규칙과 최초 영토를 RDS에서 다시 읽는다. */
    public GameSettings findSettings(long gameId) {
        StoredRules rules = jdbc.queryForObject("""
                SELECT map_width, map_height, threshold, initial_time, max_time, extend_k
                FROM rules
                WHERE game_id = ?
                """,
                (rs, rowNum) -> new StoredRules(
                        rs.getInt("map_width"),
                        rs.getInt("map_height"),
                        rs.getBigDecimal("threshold").doubleValue(),
                        rs.getInt("initial_time"),
                        rs.getInt("max_time"),
                        rs.getBigDecimal("extend_k")),
                gameId);

        if (rules == null) {
            throw new IllegalStateException("게임 규칙을 찾을 수 없습니다: " + gameId);
        }

        List<InitialTile> initialTiles = jdbc.query("""
                SELECT initial_country_id, x, y
                FROM tiles
                WHERE game_id = ? AND initial_country_id IS NOT NULL
                ORDER BY initial_country_id, y, x
                """,
                (rs, rowNum) -> new InitialTile(
                        rs.getLong("initial_country_id"),
                        rs.getInt("x"),
                        rs.getInt("y")),
                gameId);

        Map<Long, List<String>> cellsByCountry = new LinkedHashMap<>();
        for (InitialTile tile : initialTiles) {
            cellsByCountry.computeIfAbsent(tile.countryId(), ignored -> new ArrayList<>())
                    .add(tile.x() + "-" + tile.y());
        }

        List<StartGameRequest.CountryStart> countries = new ArrayList<>();
        cellsByCountry.forEach((countryId, cells) ->
                countries.add(new StartGameRequest.CountryStart(
                        String.valueOf(countryId), cells)));

        if (countries.size() < 2) {
            throw new IllegalStateException(
                    "게임의 초기 국가 정보를 복구할 수 없습니다: " + gameId);
        }

        return new GameSettings(
                rules.width(),
                rules.height(),
                rules.threshold(),
                rules.initialTime(),
                rules.maxTime(),
                rules.extendK(),
                countries);
    }



    /**
     * 이름 잠금(MySQL GET_LOCK)을 잡은 파드만 task를 실행한다. 이미 다른 파드가 잡고 있으면 기다리지 않고 false를 돌려준다.
     * 잠금은 이 연결에 붙으므로 task 안의 DB 작업은 다른 연결에서 실행된다. 연결이 끊기면 MySQL이 잠금을 자동으로 푼다.
     */
    public boolean runExclusive(String lockName, Runnable task) {
        Boolean ran = jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            if (!acquireLock(connection, lockName)) {
                return false;
            }
            try {
                task.run();
                return true;
            } finally {
                releaseLock(connection, lockName);
            }
        });
        return Boolean.TRUE.equals(ran);
    }

    private static boolean acquireLock(java.sql.Connection connection, String lockName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT GET_LOCK(?, 0)")) {
            ps.setString(1, lockName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        }
    }

    private static void releaseLock(java.sql.Connection connection, String lockName) {
        try (PreparedStatement ps = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            ps.setString(1, lockName);
            ps.executeQuery().close();
        } catch (SQLException e) {
            // 연결이 닫히면 잠금은 자동으로 풀린다
        }
    }

    /** 아직 시작되지 않은 예약이 있는지(READY 게임 또는 PENDING 전환). 있으면 새 판을 따로 만들지 않는다. */
    public boolean hasUnstartedReservation() {
        Integer count = jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM games WHERE status = 'READY')
                     + (SELECT COUNT(*) FROM game_transitions WHERE status = 'PENDING')
                """,
                Integer.class);
        return count != null && count > 0;
    }

    /** 종료된 게임을 RDS에도 기록한다. 이미 ENDED여도 안전하다. */
    @Transactional
    public void markGameEnded(long gameId) {
        jdbc.update("""
                UPDATE games
                SET status = 'ENDED',
                    finished_at = COALESCE(finished_at, CURRENT_TIMESTAMP)
                WHERE game_id = ?
                """,
                gameId);

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM games WHERE game_id = ? AND status = 'ENDED'",
                Integer.class,
                gameId);
        if (count == null || count != 1) {
            throw new IllegalStateException("종료 게임 기록을 찾을 수 없습니다: " + gameId);
        }
    }

    /** 다음 게임이 아직 예약되지 않은 종료 게임을 조회한다. */
    public List<Long> findEndedGamesWithoutTransition() {
        return jdbc.query("""
                SELECT g.game_id
                FROM games g
                LEFT JOIN game_transitions t
                    ON t.ended_game_id = g.game_id
                WHERE g.status = 'ENDED'
                  AND t.ended_game_id IS NULL
                ORDER BY COALESCE(g.finished_at, g.created_at), g.game_id
                LIMIT 100
                """,
                (rs, rowNum) -> rs.getLong("game_id"));
    }

    /** RDS에 저장된 게임의 현재 상태를 조회한다. */
    public Optional<String> findGameStatus(long gameId) {
        return jdbc.query(
                "SELECT status FROM games WHERE game_id = ?",
                (rs, rowNum) -> rs.getString("status"),
                gameId).stream().findFirst();
    }

    /** 종료 게임의 다음 게임 예약 상태를 조회한다. */
    public Optional<GameTransition> findTransition(long endedGameId) {
        return jdbc.query("""
                SELECT next_game_id, status
                FROM game_transitions
                WHERE ended_game_id = ?
                """,
                (rs, rowNum) -> {
                    long id = rs.getLong("next_game_id");
                    Long nextGameId = rs.wasNull() ? null : id;
                    return new GameTransition(nextGameId, rs.getString("status"));
                },
                endedGameId).stream().findFirst();
    }

    public record GameTransition(Long nextGameId, String status) {
    }

    /** 아직 시작되지 않은 다음 게임 예약 목록. */
    public List<PendingTransition> findPendingTransitions() {
        return jdbc.query("""
                SELECT ended_game_id, next_game_id
                FROM game_transitions
                WHERE status = 'PENDING' AND next_game_id IS NOT NULL
                ORDER BY created_at, ended_game_id
                """,
                (rs, rowNum) -> new PendingTransition(
                        rs.getLong("ended_game_id"),
                        rs.getLong("next_game_id")));
    }

    /** 다음 게임의 현재 상태를 확인하고 전환 기록을 완료 처리한다. */
    @Transactional
    public void markNextGameStarted(long endedGameId, long nextGameId) {
        String gameStatus = jdbc.queryForObject(
                "SELECT status FROM games WHERE game_id = ? FOR UPDATE",
                String.class,
                nextGameId);

        if ("READY".equals(gameStatus)) {
            int updated = jdbc.update(
                    "UPDATE games SET status = 'RUNNING' "
                            + "WHERE game_id = ? AND status = 'READY'",
                    nextGameId);
            if (updated != 1) {
                throw new IllegalStateException(
                        "예약 게임의 RUNNING 전환에 실패했습니다: " + nextGameId);
            }

            // 이번 호출에서 READY -> RUNNING으로 전환한 경우에만 시작 시각을 기록한다.
            jdbc.update("""
                    UPDATE game_transitions
                    SET status = 'STARTED',
                        started_at = COALESCE(started_at, CURRENT_TIMESTAMP)
                    WHERE ended_game_id = ? AND next_game_id = ? AND status = 'PENDING'
                    """,
                    endedGameId,
                    nextGameId);
        } else if ("RUNNING".equals(gameStatus) || "ENDED".equals(gameStatus)) {
            // 이미 진행되었거나 끝난 게임은 다시 시작하지 않고 예약만 완료 처리한다.
            jdbc.update("""
                    UPDATE game_transitions
                    SET status = 'STARTED'
                    WHERE ended_game_id = ? AND next_game_id = ? AND status = 'PENDING'
                    """,
                    endedGameId,
                    nextGameId);
        } else {
            throw new IllegalStateException(
                    "예상하지 못한 다음 게임 상태입니다: "
                            + nextGameId + " (" + gameStatus + ")");
        }

        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM game_transitions
                WHERE ended_game_id = ? AND next_game_id = ? AND status = 'STARTED'
                """,
                Integer.class,
                endedGameId,
                nextGameId);

        if (count == null || count != 1) {
            throw new IllegalStateException(
                    "다음 게임 시작 상태를 기록하지 못했습니다: "
                            + endedGameId + " -> " + nextGameId);
        }
    }

    public record PendingTransition(long endedGameId, long nextGameId) {
    }

    private record StoredRules(
            int width,
            int height,
            double threshold,
            int initialTime,
            int maxTime,
            java.math.BigDecimal extendK) {
    }

    private record InitialTile(long countryId, int x, int y) {
    }

    /** Redis 초기화가 실패했을 때 저장한 기록을 되돌린다. */
    @Transactional
    public void delete(long gameId) {
        jdbc.update("DELETE FROM tiles WHERE game_id = ?", gameId);
        jdbc.update("DELETE FROM rules WHERE game_id = ?", gameId);
        jdbc.update("DELETE FROM games WHERE game_id = ?", gameId);
    }
}

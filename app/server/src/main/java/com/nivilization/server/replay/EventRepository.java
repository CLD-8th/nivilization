package com.nivilization.server.replay;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class EventRepository {

    private final JdbcTemplate jdbc;

    public EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean gameExists(long gameId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM games WHERE game_id = ?)",
                Boolean.class,
                gameId
        );
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 게임 종료 이벤트를 조회한다.
     * 경과 시간은 DB 서버 시각을 기준으로 계산하여 애플리케이션과 DB의
     * 시간대 차이가 24시간 분기 판단에 영향을 주지 않게 한다.
     */
    public Optional<GameEndEvent> findLatestGameEnd(long gameId) {
        List<GameEndEvent> rows = jdbc.query(
                """
                SELECT event_id,
                       country_id,
                       CAST(UNIX_TIMESTAMP(created_at) * 1000 AS UNSIGNED) AS ended_at_ms,
                       CAST(TIMESTAMPDIFF(
                           MICROSECOND, created_at, CURRENT_TIMESTAMP(3)
                       ) / 1000 AS SIGNED) AS elapsed_ms,
                       created_at
                FROM events
                WHERE game_id = ?
                  AND event_type = 'game_end'
                ORDER BY created_at DESC, event_id DESC
                LIMIT 1
                """,
                (rs, rowNum) -> new GameEndEvent(
                        rs.getLong("event_id"),
                        nullableLong(rs, "country_id"),
                        rs.getLong("ended_at_ms"),
                        rs.getLong("elapsed_ms"),
                        rs.getObject("created_at", LocalDateTime.class)
                ),
                gameId
        );

        return rows.stream().findFirst();
    }

    /**
     * 종료 시각 이전까지 발생한 영토 변경 이벤트를 순서대로 조회한다.
     * 같은 시각이면 event_id가 작은 이벤트부터 적용한다.
     */
    public List<OwnershipChange> findOwnershipChanges(
            long gameId,
            LocalDateTime endedAt,
            long endEventId) {

        return jdbc.query(
                """
                SELECT event_id, event_type, tile_id,
                       country_id, previous_country_id
                FROM events
                WHERE game_id = ?
                  AND event_type IN ('captured', 'released')
                  AND (
                      created_at < ?
                      OR (created_at = ? AND event_id <= ?)
                  )
                ORDER BY created_at ASC, event_id ASC
                """,
                (rs, rowNum) -> new OwnershipChange(
                        rs.getLong("event_id"),
                        rs.getString("event_type"),
                        nullableLong(rs, "tile_id"),
                        nullableLong(rs, "country_id"),
                        nullableLong(rs, "previous_country_id")
                ),
                gameId,
                endedAt,
                endedAt,
                endEventId
        );
    }


    /** 특정 국가의 멸망 이벤트가 적재되어 있는지 확인한다. */
    public boolean hasFallenEvent(long gameId, long countryId) {
        Boolean exists = jdbc.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1
                    FROM events
                    WHERE game_id = ?
                      AND event_type = 'fallen'
                      AND country_id = ?
                )
                """,
                Boolean.class,
                gameId,
                countryId
        );
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 이벤트를 (created_at, event_id) 오름차순으로 페이지 조회한다.
     * from/to는 Unix epoch milliseconds이며 양 끝 시각을 포함한다.
     */
    public List<ReplayEventRow> findReplayEvents(
            long gameId,
            Long from,
            Long to,
            LocalDateTime cursorCreatedAt,
            Long cursorEventId,
            int limit) {

        StringBuilder sql = new StringBuilder("""
                SELECT event_id,
                       event_type,
                       CAST(UNIX_TIMESTAMP(created_at) * 1000 AS UNSIGNED) AS event_at,
                       created_at,
                       version,
                       tile_id,
                       user_id,
                       country_id,
                       previous_country_id,
                       killer_country_id
                FROM events
                WHERE game_id = ?
                  AND event_type IN ('captured', 'released', 'fallen', 'game_end')
                """);

        List<Object> args = new ArrayList<>();
        args.add(gameId);

        if (from != null) {
            sql.append(" AND created_at >= FROM_UNIXTIME(? / 1000.0)");
            args.add(from);
        }

        if (to != null) {
            sql.append(" AND created_at <= FROM_UNIXTIME(? / 1000.0)");
            args.add(to);
        }

        if (cursorCreatedAt != null && cursorEventId != null) {
            sql.append("""
                     AND (
                         created_at > ?
                         OR (created_at = ? AND event_id > ?)
                     )
                    """);
            args.add(cursorCreatedAt);
            args.add(cursorCreatedAt);
            args.add(cursorEventId);
        }

        sql.append(" ORDER BY created_at ASC, event_id ASC LIMIT ?");
        args.add(limit);

        return jdbc.query(
                sql.toString(),
                (rs, rowNum) -> new ReplayEventRow(
                        rs.getLong("event_id"),
                        rs.getString("event_type"),
                        rs.getLong("event_at"),
                        rs.getObject("created_at", LocalDateTime.class),
                        nullableLong(rs, "version"),
                        nullableLong(rs, "tile_id"),
                        nullableLong(rs, "user_id"),
                        nullableLong(rs, "country_id"),
                        nullableLong(rs, "previous_country_id"),
                        nullableLong(rs, "killer_country_id")
                ),
                args.toArray()
        );
    }

    private static Long nullableLong(ResultSet rs, String column)
            throws SQLException {
        return rs.getObject(column, Long.class);
    }

    public record GameEndEvent(
            long eventId,
            Long winnerCountryId,
            long endedAt,
            long elapsedMillis,
            LocalDateTime createdAt
    ) {
    }

    public record OwnershipChange(
            long eventId,
            String eventType,
            Long tileId,
            Long countryId,
            Long previousCountryId
    ) {
    }

    public record ReplayEventRow(
            long eventId,
            String eventType,
            long eventAt,
            LocalDateTime createdAt,
            Long version,
            Long tileId,
            Long userId,
            Long countryId,
            Long previousCountryId,
            Long killerCountryId
    ) {
    }

}

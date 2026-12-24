package com.nivilization.server.replay;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * S3 리플레이 파일 생성에 필요한 RDS 데이터를 조회한다.
 * Redis 상태에는 의존하지 않는다.
 */
@Repository
public class ReplayFileDataRepository {

    private final JdbcTemplate jdbc;

    public ReplayFileDataRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 종료된 게임의 시작 시각과 지도 크기를 조회한다.
     * 시작 시각이 없는 과거 게임은 파일 생성 대상에서 제외한다.
     */
    public Optional<GameMetadata> findGameMetadata(long gameId) {
        return jdbc.query(
                """
                SELECT g.started_at,
       CAST(UNIX_TIMESTAMP(g.started_at) * 1000 AS UNSIGNED) AS started_at_ms,
       r.map_width, r.map_height
                FROM games g
                JOIN rules r ON r.game_id = g.game_id
                WHERE g.game_id = ?
                  AND g.status = 'ENDED'
                  AND g.started_at IS NOT NULL
                """,
                (rs, rowNum) -> new GameMetadata(
                        rs.getObject("started_at", LocalDateTime.class),
                        rs.getLong("started_at_ms"),
                        rs.getInt("map_width"),
                        rs.getInt("map_height")
                ),
                gameId
        ).stream().findFirst();
    }

    /** 시간순으로 첫 번째와 두 번째 멸망 이벤트를 조회한다. */
    public List<FallenEvent> findFirstTwoFallen(long gameId) {
        return jdbc.query(
                """
                SELECT event_id,
                       country_id,
                       CAST(UNIX_TIMESTAMP(created_at) * 1000 AS UNSIGNED) AS event_at,
                       created_at
                FROM events
                WHERE game_id = ?
                  AND event_type = 'fallen'
                  AND country_id IS NOT NULL
                ORDER BY created_at ASC, event_id ASC
                LIMIT 2
                """,
                (rs, rowNum) -> new FallenEvent(
                        rs.getLong("event_id"),
                        rs.getLong("country_id"),
                        rs.getLong("event_at"),
                        rs.getObject("created_at", LocalDateTime.class)
                ),
                gameId
        );
    }

    /** 게임 종료 경계(game_end)를 조회한다. */
    public Optional<GameEndBoundary> findGameEnd(long gameId) {
        return jdbc.query(
                """
                SELECT event_id,
                       CAST(UNIX_TIMESTAMP(created_at) * 1000 AS UNSIGNED) AS event_at,
                       created_at
                FROM events
                WHERE game_id = ?
                  AND event_type = 'game_end'
                ORDER BY created_at DESC, event_id DESC
                LIMIT 1
                """,
                (rs, rowNum) -> new GameEndBoundary(
                        rs.getLong("event_id"),
                        rs.getLong("event_at"),
                        rs.getObject("created_at", LocalDateTime.class)
                ),
                gameId
        ).stream().findFirst();
    }

    /** 초기 소유권을 포함한 게임의 모든 타일을 좌표순으로 조회한다. */
    public List<InitialTile> findInitialTiles(long gameId) {
        return jdbc.query(
                """
                SELECT tile_id, x, y, initial_country_id
                FROM tiles
                WHERE game_id = ?
                ORDER BY y ASC, x ASC
                """,
                (rs, rowNum) -> new InitialTile(
                        rs.getLong("tile_id"),
                        rs.getInt("x"),
                        rs.getInt("y"),
                        nullableLong(rs, "initial_country_id")
                ),
                gameId
        );
    }

    /**
     * 게임 시작 시각부터 종료 경계까지 리플레이 이벤트를 조회한다.
     * 종료 경계는 (created_at, event_id)를 함께 비교한다.
     */
    public List<ReplayFileEvent> findEventsThrough(
            long gameId,
            LocalDateTime startedAt,
            LocalDateTime endedAt,
            long endEventId) {

        return jdbc.query(
                """
                SELECT event_id,
                       event_type,
                       CAST(UNIX_TIMESTAMP(created_at) * 1000 AS UNSIGNED) AS event_at,
                       version,
                       tile_id,
                       user_id,
                       country_id,
                       previous_country_id,
                       killer_country_id
                FROM events
                WHERE game_id = ?
                  AND event_type IN ('captured', 'released', 'fallen', 'game_end')
                  AND created_at >= ?
                  AND (
                      created_at < ?
                      OR (created_at = ? AND event_id <= ?)
                  )
                ORDER BY created_at ASC, event_id ASC
                """,
                (rs, rowNum) -> new ReplayFileEvent(
                        rs.getLong("event_id"),
                        rs.getString("event_type"),
                        rs.getLong("event_at"),
                        nullableLong(rs, "version"),
                        nullableLong(rs, "tile_id"),
                        nullableLong(rs, "user_id"),
                        nullableLong(rs, "country_id"),
                        nullableLong(rs, "previous_country_id"),
                        nullableLong(rs, "killer_country_id")
                ),
                gameId,
                startedAt,
                endedAt,
                endedAt,
                endEventId
        );
    }

    private static Long nullableLong(ResultSet rs, String column)
            throws SQLException {
        return rs.getObject(column, Long.class);
    }

    public record GameMetadata(
            LocalDateTime startedAt,
            long startedAtMillis,
            int mapWidth,
            int mapHeight
    ) {
    }

    public record GameEndBoundary(
            long eventId,
            long eventAt,
            LocalDateTime occurredAt
    ) {
    }

    public record FallenEvent(
            long eventId,
            long countryId,
            long eventAt,
            LocalDateTime occurredAt
    ) {
    }

    public record InitialTile(
            long tileId,
            int x,
            int y,
            Long initialCountryId
    ) {
    }

    public record ReplayFileEvent(
            long eventId,
            String eventType,
            long eventAt,
            Long version,
            Long tileId,
            Long userId,
            Long countryId,
            Long previousCountryId,
            Long killerCountryId
    ) {
    }
}

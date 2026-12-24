package com.nivilization.server.replay;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReplayFileRepository {

    private final JdbcTemplate jdbc;

    public ReplayFileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 이벤트 적재가 완료됐지만 S3 파일 처리가 끝나지 않은 게임을 조회한다. */
    public List<Long> findPendingGameIds(int limit) {
        return jdbc.query(
                """
                SELECT g.game_id
                FROM games g
                JOIN replays r ON r.game_id = g.game_id
                WHERE g.status = 'ENDED'
                  AND g.started_at IS NOT NULL
                  AND r.status = 'READY'
                  AND (
                      NOT EXISTS (
                          SELECT 1 FROM replay_files f
                          WHERE f.game_id = g.game_id
                            AND f.kind = 'FINAL'
                            AND f.status = 'READY'
                      )
                      OR EXISTS (
                          SELECT 1 FROM replay_files f
                          WHERE f.game_id = g.game_id
                            AND f.status = 'PROCESSING'
                      )
                  )
                ORDER BY COALESCE(g.finished_at, g.created_at), g.game_id
                LIMIT ?
                """,
                (rs, rowNum) -> rs.getLong("game_id"),
                limit
        );
    }

    /** 게임과 파일 종류의 조합을 유일 키로 삼아 처리 행을 보장한다. */
    public void ensureProcessing(
            long gameId,
            ReplayFileJsonService.GeneratedReplayFile file) {

        jdbc.update(
                """
                INSERT IGNORE INTO replay_files (
                    game_id, kind, country_id, from_at, to_at, status
                )
                VALUES (?, ?, ?, ?, ?, 'PROCESSING')
                """,
                gameId,
                file.kind().name(),
                file.countryId(),
                file.fromAt(),
                file.toAt()
        );
    }

    public boolean isReady(long gameId, String kind) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM replay_files
                WHERE game_id = ? AND kind = ? AND status = 'READY'
                """,
                Integer.class,
                gameId,
                kind
        );
        return count != null && count == 1;
    }

    /** S3 업로드 성공 후에만 READY로 전환한다. */
    public void markReady(
            long gameId,
            ReplayFileJsonService.GeneratedReplayFile file,
            int retentionDays) {

        int updated = jdbc.update(
                """
                UPDATE replay_files
                SET status = 'READY',
                    object_key = ?,
                    file_size = ?,
                    expires_at = DATE_ADD(
                        CURRENT_TIMESTAMP(3), INTERVAL ? DAY
                    ),
                    last_error = NULL
                WHERE game_id = ?
                  AND kind = ?
                  AND status = 'PROCESSING'
                """,
                file.objectKey(),
                file.fileSize(),
                retentionDays,
                gameId,
                file.kind().name()
        );

        if (updated == 0 && !isReady(gameId, file.kind().name())) {
            throw new IllegalStateException(
                    "리플레이 파일 READY 전환에 실패했습니다: "
                            + gameId + "/" + file.kind());
        }
    }

    /** 실패한 파일은 PROCESSING으로 유지해 다음 스케줄에서 다시 시도한다. */
    public void markFailed(long gameId, String kind, RuntimeException cause) {
        String message = cause.getMessage() == null
                ? cause.getClass().getSimpleName()
                : cause.getMessage();

        if (message.length() > 900) {
            message = message.substring(0, 900);
        }

        jdbc.update(
                """
                UPDATE replay_files
                SET attempt_count = attempt_count + 1,
                    last_error = ?
                WHERE game_id = ?
                  AND kind = ?
                  AND status = 'PROCESSING'
                """,
                message,
                gameId,
                kind
        );
    }


    /** 종료 게임과 파일 상태를 최근 게임 순서로 조회한다. */
    public List<ReplayGameFileRow> findRecentGames(int limit) {
        return jdbc.query(
                """
                SELECT CAST(g.game_id AS CHAR) AS game_id,
                       CAST(UNIX_TIMESTAMP(g.started_at) * 1000 AS UNSIGNED)
                           AS started_at,
                       CAST(UNIX_TIMESTAMP(
                           COALESCE(g.finished_at, g.created_at)
                       ) * 1000 AS UNSIGNED) AS ended_at,
                       f.kind,
                       CAST(f.country_id AS CHAR) AS country_id,
                       f.status AS file_status,
                       f.file_size,
                       CAST(UNIX_TIMESTAMP(f.expires_at) * 1000 AS UNSIGNED)
                           AS expires_at
                FROM (
                    SELECT g.game_id, g.started_at, g.finished_at, g.created_at
                    FROM games g
                    JOIN replays r ON r.game_id = g.game_id
                    WHERE g.status = 'ENDED'
                      AND g.started_at IS NOT NULL
                      AND r.status = 'READY'
                    ORDER BY COALESCE(g.finished_at, g.created_at) DESC,
                             g.game_id DESC
                    LIMIT ?
                ) g
                LEFT JOIN replay_files f ON f.game_id = g.game_id
                ORDER BY COALESCE(g.finished_at, g.created_at) DESC,
                         g.game_id DESC,
                         FIELD(f.kind, 'FIRST_FALLEN', 'SECOND_FALLEN', 'FINAL')
                """,
                (rs, rowNum) -> new ReplayGameFileRow(
                        rs.getString("game_id"),
                        rs.getLong("started_at"),
                        rs.getLong("ended_at"),
                        rs.getString("kind"),
                        rs.getString("country_id"),
                        rs.getString("file_status"),
                        rs.getObject("file_size", Long.class),
                        rs.getObject("expires_at", Long.class)
                ),
                limit
        );
    }

    /** 특정 파일의 다운로드 메타데이터를 조회한다. */
    public Optional<ReplayFileMetadata> findFile(long gameId, String kind) {
        return jdbc.query(
                """
                SELECT status, object_key,
                       CAST(UNIX_TIMESTAMP(expires_at) * 1000 AS UNSIGNED)
                           AS expires_at
                FROM replay_files
                WHERE game_id = ? AND kind = ?
                """,
                (rs, rowNum) -> new ReplayFileMetadata(
                        rs.getString("status"),
                        rs.getString("object_key"),
                        rs.getObject("expires_at", Long.class)
                ),
                gameId,
                kind
        ).stream().findFirst();
    }

    public record ReplayGameFileRow(
            String gameId,
            long startedAt,
            long endedAt,
            String kind,
            String countryId,
            String status,
            Long fileSize,
            Long expiresAt
    ) {
    }

    public record ReplayFileMetadata(
            String status,
            String objectKey,
            Long expiresAt
    ) {
    }

}

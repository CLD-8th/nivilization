package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReplayRepository {

    private final JdbcTemplate jdbc;

    public ReplayRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 판의 이벤트 적재가 시작되면 PROCESSING 행을 보장한다. */
    public void ensureProcessing(long gameId) {
        jdbc.update(
                "INSERT IGNORE INTO replays (game_id, status) VALUES (?, 'PROCESSING')",
                gameId
        );
    }

    /** 모든 이벤트가 정상 적재된 종료 판만 READY로 전환한다. */
    public int markReady(long gameId) {
        return jdbc.update(
                """
                UPDATE replays
                SET status = 'READY'
                WHERE game_id = ? AND status = 'PROCESSING'
                """,
                gameId
        );
    }

    /** 만들어 S3에 올린 기록 파일의 위치와 크기, 보관 만료 시각을 남긴다. */
    public int saveFile(long gameId, String objectKey, long fileSize, LocalDateTime expiresAt) {
        return jdbc.update(
                """
                UPDATE replays
                SET object_key = ?, file_size = ?, expires_at = ?
                WHERE game_id = ?
                """,
                objectKey, fileSize, expiresAt, gameId
        );
    }

    /** 기록 파일의 S3 위치. 아직 만들지 않았으면 비어 있다. */
    public Optional<String> findObjectKey(long gameId) {
        return jdbc.query(
                "SELECT object_key FROM replays WHERE game_id = ? AND object_key IS NOT NULL LIMIT 1",
                (rs, rowNum) -> rs.getString("object_key"),
                gameId
        ).stream().findFirst();
    }

    /**
     * 게임의 리플레이 생성 상태를 조회한다.
     * 아직 Replays 행이 만들어지지 않았다면 PROCESSING으로 취급한다.
     */
    public String findStatus(long gameId) {
        List<String> statuses = jdbc.query(
                """
                SELECT status
                FROM replays
                WHERE game_id = ?
                LIMIT 2
                """,
                (rs, rowNum) -> rs.getString("status"),
                gameId
        );

        if (statuses.isEmpty()) {
            return "PROCESSING";
        }
        if (statuses.size() != 1) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        String status = statuses.get(0);
        if (!"PROCESSING".equals(status) && !"READY".equals(status)) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }
        return status;
    }
}

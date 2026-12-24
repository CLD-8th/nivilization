package com.nivilization.server.event;

import com.nivilization.server.common.redis.RedisKeys;
import com.nivilization.server.game.TileRepository;
import com.nivilization.server.replay.ReplayRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Redis Streams의 게임 이벤트를 RDS에 적재한다.
 *
 * 정상 이벤트 INSERT, 변환 실패 기록, Stream cursor 전진은 같은
 * DB 트랜잭션으로 처리한다. DB 저장 자체가 실패하면 모두 롤백되어 재시도한다.
 */
@Service
public class EventIngestionService {

    static final int BATCH_SIZE = 500;

    private static final String INSERT_SQL = """
            INSERT INTO events (
                game_id, stream_id, event_type, tile_id, user_id,
                country_id, previous_country_id, killer_country_id,
                request_id, version, created_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FROM_UNIXTIME(? / 1000.0))
            """;

    private static final String INSERT_ERROR_SQL = """
            INSERT INTO event_ingestion_errors (
                game_id, stream_id, event_type, error_message, raw_payload,
                failure_count, created_at, updated_at
            )
            VALUES (?, ?, ?, ?, ?, 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE
                error_message = VALUES(error_message),
                raw_payload = VALUES(raw_payload),
                failure_count = failure_count + 1,
                updated_at = CURRENT_TIMESTAMP(3)
            """;

    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final TileRepository tiles;
    private final ReplayRepository replays;

    public EventIngestionService(
            StringRedisTemplate redis,
            JdbcTemplate jdbc,
            TileRepository tiles,
            ReplayRepository replays) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.tiles = tiles;
        this.replays = replays;
    }

    @Transactional
    public IngestionResult ingest(String gameId) {
        long numericGameId = parseGameId(gameId);

        List<Long> locked = jdbc.query(
                "SELECT game_id FROM games WHERE game_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("game_id"),
                numericGameId
        );

        if (locked.isEmpty()) {
            return new IngestionResult(0, 0, false);
        }

        // REP-003이 상태를 조회할 수 있도록 판별 리플레이 처리 행을 먼저 만든다.
        replays.ensureProcessing(numericGameId);

        String lastStreamId = lockAndFindLastStreamId(numericGameId);
        String streamKey = RedisKeys.events(gameId);

        List<MapRecord<String, Object, Object>> records =
                redis.opsForStream().read(
                        StreamReadOptions.empty().count(BATCH_SIZE),
                        StreamOffset.create(streamKey, ReadOffset.from(lastStreamId))
                );

        if (records == null || records.isEmpty()) {
            return new IngestionResult(0, 0, false);
        }

        // 클릭은 실시간 changes에만 사용한다.
        // 과거 Stream에 남아 있는 클릭도 리플레이 RDS에는 적재하지 않는다.
        List<MapRecord<String, Object, Object>> replayRecords = records.stream()
                .filter(record -> !"click".equals(text(record.getValue(), "type")))
                .toList();

        // 클릭만 있는 배치에서는 타일 목록을 조회하지 않는다.
        Map<String, Long> tileIdByCellId = loadTileIds(numericGameId, replayRecords);
        List<Object[]> eventBatch = new ArrayList<>(replayRecords.size());
        List<Object[]> errorBatch = new ArrayList<>();

        for (MapRecord<String, Object, Object> record : replayRecords) {
            try {
                EventRow event = convert(record, tileIdByCellId);
                eventBatch.add(new Object[] {
                        numericGameId,
                        event.streamId(),
                        event.eventType(),
                        event.tileId(),
                        event.userId(),
                        event.countryId(),
                        event.previousCountryId(),
                        event.killerCountryId(),
                        event.requestId(),
                        event.version(),
                        event.timestamp()
                });
            } catch (RuntimeException e) {
                Map<Object, Object> fields = record.getValue();
                String message = e.getMessage() == null
                        ? e.getClass().getSimpleName()
                        : e.getMessage();

                // 변환 실패는 별도 테이블에 남기고 다음 Stream 항목을 처리한다.
                errorBatch.add(new Object[] {
                        numericGameId,
                        record.getId().getValue(),
                        text(fields, "type"),
                        message,
                        fields.toString()
                });
            }
        }

        // DB 저장 오류는 예외를 전파한다. 이 경우 오류 기록과 cursor도 함께 롤백된다.
        if (!eventBatch.isEmpty()) {
            jdbc.batchUpdate(INSERT_SQL, eventBatch);
        }
        if (!errorBatch.isEmpty()) {
            jdbc.batchUpdate(INSERT_ERROR_SQL, errorBatch);
        }

        String lastReadId = records.get(records.size() - 1).getId().getValue();
        jdbc.update("""
                UPDATE event_ingestion_cursors
                SET last_stream_id = ?, updated_at = CURRENT_TIMESTAMP(3)
                WHERE game_id = ?
                """, lastReadId, numericGameId);

        return new IngestionResult(
                eventBatch.size(),
                errorBatch.size(),
                records.size() == BATCH_SIZE
        );
    }

    /**
     * 첫 호출은 기존 Events의 마지막 stream_id부터 이어서 시작한다.
     * 이후에는 별도 cursor 행을 잠그고 읽는다.
     */
    private String lockAndFindLastStreamId(long gameId) {
        List<String> cursors = jdbc.query(
                """
                SELECT last_stream_id
                FROM event_ingestion_cursors
                WHERE game_id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> rs.getString("last_stream_id"),
                gameId
        );

        if (!cursors.isEmpty()) {
            return cursors.get(0);
        }

        List<String> storedIds = jdbc.query(
                """
                SELECT stream_id
                FROM events
                WHERE game_id = ?
                ORDER BY event_id DESC
                LIMIT 1
                """,
                (rs, rowNum) -> rs.getString("stream_id"),
                gameId
        );

        String initialId = storedIds.isEmpty() ? "0-0" : storedIds.get(0);
        jdbc.update("""
                INSERT INTO event_ingestion_cursors (game_id, last_stream_id)
                VALUES (?, ?)
                """, gameId, initialId);

        return initialId;
    }

    private Map<String, Long> loadTileIds(
            long gameId,
            List<MapRecord<String, Object, Object>> records) {

        boolean hasCell = records.stream()
                .anyMatch(record -> text(record.getValue(), "cellId") != null);

        if (!hasCell) {
            return Map.of();
        }

        Map<String, Long> result = new HashMap<>();
        for (TileRepository.TileRow tile : tiles.findAllByGameId(gameId)) {
            result.put(tile.x() + "-" + tile.y(), tile.tileId());
        }
        return result;
    }

    private EventRow convert(
            MapRecord<String, Object, Object> record,
            Map<String, Long> tileIdByCellId) {

        Map<Object, Object> fields = record.getValue();
        String streamId = record.getId().getValue();
        String type = requiredText(fields, "type");
        long timestamp = requiredLong(fields, "ts");

        String cellId = text(fields, "cellId");
        Long tileId = null;

        if (cellId != null) {
            tileId = tileIdByCellId.get(cellId);
            if (tileId == null) {
                throw new IllegalStateException(
                        "타일을 찾을 수 없습니다. cellId=" + cellId
                                + ", streamId=" + streamId
                );
            }
        }

        Long version = optionalVersion(fields);

        return switch (type) {
            case "click" -> new EventRow(
                    streamId, type,
                    requiredTile(tileId, streamId),
                    requiredLong(fields, "userId"),
                    requiredLong(fields, "countryId"),
                    null, null,
                    optionalRequestId(fields),
                    version, timestamp
            );
            case "captured" -> new EventRow(
                    streamId, type,
                    requiredTile(tileId, streamId),
                    null,
                    requiredLong(fields, "countryId"),
                    optionalLong(fields, "prevCountry"),
                    null, null,
                    version, timestamp
            );
            case "released" -> new EventRow(
                    streamId, type,
                    requiredTile(tileId, streamId),
                    null, null,
                    requiredLong(fields, "prevCountry"),
                    null, null,
                    version, timestamp
            );
            case "fallen" -> new EventRow(
                    streamId, type, null, null,
                    requiredLong(fields, "countryId"),
                    null,
                    requiredLong(fields, "killer"),
                    null, version, timestamp
            );
            case "game_end" -> new EventRow(
                    streamId, type, null, null,
                    requiredLong(fields, "countryId"),
                    null, null, null,
                    version, timestamp
            );
            default -> throw new IllegalStateException(
                    "지원하지 않는 이벤트 유형입니다: " + type
                            + ", streamId=" + streamId
            );
        };
    }

    public boolean hasErrors(String gameId) {
        return errorCount(parseGameId(gameId)) > 0;
    }

    public long errorCount(long gameId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_ingestion_errors WHERE game_id = ?",
                Long.class,
                gameId
        );
        return count == null ? 0 : count;
    }

    private static Long requiredTile(Long tileId, String streamId) {
        if (tileId == null) {
            throw new IllegalStateException(
                    "이벤트의 tile_id를 확인할 수 없습니다. streamId=" + streamId
            );
        }
        return tileId;
    }

    private static String requiredText(Map<?, ?> fields, String key) {
        String value = text(fields, key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("필수 이벤트 필드가 없습니다: " + key);
        }
        return value;
    }

    private static String optionalRequestId(Map<?, ?> fields) {
        String value = text(fields, "requestId");
        if (value == null || value.isBlank()) {
            return null;
        }
        if (!value.matches("[A-Za-z0-9-]{1,64}")) {
            throw new IllegalStateException("requestId 형식이 올바르지 않습니다: " + value);
        }
        return value;
    }

    private static Long optionalVersion(Map<?, ?> fields) {
        String value = text(fields, "version");
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long version = Long.parseLong(value);
            if (version <= 0) {
                throw new NumberFormatException();
            }
            return version;
        } catch (NumberFormatException e) {
            throw new IllegalStateException("version 형식이 올바르지 않습니다: " + value, e);
        }
    }

    private static String text(Map<?, ?> fields, String key) {
        Object value = fields.get(key);
        return value == null ? null : value.toString();
    }

    private static Long optionalLong(Map<?, ?> fields, String key) {
        String value = text(fields, key);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalStateException(
                    "숫자 이벤트 필드가 올바르지 않습니다: " + key + "=" + value,
                    e
            );
        }
    }

    private static long requiredLong(Map<?, ?> fields, String key) {
        Long value = optionalLong(fields, key);
        if (value == null || value <= 0) {
            throw new IllegalStateException(
                    "필수 숫자 이벤트 필드가 올바르지 않습니다: " + key
            );
        }
        return value;
    }

    private static long parseGameId(String gameId) {
        try {
            long value = Long.parseLong(gameId);
            if (value <= 0) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("잘못된 gameId: " + gameId, e);
        }
    }

    public record IngestionResult(
            int processedCount,
            int skippedCount,
            boolean hasMore
    ) {
    }

    private record EventRow(
            String streamId,
            String eventType,
            Long tileId,
            Long userId,
            Long countryId,
            Long previousCountryId,
            Long killerCountryId,
            String requestId,
            Long version,
            long timestamp
    ) {
    }
}

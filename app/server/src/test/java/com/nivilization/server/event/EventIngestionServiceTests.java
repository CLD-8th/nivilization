package com.nivilization.server.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(properties = {
        "app.environment=eks",
        "app.judge.enabled=false",
        "app.events.ingestion.enabled=false"
})
class EventIngestionServiceTests {

    private static final long GAME_ID = 900004L;
    private static final long EVENT_TIME = 1_800_000_000_000L;

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    EventIngestionService ingestion;

    private long tileId;

    @BeforeEach
    void prepare() {
        redis.delete(RedisKeys.events(String.valueOf(GAME_ID)));

        jdbc.update("DELETE FROM event_ingestion_errors WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM event_ingestion_cursors WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM events WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM replays WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM tiles WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM rules WHERE game_id = ?", GAME_ID);
        jdbc.update("""
                DELETE FROM game_transitions
                WHERE ended_game_id = ? OR next_game_id = ?
                """, GAME_ID, GAME_ID);
        jdbc.update("DELETE FROM games WHERE game_id = ?", GAME_ID);

        jdbc.update("""
                INSERT INTO games (game_id, status)
                VALUES (?, 'RUNNING')
                """, GAME_ID);

        jdbc.update("""
                INSERT INTO tiles (game_id, initial_country_id, x, y)
                VALUES (?, 1, 0, 0)
                """, GAME_ID);

        tileId = jdbc.queryForObject("""
                SELECT tile_id FROM tiles
                WHERE game_id = ? AND x = 0 AND y = 0
                """, Long.class, GAME_ID);
    }

    private void addEvent(Map<String, String> fields) {
        redis.opsForStream().add(
                RedisKeys.events(String.valueOf(GAME_ID)),
                fields
        );
    }

    private long eventCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM events WHERE game_id = ?",
                Long.class,
                GAME_ID
        );
    }


    @Test
    void 클릭은_건너뛰고_상태_변화_네_종류만_RDS에_저장한다() {
        addEvent(Map.of(
                "type", "click",
                "userId", "11",
                "countryId", "1",
                "cellId", "0-0",
                "ts", String.valueOf(EVENT_TIME),
                "requestId", "request-1"
        ));

        addEvent(Map.of(
                "type", "captured",
                "countryId", "1",
                "prevCountry", "2",
                "cellId", "0-0",
                "ts", String.valueOf(EVENT_TIME + 1_000)
        ));

        addEvent(Map.of(
                "type", "released",
                "prevCountry", "1",
                "cellId", "0-0",
                "ts", String.valueOf(EVENT_TIME + 2_000)
        ));

        addEvent(Map.of(
                "type", "fallen",
                "countryId", "2",
                "killer", "1",
                "ts", String.valueOf(EVENT_TIME + 3_000)
        ));

        addEvent(Map.of(
                "type", "game_end",
                "countryId", "1",
                "ts", String.valueOf(EVENT_TIME + 4_000)
        ));

        EventIngestionService.IngestionResult result =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(result.processedCount()).isEqualTo(4);
        assertThat(result.skippedCount()).isZero();
        assertThat(result.hasMore()).isFalse();
        assertThat(eventCount()).isEqualTo(4);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT event_type, tile_id, user_id, country_id,
                       previous_country_id, killer_country_id, request_id
                FROM events
                WHERE game_id = ?
                ORDER BY event_id
                """, GAME_ID);

        assertThat(rows).hasSize(4);

        assertThat(rows.get(0).get("event_type")).isEqualTo("captured");
        assertThat(((Number) rows.get(0).get("tile_id")).longValue())
                .isEqualTo(tileId);
        assertThat(((Number) rows.get(0).get("previous_country_id")).longValue())
                .isEqualTo(2L);
        assertThat(rows.get(0).get("user_id")).isNull();

        assertThat(rows.get(1).get("event_type")).isEqualTo("released");
        assertThat(rows.get(1).get("country_id")).isNull();
        assertThat(((Number) rows.get(1).get("previous_country_id")).longValue())
                .isEqualTo(1L);

        assertThat(rows.get(2).get("event_type")).isEqualTo("fallen");
        assertThat(rows.get(2).get("tile_id")).isNull();
        assertThat(((Number) rows.get(2).get("killer_country_id")).longValue())
                .isEqualTo(1L);

        assertThat(rows.get(3).get("event_type")).isEqualTo("game_end");
        assertThat(((Number) rows.get(3).get("country_id")).longValue())
                .isEqualTo(1L);
    }

    @Test
    void 클릭_500건을_건너뛰고_다음_상태_변화_이벤트를_처리한다() {
        for (int i = 0; i < 500; i++) {
            addEvent(Map.of(
                    "type", "click",
                    "userId", String.valueOf(i + 1),
                    "countryId", "1",
                    "cellId", "0-0",
                    "ts", String.valueOf(EVENT_TIME + i),
                    "requestId", "click-" + i
            ));
        }

        addEvent(Map.of(
                "type", "captured",
                "countryId", "1",
                "prevCountry", "2",
                "cellId", "0-0",
                "ts", String.valueOf(EVENT_TIME + 1_000)
        ));

        EventIngestionService.IngestionResult first =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(first.processedCount()).isZero();
        assertThat(first.skippedCount()).isZero();
        assertThat(first.hasMore()).isTrue();
        assertThat(eventCount()).isZero();

        EventIngestionService.IngestionResult second =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(second.processedCount()).isEqualTo(1);
        assertThat(second.skippedCount()).isZero();
        assertThat(second.hasMore()).isFalse();
        assertThat(eventCount()).isEqualTo(1);
        assertThat(ingestion.hasErrors(String.valueOf(GAME_ID))).isFalse();

        assertThat(jdbc.queryForObject(
                "SELECT event_type FROM events WHERE game_id = ?",
                String.class,
                GAME_ID
        )).isEqualTo("captured");
    }

    @Test
    void 재실행해도_이미_저장한_이벤트를_중복_적재하지_않는다() {
        addEvent(Map.of(
                "type", "fallen",
                "countryId", "2",
                "killer", "1",
                "ts", String.valueOf(EVENT_TIME)
        ));

        EventIngestionService.IngestionResult first =
                ingestion.ingest(String.valueOf(GAME_ID));

        EventIngestionService.IngestionResult second =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(first.processedCount()).isEqualTo(1);
        assertThat(second.processedCount()).isZero();
        assertThat(eventCount()).isEqualTo(1);
    }

    @Test
    void 한_번에_500건까지만_적재하고_다음_호출에서_이어_처리한다() {
        for (int i = 0; i < 501; i++) {
            addEvent(Map.of(
                    "type", "fallen",
                    "countryId", "2",
                    "killer", "1",
                    "ts", String.valueOf(EVENT_TIME + i * 1_000L)
            ));
        }

        EventIngestionService.IngestionResult first =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(first.processedCount()).isEqualTo(500);
        assertThat(first.hasMore()).isTrue();
        assertThat(eventCount()).isEqualTo(500);

        EventIngestionService.IngestionResult second =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(second.processedCount()).isEqualTo(1);
        assertThat(second.hasMore()).isFalse();
        assertThat(eventCount()).isEqualTo(501);
    }

    @Test
    void 변환_실패_이벤트는_오류로_기록하고_다음_이벤트를_계속_적재한다() {
        addEvent(Map.of(
                "type", "unknown",
                "ts", String.valueOf(EVENT_TIME)
        ));

        addEvent(Map.of(
                "type", "fallen",
                "countryId", "2",
                "killer", "1",
                "ts", String.valueOf(EVENT_TIME + 1_000)
        ));

        EventIngestionService.IngestionResult result =
                ingestion.ingest(String.valueOf(GAME_ID));

        assertThat(result.processedCount()).isEqualTo(1);
        assertThat(result.skippedCount()).isEqualTo(1);
        assertThat(result.hasMore()).isFalse();
        assertThat(eventCount()).isEqualTo(1);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_ingestion_errors WHERE game_id = ?",
                Long.class,
                GAME_ID
        )).isEqualTo(1L);
    }
}

package com.nivilization.server.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.AppProperties;
import com.nivilization.server.common.redis.RedisKeys;
import com.nivilization.server.replay.ReplayRepository;
import java.time.Duration;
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
class EventIngestionSchedulerTests {

    private static final long GAME_ID = 900005L;
    private static final String GAME_KEY = String.valueOf(GAME_ID);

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

    @Autowired
    AppProperties properties;

    @Autowired
    ReplayRepository replays;

    private EventIngestionScheduler scheduler;

    @BeforeEach
    void prepare() {
        redis.delete(RedisKeys.events(GAME_KEY));
        redis.opsForZSet().remove(RedisKeys.drainingGames(), GAME_KEY);
        redis.opsForZSet().remove(RedisKeys.activeGames(), GAME_KEY);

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
                VALUES (?, 'ENDED')
                """, GAME_ID);

        scheduler = new EventIngestionScheduler(ingestion, redis, properties, replays);
    }

    private void addEvents(int count) {
        for (int i = 0; i < count; i++) {
            redis.opsForStream().add(
                    RedisKeys.events(GAME_KEY),
                    Map.of(
                            "type", "fallen",
                            "countryId", "2",
                            "killer", "1",
                            "ts", String.valueOf(1_800_000_000_000L + i * 1_000L)
                    )
            );
        }
    }

    private long eventCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM events WHERE game_id = ?",
                Long.class,
                GAME_ID
        );
    }

    @Test
    void 종료_게임은_모든_이벤트_적재_후에만_TTL을_설정하고_draining에서_제거한다() {
        addEvents(501);
        redis.opsForZSet().add(
                RedisKeys.drainingGames(),
                GAME_KEY,
                1_800_000_000_000.0
        );

        String eventsKey = RedisKeys.events(GAME_KEY);

        // 첫 실행: 500건만 적재하므로 draining과 무기한 보관 상태를 유지한다.
        scheduler.run();

        assertThat(eventCount()).isEqualTo(500);
        assertThat(replays.findStatus(GAME_ID)).isEqualTo("PROCESSING");
        assertThat(redis.opsForZSet()
                .score(RedisKeys.drainingGames(), GAME_KEY)).isNotNull();
        assertThat(redis.getExpire(eventsKey)).isEqualTo(-1L);

        // 두 번째 실행: 나머지 1건까지 적재한 뒤 보관 TTL과 목록 제거를 적용한다.
        scheduler.run();

        assertThat(eventCount()).isEqualTo(501);
        assertThat(replays.findStatus(GAME_ID)).isEqualTo("READY");
        assertThat(redis.opsForZSet()
                .score(RedisKeys.drainingGames(), GAME_KEY)).isNull();

        Long ttl = redis.getExpire(eventsKey);
        assertThat(ttl).isPositive()
                .isLessThanOrEqualTo(Duration.ofDays(7).toSeconds());
    }

    @Test
    void 종료_게임의_클릭_기록만_있어도_RDS_적재_없이_READY로_전환한다() {
        String eventsKey = RedisKeys.events(GAME_KEY);

        redis.opsForStream().add(eventsKey, Map.of(
                "type", "click",
                "userId", "101",
                "countryId", "1",
                "cellId", "0-0",
                "ts", "1800000000000",
                "requestId", "click-1"
        ));

        redis.opsForZSet().add(
                RedisKeys.drainingGames(),
                GAME_KEY,
                1_800_000_000_000.0
        );

        scheduler.run();

        assertThat(eventCount()).isZero();
        assertThat(replays.findStatus(GAME_ID)).isEqualTo("READY");
        assertThat(redis.opsForZSet()
                .score(RedisKeys.drainingGames(), GAME_KEY)).isNull();

        Long ttl = redis.getExpire(eventsKey);
        assertThat(ttl).isPositive()
                .isLessThanOrEqualTo(Duration.ofDays(7).toSeconds());
    }

}

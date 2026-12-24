package com.nivilization.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.GameTestData;
import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 진행 중인 판이 없을 때 새 판을 시작하는 동작을 확인한다.
 * 스케줄러(app.next-game.enabled=false)는 끄고 서비스를 직접 불러서 결과가 흔들리지 않게 한다.
 */
@SpringBootTest(properties = {
        "app.environment=eks",
        "app.next-game.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=6"})
class FirstGameStartTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    NextGameService service;

    @Autowired
    GameStarter starter;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        redis.delete(RedisKeys.activeGames());
        redis.delete(RedisKeys.deploymentLock());
        // 다른 시험이 남긴 예약, 종료 판이 이 시험의 판단을 흔들지 않게 RDS를 비운다
        GameTestData.wipe(jdbc);
    }

    private int games(String status) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM games WHERE status = ?", Integer.class, status);
        return count == null ? 0 : count;
    }

    private long activeGames() {
        Long size = redis.opsForZSet().zCard(RedisKeys.activeGames());
        return size == null ? 0 : size;
    }

    @Test
    void 진행_중인_판이_없으면_새_판을_하나_시작한다() {
        assertThat(service.startGameIfNone()).isTrue();

        assertThat(activeGames()).isEqualTo(1);
        assertThat(games("RUNNING")).isEqualTo(1);
    }

    @Test
    void 진행_중인_판이_있으면_만들지_않는다() {
        starter.start(StartGameRequest.EMPTY);

        assertThat(service.startGameIfNone()).isFalse();

        assertThat(activeGames()).isEqualTo(1);
        assertThat(games("RUNNING")).isEqualTo(1);
    }

    @Test
    void 두_번_연속_불러도_한_판만_만든다() {
        assertThat(service.startGameIfNone()).isTrue();
        assertThat(service.startGameIfNone()).isFalse();

        assertThat(games("RUNNING")).isEqualTo(1);
    }

    @Test
    void 여러_스레드가_동시에_불러도_한_판만_만든다() throws Exception {
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return service.startGameIfNone();
            }));
        }
        ready.await();
        go.countDown();

        int created = 0;
        for (Future<Boolean> result : results) {
            if (result.get()) {
                created++;
            }
        }
        pool.shutdown();

        assertThat(created).isEqualTo(1);
        assertThat(games("RUNNING")).isEqualTo(1);
        assertThat(activeGames()).isEqualTo(1);
    }

    @Test
    void 시작_전_예약이_있으면_만들지_않는다() {
        jdbc.update("INSERT INTO games (status) VALUES ('READY')");

        assertThat(service.startGameIfNone()).isFalse();

        assertThat(games("RUNNING")).isZero();
        assertThat(activeGames()).isZero();
    }

    @Test
    void 종료됐지만_다음_판_예약이_없는_판이_있으면_그쪽에_맡기고_만들지_않는다() {
        jdbc.update("INSERT INTO games (status, finished_at) VALUES ('ENDED', CURRENT_TIMESTAMP)");

        assertThat(service.startGameIfNone()).isFalse();

        assertThat(games("RUNNING")).isZero();
    }

    @Test
    void 배포_잠금_중에는_만들지_않고_예외도_없다() {
        redis.opsForHash().put(RedisKeys.deploymentLock(), "locked", "true");

        assertThat(service.startGameIfNone()).isFalse();

        assertThat(games("RUNNING")).isZero();
        assertThat(activeGames()).isZero();
    }

    @Test
    void 잠금이_풀린_뒤에는_판을_만든다() {
        redis.opsForHash().put(RedisKeys.deploymentLock(), "locked", "true");
        assertThat(service.startGameIfNone()).isFalse();

        redis.delete(RedisKeys.deploymentLock());

        assertThat(service.startGameIfNone()).isTrue();
        assertThat(games("RUNNING")).isEqualTo(1);
    }
}

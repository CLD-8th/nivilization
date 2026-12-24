package com.nivilization.server.timer;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.GameTestData;
import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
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
 * EKS에서 스케줄러가 한 번 돌 때 진행 중인 판이 없으면 새 판을 시작하는지 확인한다.
 * 스케줄러의 첫 실행은 멀리 미뤄 두고(initial-delay-ms), 시험이 직접 한 번씩 호출해서 결과가 흔들리지 않게 한다.
 */
@SpringBootTest(properties = {
        "app.environment=eks",
        "app.next-game.start-when-empty=true",
        "app.next-game.initial-delay-ms=3600000",
        "spring.datasource.hikari.maximum-pool-size=6"})
class NextGameSchedulerTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    NextGameScheduler scheduler;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        redis.delete(RedisKeys.activeGames());
        redis.delete(RedisKeys.deploymentLock());
        GameTestData.wipe(jdbc);
    }

    @Test
    void 판이_없으면_한_번_돌릴_때_새_판을_시작하고_다시_돌려도_늘지_않는다() {
        scheduler.retryPendingGames();

        assertThat(redis.opsForZSet().zCard(RedisKeys.activeGames())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM games WHERE status = 'RUNNING'", Integer.class)).isEqualTo(1);

        scheduler.retryPendingGames();
        scheduler.retryPendingGames();

        assertThat(redis.opsForZSet().zCard(RedisKeys.activeGames())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM games", Integer.class)).isEqualTo(1);
    }
}

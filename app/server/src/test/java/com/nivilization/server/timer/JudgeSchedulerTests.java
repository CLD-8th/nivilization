package com.nivilization.server.timer;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.admin.GameStarter;
import com.nivilization.server.admin.StartGameRequest;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 주기 작업이 타이머가 끝난 칸을 알아서 판정하는지 확인한다.
 * 이 시험만 주기 작업을 켜고, 끝나면 컨텍스트를 닫아 다른 시험의 판에 손대지 않게 한다.
 */
@SpringBootTest(properties = {"app.environment=eks", "app.judge.enabled=true", "app.judge.interval-ms=50"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class JudgeSchedulerTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    GameStarter starter;

    @Autowired
    StringRedisTemplate redis;

    @Test
    void 타이머가_끝난_칸은_주기_작업이_알아서_판정한다() throws Exception {
        redis.delete(RedisKeys.deploymentLock());
        String gameId = starter.start(new StartGameRequest(5, 3, 0.9, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0")),
                new StartGameRequest.CountryStart("2", List.of("4-2"))))).gameId();
        redis.opsForHash().putAll(RedisKeys.contest(gameId, "1-0"), Map.of(
                "startedAt", "1", "clicks", "1", "lastUser", "777", "lastCountry", "1"));
        redis.opsForSet().add(RedisKeys.clicked(gameId, "1-0"), "777");
        redis.opsForZSet().add(RedisKeys.deadline(gameId), "1-0", 1.0);

        Object owner = null;
        for (int i = 0; i < 40 && owner == null; i++) {
            Thread.sleep(100);
            owner = redis.opsForHash().get(RedisKeys.territory(gameId), "1-0");
        }

        assertThat(owner).isEqualTo("1");
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "1-0")).isNull();
    }
}

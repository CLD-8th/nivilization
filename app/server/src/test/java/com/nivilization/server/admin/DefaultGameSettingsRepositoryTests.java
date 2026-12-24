package com.nivilization.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
class DefaultGameSettingsRepositoryTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    DefaultGameSettingsRepository repository;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    @AfterEach
    void clearSettings() {
        redis.delete(RedisKeys.defaultSettings());
    }

    @Test
    void 기본_설정을_조회하면_Redis에_저장된_값을_반환한다() {
        Map<String, String> expected = Map.of(
                "width", "10",
                "height", "10",
                "threshold", "0.5",
                "initialTime", "10",
                "maxTime", "30",
                "extendK", "80",
                "startCells", "[{\"countryId\":\"1\",\"startCells\":[\"0-0\",\"0-1\"]}]"
        );

        redis.opsForHash().putAll(RedisKeys.defaultSettings(), expected);

        assertThat(repository.findDefaultSettings())
                .containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void 기본_설정이_없으면_빈_Map을_반환한다() {
        assertThat(repository.findDefaultSettings()).isEmpty();
    }
}

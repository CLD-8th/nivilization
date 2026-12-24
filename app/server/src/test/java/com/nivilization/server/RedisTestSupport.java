package com.nivilization.server;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 시험용 Redis. 도커가 필요하며, 시험 프로세스가 끝날 때 컨테이너도 정리된다.
 */
public final class RedisTestSupport {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);

    static {
        REDIS.start();
    }

    private RedisTestSupport() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        MysqlTestSupport.register(registry);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }
}

package com.nivilization.server;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 시험용 MySQL. 스키마는 서버가 쓰는 db/schema.sql을 그대로 읽는다.
 * RedisTestSupport.register가 함께 부르므로 시험은 따로 등록하지 않아도 된다.
 */
public final class MysqlTestSupport {

    private static final MySQLContainer MYSQL =
            new MySQLContainer("mysql:8.4")
                    .withDatabaseName("nivilization")
                    .withInitScript("db/schema.sql");

    static {
        MYSQL.start();
    }

    private MysqlTestSupport() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }
}

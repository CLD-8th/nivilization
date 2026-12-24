package com.nivilization.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 서버가 시작할 때 스키마를 스스로 만든다. 스키마를 적용하지 않은 빈 MySQL로 뜨는 상황(매일 새로 만든 RDS)을 흉내 낸다.
 */
@SpringBootTest(properties = "spring.sql.init.mode=always")
class SchemaInitTests {

    private static final MySQLContainer EMPTY_MYSQL = new MySQLContainer("mysql:8.4").withDatabaseName("nivilization");

    static {
        EMPTY_MYSQL.start();
    }

    @DynamicPropertySource
    static void emptyDatabase(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
        // 스키마가 이미 적용된 시험용 DB 대신 비어 있는 DB를 쓴다
        registry.add("spring.datasource.url", EMPTY_MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", EMPTY_MYSQL::getUsername);
        registry.add("spring.datasource.password", EMPTY_MYSQL::getPassword);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 빈_DB로_시작해도_테이블이_만들어진다() {
        List<String> tables = jdbc.queryForList(
                "SELECT LOWER(table_name) FROM information_schema.tables WHERE table_schema = 'nivilization'",
                String.class);

        assertThat(tables).contains("games", "rules", "tiles");
    }

    @Test
    void 만들어진_테이블에_판을_저장할_수_있다() {
        jdbc.update("INSERT INTO games (status) VALUES ('RUNNING')");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM games", Integer.class)).isPositive();
    }
}

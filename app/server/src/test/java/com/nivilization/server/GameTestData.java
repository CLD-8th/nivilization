package com.nivilization.server;

import java.sql.Statement;
import java.util.List;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 시험용 RDS를 비운다. 다른 시험이 남긴 예약과 종료 판이 판단을 흔들지 않게 한다.
 * TRUNCATE는 판 번호(auto increment)를 1로 되돌려 Redis에 남은 옛 판과 번호가 겹치므로 DELETE를 쓴다.
 */
public final class GameTestData {

    private GameTestData() {
    }

    public static void wipe(JdbcTemplate jdbc) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET FOREIGN_KEY_CHECKS = 0");
                for (String table : List.of("event_ingestion_errors", "event_ingestion_cursors", "events",
                        "replays", "tiles", "rules", "game_transitions", "games")) {
                    st.execute("DELETE FROM " + table);
                }
                st.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
            return null;
        });
    }
}

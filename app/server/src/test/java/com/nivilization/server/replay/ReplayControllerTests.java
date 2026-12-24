package com.nivilization.server.replay;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.environment=onprem"})
class ReplayControllerTests {

    private static final long GAME_ID = 900004L;

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();

    private long tileId;

    @BeforeEach
    void prepareGame() {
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

        jdbc.update("""
                INSERT INTO tiles (game_id, initial_country_id, x, y)
                VALUES (?, 1, 0, 0)
                """, GAME_ID);

        tileId = jdbc.queryForObject("""
                SELECT tile_id FROM tiles
                WHERE game_id = ? AND x = 0 AND y = 0
                """, Long.class, GAME_ID);
    }

    private HttpResponse<String> get(String query) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port
                        + "/api/v1/games/" + GAME_ID + "/replay?" + query)
        ).GET().build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void insertReplay(String status) {
        jdbc.update("""
                INSERT INTO replays (game_id, status)
                VALUES (?, ?)
                """, GAME_ID, status);
    }

    private long insertEvent(
            String streamId,
            String eventType,
            Long countryId,
            Long previousCountryId,
            Long killerCountryId) {

        jdbc.update("""
                INSERT INTO events (
                    game_id, stream_id, event_type, tile_id,
                    country_id, previous_country_id, killer_country_id
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                GAME_ID,
                streamId,
                eventType,
                "fallen".equals(eventType) ? null : tileId,
                countryId,
                previousCountryId,
                killerCountryId
        );

        return jdbc.queryForObject("""
                SELECT event_id FROM events
                WHERE game_id = ? AND stream_id = ?
                """, Long.class, GAME_ID, streamId);
    }

    @Test
    void 기록_파일이_없으면_404를_반환한다() throws Exception {
        insertReplay("READY");

        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + "/api/v1/games/" + GAME_ID + "/replay/file")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("\"code\":\"GAME_NOT_FOUND\"");
    }

    @Test
    void 리플레이_행이_없으면_PROCESSING을_반환한다() throws Exception {
        HttpResponse<String> response = get("scope=full");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"status\":\"PROCESSING\"")
                .contains("\"events\":[]");
    }

    @Test
    void READY이면_이벤트와_ID를_문자열로_반환한다() throws Exception {
        insertReplay("READY");

        long eventId = insertEvent(
                "http-ready-1", "captured", 1L, 2L, null);

        HttpResponse<String> response = get("scope=full");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"status\":\"READY\"")
                .contains("\"eventId\":\"" + eventId + "\"")
                .contains("\"eventType\":\"captured\"")
                .contains("\"tileId\":\"" + tileId + "\"")
                .contains("\"countryId\":\"1\"")
                .contains("\"previousCountryId\":\"2\"");
    }

    @Test
    void 멸망_조회는_국가와_시간_범위를_검증한다() throws Exception {
        insertReplay("READY");

        insertEvent("http-fallen-1", "fallen", 2L, null, 1L);

        long from = System.currentTimeMillis() - 60_000;
        long to = System.currentTimeMillis() + 60_000;

        HttpResponse<String> response = get(
                "scope=elimination&countryId=2&from=" + from + "&to=" + to
        );

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"status\":\"READY\"")
                .contains("\"eventType\":\"fallen\"")
                .contains("\"countryId\":\"2\"");
    }

    @Test
    void 잘못된_scope이면_400을_반환한다() throws Exception {
        HttpResponse<String> response = get("scope=unknown");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }
}

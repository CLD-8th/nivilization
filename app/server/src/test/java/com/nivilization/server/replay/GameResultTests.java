package com.nivilization.server.replay;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.environment=onprem"})
class GameResultTests {

    private static final long GAME_ID = 900002L;
    private static final long ONE_HOUR = Duration.ofHours(1).toMillis();
    private static final long TWENTY_FIVE_HOURS = Duration.ofHours(25).toMillis();

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private long recentEndedAt;

    @BeforeEach
    void prepareGame() {
        String gameId = String.valueOf(GAME_ID);

        List<String> keys = new ArrayList<>();
        keys.add(RedisKeys.state(gameId));
        keys.add(RedisKeys.countries(gameId));

        for (String countryId : List.of("1", "2", "3", "4")) {
            keys.add(RedisKeys.cells(gameId, countryId));
        }
        redis.delete(keys);

        // 테스트 데이터는 FK 순서에 맞춰 정리한다.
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

        // 5개 타일의 초기 소유권: 1, 2, 3, 4, 빈 땅
        insertTile(1L, 0);
        insertTile(2L, 1);
        insertTile(3L, 2);
        insertTile(4L, 3);
        insertTile(null, 4);

        recentEndedAt = System.currentTimeMillis() - ONE_HOUR;

        redis.opsForHash().putAll(
                RedisKeys.state(gameId),
                Map.of(
                        "status", "ENDED",
                        "winnerCountryId", "1",
                        "endedAt", String.valueOf(recentEndedAt),
                        "totalCells", "361"
                )
        );

        redis.opsForHash().putAll(
                RedisKeys.countries(gameId),
                Map.of(
                        "1", "ALIVE",
                        "2", "ELIMINATED",
                        "3", "ALIVE",
                        "4", "ELIMINATED"
                )
        );

        addCells(gameId, "1", 217);
        addCells(gameId, "2", 80);
        addCells(gameId, "3", 64);
    }

    private void insertTile(Long countryId, int x) {
        jdbc.update("""
                INSERT INTO tiles (game_id, initial_country_id, x, y)
                VALUES (?, ?, ?, 0)
                """, GAME_ID, countryId, x);
    }

    private long tileIdAt(int x) {
        Long tileId = jdbc.queryForObject("""
                SELECT tile_id FROM tiles WHERE game_id = ? AND x = ? AND y = 0
                """, Long.class, GAME_ID, x);
        return tileId;
    }

    private void addCells(String gameId, String countryId, int count) {
        String[] members = IntStream.range(0, count)
                .mapToObj(i -> "test-" + countryId + "-" + i)
                .toArray(String[]::new);

        redis.opsForSet().add(RedisKeys.cells(gameId, countryId), members);
    }

    private void insertOldEvent(
            String streamId,
            String eventType,
            Long tileId,
            Long countryId,
            Long previousCountryId,
            Long killerCountryId) {

        jdbc.update("""
                INSERT INTO events (
                    game_id, stream_id, event_type, tile_id,
                    country_id, previous_country_id, killer_country_id, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?,
                        DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 25 HOUR))
                """,
                GAME_ID,
                streamId,
                eventType,
                tileId,
                countryId,
                previousCountryId,
                killerCountryId
        );
    }

    private void prepareOldRdsEvents() {
        // 초기: t1=1, t2=2, t3=3, t4=4, t5=빈 땅
        // captured: t2를 1번 국가가 점령
        insertOldEvent("test-1", "captured", tileIdAt(1), 1L, 2L, null);

        // released: t3를 빈 땅으로 변경
        insertOldEvent("test-2", "released", tileIdAt(2), null, 3L, null);

        // captured: t4를 1번 국가가 점령
        insertOldEvent("test-3", "captured", tileIdAt(3), 1L, 4L, null);

        // fallen은 멸망 정보이며 타일 소유권을 직접 변경하지 않는다.
        insertOldEvent("test-4", "fallen", null, 2L, null, 1L);

        // 게임 종료 및 승리 국가
        insertOldEvent("test-5", "game_end", null, 1L, null, null);
    }

    private HttpResponse<String> getResult(long gameId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port
                                + "/api/v1/games/" + gameId + "/result"))
                .GET()
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertRdsResult(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"winnerCountryId\":1")
                .contains("\"endedAt\":")
                .contains("\"countryId\":1")
                .contains("\"name\":\"위\"")
                .contains("\"territoryCount\":3")
                .contains("\"territoryRatio\":0.6000")
                .contains("\"countryId\":2")
                .contains("\"territoryCount\":0")
                .contains("\"countryId\":3")
                .contains("\"countryId\":4");
    }

    @Test
    void 종료_후_24시간_이내에는_Redis에서_결과를_조회한다() throws Exception {
        HttpResponse<String> response = getResult(GAME_ID);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"winnerCountryId\":1")
                .contains("\"endedAt\":" + recentEndedAt)
                .contains("\"territoryCount\":217")
                .contains("\"territoryCount\":80")
                .contains("\"territoryCount\":64");
    }

    @Test
    void 종료_후_24시간이_지나면_RDS_Events로_최종_영토를_계산한다()
            throws Exception {
        prepareOldRdsEvents();

        redis.opsForHash().put(
                RedisKeys.state(String.valueOf(GAME_ID)),
                "endedAt",
                String.valueOf(System.currentTimeMillis() - TWENTY_FIVE_HOURS)
        );

        HttpResponse<String> response = getResult(GAME_ID);
        assertRdsResult(response);
    }

    @Test
    void Redis_상태가_사라진_뒤에도_RDS_Events로_결과를_조회한다()
            throws Exception {
        prepareOldRdsEvents();

        String gameId = String.valueOf(GAME_ID);
        redis.delete(List.of(
                RedisKeys.state(gameId),
                RedisKeys.countries(gameId),
                RedisKeys.cells(gameId, "1"),
                RedisKeys.cells(gameId, "2"),
                RedisKeys.cells(gameId, "3"),
                RedisKeys.cells(gameId, "4")
        ));

        HttpResponse<String> response = getResult(GAME_ID);
        assertRdsResult(response);
    }

    @Test
    void RDS_게임_종료_이벤트가_24시간보다_최근이면_계산하지_않는다()
            throws Exception {
        // Redis 상태가 없어졌지만 RDS의 종료 이벤트는 아직 24시간 이내인 상황
        jdbc.update("""
                INSERT INTO events (game_id, stream_id, event_type, country_id)
                VALUES (?, 'recent-end', 'game_end', 1)
                """, GAME_ID);

        redis.delete(RedisKeys.state(String.valueOf(GAME_ID)));

        HttpResponse<String> response = getResult(GAME_ID);

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("SHARED_STATE_UNAVAILABLE");
    }

    @Test
    void 존재하지_않는_게임이면_404를_반환한다() throws Exception {
        HttpResponse<String> response = getResult(999999L);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GAME_NOT_FOUND");
    }

    @Test
    void 양수가_아닌_ID이면_400을_반환한다() throws Exception {
        HttpResponse<String> response = getResult(0L);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }
}

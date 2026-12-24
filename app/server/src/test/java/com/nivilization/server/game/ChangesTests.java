package com.nivilization.server.game;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.admin.GameStarter;
import com.nivilization.server.admin.StartGameRequest;
import com.nivilization.server.common.redis.RedisKeys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * API-GAM-005 변경분 조회. 클릭이 남긴 변경분을 읽고, 오래된 version과 순서, 오류를 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.environment=eks")
class ChangesTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    GameStarter starter;

    @Autowired
    TileClickService clicks;

    @Autowired
    StringRedisTemplate redis;

    String gameId;

    @BeforeEach
    void startGame() {
        redis.delete(RedisKeys.deploymentLock());
        gameId = starter.start(new StartGameRequest(4, 3, 0.6, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0", "1-0")),
                new StartGameRequest.CountryStart("2", List.of("3-2"))))).gameId();
        redis.opsForHash().put(RedisKeys.players(gameId), "101", "1");
        redis.opsForHash().put(RedisKeys.players(gameId), "102", "1");
    }

    private HttpResponse<String> get(String gameId, String query) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/games/" + gameId + "/changes" + query))
                .GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void click(String userId, String cellId) {
        clicks.clickAs(gameId, userId, cellId, UUID.randomUUID().toString(), 0);
    }

    private void addChange(long version, int seq, String type) {
        redis.opsForZSet().add(RedisKeys.changes(gameId),
                "{\"version\":" + version + ",\"eventId\":\"" + version + "-" + seq + "\",\"type\":\"" + type
                        + "\",\"payload\":{},\"confirmedAt\":1}", version);
    }

    @Test
    void 변경이_없으면_빈_목록과_현재_version을_돌려준다() throws Exception {
        HttpResponse<String> response = get(gameId, "?sinceVersion=0");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        assertThat(response.body())
                .startsWith("{\"data\":{\"stateVersion\":0,\"serverTime\":")
                .contains("\"changes\":[]");
    }

    @Test
    void 클릭이_남긴_변경분을_계약_형식으로_돌려준다() throws Exception {
        click("101", "2-0");
        click("102", "2-0");

        HttpResponse<String> response = get(gameId, "?sinceVersion=0");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"stateVersion\":2")
                .contains("\"eventId\":\"1-0\"")
                .contains("\"eventId\":\"2-0\"")
                .contains("\"type\":\"click\"")
                .contains("\"cellId\":\"2-0\"")
                .contains("\"countryId\":\"1\"");
        assertThat(response.body().indexOf("\"eventId\":\"1-0\""))
                .isLessThan(response.body().indexOf("\"eventId\":\"2-0\""));
    }

    @Test
    void 받은_version_이후의_변경분만_돌려준다() throws Exception {
        click("101", "2-0");
        click("102", "2-0");

        HttpResponse<String> response = get(gameId, "?sinceVersion=1");

        assertThat(response.body()).contains("\"eventId\":\"2-0\"").doesNotContain("\"eventId\":\"1-0\"");
    }

    @Test
    void 같은_version의_변경은_순번_순서로_돌려준다() throws Exception {
        redis.opsForHash().put(RedisKeys.state(gameId), "version", "5");
        for (int seq : new int[] {10, 2, 0, 1}) {
            addChange(5, seq, "captured");
        }
        addChange(1, 0, "click");
        addChange(2, 0, "click");
        addChange(3, 0, "click");
        addChange(4, 0, "click");

        String body = get(gameId, "?sinceVersion=4").body();

        int a = body.indexOf("\"eventId\":\"5-0\"");
        int b = body.indexOf("\"eventId\":\"5-1\"");
        int c = body.indexOf("\"eventId\":\"5-2\"");
        int d = body.indexOf("\"eventId\":\"5-10\"");
        assertThat(a).isPositive().isLessThan(b);
        assertThat(b).isLessThan(c);
        assertThat(c).isLessThan(d);
    }

    @Test
    void 보관_범위보다_오래된_version이면_스냅샷을_다시_받게_한다() throws Exception {
        redis.opsForHash().put(RedisKeys.state(gameId), "version", "20");
        addChange(10, 0, "click");
        addChange(20, 0, "click");

        HttpResponse<String> response = get(gameId, "?sinceVersion=5");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("SNAPSHOT_REQUIRED");
        // 보관된 가장 오래된 변경(10) 바로 앞(9)부터는 이어서 받을 수 있다
        assertThat(get(gameId, "?sinceVersion=9").statusCode()).isEqualTo(200);
    }

    @Test
    void 서버보다_앞선_version이면_스냅샷을_다시_받게_한다() throws Exception {
        HttpResponse<String> response = get(gameId, "?sinceVersion=99");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("SNAPSHOT_REQUIRED");
    }

    @Test
    void 없는_게임은_404다() throws Exception {
        HttpResponse<String> response = get("404404", "?sinceVersion=0");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GAME_NOT_FOUND");
    }

    @Test
    void sinceVersion이_없거나_숫자가_아니면_400이다() throws Exception {
        for (String query : new String[] {"", "?sinceVersion=abc", "?sinceVersion=-1"}) {
            HttpResponse<String> response = get(gameId, query);
            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.body()).contains("INVALID_REQUEST");
        }
    }
}

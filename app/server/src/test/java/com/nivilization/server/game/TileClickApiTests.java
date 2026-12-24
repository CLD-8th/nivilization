package com.nivilization.server.game;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.admin.GameStarter;
import com.nivilization.server.admin.StartGameRequest;
import com.nivilization.server.common.redis.RedisKeys;
import com.nivilization.server.identity.IdentityController;
import com.nivilization.server.identity.TokenService;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * API-GAM-006 칸 클릭의 HTTP 입구. tileId를 RDS 타일로 바꿔 클릭 Lua까지 이어지는지 확인한다.
 * 4x3 지도, 국가 1은 0-0과 1-0, 국가 2는 3-2에서 시작한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.environment=eks")
class TileClickApiTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    GameStarter starter;

    @Autowired
    TokenService tokens;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    String gameId;
    String token;

    @BeforeEach
    void startGame() {
        redis.delete(RedisKeys.deploymentLock());
        redis.delete(RedisKeys.defaultSettings());
        gameId = starter.start(new StartGameRequest(4, 3, 0.9, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0", "1-0")),
                new StartGameRequest.CountryStart("2", List.of("3-2"))))).gameId();
        TokenService.Issued issued = tokens.issue();
        token = issued.token();
        redis.opsForHash().put(RedisKeys.players(gameId), issued.userId(), "1");
    }

    private String tileId(String gameId, int x, int y) {
        return String.valueOf(jdbc.queryForObject(
                "SELECT tile_id FROM tiles WHERE game_id = ? AND x = ? AND y = ?", Long.class,
                Long.parseLong(gameId), x, y));
    }

    private HttpResponse<String> click(String game, String tile, String cookieToken, String key, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/games/" + game + "/tiles/" + tile + "/click"))
                .header("Content-Type", "application/json");
        if (cookieToken != null) {
            builder.header("Cookie", IdentityController.COOKIE_NAME + "=" + cookieToken);
        }
        if (key != null) {
            builder.header("Idempotency-Key", key);
        }
        builder.POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> ok(int x, int y) throws Exception {
        return click(gameId, tileId(gameId, x, y), token, UUID.randomUUID().toString(), "{\"timerGeneration\":0}");
    }

    @Test
    void 인접한_타일을_누르면_승인되고_타이머가_시작된다() throws Exception {
        HttpResponse<String> response = ok(2, 0);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .startsWith("{\"data\":{\"code\":\"ACCEPTED\"")
                .contains("\"acceptedAt\":").contains("\"timerEndsAt\":")
                .contains("\"timerGeneration\":0").contains("\"stateVersion\":1");
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "2-0")).isNotNull();
    }

    @Test
    void 클릭하면_변경분_조회에_문자열_ID로_나온다() throws Exception {
        ok(2, 0);

        HttpRequest request = HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/v1/games/" + gameId + "/changes?sinceVersion=0")).GET().build();
        String body = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).body();

        assertThat(body).contains("\"type\":\"click\"").contains("\"cellId\":\"2-0\"").contains("\"countryId\":\"1\"");
    }

    @Test
    void 쿠키가_없거나_모르는_토큰이면_401이다() throws Exception {
        String tile = tileId(gameId, 2, 0);
        String key = UUID.randomUUID().toString();

        HttpResponse<String> none = click(gameId, tile, null, key, "{\"timerGeneration\":0}");
        HttpResponse<String> unknown = click(gameId, tile, "unknown-token", key, "{\"timerGeneration\":0}");

        assertThat(none.statusCode()).isEqualTo(401);
        assertThat(none.body()).contains("IDENTITY_REQUIRED");
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(unknown.body()).contains("IDENTITY_INVALID");
    }

    @Test
    void Idempotency_Key가_없거나_본문이_잘못되면_400이다() throws Exception {
        String tile = tileId(gameId, 2, 0);

        assertThat(click(gameId, tile, token, null, "{\"timerGeneration\":0}").statusCode()).isEqualTo(400);
        assertThat(click(gameId, tile, token, "k1", null).statusCode()).isEqualTo(400);
        assertThat(click(gameId, tile, token, "k1", "{}").statusCode()).isEqualTo(400);
        assertThat(click(gameId, tile, token, "k1", "{\"timerGeneration\":-1}").statusCode()).isEqualTo(400);
        HttpResponse<String> response = click(gameId, tile, token, "k1", "{\"timerGeneration\":\"a\"}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }

    @Test
    void tileId_형식이_틀리면_400이고_없는_타일이면_404다() throws Exception {
        String key = UUID.randomUUID().toString();

        assertThat(click(gameId, "abc", token, key, "{\"timerGeneration\":0}").statusCode()).isEqualTo(400);

        HttpResponse<String> missing = click(gameId, "999999999", token, key, "{\"timerGeneration\":0}");
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("TILE_NOT_FOUND");
    }

    @Test
    void 다른_판의_tileId는_404다() throws Exception {
        String other = starter.start(new StartGameRequest(4, 3, 0.9, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0")),
                new StartGameRequest.CountryStart("2", List.of("3-2"))))).gameId();

        HttpResponse<String> response = click(gameId, tileId(other, 2, 0), token, UUID.randomUUID().toString(),
                "{\"timerGeneration\":0}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("TILE_NOT_FOUND");
    }

    @Test
    void 없는_게임은_404다() throws Exception {
        HttpResponse<String> response = click("999999999", "1", token, UUID.randomUUID().toString(),
                "{\"timerGeneration\":0}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GAME_NOT_FOUND");
    }

    @Test
    void 인접하지_않은_타일은_409다() throws Exception {
        HttpResponse<String> response = click(gameId, tileId(gameId, 3, 0), token, UUID.randomUUID().toString(),
                "{\"timerGeneration\":0}");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("CELL_NOT_ADJACENT");
    }

    @Test
    void 같은_키로_다시_보내면_처음_응답을_돌려주고_다른_타일에_쓰면_409다() throws Exception {
        String key = UUID.randomUUID().toString();
        String tile = tileId(gameId, 2, 0);

        HttpResponse<String> first = click(gameId, tile, token, key, "{\"timerGeneration\":0}");
        HttpResponse<String> again = click(gameId, tile, token, key, "{\"timerGeneration\":0}");
        HttpResponse<String> reused = click(gameId, tileId(gameId, 0, 1), token, key, "{\"timerGeneration\":0}");

        assertThat(again.body()).isEqualTo(first.body());
        assertThat(redis.opsForHash().get(RedisKeys.state(gameId), "version")).isEqualTo("1");
        assertThat(reused.statusCode()).isEqualTo(409);
        assertThat(reused.body()).contains("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void 같은_사람이_같은_타일을_다시_누르면_409다() throws Exception {
        ok(2, 0);

        HttpResponse<String> response = ok(2, 0);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("CELL_ALREADY_CLICKED");
    }
}

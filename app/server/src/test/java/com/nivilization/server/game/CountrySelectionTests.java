package com.nivilization.server.game;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.environment=eks", "app.identity.cookie-secure=false"})
class CountrySelectionTests {

    private static final String GAME_ID = "country-test";

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        redis.delete(List.of(
                "games:active",
                "game:{" + GAME_ID + "}:state",
                "game:{" + GAME_ID + "}:countries",
                "game:{" + GAME_ID + "}:players"
        ));

        redis.opsForZSet().add("games:active", GAME_ID, 1);
        redis.opsForHash().put("game:{" + GAME_ID + "}:state", "status", "RUNNING");
        redis.opsForHash().put("game:{" + GAME_ID + "}:countries", "country-a", "ALIVE");
        redis.opsForHash().put("game:{" + GAME_ID + "}:countries", "country-b", "ALIVE");
        redis.opsForHash().put("game:{" + GAME_ID + "}:countries", "country-dead", "ELIMINATED");
    }

    private HttpResponse<String> identify() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/identity"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String token(HttpResponse<String> response) {
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        Matcher matcher = Pattern.compile("NIV_ID=([^;]*)").matcher(cookie);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private HttpResponse<String> select(String token, String countryId) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port
                                + "/api/v1/games/" + GAME_ID + "/participants/me/country"))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(
                        "{\"countryId\":\"" + countryId + "\"}"));

        if (token != null) {
            builder.header("Cookie", "NIV_ID=" + token);
        }

        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void 최초_국가_선택에_성공한다() throws Exception {
        String token = token(identify());

        HttpResponse<String> response = select(token, "country-a");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"countryId\":\"country-a\"")
                .contains("\"selectedAt\":");

        String userId = redis.opsForValue().get("users:seq");
        assertThat(redis.opsForHash().get(
                "game:{" + GAME_ID + "}:players", userId)).isEqualTo("country-a");
    }

    @Test
    void 생존한_국가에서_다른_국가로_변경할_수_없다() throws Exception {
        String token = token(identify());

        assertThat(select(token, "country-a").statusCode()).isEqualTo(200);

        HttpResponse<String> response = select(token, "country-b");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("COUNTRY_ALREADY_SELECTED");
    }

    @Test
    void 기존_국가가_멸망하면_다른_국가를_선택할_수_있다() throws Exception {
        String token = token(identify());

        assertThat(select(token, "country-a").statusCode()).isEqualTo(200);

        redis.opsForHash().put(
                "game:{" + GAME_ID + "}:countries", "country-a", "ELIMINATED");

        HttpResponse<String> response = select(token, "country-b");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"countryId\":\"country-b\"");
    }

    @Test
    void 존재하지_않는_국가는_선택할_수_없다() throws Exception {
        String token = token(identify());

        HttpResponse<String> response = select(token, "country-unknown");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("COUNTRY_NOT_FOUND");
    }

    @Test
    void 멸망한_국가는_선택할_수_없다() throws Exception {
        String token = token(identify());

        HttpResponse<String> response = select(token, "country-dead");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("COUNTRY_NOT_ALIVE");
    }

    @Test
    void 인증_쿠키가_없으면_선택할_수_없다() throws Exception {
        HttpResponse<String> response = select(null, "country-a");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("IDENTITY_REQUIRED");
    }

    @Test
    void 잘못된_인증_토큰은_거부한다() throws Exception {
        HttpResponse<String> response = select("invalid-token", "country-a");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("IDENTITY_INVALID");
    }
}

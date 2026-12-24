package com.nivilization.server.game;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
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
class CountryListTests {

    private static final String GAME_ID = "country-list-test";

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
    void prepareGame() {
        redis.delete(List.of(
                RedisKeys.state(GAME_ID),
                RedisKeys.countries(GAME_ID),
                RedisKeys.cells(GAME_ID, "1"),
                RedisKeys.cells(GAME_ID, "2"),
                RedisKeys.cells(GAME_ID, "3"),
                RedisKeys.cells(GAME_ID, "4")
        ));

        // 게임 상태 등록
        redis.opsForHash().put(
                RedisKeys.state(GAME_ID), "status", "RUNNING");

        // 국가별 생존 상태 등록
        redis.opsForHash().put(
                RedisKeys.countries(GAME_ID), "1", "ALIVE");
        redis.opsForHash().put(
                RedisKeys.countries(GAME_ID), "2", "ALIVE");
        redis.opsForHash().put(
                RedisKeys.countries(GAME_ID), "3", "ELIMINATED");

        // 국가별 초기 영토 등록
        redis.opsForSet().add(
                RedisKeys.cells(GAME_ID, "1"), "0-0", "1-0");
        redis.opsForSet().add(
                RedisKeys.cells(GAME_ID, "2"), "3-2");
    }

    private HttpResponse<String> getCountries(String gameId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port
                                + "/api/v1/games/" + gameId + "/countries"))
                .GET()
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void 등록된_국가목록과_영토수를_반환한다() throws Exception {
        HttpResponse<String> response = getCountries(GAME_ID);

        assertThat(response.statusCode()).isEqualTo(200);

        assertThat(response.body())
                .contains("\"countryId\":\"1\"")
                .contains("\"name\":\"위\"")
                .contains("\"isAlive\":true")
                .contains("\"territoryCount\":2")
                .contains("\"countryId\":\"2\"")
                .contains("\"name\":\"촉\"")
                .contains("\"territoryCount\":1")
                .doesNotContain("\"color\"");
    }

    @Test
    void 멸망한_국가도_생존여부와_함께_반환한다() throws Exception {
        HttpResponse<String> response = getCountries(GAME_ID);

        assertThat(response.statusCode()).isEqualTo(200);

        assertThat(response.body())
                .contains("\"countryId\":\"3\"")
                .contains("\"name\":\"오\"")
                .contains("\"isAlive\":false")
                .contains("\"territoryCount\":0");
    }

    @Test
    void 게임에_등록되지_않은_국가는_반환하지_않는다() throws Exception {
        HttpResponse<String> response = getCountries(GAME_ID);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .doesNotContain("\"countryId\":\"4\"");
    }

    @Test
    void 존재하지_않는_게임을_조회하면_404를_반환한다() throws Exception {
        HttpResponse<String> response = getCountries("missing-game");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GAME_NOT_FOUND");
    }
}

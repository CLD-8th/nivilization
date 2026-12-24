package com.nivilization.server.replay;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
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
        properties = {"app.environment=onprem"})
class EliminationTests {

    private static final long GAME_ID = 900001L;
    private static final long COUNTRY_ID = 1L;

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
        String gameId = String.valueOf(GAME_ID);

        redis.delete(List.of(
                RedisKeys.state(gameId),
                RedisKeys.countries(gameId),
                RedisKeys.fallen(gameId)
        ));

        redis.opsForHash().putAll(
                RedisKeys.state(gameId),
                Map.of(
                        "status", "RUNNING",
                        "startedAt", "1796173200000"
                )
        );

        redis.opsForHash().put(
                RedisKeys.countries(gameId), "1", "ELIMINATED");

        redis.opsForHash().putAll(
                RedisKeys.fallen(gameId),
                Map.of(
                        "1:killer", "2",
                        "1:fallenAt", "1796173500000"
                )
        );
    }

    private HttpResponse<String> getElimination(long gameId, long countryId)
            throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port
                                + "/api/v1/games/" + gameId
                                + "/countries/" + countryId + "/elimination"))
                .GET()
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void 멸망_시각과_멸망시킨_국가와_리플레이_구간을_반환한다() throws Exception {
        HttpResponse<String> response =
                getElimination(GAME_ID, COUNTRY_ID);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"countryId\":1")
                .contains("\"eliminatedAt\":1796173500000")
                .contains("\"killerCountryId\":2")
                .contains("\"cause\":\"ALL_TERRITORY_LOST\"")
                .contains("\"from\":1796173200000")
                .contains("\"to\":1796173500000");
    }

    @Test
    void 존재하지_않는_게임이면_404를_반환한다() throws Exception {
        HttpResponse<String> response =
                getElimination(999999L, COUNTRY_ID);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GAME_NOT_FOUND");
    }

    @Test
    void 게임에_등록되지_않은_국가이면_404를_반환한다() throws Exception {
        HttpResponse<String> response =
                getElimination(GAME_ID, 9L);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("COUNTRY_NOT_FOUND");
    }

    @Test
    void 양수가_아닌_ID이면_400을_반환한다() throws Exception {
        HttpResponse<String> response =
                getElimination(GAME_ID, 0L);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }
}

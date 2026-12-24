package com.nivilization.server.admin;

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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.environment=eks")
class DeploymentLockTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void clearLock() {
        redis.delete("deployment:lock");
    }

    private HttpResponse<String> put(String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/admin/deployment-lock"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();

        return HttpClient.newHttpClient().send(
                request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void 배포_잠금을_설정하면_Redis에_저장된다() throws Exception {
        HttpResponse<String> response = put(
                "{\"locked\":true,\"reason\":\"애플리케이션 배포 진행\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"locked\":true")
                .contains("\"reason\":\"애플리케이션 배포 진행\"")
                .contains("\"changedAt\":");

        assertThat(redis.opsForHash().get("deployment:lock", "locked"))
                .isEqualTo("true");
        assertThat(redis.opsForHash().get("deployment:lock", "reason"))
                .isEqualTo("애플리케이션 배포 진행");
        assertThat(redis.opsForHash().get("deployment:lock", "changedAt"))
                .isNotNull();
    }

    @Test
    void 배포_잠금을_해제하면_Redis에_반영된다() throws Exception {
        put("{\"locked\":true,\"reason\":\"배포 진행\"}");

        HttpResponse<String> response = put("{\"locked\":false}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"locked\":false");
        assertThat(redis.opsForHash().get("deployment:lock", "locked"))
                .isEqualTo("false");
        assertThat(redis.opsForHash().get("deployment:lock", "reason"))
                .isEqualTo("");
    }

    @Test
    void 잠금_사유가_없으면_요청을_거부한다() throws Exception {
        HttpResponse<String> response = put(
                "{\"locked\":true,\"reason\":\"  \"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
        assertThat(redis.hasKey("deployment:lock")).isFalse();
    }
}

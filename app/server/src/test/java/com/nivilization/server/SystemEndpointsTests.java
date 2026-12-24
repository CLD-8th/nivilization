package com.nivilization.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.environment=eks",
                "app.judge.enabled=false",
                "app.events.ingestion.enabled=false"
        })
class SystemEndpointsTests {

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    // API-SYS-001
    @Test
    void liveness() throws Exception {
        HttpResponse<String> response = get("/actuator/health/liveness");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("UP");
    }

    // API-SYS-002
    @Test
    void readiness() throws Exception {
        HttpResponse<String> response = get("/actuator/health/readiness");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("UP");
    }

    // API-SYS-003
    @Test
    void info() throws Exception {
        HttpResponse<String> response = get("/actuator/info");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("version");
    }

    // API-SYS-004
    @Test
    void prometheus() throws Exception {
        HttpResponse<String> response = get("/actuator/prometheus");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_memory");
    }

    // API 명세서 2-1: 모든 응답에 공통 헤더
    @Test
    void commonHeaders() throws Exception {
        HttpResponse<String> response = get("/actuator/health/liveness");
        assertThat(response.headers().firstValue("X-App-Environment")).hasValue("eks");
        assertThat(response.headers().firstValue("X-App-Version")).isPresent();
        assertThat(response.headers().firstValue("X-Request-Id")).isPresent();
    }
}

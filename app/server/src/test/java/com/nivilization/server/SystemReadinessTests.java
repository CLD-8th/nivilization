package com.nivilization.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * API-SYS-001, 002의 의존성 반영. 준비 상태는 Redis를 확인하고, 생존 상태는 외부 의존성을 보지 않는다.
 * 구성 요소는 운영에서는 숨기지만 시험에서는 보이게 한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.endpoint.health.show-components=always")
class SystemReadinessTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    HealthEndpointGroups groups;

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void 준비_상태는_Redis를_확인한다() throws Exception {
        HttpResponse<String> response = get("/actuator/health/readiness");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"redis\"").contains("\"readinessState\"");
    }

    @Test
    void 생존_상태는_외부_의존성을_보지_않는다() throws Exception {
        assertThat(get("/actuator/health/liveness").statusCode()).isEqualTo(200);
        // 준비 상태 그룹에만 Redis와 DB가 들어간다. 생존 상태에는 외부 의존성이 없다
        assertThat(groups.get("liveness").isMember("redis")).isFalse();
        assertThat(groups.get("liveness").isMember("db")).isFalse();
        assertThat(groups.get("readiness").isMember("redis")).isTrue();
    }
}

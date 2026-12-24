package com.nivilization.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.environment=onprem")
class StartGameOnPremTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    // 정합성 설계 5절: 게임 상태 쓰기는 EKS만 한다
    @Test
    void 온프레미스에서는_판을_시작할_수_없다() throws Exception {
        String body = """
                {"width":4,"height":3,"threshold":0.6,"initialTime":10,"maxTime":30,
                 "countries":[{"countryId":"1","startCells":["0-0"]},
                              {"countryId":"2","startCells":["3-2"]}]}""";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/games"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("STATE_WRITE_FORBIDDEN");
    }
}

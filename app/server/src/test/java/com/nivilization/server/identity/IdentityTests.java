package com.nivilization.server.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Set;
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
class IdentityTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void clean() {
        redis.delete("games:active");
    }

    private HttpResponse<String> identify(String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/identity"))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (cookie != null) {
            builder.header("Cookie", "NIV_ID=" + cookie);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String setCookie(HttpResponse<String> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow();
    }

    private static String tokenOf(String setCookie) {
        Matcher m = Pattern.compile("NIV_ID=([^;]*)").matcher(setCookie);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private static String userId(HttpResponse<String> response) {
        Matcher m = Pattern.compile("\"userId\":\"(\\d+)\"").matcher(response.body());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void 쿠키가_없으면_새_사용자로_토큰_쿠키를_발급한다() throws Exception {
        HttpResponse<String> response = identify(null);

        assertThat(response.statusCode()).isEqualTo(200);
        String cookie = setCookie(response);
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/").contains("Max-Age=604800");
        assertThat(tokenOf(cookie)).hasSizeGreaterThanOrEqualTo(43);
        assertThat(userId(response)).isNotBlank();
    }

    @Test
    void Redis에는_토큰_원본이_아닌_해시만_저장한다() throws Exception {
        String token = tokenOf(setCookie(identify(null)));

        Set<String> keys = redis.keys("token:*");
        assertThat(keys).isNotEmpty();
        assertThat(keys).noneMatch(k -> k.contains(token));
        assertThat(redis.getExpire(keys.iterator().next())).isPositive();
    }

    @Test
    void 같은_쿠키로_다시_접속하면_같은_사용자다() throws Exception {
        HttpResponse<String> first = identify(null);
        String token = tokenOf(setCookie(first));
        String seqBefore = redis.opsForValue().get("users:seq");

        HttpResponse<String> second = identify(token);

        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(userId(second)).isEqualTo(userId(first));
        assertThat(redis.opsForValue().get("users:seq")).isEqualTo(seqBefore);
    }

    @Test
    void 쿠키가_없는_접속은_서로_다른_사용자다() throws Exception {
        assertThat(userId(identify(null))).isNotEqualTo(userId(identify(null)));
    }

    @Test
    void 잘못된_토큰은_거부하고_쿠키를_지운다() throws Exception {
        HttpResponse<String> response = identify("forged-token");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("IDENTITY_INVALID");
        assertThat(setCookie(response)).contains("Max-Age=0");
    }

    @Test
    void 진행_중인_판이_없으면_판과_국가는_null이다() throws Exception {
        HttpResponse<String> response = identify(null);
        assertThat(response.body()).contains("\"gameId\":null").contains("\"countryId\":null");
    }

    @Test
    void 진행_중인_판의_소속_국가와_생존_상태를_돌려준다() throws Exception {
        HttpResponse<String> first = identify(null);
        String token = tokenOf(setCookie(first));
        String user = userId(first);
        redis.opsForZSet().add("games:active", "g1", 1);
        redis.opsForHash().put("game:{g1}:state", "status", "RUNNING");
        redis.opsForHash().put("game:{g1}:players", user, "country-a");
        redis.opsForHash().put("game:{g1}:countries", "country-a", "ALIVE");

        HttpResponse<String> response = identify(token);

        assertThat(response.body())
                .contains("\"gameId\":\"g1\"")
                .contains("\"gameStatus\":\"RUNNING\"")
                .contains("\"countryId\":\"country-a\"")
                .contains("\"countryStatus\":\"ALIVE\"");
    }

    @Test
    void 판은_있고_국가를_고르지_않았으면_국가는_null이다() throws Exception {
        redis.opsForZSet().add("games:active", "g2", 1);
        redis.opsForHash().put("game:{g2}:state", "status", "RUNNING");

        HttpResponse<String> response = identify(null);

        assertThat(response.body()).contains("\"gameId\":\"g2\"").contains("\"countryId\":null");
    }
}

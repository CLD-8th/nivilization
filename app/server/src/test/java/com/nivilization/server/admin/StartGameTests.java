package com.nivilization.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.environment=eks")
class StartGameTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    // 다른 시험이 잠금을 남겼어도 이 시험은 잠금 없이 시작한다
    @BeforeEach
    @AfterEach
    void clearLockAndSettings() {
        redis.delete(RedisKeys.deploymentLock());
        redis.delete(RedisKeys.defaultSettings());
    }

    private static final String VALID = """
            {"width":4,"height":3,"threshold":0.6,"initialTime":10,"maxTime":30,
             "countries":[{"countryId":"1","startCells":["0-0","1-0"]},
                          {"countryId":"2","startCells":["3-2"]}]}""";

    private HttpResponse<String> post(String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/games"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String gameId(HttpResponse<String> response) {
        Matcher m = Pattern.compile("\"gameId\":\"([^\"]+)\"").matcher(response.body());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void 판을_시작하면_Redis에_초기_상태가_만들어진다() throws Exception {
        HttpResponse<String> response = post(VALID);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.body()).contains("\"status\":\"RUNNING\"").contains("\"startedAt\":");
        String id = gameId(response);

        String state = "game:{" + id + "}:state";
        assertThat(redis.opsForHash().get(state, "status")).isEqualTo("RUNNING");
        assertThat(redis.opsForHash().get(state, "totalCells")).isEqualTo("12");
        assertThat(redis.opsForHash().get(state, "version")).isEqualTo("0");
        assertThat(redis.opsForHash().get(state, "threshold")).isEqualTo("0.6");
        assertThat(redis.opsForHash().get(state, "winnerCountryId")).isEqualTo("");

        assertThat(redis.opsForHash().get("game:{" + id + "}:countries", "1")).isEqualTo("ALIVE");
        assertThat(redis.opsForHash().get("game:{" + id + "}:territory", "1-0")).isEqualTo("1");
        assertThat(redis.opsForHash().get("game:{" + id + "}:territory", "3-2")).isEqualTo("2");
        assertThat(redis.opsForSet().members("game:{" + id + "}:cells:1")).containsExactlyInAnyOrder("0-0", "1-0");
        assertThat(redis.opsForHash().size("game:{" + id + "}:ownedat")).isEqualTo(3L);
        assertThat(redis.opsForZSet().score("games:active", id)).isNotNull();
    }

    @Test
    void 시작_시각은_상태와_응답이_같다() throws Exception {
        HttpResponse<String> response = post(VALID);
        String id = gameId(response);
        Matcher m = Pattern.compile("\"startedAt\":(\\d+)").matcher(response.body());
        assertThat(m.find()).isTrue();
        assertThat(redis.opsForHash().get("game:{" + id + "}:state", "startedAt")).isEqualTo(m.group(1));
    }

    @Test
    void 지도_밖의_시작_칸은_거부한다() throws Exception {
        HttpResponse<String> response = post(VALID.replace("\"3-2\"", "\"4-0\""));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }

    @Test
    void 같은_칸을_두_국가가_가지면_거부한다() throws Exception {
        HttpResponse<String> response = post(VALID.replace("\"3-2\"", "\"0-0\""));
        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void 국가가_한_개면_거부한다() throws Exception {
        String one = """
                {"width":4,"height":3,"threshold":0.6,"initialTime":10,"maxTime":30,
                 "countries":[{"countryId":"1","startCells":["0-0"]}]}""";
        assertThat(post(one).statusCode()).isEqualTo(400);
    }

    @Test
    void 최대_시간이_초기_시간보다_짧으면_거부한다() throws Exception {
        assertThat(post(VALID.replace("\"maxTime\":30", "\"maxTime\":5")).statusCode()).isEqualTo(400);
    }

    @Test
    void 본문이_깨져도_오류_형식으로_응답한다() throws Exception {
        HttpResponse<String> response = post("{");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("\"error\"").contains("INVALID_REQUEST");
    }

    @Test
    void 판_번호는_숫자이고_이어서_늘어난다() throws Exception {
        String first = gameId(post(VALID));
        String second = gameId(post(VALID));

        assertThat(first).matches("\\d+");
        assertThat(Long.parseLong(second)).isEqualTo(Long.parseLong(first) + 1);
    }

    @Test
    void 숫자가_아닌_국가_번호는_거부한다() throws Exception {
        assertThat(post(VALID.replace("\"countryId\":\"1\"", "\"countryId\":\"country-a\"")).statusCode())
                .isEqualTo(400);
    }

    @Test
    void 판_해시에_연장_계수가_들어간다() throws Exception {
        String id = gameId(post(VALID));

        assertThat(redis.opsForHash().get("game:{" + id + "}:state", "extendK")).isEqualTo("80");
    }

    @Test
    void 배포_잠금_중에는_새_판을_시작하지_않는다() throws Exception {
        Long before = redis.opsForZSet().size("games:active");
        redis.opsForHash().put(RedisKeys.deploymentLock(), "locked", "true");

        HttpResponse<String> response = post(VALID);

        assertThat(response.statusCode()).isEqualTo(423);
        assertThat(response.body()).contains("DEPLOYMENT_LOCKED");
        assertThat(redis.opsForZSet().size("games:active")).isEqualTo(before);
    }

    @Test
    void 배포_잠금을_해제하면_다시_시작할_수_있다() throws Exception {
        redis.opsForHash().put(RedisKeys.deploymentLock(), "locked", "false");

        assertThat(post(VALID).statusCode()).isEqualTo(201);
    }

    @Test
    void 판을_시작하면_RDS에_판과_규칙과_타일이_저장된다() throws Exception {
        long id = Long.parseLong(gameId(post(VALID)));

        assertThat(jdbc.queryForObject("SELECT status FROM games WHERE game_id = ?", String.class, id))
                .isEqualTo("RUNNING");
        assertThat(jdbc.queryForMap("SELECT map_width, map_height, initial_time, max_time FROM rules WHERE game_id = ?", id))
                .containsEntry("map_width", 4).containsEntry("map_height", 3)
                .containsEntry("initial_time", 10).containsEntry("max_time", 30);
        assertThat(jdbc.queryForObject("SELECT extend_k FROM rules WHERE game_id = ?", java.math.BigDecimal.class, id))
                .isEqualByComparingTo("80");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tiles WHERE game_id = ?", Integer.class, id)).isEqualTo(12);
        // 시작 칸에는 처음 주인이 있고, 나머지는 비어 있다
        assertThat(jdbc.queryForObject(
                "SELECT initial_country_id FROM tiles WHERE game_id = ? AND x = 3 AND y = 2", Long.class, id)).isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM tiles WHERE game_id = ? AND initial_country_id IS NOT NULL", Integer.class, id)).isEqualTo(3);
    }

    @Test
    void 거부된_요청은_RDS에_남기지_않는다() throws Exception {
        Integer before = jdbc.queryForObject("SELECT COUNT(*) FROM games", Integer.class);
        redis.opsForHash().put(RedisKeys.deploymentLock(), "locked", "true");

        assertThat(post(VALID).statusCode()).isEqualTo(423);
        assertThat(post(VALID.replace("\"maxTime\":30", "\"maxTime\":5")).statusCode()).isEqualTo(400);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM games", Integer.class)).isEqualTo(before);
    }

    private HttpResponse<String> postWithoutBody() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/games"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String hash(String id, String key, String field) {
        return (String) redis.opsForHash().get("game:{" + id + "}:" + key, field);
    }

    @Test
    void 본문이_없으면_19x19_판을_네_모서리에서_시작한다() throws Exception {
        HttpResponse<String> response = postWithoutBody();

        assertThat(response.statusCode()).isEqualTo(201);
        String id = gameId(response);
        assertThat(hash(id, "state", "width")).isEqualTo("19");
        assertThat(hash(id, "state", "height")).isEqualTo("19");
        assertThat(hash(id, "state", "totalCells")).isEqualTo("361");
        assertThat(hash(id, "state", "threshold")).isEqualTo("0.6");
        assertThat(hash(id, "state", "initialTime")).isEqualTo("10");
        assertThat(hash(id, "state", "maxTime")).isEqualTo("30");
        assertThat(hash(id, "state", "extendK")).isEqualTo("80");
        // 국가 1~4가 좌상단, 우상단, 좌하단, 우하단에서 시작한다
        assertThat(hash(id, "territory", "0-0")).isEqualTo("1");
        assertThat(hash(id, "territory", "18-0")).isEqualTo("2");
        assertThat(hash(id, "territory", "0-18")).isEqualTo("3");
        assertThat(hash(id, "territory", "18-18")).isEqualTo("4");
        assertThat(redis.opsForHash().size("game:{" + id + "}:territory")).isEqualTo(4L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tiles WHERE game_id = ?", Integer.class, Long.parseLong(id)))
                .isEqualTo(361);
    }

    @Test
    void 빈_객체도_기본값으로_시작한다() throws Exception {
        assertThat(post("{}").statusCode()).isEqualTo(201);
    }

    @Test
    void 일부만_보내면_나머지는_기본값이고_모서리는_그_판_크기를_따른다() throws Exception {
        String id = gameId(post("{\"width\":5,\"height\":4}"));

        assertThat(hash(id, "state", "width")).isEqualTo("5");
        assertThat(hash(id, "state", "maxTime")).isEqualTo("30");
        assertThat(hash(id, "territory", "0-0")).isEqualTo("1");
        assertThat(hash(id, "territory", "4-0")).isEqualTo("2");
        assertThat(hash(id, "territory", "0-3")).isEqualTo("3");
        assertThat(hash(id, "territory", "4-3")).isEqualTo("4");
    }

    @Test
    void 저장된_기본_설정을_쓰고_요청에_있는_값이_우선한다() throws Exception {
        redis.opsForHash().putAll(RedisKeys.defaultSettings(), java.util.Map.of(
                "width", "7", "height", "6", "threshold", "0.7", "initialTime", "20", "maxTime", "40",
                "extendK", "100",
                "startCells", "[{\"countryId\":\"1\",\"startCells\":[\"1-1\"]},{\"countryId\":\"2\",\"startCells\":[\"5-4\"]}]"));

        String id = gameId(post("{\"width\":8}"));

        assertThat(hash(id, "state", "width")).isEqualTo("8");
        assertThat(hash(id, "state", "height")).isEqualTo("6");
        assertThat(hash(id, "state", "initialTime")).isEqualTo("20");
        assertThat(hash(id, "state", "maxTime")).isEqualTo("40");
        assertThat(hash(id, "state", "extendK")).isEqualTo("100");
        assertThat(hash(id, "territory", "1-1")).isEqualTo("1");
        assertThat(hash(id, "territory", "5-4")).isEqualTo("2");
        assertThat(redis.opsForHash().size("game:{" + id + "}:territory")).isEqualTo(2L);
    }

    @Test
    void 요청의_국가는_저장된_시작_칸보다_우선한다() throws Exception {
        redis.opsForHash().put(RedisKeys.defaultSettings(), "startCells",
                "[{\"countryId\":\"1\",\"startCells\":[\"1-1\"]},{\"countryId\":\"2\",\"startCells\":[\"5-4\"]}]");

        String id = gameId(post(VALID));

        assertThat(hash(id, "territory", "0-0")).isEqualTo("1");
        assertThat(hash(id, "territory", "1-1")).isNull();
    }

    @Test
    void 저장된_기본_설정이_깨져_있으면_서버_상태_오류로_응답한다() throws Exception {
        redis.opsForHash().put(RedisKeys.defaultSettings(), "width", "abc");

        HttpResponse<String> response = postWithoutBody();

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("SHARED_STATE_UNAVAILABLE");
    }

    @Test
    void 판이_너무_작아_모서리가_겹치면_거부한다() throws Exception {
        assertThat(post("{\"width\":1,\"height\":1}").statusCode()).isEqualTo(400);
    }
}

package com.nivilization.server.game;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.admin.GameStarter;
import com.nivilization.server.admin.StartGameRequest;
import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Range;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * API-GAM-006 클릭 Lua(캐시 키 설계 5.1). 칸 단위로 부른다.
 * 4x3 지도, 국가 1은 0-0과 1-0, 국가 2는 3-2에서 시작한다. 초기 10초, 최대 30초, K=80.
 */
@SpringBootTest(properties = "app.environment=eks")
class TileClickTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    TileClickService service;

    @Autowired
    GameStarter starter;

    @Autowired
    StringRedisTemplate redis;

    String gameId;

    @BeforeEach
    void startGame() {
        redis.delete(RedisKeys.deploymentLock());
        gameId = starter.start(new StartGameRequest(4, 3, 0.6, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0", "1-0")),
                new StartGameRequest.CountryStart("2", List.of("3-2"))))).gameId();
        redis.opsForHash().put(RedisKeys.players(gameId), "101", "1");
        redis.opsForHash().put(RedisKeys.players(gameId), "102", "1");
        redis.opsForHash().put(RedisKeys.players(gameId), "201", "2");
    }

    private TileClickResponse click(String userId, String cellId) {
        return service.clickAs(gameId, userId, cellId, UUID.randomUUID().toString(), 0);
    }

    private ErrorCode errorOf(Runnable action) {
        try {
            action.run();
        } catch (ApiException e) {
            return e.code();
        }
        throw new AssertionError("오류가 나야 하는데 승인되었습니다");
    }

    private String state(String field) {
        return (String) redis.opsForHash().get(RedisKeys.state(gameId), field);
    }

    @Test
    void 첫_클릭은_승인되고_타이머가_시작된다() {
        TileClickResponse r = click("101", "2-0");

        assertThat(r.code()).isEqualTo("ACCEPTED");
        assertThat(r.timerEndsAt()).isEqualTo(r.acceptedAt() + 10_000);
        assertThat(r.timerGeneration()).isZero();
        assertThat(r.stateVersion()).isEqualTo(1);
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "2-0")).isEqualTo((double) r.timerEndsAt());
        assertThat(redis.opsForHash().get(RedisKeys.contest(gameId, "2-0"), "clicks")).isEqualTo("1");
        assertThat(redis.opsForHash().get(RedisKeys.contest(gameId, "2-0"), "lastCountry")).isEqualTo("1");
        assertThat(redis.opsForSet().isMember(RedisKeys.clicked(gameId, "2-0"), "101")).isTrue();
        assertThat(state("version")).isEqualTo("1");
        assertThat(redis.opsForZSet().size(RedisKeys.changes(gameId))).isEqualTo(1L);
        assertThat(redis.opsForStream().size(RedisKeys.events(gameId))).isZero();
    }


    @Test
    void 여러_클릭은_changes에만_남고_events_Stream에는_쌓이지_않는다() {
        TileClickResponse first = click("101", "2-0");
        TileClickResponse second = click("102", "2-0");

        var changes = redis.opsForZSet().range(
                RedisKeys.changes(gameId), 0, -1);

        assertThat(changes).hasSize(2);
        assertThat(changes).allMatch(change ->
                change.contains("\"type\":\"click\""));
        assertThat(changes).anyMatch(change ->
                change.contains("\"version\":" + first.stateVersion()));
        assertThat(changes).anyMatch(change ->
                change.contains("\"version\":" + second.stateVersion()));

        assertThat(redis.opsForStream().size(RedisKeys.events(gameId))).isZero();
    }

    @Test
    void 두_번째_사람이_누르면_식대로_연장된다() {
        TileClickResponse first = click("101", "2-0");
        TileClickResponse second = click("102", "2-0");

        // T=10초, n=2 → 80 ÷ (10 × 2) = 4초
        assertThat(second.timerEndsAt()).isEqualTo(first.timerEndsAt() + 4_000);
        assertThat(second.stateVersion()).isEqualTo(2);
    }

    @Test
    void 연장해도_최대_시간을_넘지_않는다() {
        redis.opsForHash().put(RedisKeys.state(gameId), "extendK", "100000");
        click("101", "2-0");
        long startedAt = Long.parseLong((String) redis.opsForHash().get(RedisKeys.contest(gameId, "2-0"), "startedAt"));

        TileClickResponse second = click("102", "2-0");

        assertThat(second.timerEndsAt()).isEqualTo(startedAt + 30_000);
    }

    @Test
    void 방어_같은_나라가_누르는_내_땅도_클릭할_수_있다() {
        assertThat(click("101", "0-0").code()).isEqualTo("ACCEPTED");
    }

    @Test
    void 인접하지_않은_칸은_거부한다() {
        assertThat(errorOf(() -> click("101", "3-0"))).isEqualTo(ErrorCode.CELL_NOT_ADJACENT);
    }

    @Test
    void 대각선은_인접으로_보지_않는다() {
        assertThat(errorOf(() -> click("101", "2-1"))).isEqualTo(ErrorCode.CELL_NOT_ADJACENT);
    }

    @Test
    void 지도_밖_칸은_거부한다() {
        assertThat(errorOf(() -> click("101", "4-0"))).isEqualTo(ErrorCode.TILE_NOT_FOUND);
    }

    @Test
    void 같은_사용자는_같은_칸을_다시_누를_수_없다() {
        click("101", "2-0");

        assertThat(errorOf(() -> click("101", "2-0"))).isEqualTo(ErrorCode.CELL_ALREADY_CLICKED);
    }

    @Test
    void 소속_국가가_없으면_거부한다() {
        assertThat(errorOf(() -> click("999", "2-0"))).isEqualTo(ErrorCode.NO_COUNTRY_MEMBERSHIP);
    }

    @Test
    void 멸망한_국가는_누를_수_없다() {
        redis.opsForHash().put(RedisKeys.countries(gameId), "1", "ELIMINATED");

        assertThat(errorOf(() -> click("101", "2-0"))).isEqualTo(ErrorCode.COUNTRY_NOT_ALIVE);
    }

    @Test
    void 타이머_세대가_다르면_거부한다() {
        assertThat(errorOf(() -> service.clickAs(gameId, "101", "2-0", UUID.randomUUID().toString(), 3)))
                .isEqualTo(ErrorCode.STALE_TIMER_GENERATION);
    }

    @Test
    void 타이머가_이미_끝난_칸은_거부한다() {
        redis.opsForZSet().add(RedisKeys.deadline(gameId), "2-0", 1.0);

        assertThat(errorOf(() -> click("101", "2-0"))).isEqualTo(ErrorCode.CLICK_AFTER_TIMER_EXPIRED);
    }

    @Test
    void 게임_상태에_따라_거부한다() {
        assertThat(errorOf(() -> service.clickAs("404404", "101", "2-0", UUID.randomUUID().toString(), 0)))
                .isEqualTo(ErrorCode.GAME_NOT_FOUND);

        redis.opsForHash().put(RedisKeys.state(gameId), "status", "ENDED");
        assertThat(errorOf(() -> click("101", "2-0"))).isEqualTo(ErrorCode.GAME_ALREADY_FINISHED);

        redis.opsForHash().put(RedisKeys.state(gameId), "status", "READY");
        assertThat(errorOf(() -> click("101", "2-0"))).isEqualTo(ErrorCode.GAME_NOT_STARTED);
    }

    @Test
    void 검사에_실패하면_아무것도_기록하지_않는다() {
        errorOf(() -> click("101", "3-0"));

        assertThat(state("version")).isEqualTo("0");
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "3-0"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.contest(gameId, "3-0"))).isFalse();
        assertThat(redis.opsForZSet().size(RedisKeys.changes(gameId))).isZero();
        assertThat(redis.opsForStream().size(RedisKeys.events(gameId))).isZero();
    }

    @Test
    void 같은_요청을_다시_보내면_처음_결과를_돌려준다() {
        String requestId = UUID.randomUUID().toString();
        TileClickResponse first = service.clickAs(gameId, "101", "2-0", requestId, 0);
        TileClickResponse again = service.clickAs(gameId, "101", "2-0", requestId, 0);

        assertThat(again).isEqualTo(first);
        assertThat(state("version")).isEqualTo("1");
        assertThat(redis.opsForStream().size(RedisKeys.events(gameId))).isZero();
    }

    @Test
    void 같은_키를_다른_요청에_쓰면_거부한다() {
        String requestId = UUID.randomUUID().toString();
        service.clickAs(gameId, "101", "2-0", requestId, 0);

        assertThat(errorOf(() -> service.clickAs(gameId, "101", "0-1", requestId, 0)))
                .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void 잘못된_칸_형식은_거부한다() {
        assertThat(errorOf(() -> click("101", "abc"))).isEqualTo(ErrorCode.INVALID_REQUEST);
    }
}

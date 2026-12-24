package com.nivilization.server.timer;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.admin.GameStarter;
import com.nivilization.server.admin.StartGameRequest;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Range;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 만료 판정(캐시 키 설계 5.2)과 연결성(5.3). 7x3 지도에서 칸 주인과 경합을 직접 만들어 놓고 판정한다.
 * 국가 1은 0-0, 국가 2는 6-2, 국가 3은 6-0에서 시작한다(승리 비율 0.9라 시험 중에는 끝나지 않는다).
 */
@SpringBootTest(properties = "app.environment=eks")
class JudgeTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    JudgeService judge;

    @Autowired
    GameStarter starter;

    @Autowired
    StringRedisTemplate redis;

    String gameId;

    @BeforeEach
    void startGame() {
        redis.delete(RedisKeys.deploymentLock());
        redis.delete(RedisKeys.defaultSettings());
        gameId = start(0.9);
    }

    private String start(double threshold) {
        return starter.start(new StartGameRequest(7, 3, threshold, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0")),
                new StartGameRequest.CountryStart("2", List.of("6-2")),
                new StartGameRequest.CountryStart("3", List.of("6-0"))))).gameId();
    }

    /** 칸의 주인을 정한다. 획득 시각이 작을수록 오래 가진 칸이다. */
    private void own(String cell, String country, long at) {
        redis.opsForHash().put(RedisKeys.territory(gameId), cell, country);
        redis.opsForHash().put(RedisKeys.ownedAt(gameId), cell, String.valueOf(at));
        redis.opsForSet().add(RedisKeys.cells(gameId, country), cell);
    }

    /** 타이머가 끝난 경합을 만든다. 마지막으로 누른 사람은 lastCountry 소속이다. */
    private void expired(String cell, String lastCountry) {
        redis.opsForHash().putAll(RedisKeys.contest(gameId, cell), java.util.Map.of(
                "startedAt", "1", "clicks", "1", "lastUser", "777", "lastCountry", lastCountry));
        redis.opsForSet().add(RedisKeys.clicked(gameId, cell), "777");
        redis.opsForZSet().add(RedisKeys.deadline(gameId), cell, 1.0);
    }

    private String owner(String cell) {
        return (String) redis.opsForHash().get(RedisKeys.territory(gameId), cell);
    }

    private String state(String field) {
        return (String) redis.opsForHash().get(RedisKeys.state(gameId), field);
    }

    private String generation(String cell) {
        return (String) redis.opsForHash().get(RedisKeys.timergen(gameId), cell);
    }

    private String changes() {
        Set<String> all = redis.opsForZSet().range(RedisKeys.changes(gameId), 0, -1);
        return all == null ? "" : String.join("\n", all);
    }

    private long events() {
        Long size = redis.opsForStream().size(RedisKeys.events(gameId));
        return size == null ? 0 : size;
    }

    @Test
    void 인접한_나라가_마지막으로_눌렀으면_칸을_차지한다() {
        own("1-0", "1", 1000);
        own("2-0", "1", 1000);
        own("3-0", "2", 1000);
        expired("2-0", "2");

        JudgeService.Result result = judge.judgeCell(gameId, "2-0");

        assertThat(result.outcome()).isEqualTo("captured");
        assertThat(owner("2-0")).isEqualTo("2");
        assertThat(redis.opsForSet().isMember(RedisKeys.cells(gameId, "2"), "2-0")).isTrue();
        assertThat(redis.opsForSet().isMember(RedisKeys.cells(gameId, "1"), "2-0")).isFalse();
        assertThat(redis.opsForHash().get(RedisKeys.ownedAt(gameId), "2-0")).isNotEqualTo("1000");
        assertThat(redis.hasKey(RedisKeys.contest(gameId, "2-0"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "2-0"))).isFalse();
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "2-0")).isNull();
        assertThat(generation("2-0")).isEqualTo("1");
        assertThat(state("version")).isEqualTo("1");
        assertThat(changes())
                .contains("\"type\":\"captured\"")
                .contains("\"cellId\":\"2-0\"")
                .contains("\"countryId\":\"2\"")
                .contains("\"prevCountry\":\"1\"")
                .contains("\"eventId\":\"1-0\"");
        assertThat(events()).isEqualTo(1);
    }

    @Test
    void 빈_땅도_인접하면_차지하고_이전_주인_정보는_없다() {
        expired("1-0", "1");

        assertThat(judge.judgeCell(gameId, "1-0").outcome()).isEqualTo("captured");
        assertThat(owner("1-0")).isEqualTo("1");
        assertThat(changes()).contains("\"type\":\"captured\"").doesNotContain("prevCountry");
    }

    @Test
    void 방어에_성공하면_주인은_그대로이고_clicked는_남는다() {
        own("1-0", "1", 1000);
        expired("1-0", "1");

        JudgeService.Result result = judge.judgeCell(gameId, "1-0");

        assertThat(result.outcome()).isEqualTo("timer_end");
        assertThat(owner("1-0")).isEqualTo("1");
        assertThat(redis.hasKey(RedisKeys.contest(gameId, "1-0"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "1-0"))).isTrue();
        assertThat(generation("1-0")).isEqualTo("1");
        assertThat(changes()).contains("\"type\":\"timer_end\"").contains("\"timerGeneration\":1");
        assertThat(events()).isZero();
    }

    @Test
    void 인접_재확인에_실패하면_주인은_그대로이고_경합과_clicked를_지운다() {
        own("1-0", "1", 1000);
        expired("1-0", "2");

        JudgeService.Result result = judge.judgeCell(gameId, "1-0");

        assertThat(result.outcome()).isEqualTo("timer_end");
        assertThat(owner("1-0")).isEqualTo("1");
        assertThat(redis.hasKey(RedisKeys.contest(gameId, "1-0"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "1-0"))).isFalse();
        assertThat(changes()).contains("\"type\":\"timer_end\"");
        assertThat(events()).isZero();
    }

    @Test
    void 아직_끝나지_않은_타이머는_판정하지_않는다() {
        own("3-0", "2", 1000);
        expired("2-0", "2");
        redis.opsForZSet().add(RedisKeys.deadline(gameId), "2-0", (double) System.currentTimeMillis() + 60_000);

        assertThat(judge.judgeCell(gameId, "2-0").skipped()).isTrue();
        assertThat(owner("2-0")).isNull();
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "2-0")).isNotNull();
        assertThat(generation("2-0")).isNull();
        assertThat(state("version")).isEqualTo("0");
    }

    @Test
    void 같은_칸을_두_번_판정해도_한_번만_처리된다() {
        own("3-0", "2", 1000);
        expired("2-0", "2");

        assertThat(judge.judgeCell(gameId, "2-0").skipped()).isFalse();
        assertThat(judge.judgeCell(gameId, "2-0").skipped()).isTrue();

        assertThat(state("version")).isEqualTo("1");
        assertThat(generation("2-0")).isEqualTo("1");
        assertThat(events()).isEqualTo(1);
    }

    @Test
    void 땅이_끊기면_칸_수가_많은_덩어리만_남기고_나머지는_빈_땅이_된다() {
        // 국가 1: 0-0부터 5-0까지 6칸. 4-0을 국가 3이 가져가면 {0-0..3-0} 4칸과 {5-0} 1칸으로 끊긴다
        for (String c : new String[] {"1-0", "2-0", "3-0", "4-0", "5-0"}) {
            own(c, "1", 1000);
        }
        own("4-1", "3", 1000);
        redis.opsForZSet().add(RedisKeys.deadline(gameId), "5-0", (double) System.currentTimeMillis() + 60_000);
        expired("4-0", "3");

        judge.judgeCell(gameId, "4-0");

        assertThat(owner("4-0")).isEqualTo("3");
        assertThat(owner("5-0")).isNull();
        assertThat(redis.opsForHash().get(RedisKeys.ownedAt(gameId), "5-0")).isNull();
        assertThat(redis.opsForSet().members(RedisKeys.cells(gameId, "1")))
                .containsExactlyInAnyOrder("0-0", "1-0", "2-0", "3-0");
        assertThat(generation("5-0")).isEqualTo("1");
        // 빈 땅이 된 칸의 진행 중이던 경합은 사라진다
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "5-0")).isNull();
        assertThat(changes()).contains("\"type\":\"released\"").contains("\"cellId\":\"5-0\"");
        assertThat(events()).isEqualTo(2);
    }

    @Test
    void 칸_수가_같으면_가장_오래_가진_칸이_있는_덩어리를_남긴다() {
        // 국가 1: {0-0, 1-0}(오래됨)과 {3-0, 4-0}(나중). 국가 2가 2-0을 가져가면 두 덩어리가 2칸으로 같다
        own("1-0", "1", 1000);
        own("3-0", "1", 2000);
        own("4-0", "1", 2000);
        redis.opsForHash().put(RedisKeys.ownedAt(gameId), "0-0", "1000");
        own("2-1", "2", 1000);
        expired("2-0", "2");
        own("2-0", "1", 1500);

        judge.judgeCell(gameId, "2-0");

        assertThat(owner("2-0")).isEqualTo("2");
        assertThat(redis.opsForSet().members(RedisKeys.cells(gameId, "1"))).containsExactlyInAnyOrder("0-0", "1-0");
        assertThat(owner("3-0")).isNull();
        assertThat(owner("4-0")).isNull();
    }

    @Test
    void 땅을_모두_잃으면_멸망하고_멸망시킨_나라가_기록된다() {
        own("5-2", "1", 1000);
        expired("6-2", "1");

        judge.judgeCell(gameId, "6-2");

        assertThat(redis.opsForHash().get(RedisKeys.countries(gameId), "2")).isEqualTo("ELIMINATED");
        assertThat(redis.opsForHash().get(RedisKeys.fallen(gameId), "2:killer")).isEqualTo("1");
        assertThat(redis.opsForHash().get(RedisKeys.fallen(gameId), "2:fallenAt")).isNotNull();
        assertThat(changes()).contains("\"type\":\"fallen\"").contains("\"killer\":\"1\"");
        assertThat(events()).isEqualTo(2);
    }

    @Test
    void 같은_판정의_이벤트는_같은_version을_갖는다() {
        own("5-2", "1", 1000);
        expired("6-2", "1");

        judge.judgeCell(gameId, "6-2");

        var entries = redis.opsForStream().range(RedisKeys.events(gameId), Range.unbounded());
        Object stateVersion = redis.opsForHash().get(RedisKeys.state(gameId), "version");

        // 점령과 멸망이 한 판정에서 나왔으므로 둘 다 판정이 올린 상태 version을 갖는다
        assertThat(entries).extracting(e -> e.getValue().get("type")).contains("captured", "fallen");
        assertThat(entries).extracting(e -> e.getValue().get("version")).containsOnly(stateVersion);
    }

    @Test
    void 승리_비율에_닿으면_판이_끝나고_이후에는_판정하지_않는다() {
        String id = start(0.1);
        gameId = id;
        own("1-0", "1", 1000);
        expired("2-0", "1");
        // 21칸 중 3칸 = 0.14 이상

        JudgeService.Result result = judge.judgeCell(gameId, "2-0");

        assertThat(result.ended()).isTrue();
        assertThat(state("status")).isEqualTo("ENDED");
        assertThat(state("winnerCountryId")).isEqualTo("1");
        assertThat(state("endedAt")).isNotNull();
        assertThat(changes()).contains("\"type\":\"game_end\"");

        // 끝난 판에서는 남은 칸도 판정하지 않는다
        own("3-0", "1", 1000);
        expired("4-0", "1");
        assertThat(judge.judgeCell(gameId, "4-0").skipped()).isTrue();
        assertThat(owner("4-0")).isNull();
    }

    @Test
    void 한_판의_끝난_칸을_먼저_끝난_순서로_모두_판정한다() {
        own("3-0", "2", 1000);
        own("5-1", "2", 1000);
        own("1-0", "1", 1000);
        expired("2-0", "2");
        expired("5-0", "2");
        redis.opsForZSet().add(RedisKeys.deadline(gameId), "4-0", (double) System.currentTimeMillis() + 60_000);

        assertThat(judge.judgeDue(gameId)).isEqualTo(2);

        assertThat(owner("2-0")).isEqualTo("2");
        assertThat(owner("5-0")).isEqualTo("2");
        assertThat(redis.opsForZSet().score(RedisKeys.deadline(gameId), "4-0")).isNotNull();
    }

    @Test
    void 변경분_순번은_같은_version_안에서_차례로_붙는다() {
        for (String c : new String[] {"1-0", "2-0", "3-0", "4-0", "5-0"}) {
            own(c, "1", 1000);
        }
        own("4-1", "3", 1000);
        expired("4-0", "3");

        judge.judgeCell(gameId, "4-0");

        // 점령(1-0)과 빈 땅(1-1)이 같은 version 1에 순서대로 남는다
        assertThat(changes()).contains("\"eventId\":\"1-0\"").contains("\"eventId\":\"1-1\"");
        assertThat(state("version")).isEqualTo("1");
    }

    @Test
    void 잘못된_칸이_있어도_나머지_끝난_칸은_판정한다() {
        own("3-0", "2", 1000);
        expired("2-0", "2");
        // 형식이 잘못된 칸이 먼저 끝난 것으로 들어와도 판정이 멈추지 않는다
        redis.opsForZSet().add(RedisKeys.deadline(gameId), "잘못된-칸", 0.5);

        int judged = judge.judgeDue(gameId);

        assertThat(judged).isEqualTo(1);
        assertThat(owner("2-0")).isEqualTo("2");
    }
}

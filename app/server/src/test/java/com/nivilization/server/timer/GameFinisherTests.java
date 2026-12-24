package com.nivilization.server.timer;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.admin.GameStarter;
import com.nivilization.server.admin.NextGameService;
import com.nivilization.server.admin.StartGameRequest;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 판 종료 처리(캐시 키 설계 6.5). 끝난 판의 키 정리, 만료, 적재 대기 목록, 진행 목록에서 빼기를 확인한다.
 */
@SpringBootTest(properties = {
        "app.environment=eks",
        "app.judge.enabled=false",
        "app.events.ingestion.enabled=false",
        "app.next-game.enabled=false"
})
class GameFinisherTests {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    GameFinisher finisher;

    @Autowired
    JudgeService judge;

    @Autowired
    GameStarter starter;

    @Autowired
    NextGameService nextGameService;

    @Autowired
    JdbcTemplate jdbc;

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
        return starter.start(new StartGameRequest(5, 3, threshold, 10, 30, List.of(
                new StartGameRequest.CountryStart("1", List.of("0-0")),
                new StartGameRequest.CountryStart("2", List.of("4-2"))))).gameId();
    }

    private void leaveCellKeys(String id) {
        redis.opsForHash().putAll(RedisKeys.contest(id, "1-0"), Map.of("lastCountry", "1", "clicks", "1"));
        redis.opsForSet().add(RedisKeys.clicked(id, "1-0"), "777");
        redis.opsForSet().add(RedisKeys.clicked(id, "2-1"), "778");
        redis.opsForZSet().add(RedisKeys.deadline(id), "2-1", 1.0);
        redis.opsForStream().add(RedisKeys.events(id), Map.of("type", "click"));
    }

    @Test
    void 끝난_판은_칸_키를_지우고_상태_키에_만료를_걸고_진행_목록에서_빠진다() {
        leaveCellKeys(gameId);
        redis.opsForHash().put(RedisKeys.state(gameId), "status", "ENDED");
        redis.opsForHash().put(RedisKeys.state(gameId), "endedAt", "1796000000000");

        finisher.finish(gameId);

        // 3. 칸 키와 타이머 목록
        assertThat(redis.hasKey(RedisKeys.contest(gameId, "1-0"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "1-0"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "2-1"))).isFalse();
        assertThat(redis.hasKey(RedisKeys.deadline(gameId))).isFalse();
        // 4. 상태 키는 24시간 안에 만료
        for (String key : List.of(RedisKeys.state(gameId), RedisKeys.countries(gameId), RedisKeys.territory(gameId),
                RedisKeys.ownedAt(gameId), RedisKeys.cells(gameId, "1"), RedisKeys.cells(gameId, "2"))) {
            Long ttl = redis.getExpire(key);
            assertThat(ttl).as(key).isPositive().isLessThanOrEqualTo(24 * 3600L);
        }
        // 5. 이벤트는 RDS 적재 완료 전까지 만료되지 않는다.
        assertThat(redis.getExpire(RedisKeys.events(gameId))).isEqualTo(-1L);
        // 6. 적재 대기 목록에 종료 시각과 함께 올라감
        assertThat(redis.opsForZSet().score(RedisKeys.drainingGames(), gameId)).isEqualTo(1796000000000.0);
        // 7. 진행 목록에서 빠짐
        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), gameId)).isNull();
    }

    @Test
    void 다시_실행해도_같은_결과이고_오류가_나지_않는다() {
        leaveCellKeys(gameId);
        redis.opsForHash().put(RedisKeys.state(gameId), "status", "ENDED");

        finisher.finish(gameId);
        finisher.finish(gameId);

        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), gameId)).isNull();
        assertThat(redis.opsForZSet().score(RedisKeys.drainingGames(), gameId)).isNotNull();
        assertThat(redis.hasKey(RedisKeys.deadline(gameId))).isFalse();
    }

    @Test
    void 승리로_판이_끝나면_판정이_바로_정리한다() {
        String id = start(0.1);
        redis.opsForHash().put(RedisKeys.territory(id), "1-0", "1");
        redis.opsForSet().add(RedisKeys.cells(id, "1"), "1-0");
        redis.opsForHash().putAll(RedisKeys.contest(id, "2-0"), Map.of(
                "startedAt", "1", "clicks", "1", "lastUser", "777", "lastCountry", "1"));
        redis.opsForSet().add(RedisKeys.clicked(id, "2-0"), "777");
        redis.opsForZSet().add(RedisKeys.deadline(id), "2-0", 1.0);

        judge.judgeDue(id);

        assertThat(redis.opsForHash().get(RedisKeys.state(id), "status")).isEqualTo("ENDED");
        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), id)).isNull();
        assertThat(redis.opsForZSet().score(RedisKeys.drainingGames(), id)).isNotNull();
        assertThat(redis.hasKey(RedisKeys.contest(id, "2-0"))).isFalse();
        assertThat(redis.getExpire(RedisKeys.state(id))).isPositive();
    }

    @Test
    void 정리하다_멈춘_끝난_판은_주기_작업이_이어서_정리한다() {
        leaveCellKeys(gameId);
        redis.opsForHash().put(RedisKeys.state(gameId), "status", "ENDED");
        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), gameId)).isNotNull();

        judge.judgeActiveGames();

        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), gameId)).isNull();
        assertThat(redis.opsForZSet().score(RedisKeys.drainingGames(), gameId)).isNotNull();
    }

    @Test
    void 상태가_없는_판은_진행_목록에서_뺀다() {
        redis.opsForZSet().add(RedisKeys.activeGames(), "880001", 1.0);

        judge.judgeActiveGames();

        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), "880001")).isNull();
    }

    @Test
    void 진행_중인_판은_건드리지_않는다() {
        leaveCellKeys(gameId);
        redis.opsForZSet().remove(RedisKeys.deadline(gameId), "2-1");

        judge.judgeActiveGames();

        assertThat(redis.opsForZSet().score(RedisKeys.activeGames(), gameId)).isNotNull();
        assertThat(redis.hasKey(RedisKeys.clicked(gameId, "2-1"))).isTrue();
        assertThat(redis.getExpire(RedisKeys.state(gameId))).isEqualTo(-1L);
    }


    @Test
    void 종료된_게임은_다음_게임을_하나만_생성한다() {
        String endedId = start(0.9);
        long endedGameId = Long.parseLong(endedId);

        redis.opsForHash().put(RedisKeys.state(endedId), "status", "ENDED");
        redis.opsForHash().put(
                RedisKeys.state(endedId), "endedAt",
                String.valueOf(System.currentTimeMillis()));

        finisher.finish(endedId);

        assertThat(jdbc.queryForObject(
                "SELECT status FROM games WHERE game_id = ?",
                String.class,
                endedGameId)).isEqualTo("ENDED");

        nextGameService.reconcileEndedGames();

        Long nextGameId = jdbc.queryForObject(
                "SELECT next_game_id FROM game_transitions WHERE ended_game_id = ?",
                Long.class,
                endedGameId);

        assertThat(nextGameId).isNotNull();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM game_transitions WHERE ended_game_id = ?",
                String.class,
                endedGameId)).isEqualTo("STARTED");
        assertThat(jdbc.queryForObject(
                "SELECT status FROM games WHERE game_id = ?",
                String.class,
                nextGameId)).isEqualTo("RUNNING");
        assertThat(redis.opsForHash().get(
                RedisKeys.state(String.valueOf(nextGameId)), "status")).isEqualTo("RUNNING");
        assertThat(redis.opsForZSet().score(
                RedisKeys.activeGames(), String.valueOf(nextGameId))).isNotNull();

        // 같은 종료 게임을 다시 조회해도 기존 next_game_id를 재사용한다.
        nextGameService.reconcileEndedGames();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM game_transitions WHERE ended_game_id = ?",
                Integer.class,
                endedGameId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT next_game_id FROM game_transitions WHERE ended_game_id = ?",
                Long.class,
                endedGameId)).isEqualTo(nextGameId);
    }

    @Test
    void 배포_잠금으로_시작하지_못한_다음_게임은_잠금_해제_후_재시도한다() {
        String endedId = start(0.9);
        long endedGameId = Long.parseLong(endedId);

        redis.opsForHash().put(RedisKeys.state(endedId), "status", "ENDED");
        redis.opsForHash().put(
                RedisKeys.state(endedId), "endedAt",
                String.valueOf(System.currentTimeMillis()));
        redis.opsForHash().put(RedisKeys.deploymentLock(), "locked", "true");

        finisher.finish(endedId);
        nextGameService.reconcileEndedGames();

        Long nextGameId = jdbc.queryForObject(
                "SELECT next_game_id FROM game_transitions WHERE ended_game_id = ?",
                Long.class,
                endedGameId);

        assertThat(nextGameId).isNotNull();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM game_transitions WHERE ended_game_id = ?",
                String.class,
                endedGameId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject(
                "SELECT status FROM games WHERE game_id = ?",
                String.class,
                nextGameId)).isEqualTo("READY");

        redis.delete(RedisKeys.deploymentLock());
        nextGameService.retryPendingTransitions();

        assertThat(jdbc.queryForObject(
                "SELECT status FROM game_transitions WHERE ended_game_id = ?",
                String.class,
                endedGameId)).isEqualTo("STARTED");
        assertThat(redis.opsForHash().get(
                RedisKeys.state(String.valueOf(nextGameId)), "status")).isEqualTo("RUNNING");
    }


    @Test
    void 이미_종료된_예약_게임은_재시도해도_다시_시작하지_않는다() {
        String endedId = gameId;
        long endedGameId = Long.parseLong(endedId);

        redis.opsForHash().put(RedisKeys.state(endedId), "status", "ENDED");
        redis.opsForHash().put(
                RedisKeys.state(endedId), "endedAt",
                String.valueOf(System.currentTimeMillis()));
        finisher.finish(endedId);

        // 다음 게임이 시작된 뒤 종료된 상황을 재현한다.
        String nextId = start(0.9);
        long nextGameId = Long.parseLong(nextId);

        // Redis 상태 키는 사라졌지만 RDS에는 종료 상태가 남아 있다.
        redis.delete(RedisKeys.state(nextId));
        jdbc.update("""
                UPDATE games
                SET status = 'ENDED', finished_at = CURRENT_TIMESTAMP
                WHERE game_id = ?
                """, nextGameId);

        jdbc.update("""
                INSERT INTO game_transitions (ended_game_id, next_game_id, status)
                VALUES (?, ?, 'PENDING')
                """, endedGameId, nextGameId);

        nextGameService.retryPendingTransitions();

        assertThat(jdbc.queryForObject(
                "SELECT status FROM games WHERE game_id = ?",
                String.class,
                nextGameId)).isEqualTo("ENDED");

        assertThat(jdbc.queryForObject(
                "SELECT status FROM game_transitions WHERE ended_game_id = ?",
                String.class,
                endedGameId)).isEqualTo("STARTED");

        // 이미 종료된 게임의 Redis 상태를 새로 만들지 않아야 한다.
        assertThat(redis.hasKey(RedisKeys.state(nextId))).isFalse();
    }

}

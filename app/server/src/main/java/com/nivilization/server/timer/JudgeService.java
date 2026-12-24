package com.nivilization.server.timer;

import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * 타이머가 끝난 칸을 판정한다(캐시 키 설계 5.2). 칸 하나의 판정은 `judge.lua` 한 번으로 끝난다.
 * 여러 Pod가 같은 칸을 불러도 Lua가 한 번만 처리하고 나머지는 건너뛴다.
 */
@Service
public class JudgeService {

    private static final Logger log = LoggerFactory.getLogger(JudgeService.class);

    private static final DefaultRedisScript<Long> REDIS_TIME_SCRIPT = new DefaultRedisScript<>(
            "local t = redis.call('TIME'); return tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)",
            Long.class);

    /** 칸 하나의 판정 결과. 건너뛰었으면 outcome이 SKIP이다. */
    public record Result(String outcome, boolean ended) {
        static final Result SKIPPED = new Result("SKIP", false);

        public boolean skipped() {
            return "SKIP".equals(outcome);
        }
    }

    private final StringRedisTemplate redis;
    private final GameFinisher finisher;
    private final DefaultRedisScript<String> judgeScript;

    public JudgeService(StringRedisTemplate redis, GameFinisher finisher) {
        this.redis = redis;
        this.finisher = finisher;
        this.judgeScript = new DefaultRedisScript<>();
        this.judgeScript.setLocation(new ClassPathResource("lua/judge.lua"));
        this.judgeScript.setResultType(String.class);
    }

    /** 칸 하나를 판정한다. 아직 끝나지 않았거나 이미 처리된 칸, 끝난 판이면 건너뛴다. */
    public Result judgeCell(String gameId, String cellId) {
        List<String> keys = List.of(
                RedisKeys.state(gameId),
                RedisKeys.timergen(gameId),
                RedisKeys.deadline(gameId),
                RedisKeys.contest(gameId, cellId),
                RedisKeys.clicked(gameId, cellId),
                RedisKeys.territory(gameId),
                RedisKeys.ownedAt(gameId),
                RedisKeys.countries(gameId),
                RedisKeys.fallen(gameId),
                RedisKeys.changes(gameId),
                RedisKeys.events(gameId));
        String result = redis.execute(judgeScript, keys, cellId);
        if (result == null || !result.startsWith("OK:")) {
            return Result.SKIPPED;
        }
        String[] parts = result.split(":");
        return new Result(parts[1], "1".equals(parts[2]));
    }

    /** 한 판에서 타이머가 끝난 칸을 모두 판정한다. 먼저 끝난 칸부터, 같으면 cellId 순서다. 판정한 칸 수를 돌려준다. */
    public int judgeDue(String gameId) {
        if (!"RUNNING".equals(redis.opsForHash().get(RedisKeys.state(gameId), "status"))) {
            return 0;
        }
        Long now = redis.execute(REDIS_TIME_SCRIPT, List.of());
        if (now == null) {
            return 0;
        }
        Set<String> due = redis.opsForZSet().rangeByScore(RedisKeys.deadline(gameId), Double.NEGATIVE_INFINITY, now);
        if (due == null) {
            return 0;
        }
        int judged = 0;
        for (String cellId : due) {
            // 칸 하나가 실패해도 같은 판의 나머지 칸 판정을 막지 않는다
            try {
                if (!judgeCell(gameId, cellId).skipped()) {
                    judged++;
                }
            } catch (RuntimeException e) {
                log.warn("판 {} 칸 {} 판정 중 오류: {}", gameId, cellId, e.toString());
            }
        }
        // 이 판정으로 판이 끝났으면 기다리지 않고 바로 정리한다(진행 목록에서 빠짐)
        if ("ENDED".equals(redis.opsForHash().get(RedisKeys.state(gameId), "status"))) {
            finisher.finish(gameId);
        }
        return judged;
    }

    /** 진행 중인 모든 판을 판정한다. 한 판이 실패해도 다음 판은 계속한다. */
    public void judgeActiveGames() {
        Set<String> games = redis.opsForZSet().range(RedisKeys.activeGames(), 0, -1);
        if (games == null) {
            return;
        }
        for (String gameId : games) {
            try {
                Object status = redis.opsForHash().get(RedisKeys.state(gameId), "status");
                if (status == null) {
                    // 상태 키가 없는 판은 돌 수 없다(만료, 초기화). 목록에서 뺀다
                    redis.opsForZSet().remove(RedisKeys.activeGames(), gameId);
                    log.warn("판 {}의 상태가 없어 진행 목록에서 뺐습니다", gameId);
                } else if ("ENDED".equals(status)) {
                    // 정리 도중 실패했거나 수동 종료된 판은 여기서 이어서 정리한다
                    finisher.finish(gameId);
                } else {
                    judgeDue(gameId);
                }
            } catch (RuntimeException e) {
                log.warn("판 {} 판정 중 오류: {}", gameId, e.toString());
            }
        }
    }
}

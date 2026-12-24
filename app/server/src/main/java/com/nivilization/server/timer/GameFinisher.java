package com.nivilization.server.timer;

import com.nivilization.server.admin.GameRecordRepository;
import com.nivilization.server.common.redis.RedisKeys;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 끝난 판을 정리한다(캐시 키 설계 6.5). 승리 판정과 운영자 수동 종료가 같은 정리를 탄다.
 * 처리 도중 실패해도 처음부터 다시 실행할 수 있다(멱등). 진행 목록에서 빼는 것이 마지막이라,
 * 중간에 실패하면 목록에 남아서 다음 주기에 다시 처리된다.
 */
@Service
public class GameFinisher {

    private static final Logger log = LoggerFactory.getLogger(GameFinisher.class);

    static final Duration STATE_TTL = Duration.ofHours(24);
    private static final int UNLINK_BATCH = 100;

    private final StringRedisTemplate redis;
    private final GameRecordRepository records;

    public GameFinisher(StringRedisTemplate redis, GameRecordRepository records) {
        this.redis = redis;
        this.records = records;
    }

    /** `ENDED`가 된 판의 남은 키를 정리하고 진행 목록에서 뺀다. 판 상태 확정(1~2번)은 판정 Lua가 이미 했다. */
    public void finish(String gameId) {
        // RDS 종료 기록이 실패하면 Redis TTL을 설정하지 않고 활성 목록에 남겨 재시도한다.
        records.markGameEnded(Long.parseLong(gameId));

        // 3. 칸마다 쓰던 키(경합, 누른 사람)와 타이머 목록을 지운다. 칸 이름은 판 크기로 만든다(KEYS 금지)
        unlinkCellKeys(gameId);

        // 4. 게임 진행 상태 키는 24시간 뒤에 사라지게 한다. 국가별 영토 목록 이름은 countries의 필드로 만든다
        List<String> stateKeys = new ArrayList<>(List.of(
                RedisKeys.state(gameId), RedisKeys.countries(gameId), RedisKeys.players(gameId),
                RedisKeys.territory(gameId), RedisKeys.ownedAt(gameId), RedisKeys.fallen(gameId),
                RedisKeys.timergen(gameId), RedisKeys.changes(gameId)));
        Set<Object> countryIds = redis.opsForHash().keys(RedisKeys.countries(gameId));
        for (Object countryId : countryIds) {
            stateKeys.add(RedisKeys.cells(gameId, countryId.toString()));
        }
        for (String key : stateKeys) {
            redis.expire(key, STATE_TTL);
        }

        // 5. 이벤트 Stream은 RDS 적재가 끝날 때까지 만료시키지 않는다.
        // 적재 완료 후 EventIngestionScheduler가 7일 보관 TTL을 설정한다.

        // 6. 적재가 끝나지 않은 종료 판 목록에 올린다
        redis.opsForZSet().add(RedisKeys.drainingGames(), gameId, endedAt(gameId));

        // 7. 진행 목록에서 뺀다. 반드시 마지막이다.
        redis.opsForZSet().remove(RedisKeys.activeGames(), gameId);
        log.info("판 {} 종료 정리 완료", gameId);
    }

    private void unlinkCellKeys(String gameId) {
        Object w = redis.opsForHash().get(RedisKeys.state(gameId), "width");
        Object h = redis.opsForHash().get(RedisKeys.state(gameId), "height");
        if (w != null && h != null) {
            int width = Integer.parseInt(w.toString());
            int height = Integer.parseInt(h.toString());
            List<String> batch = new ArrayList<>(UNLINK_BATCH);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    String cell = x + "-" + y;
                    batch.add(RedisKeys.contest(gameId, cell));
                    batch.add(RedisKeys.clicked(gameId, cell));
                    if (batch.size() >= UNLINK_BATCH) {
                        redis.unlink(batch);
                        batch.clear();
                    }
                }
            }
            if (!batch.isEmpty()) {
                redis.unlink(batch);
            }
        }
        redis.unlink(RedisKeys.deadline(gameId));
    }

    private double endedAt(String gameId) {
        Object value = redis.opsForHash().get(RedisKeys.state(gameId), "endedAt");
        if (value != null) {
            try {
                return Double.parseDouble(value.toString());
            } catch (NumberFormatException ignored) {
                // 아래에서 현재 시각을 쓴다
            }
        }
        return System.currentTimeMillis();
    }
}

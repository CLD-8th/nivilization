package com.nivilization.server.identity;

import com.nivilization.server.common.redis.RedisKeys;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class IdentityService {

    private final StringRedisTemplate redis;

    public IdentityService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 사용자의 현재 판과 소속 국가 상태를 모은다. 진행 중인 판이 없으면 판과 국가 값은 null이다. */
    public IdentityResponse describe(String userId) {
        // 동시에 여러 판을 운영할지는 미결이라, 가장 먼저 시작한 판을 현재 판으로 본다
        Set<String> active = redis.opsForZSet().range(RedisKeys.activeGames(), 0, 0);
        if (active == null || active.isEmpty()) {
            return new IdentityResponse(userId, null, null, null, null);
        }
        String gameId = active.iterator().next();
        Object status = redis.opsForHash().get(RedisKeys.state(gameId), "status");
        Object countryId = redis.opsForHash().get(RedisKeys.players(gameId), userId);
        Object countryStatus = countryId == null
                ? null
                : redis.opsForHash().get(RedisKeys.countries(gameId), countryId.toString());
        return new IdentityResponse(
                userId,
                gameId,
                status == null ? null : status.toString(),
                countryId == null ? null : countryId.toString(),
                countryStatus == null ? null : countryStatus.toString());
    }
}

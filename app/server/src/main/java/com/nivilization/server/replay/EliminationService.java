package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class EliminationService {

    private static final String ELIMINATION_CAUSE = "ALL_TERRITORY_LOST";

    private final StringRedisTemplate redis;

    public EliminationService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public EliminationResponse find(Long gameId, Long countryId) {
        if (gameId == null || gameId <= 0 || countryId == null || countryId <= 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        String gameKeyId = String.valueOf(gameId);
        String countryKeyId = String.valueOf(countryId);

        Map<Object, Object> state =
                redis.opsForHash().entries(RedisKeys.state(gameKeyId));

        if (state.isEmpty()) {
            throw new ApiException(ErrorCode.GAME_NOT_FOUND);
        }

        Map<Object, Object> countries =
                redis.opsForHash().entries(RedisKeys.countries(gameKeyId));

        if (!countries.containsKey(countryKeyId)) {
            throw new ApiException(ErrorCode.COUNTRY_NOT_FOUND);
        }

        Map<Object, Object> fallen =
                redis.opsForHash().entries(RedisKeys.fallen(gameKeyId));

        long killerCountryId = requiredLong(
                fallen.get(countryKeyId + ":killer"));

        long eliminatedAt = requiredLong(
                fallen.get(countryKeyId + ":fallenAt"));

        long startedAt = requiredLong(state.get("startedAt"));

        return new EliminationResponse(
                Long.parseLong(countryKeyId),
                eliminatedAt,
                killerCountryId,
                ELIMINATION_CAUSE,
                new EliminationResponse.ReplayRange(startedAt, eliminatedAt)
        );
    }

    private static String requiredValue(Object value) {
        if (value == null || value.toString().isBlank()) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }
        return value.toString();
    }

    private static long requiredLong(Object value) {
        try {
            return Long.parseLong(requiredValue(value));
        } catch (NumberFormatException e) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }
    }
}

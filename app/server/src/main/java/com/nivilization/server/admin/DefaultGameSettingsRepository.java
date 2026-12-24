package com.nivilization.server.admin;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * Redis에 저장된 다음 게임의 기본 설정을 조회한다.
 * 기본값 적용은 설정을 사용하는 쪽에서 담당한다.
 */
@Repository
public class DefaultGameSettingsRepository {

    private final StringRedisTemplate redis;

    public DefaultGameSettingsRepository(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * settings:default Hash의 전체 필드를 조회한다.
     * startCells는 JSON 문자열 그대로 반환한다.
     * 설정이 없으면 빈 Map을 반환한다.
     */
    public Map<String, String> findDefaultSettings() {
        try {
            Map<Object, Object> values =
                    redis.opsForHash().entries(RedisKeys.defaultSettings());

            Map<String, String> settings = new LinkedHashMap<>();
            values.forEach((field, value) ->
                    settings.put(field.toString(), value.toString()));

            return Collections.unmodifiableMap(settings);
        } catch (DataAccessException e) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }
    }
}

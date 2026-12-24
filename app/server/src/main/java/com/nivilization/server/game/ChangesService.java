package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * API-GAM-005 변경분 조회. 화면이 1초마다 부르는 경로라, Redis에 있는 변경 JSON을 다시 파싱하지 않고
 * `changes.lua`가 만든 응답 본문을 그대로 돌려준다.
 */
@Service
public class ChangesService {

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<String> changesScript;

    public ChangesService(StringRedisTemplate redis) {
        this.redis = redis;
        this.changesScript = new DefaultRedisScript<>();
        this.changesScript.setLocation(new ClassPathResource("lua/changes.lua"));
        this.changesScript.setResultType(String.class);
    }

    /** 응답의 `data` 부분(JSON 문자열)을 돌려준다. */
    public String find(String gameId, String sinceVersion) {
        if (gameId == null || !gameId.matches("[A-Za-z0-9-]+")
                || sinceVersion == null || !sinceVersion.matches("\\d{1,15}")) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        String result = redis.execute(
                changesScript,
                List.of(RedisKeys.state(gameId), RedisKeys.changes(gameId)),
                sinceVersion);
        if (result == null) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }
        if (result.startsWith("OK:")) {
            return result.substring(3);
        }
        ErrorCode code;
        try {
            code = ErrorCode.valueOf(result);
        } catch (IllegalArgumentException e) {
            code = ErrorCode.SHARED_STATE_UNAVAILABLE;
        }
        throw new ApiException(code);
    }
}

package com.nivilization.server.game;

import com.nivilization.server.common.AppProperties;
import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import com.nivilization.server.identity.TokenService;
import java.util.List;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * API-GAM-006 타일 클릭의 핵심. 칸은 cellId(`x-y`)로 받는다.
 * tileId를 cellId로 바꾸는 일(Tiles, RDS)은 API 연결 때 붙인다.
 */
@Service
public class TileClickService {

    private final StringRedisTemplate redis;
    private final TokenService tokens;
    private final AppProperties properties;
    private final TileIdResolver tileIds;
    private final DefaultRedisScript<String> clickScript;

    public TileClickService(
            StringRedisTemplate redis,
            TokenService tokens,
            AppProperties properties,
            TileIdResolver tileIds) {
        this.redis = redis;
        this.tokens = tokens;
        this.properties = properties;
        this.tileIds = tileIds;
        this.clickScript = new DefaultRedisScript<>();
        this.clickScript.setLocation(new ClassPathResource("lua/click.lua"));
        this.clickScript.setResultType(String.class);
    }

    /**
     * API-GAM-006의 입구. tileId를 칸 이름으로 바꿔 클릭을 처리한다.
     * 순서: 환경(403) → 요청 형식(400) → 사용자(401) → 타일(404) → 클릭 검사(409).
     */
    public TileClickResponse clickByTile(
            String gameId, String token, String tileId, String requestId, Long timerGeneration) {
        if ("onprem".equals(properties.environment())) {
            throw new ApiException(ErrorCode.STATE_WRITE_FORBIDDEN);
        }
        if (gameId == null || !gameId.matches("\\d{1,18}") || tileId == null || !tileId.matches("\\d{1,18}")
                || requestId == null || !requestId.matches("[A-Za-z0-9-]{1,64}")
                || timerGeneration == null || timerGeneration < 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.IDENTITY_REQUIRED);
        }
        Optional<String> userId = tokens.resolve(token);
        if (userId.isEmpty()) {
            throw new ApiException(ErrorCode.IDENTITY_INVALID);
        }
        String cellId = tileIds.cellId(Long.parseLong(gameId), Long.parseLong(tileId))
                .orElseThrow(() -> new ApiException(ErrorCode.TILE_NOT_FOUND));
        return clickAs(gameId, userId.get(), cellId, requestId, timerGeneration);
    }

    public TileClickResponse click(
            String gameId, String token, String cellId, String requestId, long timerGeneration) {
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.IDENTITY_REQUIRED);
        }
        Optional<String> userId = tokens.resolve(token);
        if (userId.isEmpty()) {
            throw new ApiException(ErrorCode.IDENTITY_INVALID);
        }
        return clickAs(gameId, userId.get(), cellId, requestId, timerGeneration);
    }

    TileClickResponse clickAs(
            String gameId, String userId, String cellId, String requestId, long timerGeneration) {
        // 게임 상태 쓰기는 EKS만 한다 (ADR-005). local은 개발과 시험을 위해 허용한다
        if ("onprem".equals(properties.environment())) {
            throw new ApiException(ErrorCode.STATE_WRITE_FORBIDDEN);
        }
        if (!isSafeId(gameId) || !isSafeId(requestId) || !isSafeId(userId)
                || cellId == null || !cellId.matches("\\d+-\\d+") || timerGeneration < 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        List<String> keys = List.of(
                RedisKeys.req(gameId, requestId),
                RedisKeys.state(gameId),
                RedisKeys.players(gameId),
                RedisKeys.countries(gameId),
                RedisKeys.territory(gameId),
                RedisKeys.timergen(gameId),
                RedisKeys.deadline(gameId),
                RedisKeys.clicked(gameId, cellId),
                RedisKeys.contest(gameId, cellId),
                RedisKeys.changes(gameId),
                RedisKeys.events(gameId));

        String result = redis.execute(clickScript, keys, userId, cellId, String.valueOf(timerGeneration), requestId);
        if (result == null) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }
        // 성공 결과: OK:acceptedAt:timerEndsAt:timerGeneration:stateVersion
        if (result.startsWith("OK:")) {
            try {
                String[] v = result.substring(3).split(":");
                return new TileClickResponse("ACCEPTED", Long.parseLong(v[0]), Long.parseLong(v[1]),
                        Long.parseLong(v[2]), Long.parseLong(v[3]));
            } catch (RuntimeException e) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }
        }
        // Lua가 돌려주는 오류 코드는 공통 오류 코드 이름과 같다
        ErrorCode code;
        try {
            code = ErrorCode.valueOf(result);
        } catch (IllegalArgumentException e) {
            code = ErrorCode.SHARED_STATE_UNAVAILABLE;
        }
        throw new ApiException(code);
    }

    private static boolean isSafeId(String value) {
        return value != null && value.matches("[A-Za-z0-9-]+");
    }
}

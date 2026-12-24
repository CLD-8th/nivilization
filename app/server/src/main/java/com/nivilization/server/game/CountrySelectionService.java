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

@Service
public class CountrySelectionService {

    private final StringRedisTemplate redis;
    private final TokenService tokens;
    private final AppProperties properties;
    private final DefaultRedisScript<String> selectCountryScript;

    public CountrySelectionService(
            StringRedisTemplate redis,
            TokenService tokens,
            AppProperties properties) {

        this.redis = redis;
        this.tokens = tokens;
        this.properties = properties;

        this.selectCountryScript = new DefaultRedisScript<>();
        this.selectCountryScript.setLocation(
                new ClassPathResource("lua/select_country.lua"));
        this.selectCountryScript.setResultType(String.class);
    }

    public CountrySelectionResponse select(
            String gameId,
            String token,
            String countryId) {

        // 온프레미스에서는 게임 상태를 변경하지 않는다.
        // local은 개발 및 테스트를 위해 허용한다.
        if ("onprem".equals(properties.environment())) {
            throw new ApiException(ErrorCode.STATE_WRITE_FORBIDDEN);
        }

        // 요청값 검증
        if (!isSafeId(gameId) || !isSafeId(countryId)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        // 사용자 인증
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.IDENTITY_REQUIRED);
        }

        Optional<String> foundUserId = tokens.resolve(token);

        if (foundUserId.isEmpty()) {
            throw new ApiException(ErrorCode.IDENTITY_INVALID);
        }

        String userId = foundUserId.get();

        // 동일 게임의 Redis 키를 하나의 Lua Script에서 처리한다.
        List<String> keys = List.of(
                RedisKeys.state(gameId),
                RedisKeys.countries(gameId),
                RedisKeys.players(gameId)
        );

        String result = redis.execute(
                selectCountryScript,
                keys,
                userId,
                countryId
        );

        if (result == null) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        // Lua Script 성공 결과: OK:<selectedAt>
        if (result.startsWith("OK:")) {
            try {
                long selectedAt = Long.parseLong(result.substring(3));
                return new CountrySelectionResponse(countryId, selectedAt);
            } catch (NumberFormatException e) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }
        }

        // Lua Script 오류 결과를 공통 오류 코드로 변환한다.
        ErrorCode errorCode = switch (result) {
            case "GAME_NOT_FOUND" -> ErrorCode.GAME_NOT_FOUND;
            case "GAME_ALREADY_FINISHED" -> ErrorCode.GAME_ALREADY_FINISHED;
            case "COUNTRY_NOT_FOUND" -> ErrorCode.COUNTRY_NOT_FOUND;
            case "COUNTRY_NOT_ALIVE" -> ErrorCode.COUNTRY_NOT_ALIVE;
            case "COUNTRY_ALREADY_SELECTED" -> ErrorCode.COUNTRY_ALREADY_SELECTED;
            default -> ErrorCode.SHARED_STATE_UNAVAILABLE;
        };

        throw new ApiException(errorCode);
    }

    private boolean isSafeId(String value) {
        return value != null && value.matches("[A-Za-z0-9-]+");
    }
}

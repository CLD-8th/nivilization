package com.nivilization.server.identity;

import com.nivilization.server.common.redis.RedisKeys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 서버가 발급하는 익명 식별 토큰 (ADR-004 C안).
 * 토큰 원본은 브라우저 쿠키에만 있고, Redis에는 SHA-256 해시만 저장한다.
 */
@Service
public class TokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final IdentityProperties properties;

    public TokenService(StringRedisTemplate redis, IdentityProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public record Issued(String token, String userId) {
    }

    public Issued issue() {
        String userId = String.valueOf(redis.opsForValue().increment(RedisKeys.userSeq()));
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(RedisKeys.token(hash(token)), userId, properties.tokenTtl());
        return new Issued(token, userId);
    }

    /** 유효한 토큰이면 사용자 ID를 돌려주고 보관 기간을 다시 늘린다. */
    public Optional<String> resolve(String token) {
        String key = RedisKeys.token(hash(token));
        String userId = redis.opsForValue().get(key);
        if (userId == null) {
            return Optional.empty();
        }
        redis.expire(key, properties.tokenTtl());
        return Optional.of(userId);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

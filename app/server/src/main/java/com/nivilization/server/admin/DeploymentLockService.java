package com.nivilization.server.admin;

import com.nivilization.server.common.AppProperties;
import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class DeploymentLockService {

    private final StringRedisTemplate redis;
    private final AppProperties properties;

    public DeploymentLockService(StringRedisTemplate redis, AppProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public DeploymentLockResponse update(DeploymentLockRequest request) {
        if (!properties.isEks()) {
            throw new ApiException(ErrorCode.STATE_WRITE_FORBIDDEN);
        }

        String reason = request.reason() == null ? "" : request.reason().trim();

        if (request.locked() && reason.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        if (reason.length() > 200) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        long changedAt = System.currentTimeMillis();

        Map<String, String> values = Map.of(
                "locked", request.locked().toString(),
                "reason", reason,
                "changedAt", String.valueOf(changedAt));

        try {
            redis.opsForHash().putAll(RedisKeys.deploymentLock(), values);
        } catch (DataAccessException e) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        return new DeploymentLockResponse(request.locked(), reason, changedAt);
    }
}

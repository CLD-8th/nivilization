package com.nivilization.server.admin;

import com.nivilization.server.common.AppProperties;
import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class GameStarter {

    private final StringRedisTemplate redis;
    private final AppProperties properties;
    private final GameRecordRepository records;
    private final GameSettingsResolver resolver;
    private final DefaultRedisScript<Long> startScript;

    public GameStarter(StringRedisTemplate redis, AppProperties properties, GameRecordRepository records,
            GameSettingsResolver resolver) {
        this.redis = redis;
        this.properties = properties;
        this.records = records;
        this.resolver = resolver;
        this.startScript = new DefaultRedisScript<>();
        this.startScript.setLocation(new ClassPathResource("lua/start_game.lua"));
        this.startScript.setResultType(Long.class);
    }

    public StartGameResponse start(StartGameRequest request) {
        // 게임 상태 쓰기는 EKS만 한다 (ADR-005, 정합성 설계 5절)
        if ("onprem".equals(properties.environment())) {
            throw new ApiException(ErrorCode.STATE_WRITE_FORBIDDEN);
        }
        // 요청에 없는 값은 저장된 기본 설정, 코드 기본값으로 채운다. 시작 칸 기본값은 네 모서리다
        GameSettings settings = resolver.resolve(request);
        validate(settings);

        // 배포 중에는 새 판을 시작하지 않는다 (API-ADM-003이 설정한 deployment:lock)
        if ("true".equals(redis.opsForHash().get(RedisKeys.deploymentLock(), "locked"))) {
            throw new ApiException(ErrorCode.DEPLOYMENT_LOCKED);
        }

        // 판 번호는 RDS Games의 game_id(BIGINT)다. RDS에 먼저 저장하고 그 번호로 Redis를 만든다
        long recordId = records.create(settings);
        String gameId = String.valueOf(recordId);
        StartGameResponse response;
        try {
            response = startInRedis(settings, gameId);
        } catch (RuntimeException e) {
            // Redis 초기화가 실패한 경우에만 RDS에 남은 기록을 지운다.
            records.delete(recordId);
            throw e;
        }
        records.markStartedAt(recordId, response.startedAt());
        return response;
    }

    /**
     * RDS에 예약된 게임을 기존 gameId 그대로 Redis에 초기화한다.
     * 일반 start()와 달리 RDS 게임 기록을 새로 만들거나 실패 시 삭제하지 않는다.
     */
    public StartGameResponse startReserved(long gameId) {
        if ("onprem".equals(properties.environment())) {
            throw new ApiException(ErrorCode.STATE_WRITE_FORBIDDEN);
        }

        String status = records.findGameStatus(gameId)
                .orElseThrow(() -> new IllegalStateException(
                        "예약된 게임을 찾을 수 없습니다: " + gameId));
        if (!"READY".equals(status)) {
            throw new IllegalStateException(
                    "READY 상태의 예약 게임만 시작할 수 있습니다: "
                            + gameId + " (" + status + ")");
        }

        GameSettings settings = records.findSettings(gameId);
        validate(settings);

        if ("true".equals(redis.opsForHash().get(RedisKeys.deploymentLock(), "locked"))) {
            throw new ApiException(ErrorCode.DEPLOYMENT_LOCKED);
        }

        StartGameResponse response = startInRedis(settings, String.valueOf(gameId));
        records.markStartedAt(gameId, response.startedAt());
        return response;
    }

    private StartGameResponse startInRedis(GameSettings settings, String gameId) {
        List<String> keys = new ArrayList<>(List.of(
                RedisKeys.state(gameId),
                RedisKeys.countries(gameId),
                RedisKeys.territory(gameId),
                RedisKeys.ownedAt(gameId)));
        List<String> args = new ArrayList<>(List.of(
                String.valueOf(settings.width()),
                String.valueOf(settings.height()),
                String.valueOf(settings.threshold()),
                String.valueOf(settings.initialTime()),
                String.valueOf(settings.maxTime()),
                settings.extendK().toPlainString()));
        for (StartGameRequest.CountryStart country : settings.countries()) {
            keys.add(RedisKeys.cells(gameId, country.countryId()));
            args.add(country.countryId());
            args.add(String.valueOf(country.startCells().size()));
            args.addAll(country.startCells());
        }

        Long startedAt = redis.execute(startScript, keys, args.toArray());

        // 점수는 종료 예정 시각이어야 하나(RK-13) 정해지지 않아 시작 시각을 넣는다. games:active는 해시 태그가 달라 Lua에 못 넣는다
        redis.opsForZSet().add(RedisKeys.activeGames(), gameId, startedAt);
        return new StartGameResponse(gameId, "RUNNING", startedAt);
    }

    // 값 사이의 관계 검증. 항목별 형식 검증은 요청 클래스의 어노테이션이 한다
    private void validate(GameSettings settings) {
        if (settings.maxTime() < settings.initialTime() || settings.countries().size() < 2) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Set<String> countryIds = new HashSet<>();
        Set<String> cells = new HashSet<>();
        for (StartGameRequest.CountryStart country : settings.countries()) {
            if (!countryIds.add(country.countryId())) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            for (String cell : country.startCells()) {
                String[] xy = cell.split("-");
                boolean inMap = parse(xy[0]) < settings.width() && parse(xy[1]) < settings.height();
                if (!inMap || !cells.add(cell)) {
                    throw new ApiException(ErrorCode.INVALID_REQUEST);
                }
            }
        }
    }

    private static long parse(String number) {
        try {
            return Long.parseLong(number);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }
}

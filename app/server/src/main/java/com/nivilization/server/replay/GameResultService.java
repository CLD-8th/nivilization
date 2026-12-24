package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import com.nivilization.server.game.CountryDefinitions;
import com.nivilization.server.game.TileRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class GameResultService {

    private static final long REDIS_RETENTION_MILLIS =
            Duration.ofHours(24).toMillis();

    private final StringRedisTemplate redis;
    private final TileRepository tileRepository;
    private final EventRepository eventRepository;

    public GameResultService(
            StringRedisTemplate redis,
            TileRepository tileRepository,
            EventRepository eventRepository) {
        this.redis = redis;
        this.tileRepository = tileRepository;
        this.eventRepository = eventRepository;
    }

    public GameResultResponse find(Long gameId) {
        if (gameId == null || gameId <= 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        String gameKeyId = String.valueOf(gameId);
        Map<Object, Object> state =
                redis.opsForHash().entries(RedisKeys.state(gameKeyId));

        // 종료 후 24시간 이내에는 Redis를 사용한다.
        if (!state.isEmpty()) {
            if (!"ENDED".equals(requiredValue(state.get("status")))) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }

            long endedAt = requiredLong(state.get("endedAt"));
            if (endedAt <= 0) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }

            long elapsed = System.currentTimeMillis() - endedAt;
            if (elapsed < REDIS_RETENTION_MILLIS) {
                return findFromRedis(gameKeyId, state);
            }
        }

        // 24시간이 지났거나 Redis 상태가 사라졌으면 RDS Events를 사용한다.
        return findFromEvents(gameId);
    }

    private GameResultResponse findFromRedis(
            String gameId,
            Map<Object, Object> state) {

        long winnerCountryId = requiredLong(state.get("winnerCountryId"));
        long endedAt = requiredLong(state.get("endedAt"));
        long totalCells = requiredLong(state.get("totalCells"));

        if (winnerCountryId <= 0 || endedAt <= 0 || totalCells <= 0) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        Map<Object, Object> statuses =
                redis.opsForHash().entries(RedisKeys.countries(gameId));

        if (statuses.isEmpty()
                || !statuses.containsKey(String.valueOf(winnerCountryId))) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        Map<Long, Long> counts = new HashMap<>();

        for (CountryDefinitions.CountryDefinition country : CountryDefinitions.all()) {
            String countryId = country.countryId();
            Object status = statuses.get(countryId);

            if (status == null
                    || !("ALIVE".equals(status.toString())
                    || "ELIMINATED".equals(status.toString()))) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }

            Long count = redis.opsForSet().size(
                    RedisKeys.cells(gameId, countryId)
            );

            counts.put(Long.parseLong(countryId), count == null ? 0L : count);
        }

        return createResponse(winnerCountryId, endedAt, totalCells, counts);
    }

    private GameResultResponse findFromEvents(long gameId) {
        if (!eventRepository.gameExists(gameId)) {
            throw new ApiException(ErrorCode.GAME_NOT_FOUND);
        }

        EventRepository.GameEndEvent gameEnd = eventRepository
                .findLatestGameEnd(gameId)
                .orElseThrow(() ->
                        new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE));

        // Redis가 없어졌더라도 아직 24시간 이내라면 RDS fallback을 허용하지 않는다.
        if (gameEnd.elapsedMillis() < REDIS_RETENTION_MILLIS) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        Long winnerCountryId = gameEnd.winnerCountryId();
        if (winnerCountryId == null || winnerCountryId <= 0) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        Set<Long> validCountries = new HashSet<>();
        for (CountryDefinitions.CountryDefinition country : CountryDefinitions.all()) {
            validCountries.add(Long.parseLong(country.countryId()));
        }
        if (!validCountries.contains(winnerCountryId)) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        // Tiles의 초기 소유권으로 시작한다.
        List<TileRepository.InitialTileRow> initialTiles =
                tileRepository.findInitialOwnershipByGameId(gameId);

        if (initialTiles.isEmpty()) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        Map<Long, Long> owners = new HashMap<>();
        for (TileRepository.InitialTileRow tile : initialTiles) {
            owners.put(tile.tileId(), tile.initialCountryId());
        }

        // captured/released를 발생 시각과 event_id 순서로 적용한다.
        List<EventRepository.OwnershipChange> changes =
                eventRepository.findOwnershipChanges(
                        gameId, gameEnd.createdAt(), gameEnd.eventId());

        for (EventRepository.OwnershipChange change : changes) {
            Long tileId = change.tileId();

            if (tileId == null || !owners.containsKey(tileId)) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }

            Long currentOwner = owners.get(tileId);

            if ("captured".equals(change.eventType())) {
                Long newOwner = change.countryId();

                if (newOwner == null
                        || !validCountries.contains(newOwner)
                        || !Objects.equals(currentOwner, change.previousCountryId())) {
                    throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
                }

                owners.put(tileId, newOwner);

            } else if ("released".equals(change.eventType())) {
                if (change.previousCountryId() == null
                        || !Objects.equals(currentOwner, change.previousCountryId())) {
                    throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
                }

                owners.put(tileId, null);
            }
        }

        // 최종 타일 소유권을 국가별 영토 수로 집계한다.
        Map<Long, Long> counts = new HashMap<>();
        for (Long countryId : validCountries) {
            counts.put(countryId, 0L);
        }

        for (Long owner : owners.values()) {
            if (owner == null) {
                continue;
            }
            if (!counts.containsKey(owner)) {
                throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
            }
            counts.merge(owner, 1L, Long::sum);
        }

        return createResponse(
                winnerCountryId,
                gameEnd.endedAt(),
                owners.size(),
                counts
        );
    }

    private GameResultResponse createResponse(
            long winnerCountryId,
            long endedAt,
            long totalCells,
            Map<Long, Long> counts) {

        if (totalCells <= 0 || !counts.containsKey(winnerCountryId)) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        long calculatedTotal = counts.values().stream()
                .mapToLong(Long::longValue)
                .sum();

        if (calculatedTotal > totalCells) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        List<GameResultResponse.CountryResult> results =
                CountryDefinitions.all().stream()
                        .map(country -> {
                            long countryId = Long.parseLong(country.countryId());
                            long count = counts.getOrDefault(countryId, 0L);

                            BigDecimal ratio = BigDecimal.valueOf(count)
                                    .divide(
                                            BigDecimal.valueOf(totalCells),
                                            4,
                                            RoundingMode.HALF_UP
                                    );

                            return new GameResultResponse.CountryResult(
                                    countryId,
                                    country.name(),
                                    count,
                                    ratio
                            );
                        })
                        .toList();

        return new GameResultResponse(winnerCountryId, endedAt, results);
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

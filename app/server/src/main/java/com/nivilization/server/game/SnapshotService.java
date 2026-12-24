package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * API-GAM-004 스냅샷.
 * Redis 상태는 snapshot.lua 한 번으로 읽어서, 읽는 도중 클릭이 version을 올려도 앞뒤가 어긋나지 않는다.
 * (전에는 여러 번에 나눠 읽고 version이 달라지면 다시 읽다가 3번 실패하면 503을 돌려줬다.)
 * 칸 목록(tileId, x, y)은 판이 만들어진 뒤 바뀌지 않아서 판마다 한 번만 RDS에서 읽어 둔다.
 */
@Service
public class SnapshotService {

    private static final String METRIC_DURATION = "nivilization.snapshot.duration";
    // 칸 목록을 기억해 둘 판의 수. 진행 중인 판은 하나뿐이라 넉넉하게 잡고, 넘으면 가장 오래 안 쓴 판부터 버린다
    private static final int TILE_CACHE_MAX_GAMES = 8;

    private static final DefaultRedisScript<List<Object>> SNAPSHOT_SCRIPT = snapshotScript();

    private final StringRedisTemplate redis;
    private final TileRepository tileRepository;
    private final MeterRegistry meterRegistry;
    private final Map<Long, List<TileRepository.TileRow>> tileCache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, List<TileRepository.TileRow>> eldest) {
                    return size() > TILE_CACHE_MAX_GAMES;
                }
            });

    // 같은 게임의 동시 캐시 미스는 하나의 RDS 조회 결과를 공유한다.
    private final ConcurrentHashMap<Long, CompletableFuture<List<TileRepository.TileRow>>> tileLoads =
            new ConcurrentHashMap<>();

    public SnapshotService(
            StringRedisTemplate redis,
            TileRepository tileRepository,
            MeterRegistry meterRegistry
    ) {
        this.redis = redis;
        this.tileRepository = tileRepository;
        this.meterRegistry = meterRegistry;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static DefaultRedisScript<List<Object>> snapshotScript() {
        DefaultRedisScript<List<Object>> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/snapshot.lua"));
        script.setResultType((Class) List.class);
        return script;
    }

    public SnapshotResponse findSnapshot(Long gameId) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String result = "error";
        try {
            SnapshotResponse response = read(gameId);
            result = "ok";
            return response;
        } catch (ApiException e) {
            result = e.code() == ErrorCode.GAME_NOT_FOUND ? "not_found" : "error";
            throw e;
        } finally {
            sample.stop(Timer.builder(METRIC_DURATION)
                    .description("스냅샷 조회 처리 시간")
                    .tag("result", result)
                    .register(meterRegistry));
        }
    }

    private SnapshotResponse read(Long gameId) {
        if (gameId == null || gameId <= 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        String redisGameId = String.valueOf(gameId);

        List<Object> raw = redis.execute(
                SNAPSHOT_SCRIPT,
                List.of(
                        RedisKeys.state(redisGameId),
                        RedisKeys.countries(redisGameId),
                        RedisKeys.territory(redisGameId),
                        RedisKeys.timergen(redisGameId),
                        RedisKeys.deadline(redisGameId)
                ),
                RedisKeys.cellsPrefix(redisGameId),
                RedisKeys.contestPrefix(redisGameId)
        );

        if (raw == null || raw.isEmpty()) {
            throw new IllegalStateException("Redis 스냅샷 스크립트가 빈 결과를 돌려줬습니다.");
        }
        if ("GAME_NOT_FOUND".equals(raw.get(0))) {
            throw new ApiException(ErrorCode.GAME_NOT_FOUND);
        }

        Map<String, String> state = pairs(raw.get(1));
        Map<String, String> countryStatuses = pairs(raw.get(2));
        Map<String, String> cellCounts = pairs(raw.get(3));
        Map<String, String> territories = pairs(raw.get(4));
        Map<String, String> generations = pairs(raw.get(5));
        Map<String, Long> timerEndsAtByCell = deadlines(raw.get(6));
        Map<String, String> lastCountries = pairs(raw.get(7));
        long serverTime = Long.parseLong(raw.get(8).toString());

        int width = (int) requiredLong(state, "width");
        int height = (int) requiredLong(state, "height");

        return new SnapshotResponse(
                requiredValue(state, "status"),
                requiredLong(state, "version"),
                serverTime,
                new SnapshotResponse.GameSettings(
                        width,
                        height,
                        Double.parseDouble(requiredValue(state, "threshold")),
                        (int) requiredLong(state, "initialTime"),
                        (int) requiredLong(state, "maxTime")
                ),
                countries(countryStatuses, cellCounts),
                tiles(gameId, width * height, territories, generations, timerEndsAtByCell, lastCountries)
        );
    }

    private List<SnapshotResponse.Country> countries(
            Map<String, String> statuses,
            Map<String, String> cellCounts
    ) {
        List<SnapshotResponse.Country> result = new ArrayList<>();

        for (CountryDefinitions.CountryDefinition country : CountryDefinitions.all()) {
            String status = statuses.get(country.countryId());

            // 현재 게임에 등록되지 않은 국가는 응답하지 않는다.
            if (status == null) {
                continue;
            }

            String count = cellCounts.get(country.countryId());

            result.add(new SnapshotResponse.Country(
                    country.countryId(),
                    country.name(),
                    "ALIVE".equals(status),
                    count == null ? 0 : Long.parseLong(count)
            ));
        }

        return result;
    }

    private List<SnapshotResponse.Tile> tiles(
            Long gameId,
            int expectedTileCount,
            Map<String, String> territories,
            Map<String, String> generations,
            Map<String, Long> timerEndsAtByCell,
            Map<String, String> lastCountries
    ) {
        List<SnapshotResponse.Tile> result = new ArrayList<>();

        for (TileRepository.TileRow row : tileRows(gameId, expectedTileCount)) {
            String cellId = row.x() + "-" + row.y();

            Long timerEndsAt = timerEndsAtByCell.get(cellId);
            String generation = generations.get(cellId);

            result.add(new SnapshotResponse.Tile(
                    String.valueOf(row.tileId()),
                    row.x(),
                    row.y(),
                    nullableId(territories.get(cellId)),
                    timerEndsAt,
                    generation == null || generation.isBlank() ? 0L : Long.parseLong(generation),
                    timerEndsAt == null ? null : nullableId(lastCountries.get(cellId))
            ));
        }

        return result;
    }

    // 칸 목록은 판마다 한 번만 읽는다. 지도 크기(width x height)와 행 수가 다르면 아직 다 만들어지기 전이거나
    // 다른 판의 기록일 수 있으므로 기억해 둔 것을 믿지 않고 다시 읽으며, 다 갖춰지지 않았으면 기억하지 않는다.
    private List<TileRepository.TileRow> tileRows(Long gameId, int expectedTileCount) {
        List<TileRepository.TileRow> cached = tileCache.get(gameId);
        if (cached != null && cached.size() == expectedTileCount) {
            return cached;
        }
        if (cached != null) {
            tileCache.remove(gameId, cached);
        }

        CompletableFuture<List<TileRepository.TileRow>> loading = new CompletableFuture<>();
        CompletableFuture<List<TileRepository.TileRow>> existing =
                tileLoads.putIfAbsent(gameId, loading);

        // 같은 게임의 조회가 이미 진행 중이면 기존 결과를 기다린다.
        if (existing != null) {
            try {
                return existing.join();
            } catch (CompletionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("타일 목록 조회에 실패했습니다.", cause);
            }
        }

        try {
            // 작업 선점 직전에 다른 요청이 캐시를 채운 경우 다시 사용한다.
            List<TileRepository.TileRow> cachedAfterClaim = tileCache.get(gameId);
            if (cachedAfterClaim != null && cachedAfterClaim.size() == expectedTileCount) {
                loading.complete(cachedAfterClaim);
                return cachedAfterClaim;
            }
            if (cachedAfterClaim != null) {
                tileCache.remove(gameId, cachedAfterClaim);
            }

            List<TileRepository.TileRow> rows = tileRepository.findAllByGameId(gameId);

            if (rows.size() == expectedTileCount) {
                tileCache.put(gameId, rows);
            } else {
                tileCache.remove(gameId);
            }

            loading.complete(rows);
            return rows;
        } catch (RuntimeException | Error e) {
            loading.completeExceptionally(e);
            throw e;
        } finally {
            tileLoads.remove(gameId, loading);
        }
    }

    /** 시험에서 칸 목록 기억을 비울 때 쓴다. */
    void clearTileCache() {
        tileCache.clear();
    }

    // [필드, 값, 필드, 값, ...] 모양의 목록을 맵으로 바꾼다
    private static Map<String, String> pairs(Object flat) {
        List<?> list = (List<?>) flat;
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < list.size(); i += 2) {
            map.put(list.get(i).toString(), list.get(i + 1).toString());
        }
        return map;
    }

    // [칸 ID, 마감 시각, ...]. 점수는 문자열로 오므로 실수로 읽어 밀리초 정수로 바꾼다
    private static Map<String, Long> deadlines(Object flat) {
        List<?> list = (List<?>) flat;
        Map<String, Long> map = new HashMap<>();
        for (int i = 0; i + 1 < list.size(); i += 2) {
            map.put(list.get(i).toString(), (long) Double.parseDouble(list.get(i + 1).toString()));
        }
        return map;
    }

    private static String requiredValue(Map<String, String> values, String field) {
        String value = values.get(field);

        if (value == null) {
            throw new IllegalStateException("Redis 게임 상태 필드가 없습니다: " + field);
        }

        return value;
    }

    private static long requiredLong(Map<String, String> values, String field) {
        return Long.parseLong(requiredValue(values, field));
    }

    // ID는 값이 숫자여도 JSON에서는 문자열로 내린다(식별, 국가 목록과 같게)
    private static String nullableId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value;
    }
}

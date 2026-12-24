package com.nivilization.server.event;

import com.nivilization.server.common.AppProperties;
import com.nivilization.server.common.redis.RedisKeys;
import com.nivilization.server.replay.ReplayRepository;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 진행 중인 게임의 이벤트를 주기적으로 적재하고,
 * 종료된 게임은 오류 없이 전체 적재된 경우에만 READY로 전환한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        name = "app.events.ingestion.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class EventIngestionScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(EventIngestionScheduler.class);

    private final EventIngestionService ingestion;
    private final StringRedisTemplate redis;
    private final AppProperties properties;
    private final ReplayRepository replays;

    public EventIngestionScheduler(
            EventIngestionService ingestion,
            StringRedisTemplate redis,
            AppProperties properties,
            ReplayRepository replays) {
        this.ingestion = ingestion;
        this.redis = redis;
        this.properties = properties;
        this.replays = replays;
    }

    @Scheduled(fixedDelayString = "${app.events.ingestion.interval-ms:200}")
    void run() {
        if ("onprem".equals(properties.environment())) {
            return;
        }

        Set<String> active = redis.opsForZSet()
                .range(RedisKeys.activeGames(), 0, -1);
        Set<String> draining = redis.opsForZSet()
                .range(RedisKeys.drainingGames(), 0, -1);

        Set<String> gameIds = new LinkedHashSet<>();
        if (active != null) {
            gameIds.addAll(active);
        }
        if (draining != null) {
            gameIds.addAll(draining);
        }

        for (String gameId : gameIds) {
            try {
                EventIngestionService.IngestionResult result = ingestion.ingest(gameId);

                if (draining == null
                        || !draining.contains(gameId)
                        || result.hasMore()) {
                    continue;
                }

                // 변환 실패 이벤트가 있으면 불완전한 리플레이를 READY로 노출하지 않는다.
                // 원본 Stream은 TTL 없이 보존하고 draining 반복 실행은 중단한다.
                if (ingestion.hasErrors(gameId)) {
                    log.error(
                            "판 {} 이벤트 적재가 끝났지만 실패 이벤트 {}건이 있어 "
                                    + "Replays는 PROCESSING으로 유지하고 Stream을 보존합니다",
                            gameId,
                            ingestion.errorCount(Long.parseLong(gameId))
                    );
                    redis.opsForZSet().remove(RedisKeys.drainingGames(), gameId);
                    continue;
                }

                String eventsKey = RedisKeys.events(gameId);
                if (!Boolean.TRUE.equals(redis.hasKey(eventsKey))) {
                    log.error("판 {}의 이벤트 Stream이 없어 완료 처리하지 않습니다", gameId);
                    continue;
                }

                int updated = replays.markReady(Long.parseLong(gameId));
                if (updated == 0 && !"READY".equals(
                        replays.findStatus(Long.parseLong(gameId)))) {
                    log.error("판 {} Replays를 READY로 전환하지 못했습니다", gameId);
                    continue;
                }

                Boolean ttlSet = redis.expire(eventsKey, Duration.ofDays(7));
                if (!Boolean.TRUE.equals(ttlSet)) {
                    log.warn("판 {}의 이벤트 Stream TTL 설정에 실패했습니다", gameId);
                    continue;
                }

                Long removed = redis.opsForZSet()
                        .remove(RedisKeys.drainingGames(), gameId);

                if (removed != null && removed > 0) {
                    log.info(
                            "판 {} 이벤트 적재 완료: {}건, Replays=READY",
                            gameId,
                            result.processedCount()
                    );
                }
            } catch (RuntimeException e) {
                // DB 장애 등 저장 실패는 ingestion 트랜잭션이 롤백되어 같은 cursor부터 재시도한다.
                log.warn("판 {} 이벤트 적재 실패", gameId, e);
            }
        }
    }
}

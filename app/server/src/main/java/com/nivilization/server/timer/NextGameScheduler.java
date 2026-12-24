package com.nivilization.server.timer;

import com.nivilization.server.admin.NextGameService;
import com.nivilization.server.common.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * EKS에서 다음 게임 예약 중 Redis 초기화에 실패한 건을 재시도하고, 진행 중인 판이 없으면 새 판을 시작한다.
 * 새 판 자동 시작은 app.next-game.start-when-empty=false로 끌 수 있다.
 * 온프레미스에서는 게임 상태를 쓰지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        name = "app.next-game.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class NextGameScheduler {

    private static final Logger log = LoggerFactory.getLogger(NextGameScheduler.class);

    private final NextGameService nextGameService;
    private final AppProperties properties;
    private final boolean startWhenEmpty;

    public NextGameScheduler(
            NextGameService nextGameService,
            AppProperties properties,
            @Value("${app.next-game.start-when-empty:true}") boolean startWhenEmpty) {
        this.nextGameService = nextGameService;
        this.properties = properties;
        this.startWhenEmpty = startWhenEmpty;
    }

    @Scheduled(
            fixedDelayString = "${app.next-game.interval-ms:2000}",
            initialDelayString = "${app.next-game.initial-delay-ms:0}")
    void retryPendingGames() {
        if ("onprem".equals(properties.environment())) {
            return;
        }

        try {
            nextGameService.reconcileEndedGames();
            nextGameService.retryPendingTransitions();
            if (startWhenEmpty) {
                nextGameService.startGameIfNone();
            }
        } catch (RuntimeException e) {
            log.warn("다음 게임 예약 재시도 작업 중 오류가 발생했습니다.", e);
        }
    }
}

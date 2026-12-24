package com.nivilization.server.timer;

import com.nivilization.server.common.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 판정 주기 작업. 쓰기 작업이라 온프레미스에서는 돌리지 않는다(ADR-005).
 * 주기는 `app.judge.interval-ms`(기본 200ms), 끄려면 `app.judge.enabled=false`다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.judge.enabled", havingValue = "true", matchIfMissing = true)
public class JudgeScheduler {

    private final JudgeService judgeService;
    private final AppProperties properties;

    public JudgeScheduler(JudgeService judgeService, AppProperties properties) {
        this.judgeService = judgeService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.judge.interval-ms:200}")
    void run() {
        if ("onprem".equals(properties.environment())) {
            return;
        }
        judgeService.judgeActiveGames();
    }
}

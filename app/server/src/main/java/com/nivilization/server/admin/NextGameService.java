package com.nivilization.server.admin;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 종료된 게임마다 다음 게임을 하나만 예약하고 시작한다.
 * RDS 예약이 기준이며 Redis 초기화 실패는 PENDING 상태로 재시도한다.
 * 진행 중인 판이 하나도 없으면(배포 직후, Redis 초기화 등) 기본 설정으로 새 판을 시작한다.
 */
@Service
public class NextGameService {

    private static final Logger log = LoggerFactory.getLogger(NextGameService.class);

    private final GameRecordRepository records;
    private final GameSettingsResolver resolver;
    private final GameStarter starter;
    private final StringRedisTemplate redis;

    // 여러 파드가 동시에 "판이 없다"고 판단해도 한 파드만 새 판을 만들게 하는 MySQL 이름 잠금
    static final String FIRST_GAME_LOCK = "nivilization:start-first-game";

    public NextGameService(
            GameRecordRepository records,
            GameSettingsResolver resolver,
            GameStarter starter,
            StringRedisTemplate redis) {
        this.records = records;
        this.resolver = resolver;
        this.starter = starter;
        this.redis = redis;
    }

    /**
     * 게임 종료 처리에서 호출한다.
     * 예약 자체가 실패하면 예외를 전달해 종료 게임을 active 목록에 남겨 재시도한다.
     * Redis 시작 실패는 예약을 보존하고 별도 스케줄러가 재시도한다.
     */
    public void ensureNextGame(String endedGameId) {
        long endedId = Long.parseLong(endedGameId);
        if (endedId <= 0) {
            throw new IllegalArgumentException("잘못된 종료 게임 ID: " + endedGameId);
        }

        Optional<GameRecordRepository.GameTransition> found =
                records.findTransition(endedId);

        if (found.isEmpty() || found.get().nextGameId() == null) {
            GameSettings settings = resolver.resolve(StartGameRequest.EMPTY);
            records.reserveNextGame(endedId, settings);
            found = records.findTransition(endedId);
        }

        GameRecordRepository.GameTransition transition = found.orElseThrow(
                () -> new IllegalStateException(
                        "다음 게임 예약 정보를 찾을 수 없습니다: " + endedId));

        if ("STARTED".equals(transition.status())) {
            return;
        }

        Long nextGameId = transition.nextGameId();
        if (nextGameId == null) {
            throw new IllegalStateException(
                    "다음 게임 ID가 예약되지 않았습니다: " + endedId);
        }

        attemptStart(endedId, nextGameId);
    }


    /**
     * 진행 중인 판이 없으면 기본 설정으로 새 판을 시작한다. 새 판을 시작했으면 true.
     * 다음 경우에는 만들지 않는다.
     * - Redis에 진행 중인 판이 있다
     * - 시작 전 예약(READY, PENDING)이 있다
     * - 종료됐지만 다음 판 예약이 없는 판이 있다(reconcileEndedGames가 이어 준다)
     * - 배포 잠금 중이다
     * 여러 파드가 동시에 호출해도 이름 잠금 덕분에 한 파드만 만든다.
     */
    public boolean startGameIfNone() {
        boolean[] started = {false};
        records.runExclusive(FIRST_GAME_LOCK, () -> {
            if (hasActiveGame()
                    || records.hasUnstartedReservation()
                    || !records.findEndedGamesWithoutTransition().isEmpty()) {
                return;
            }
            try {
                StartGameResponse response = starter.start(StartGameRequest.EMPTY);
                started[0] = true;
                log.info("진행 중인 판이 없어 새 판을 시작했습니다: {}", response.gameId());
            } catch (ApiException e) {
                if (e.code() == ErrorCode.DEPLOYMENT_LOCKED) {
                    log.info("배포 잠금 중이라 새 판 시작을 보류합니다.");
                    return;
                }
                throw e;
            }
        });
        return started[0];
    }

    private boolean hasActiveGame() {
        Long active = redis.opsForZSet().zCard(RedisKeys.activeGames());
        return active != null && active > 0;
    }

    /**
     * 종료 기록은 남았지만 다음 게임 예약이 없는 게임을 찾아 처리한다.
     * Pod가 종료되거나 예약 직전에 장애가 발생해도 다음 주기에 복구한다.
     */
    public void reconcileEndedGames() {
        for (Long endedGameId : records.findEndedGamesWithoutTransition()) {
            try {
                ensureNextGame(String.valueOf(endedGameId));
            } catch (RuntimeException e) {
                log.warn("종료 게임 {}의 다음 게임 예약에 실패했습니다.", endedGameId, e);
            }
        }
    }

    /** RDS에 남아 있는 PENDING 예약을 다시 시작한다. */
    public void retryPendingTransitions() {
        for (GameRecordRepository.PendingTransition pending :
                records.findPendingTransitions()) {
            attemptStart(pending.endedGameId(), pending.nextGameId());
        }
    }

    private void attemptStart(long endedGameId, long nextGameId) {
        try {
            String status = records.findGameStatus(nextGameId)
                    .orElseThrow(() -> new IllegalStateException(
                            "예약된 게임을 찾을 수 없습니다: " + nextGameId));

            if ("RUNNING".equals(status) || "ENDED".equals(status)) {
                // 이전 시도에서 이미 시작했거나 종료된 게임은 Redis를 다시 초기화하지 않는다.
                records.markNextGameStarted(endedGameId, nextGameId);
                log.info(
                        "다음 게임은 이미 {} 상태입니다. 재시작하지 않고 예약을 완료합니다: {} -> {}",
                        status,
                        endedGameId,
                        nextGameId);
                return;
            }

            if (!"READY".equals(status)) {
                throw new IllegalStateException(
                        "시작할 수 없는 예약 게임 상태입니다: "
                                + nextGameId + " (" + status + ")");
            }

            starter.startReserved(nextGameId);
            records.markNextGameStarted(endedGameId, nextGameId);
            log.info("다음 게임 시작 완료: {} -> {}", endedGameId, nextGameId);
        } catch (RuntimeException e) {
            // 예약은 RDS에 남아 있다. 같은 ID로 다시 시도한다.
            log.warn(
                    "다음 게임 시작 보류: {} -> {}. 다음 주기에 재시도합니다.",
                    endedGameId,
                    nextGameId,
                    e);
        }
    }
}

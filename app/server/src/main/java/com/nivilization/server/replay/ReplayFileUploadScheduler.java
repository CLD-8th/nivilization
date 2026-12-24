package com.nivilization.server.replay;

import com.nivilization.server.common.AppProperties;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * RDS 이벤트 적재가 끝난 게임의 S3 리플레이 파일을 생성하고 업로드한다.
 * EKS에서만 실행하며 기존 이벤트 적재 스케줄러와 독립적으로 동작한다.
 */
@Component
@ConditionalOnProperty(
        prefix = "app.replay",
        name = {"enabled", "upload-enabled"},
        havingValue = "true"
)
public class ReplayFileUploadScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(ReplayFileUploadScheduler.class);

    private static final int BATCH_SIZE = 10;

    private final AppProperties appProperties;
    private final ReplayStorageProperties storageProperties;
    private final ReplayFileRepository repository;
    private final ReplayFileJsonService jsonService;
    private final ReplayS3StorageService storage;

    public ReplayFileUploadScheduler(
            AppProperties appProperties,
            ReplayStorageProperties storageProperties,
            ReplayFileRepository repository,
            ReplayFileJsonService jsonService,
            ReplayS3StorageService storage) {
        this.appProperties = appProperties;
        this.storageProperties = storageProperties;
        this.repository = repository;
        this.jsonService = jsonService;
        this.storage = storage;
    }

    @Scheduled(fixedDelayString = "${app.replay.upload-interval-ms:5000}")
    void uploadPending() {
        if (!appProperties.isEks()) {
            return;
        }

        List<Long> gameIds = repository.findPendingGameIds(BATCH_SIZE);

        for (Long gameId : gameIds) {
            processGame(gameId);
        }
    }

    private void processGame(long gameId) {
        try {
            List<ReplayFileJsonService.GeneratedReplayFile> files =
                    jsonService.createFiles(gameId);

            if (files.isEmpty()) {
                throw new IllegalStateException(
                        "생성된 리플레이 파일이 없습니다: " + gameId);
            }

            // 먼저 모든 파일의 PROCESSING 행을 보장한다.
            for (ReplayFileJsonService.GeneratedReplayFile file : files) {
                repository.ensureProcessing(gameId, file);
            }

            // 앞선 실행에서 업로드가 끝난 파일은 건너뛴다.
            for (ReplayFileJsonService.GeneratedReplayFile file : files) {
                if (repository.isReady(gameId, file.kind().name())) {
                    continue;
                }

                try {
                    storage.upload(file.objectKey(), file.content());
                    repository.markReady(
                            gameId, file, storageProperties.retentionDays());

                    log.info(
                            "리플레이 S3 업로드 완료: gameId={}, kind={}, size={}",
                            gameId, file.kind(), file.fileSize()
                    );
                } catch (RuntimeException e) {
                    repository.markFailed(gameId, file.kind().name(), e);
                    log.warn(
                            "리플레이 S3 업로드 실패: gameId={}, kind={}",
                            gameId, file.kind(), e
                    );
                }
            }
        } catch (RuntimeException e) {
            log.warn("게임 리플레이 파일 생성 실패: gameId={}", gameId, e);
        }
    }
}

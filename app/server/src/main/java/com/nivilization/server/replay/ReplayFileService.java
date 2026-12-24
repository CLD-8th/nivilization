package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(
        prefix = "app.replay",
        name = "enabled",
        havingValue = "true"
)
public class ReplayFileService {

    private final ReplayFileRepository repository;
    private final ReplayS3StorageService storage;
    private final ReplayStorageProperties properties;

    public ReplayFileService(
            ReplayFileRepository repository,
            ReplayS3StorageService storage,
            ReplayStorageProperties properties) {
        this.repository = repository;
        this.storage = storage;
        this.properties = properties;
    }

    public ReplayFileListResponse findRecentGames(int limit) {
        if (limit < 1 || limit > 50) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        List<ReplayFileRepository.ReplayGameFileRow> rows =
                repository.findRecentGames(limit);

        Map<String, GameBuilder> games = new LinkedHashMap<>();

        for (ReplayFileRepository.ReplayGameFileRow row : rows) {
            GameBuilder game = games.computeIfAbsent(
                    row.gameId(),
                    ignored -> new GameBuilder(
                            row.gameId(), row.startedAt(), row.endedAt()));

            if (row.kind() != null) {
                game.files.add(new ReplayFileListResponse.ReplayFile(
                        row.kind(),
                        row.countryId(),
                        row.status(),
                        row.fileSize(),
                        row.expiresAt()
                ));
            }
        }

        List<ReplayFileListResponse.ReplayGame> result = games.values()
                .stream()
                .map(game -> {
                    boolean processing = game.files.isEmpty()
                            || game.files.stream().anyMatch(
                                    file -> !"READY".equals(file.status()));

                    return new ReplayFileListResponse.ReplayGame(
                            game.gameId,
                            game.startedAt,
                            game.endedAt,
                            processing ? "PROCESSING" : "READY",
                            List.copyOf(game.files)
                    );
                })
                .toList();

        return new ReplayFileListResponse(result);
    }

    public ReplayFileDownloadResponse createDownloadUrl(
            long gameId,
            String kindValue) {
        if (gameId <= 0 || kindValue == null || kindValue.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        ReplayFileJsonService.ReplayFileKind kind;
        try {
            kind = ReplayFileJsonService.ReplayFileKind.valueOf(kindValue);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        ReplayFileRepository.ReplayFileMetadata file =
                repository.findFile(gameId, kind.name())
                        .orElseThrow(() ->
                                new ApiException(ErrorCode.REPLAY_FILE_NOT_FOUND));

        if (!"READY".equals(file.status())
                || file.objectKey() == null
                || file.objectKey().isBlank()) {
            throw new ApiException(ErrorCode.REPLAY_FILE_NOT_READY);
        }

        long now = System.currentTimeMillis();
        if (file.expiresAt() != null && file.expiresAt() <= now) {
            throw new ApiException(ErrorCode.REPLAY_FILE_NOT_FOUND);
        }

        String fileName = "nivilization-" + gameId + "-"
                + kind.name().toLowerCase() + ".json";

        String url = storage.createDownloadUrl(file.objectKey(), fileName);
        long expiresAt = Math.addExact(
                now, Duration.ofMinutes(properties.presignMinutes()).toMillis());

        return new ReplayFileDownloadResponse(url, expiresAt);
    }

    private static final class GameBuilder {
        private final String gameId;
        private final long startedAt;
        private final long endedAt;
        private final List<ReplayFileListResponse.ReplayFile> files =
                new ArrayList<>();

        private GameBuilder(String gameId, long startedAt, long endedAt) {
            this.gameId = gameId;
            this.startedAt = startedAt;
            this.endedAt = endedAt;
        }
    }
}

package com.nivilization.server.replay;

import java.util.List;

public record ReplayFileListResponse(List<ReplayGame> games) {

    public record ReplayGame(
            String gameId,
            long startedAt,
            long endedAt,
            String status,
            List<ReplayFile> files
    ) {
    }

    public record ReplayFile(
            String kind,
            String countryId,
            String status,
            Long fileSize,
            Long expiresAt
    ) {
    }
}

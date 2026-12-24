package com.nivilization.server.replay;

public record ReplayFileDownloadResponse(
        String url,
        long expiresAt
) {
}

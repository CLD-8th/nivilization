package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/replay-files")
@ConditionalOnProperty(
        prefix = "app.replay",
        name = "enabled",
        havingValue = "true"
)
public class ReplayFileController {

    private final ReplayFileService service;

    public ReplayFileController(ReplayFileService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ApiResponse.Success<ReplayFileListResponse>> findRecent(
            @RequestParam(defaultValue = "20") int limit) {

        return ResponseEntity.ok(
                ApiResponse.ok(service.findRecentGames(limit)));
    }

    @GetMapping("/{gameId}/{kind}/download-url")
    public ResponseEntity<ApiResponse.Success<ReplayFileDownloadResponse>> download(
            @PathVariable long gameId,
            @PathVariable String kind) {

        return ResponseEntity.ok(
                ApiResponse.ok(service.createDownloadUrl(gameId, kind)));
    }
}

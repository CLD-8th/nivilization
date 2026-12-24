package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/snapshot")
public class SnapshotController {

    private final SnapshotService snapshotService;

    public SnapshotController(SnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse.Success<SnapshotResponse>> findSnapshot(
            @PathVariable Long gameId) {

        SnapshotResponse response = snapshotService.findSnapshot(gameId);

        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}

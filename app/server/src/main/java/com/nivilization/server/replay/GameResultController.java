package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/result")
public class GameResultController {

    private final GameResultService gameResultService;

    public GameResultController(GameResultService gameResultService) {
        this.gameResultService = gameResultService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse.Success<GameResultResponse>> find(
            @PathVariable Long gameId) {

        GameResultResponse response = gameResultService.find(gameId);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}

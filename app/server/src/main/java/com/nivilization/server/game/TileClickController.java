package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiResponse;
import com.nivilization.server.identity.IdentityController;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/tiles/{tileId}/click")
public class TileClickController {

    private final TileClickService clickService;

    public TileClickController(TileClickService clickService) {
        this.clickService = clickService;
    }

    // API-GAM-006. Idempotency-Key가 없으면 서비스가 400으로 거부한다
    @PostMapping
    ResponseEntity<ApiResponse.Success<TileClickResponse>> click(
            @PathVariable String gameId,
            @PathVariable String tileId,
            @CookieValue(name = IdentityController.COOKIE_NAME, required = false) String token,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ClickRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(
                clickService.clickByTile(gameId, token, tileId, idempotencyKey, request.timerGeneration())));
    }
}

package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/countries/{countryId}/elimination")
public class EliminationController {

    private final EliminationService eliminationService;

    public EliminationController(EliminationService eliminationService) {
        this.eliminationService = eliminationService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse.Success<EliminationResponse>> find(
            @PathVariable Long gameId,
            @PathVariable Long countryId) {

        EliminationResponse response = eliminationService.find(gameId, countryId);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}

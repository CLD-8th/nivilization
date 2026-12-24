package com.nivilization.server.admin;

import com.nivilization.server.common.error.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/games")
public class AdminGameController {

    private final GameStarter gameStarter;

    public AdminGameController(GameStarter gameStarter) {
        this.gameStarter = gameStarter;
    }

    // API-ADM-001
    @PostMapping
    ResponseEntity<ApiResponse.Success<StartGameResponse>> start(@Valid @RequestBody(required = false) StartGameRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(gameStarter.start(request)));
    }
}

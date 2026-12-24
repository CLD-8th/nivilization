package com.nivilization.server.game;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/changes")
public class ChangesController {

    private final ChangesService changesService;

    public ChangesController(ChangesService changesService) {
        this.changesService = changesService;
    }

    // API-GAM-005. sinceVersion이 없거나 숫자가 아니면 서비스가 400으로 거부한다
    @GetMapping
    ResponseEntity<String> changes(
            @PathVariable String gameId,
            @RequestParam(required = false) String sinceVersion) {
        String data = changesService.find(gameId, sinceVersion);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"data\":" + data + "}");
    }
}

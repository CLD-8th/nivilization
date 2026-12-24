package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/countries")
public class CountryListController {

    private final CountryListService countryListService;

    public CountryListController(CountryListService countryListService) {
        this.countryListService = countryListService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse.Success<CountryListResponse>> findAll(
            @PathVariable String gameId) {

        CountryListResponse response = countryListService.findAll(gameId);

        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}

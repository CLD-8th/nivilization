package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiResponse;
import com.nivilization.server.identity.IdentityController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/participants/me/country")
public class CountryController {

    private final CountrySelectionService countrySelectionService;

    public CountryController(CountrySelectionService countrySelectionService) {
        this.countrySelectionService = countrySelectionService;
    }

    @PatchMapping
    public ResponseEntity<ApiResponse.Success<CountrySelectionResponse>> select(
            @PathVariable String gameId,
            @CookieValue(name = IdentityController.COOKIE_NAME, required = false) String token,
            @RequestBody CountrySelectionRequest request) {

        CountrySelectionResponse response = countrySelectionService.select(
                gameId,
                token,
                request.countryId()
        );

        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}

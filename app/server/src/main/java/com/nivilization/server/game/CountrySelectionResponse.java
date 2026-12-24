package com.nivilization.server.game;

public record CountrySelectionResponse(
        String countryId,
        long selectedAt
) {
}

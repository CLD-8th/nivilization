package com.nivilization.server.game;

import java.util.List;

public record CountryListResponse(List<Country> countries) {

    public CountryListResponse {
        countries = List.copyOf(countries);
    }

    public record Country(
            String countryId,
            String name,
            boolean isAlive,
            long territoryCount
    ) {
    }
}

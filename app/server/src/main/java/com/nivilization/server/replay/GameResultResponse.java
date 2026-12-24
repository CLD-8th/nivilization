package com.nivilization.server.replay;

import java.math.BigDecimal;
import java.util.List;

public record GameResultResponse(
        long winnerCountryId,
        long endedAt,
        List<CountryResult> countries
) {
    public record CountryResult(
            long countryId,
            String name,
            long territoryCount,
            BigDecimal territoryRatio
    ) {
    }
}

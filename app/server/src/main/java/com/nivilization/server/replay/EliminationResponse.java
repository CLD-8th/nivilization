package com.nivilization.server.replay;

/** API-REP-001 국가 멸망 정보 응답. */
public record EliminationResponse(
        long countryId,
        long eliminatedAt,
        long killerCountryId,
        String cause,
        ReplayRange replayRange
) {
    public record ReplayRange(long from, long to) {
    }
}

package com.nivilization.server.replay;

import java.util.List;

public record ReplayResponse(
        String status,
        List<ReplayEvent> events,
        String nextCursor
) {
    public record ReplayEvent(
            String eventId,
            String eventType,
            long eventAt,
            Long version,
            String tileId,
            String userId,
            String countryId,
            String previousCountryId,
            String killerCountryId
    ) {
    }
}

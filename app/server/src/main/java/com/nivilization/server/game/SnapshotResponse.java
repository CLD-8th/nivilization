package com.nivilization.server.game;

import java.util.List;

public record SnapshotResponse(
        String gameStatus,
        long stateVersion,
        long serverTime,
        GameSettings gameSettings,
        List<Country> countries,
        List<Tile> tiles
) {

    public SnapshotResponse {
        countries = List.copyOf(countries);
        tiles = List.copyOf(tiles);
    }

    public record GameSettings(
            int width,
            int height,
            double threshold,
            int initialTime,
            int maxTime
    ) {
    }

    public record Country(
            String countryId,
            String name,
            boolean isAlive,
            long territoryCount
    ) {
    }

    public record Tile(
            String tileId,
            int x,
            int y,
            String ownerCountryId,
            Long timerEndsAt,
            Long timerGeneration,
            String lastClickCountryId
    ) {
    }
}

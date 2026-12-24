import type { GameChange, GameChanges } from "../../types/changes";
import type { GameSnapshot } from "../../types/snapshot";
import { makeSnapshot } from "./fixtures";

// Synthetic server timeline: country 2 loses its final tile at five seconds.
// In finished mode country 1 also crosses the 60% threshold in the same version.
export function lifecycleSnapshot(startedAt: number, now: number, finishedMode: boolean): GameSnapshot {
    const snapshot = makeSnapshot(now, startedAt + 5000);
    const reached = now >= startedAt + 5000;
    const target = 18;
    const territory = new Set<number>([17]);
    if (finishedMode) {
        for (let i = 0; territory.size < 216; i++) {
            if (i !== target && i !== 342 && i !== 360) territory.add(i);
        }
    }
    snapshot.tiles = snapshot.tiles.map((tile, index) => ({
        ...tile, ownerCountryId: index === target ? (reached ? "1" : "2") : territory.has(index) ? "1" : index === 342 ? "3" : index === 360 ? "4" : null,
        timerEndsAt: index === target && !reached ? startedAt + 5000 : null,
        timerGeneration: index === target && reached ? 1 : 0,
        lastClickCountryId: index === target && !reached ? "1" : null,
    }));
    snapshot.countries = snapshot.countries.map((country) => ({ ...country,
        isAlive: country.countryId !== "2" || !reached,
        territoryCount: snapshot.tiles.filter((tile) => tile.ownerCountryId === country.countryId).length,
    }));
    snapshot.stateVersion = reached ? 2 : 1;
    snapshot.gameStatus = reached && finishedMode ? "ENDED" : "RUNNING";
    return snapshot;
}

export function lifecycleChanges(startedAt: number, now: number, finishedMode: boolean): GameChanges {
    const confirmedAt = startedAt + 5000;
    const changes: GameChange[] = now < confirmedAt ? [] : [
        { version: 2, eventId: "2-0", confirmedAt, type: "captured", payload: { cellId: "18-0", countryId: "1", prevCountry: "2", timerGeneration: 1 } },
        { version: 2, eventId: "2-1", confirmedAt, type: "fallen", payload: { countryId: "2", killer: "1" } },
    ];
    if (changes.length && finishedMode) changes.push({ version: 2, eventId: "2-2", confirmedAt, type: "game_end", payload: { countryId: "1" } });
    return { stateVersion: changes.length ? 2 : 1, serverTime: now, changes };
}

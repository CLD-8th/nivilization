import type { GameChange, GameChanges } from "../../types/changes";
import type { GameSnapshot } from "../../types/snapshot";

export const countries = [
    { countryId: "1", name: "위", isAlive: true, territoryCount: 1 },
    { countryId: "2", name: "촉", isAlive: true, territoryCount: 1 },
    { countryId: "3", name: "오", isAlive: true, territoryCount: 1 },
    { countryId: "4", name: "한", isAlive: true, territoryCount: 1 },
];

export function makeSnapshot(now: number, timerEndsAt: number): GameSnapshot {
    const owners: Record<number, string> = { 0: "1", 18: "2", 342: "3", 360: "4" };
    return {
        gameStatus: "RUNNING", stateVersion: 1, serverTime: now,
        gameSettings: { width: 19, height: 19, threshold: 0.6, initialTime: 10, maxTime: 30 },
        countries,
        tiles: Array.from({ length: 361 }, (_, i) => ({
            tileId: String(i + 1), x: i % 19, y: Math.floor(i / 19),
            ownerCountryId: owners[i] ?? null,
            timerEndsAt: i === 1 ? timerEndsAt : null,
            timerGeneration: i === 1 ? 1 : 0,
            lastClickCountryId: i === 1 ? "1" : null,
        })),
    };
}

// A deterministic timeline, independent from the production reducer.
export function mockChanges(startedAt: number, now: number): GameChanges {
    const timeline: GameChange[] = [
        { version: 2, eventId: "2-0", type: "click", confirmedAt: startedAt + 2000,
            payload: { cellId: "1-0", countryId: "1", timerEndsAt: startedAt + 8000, timerGeneration: 1 } },
        { version: 3, eventId: "3-0", type: "captured", confirmedAt: startedAt + 8000,
            payload: { cellId: "1-0", countryId: "1", timerGeneration: 2 } },
        { version: 4, eventId: "4-0", type: "click", confirmedAt: startedAt + 10000,
            payload: { cellId: "0-0", countryId: "1", timerEndsAt: startedAt + 13000, timerGeneration: 0 } },
        { version: 5, eventId: "5-0", type: "timer_end", confirmedAt: startedAt + 13000,
            payload: { cellId: "0-0", timerGeneration: 1 } },
    ];
    const events = timeline.filter((event) => event.confirmedAt <= now);
    return { stateVersion: events.at(-1)?.version ?? 1, serverTime: now, changes: events };
}

export function mockSnapshot(startedAt: number, now: number): GameSnapshot {
    const snapshot = makeSnapshot(now, startedAt + 6000);
    const { stateVersion } = mockChanges(startedAt, now);
    snapshot.stateVersion = stateVersion;
    if (stateVersion >= 2) snapshot.tiles[1].timerEndsAt = startedAt + 8000;
    if (stateVersion >= 3) {
        snapshot.tiles[1] = { ...snapshot.tiles[1], ownerCountryId: "1", timerEndsAt: null,
            timerGeneration: 2, lastClickCountryId: null };
        snapshot.countries = snapshot.countries.map((c) => c.countryId === "1" ? { ...c, territoryCount: 2 } : c);
    }
    if (stateVersion === 4) {
        snapshot.tiles[0] = { ...snapshot.tiles[0], timerEndsAt: startedAt + 13000, lastClickCountryId: "1" };
    }
    if (stateVersion >= 5) snapshot.tiles[0].timerGeneration = 1;
    return snapshot;
}

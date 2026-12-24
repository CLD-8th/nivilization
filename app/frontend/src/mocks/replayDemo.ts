import type { GameChange } from "../types/changes";
import type { GameSnapshot } from "../types/snapshot";
import type { ReplayData } from "../utils/replayEngine";

// Synthetic GAM-005-style events, not a recording or authoritative server rules.
export function makeReplayDemo(): ReplayData {
    const start = 1_800_000_000_000;
    const corners: Record<number, string> = { 0: "1", 18: "2", 342: "3", 360: "4" };
    const initialSnapshot: GameSnapshot = {
        gameStatus: "RUNNING", stateVersion: 1, serverTime: start,
        gameSettings: { width: 19, height: 19, threshold: 0.6, initialTime: 4, maxTime: 10 },
        countries: ["위나라", "촉나라", "오나라", "한나라"].map((name, i) => ({ countryId: String(i + 1), name, isAlive: true, territoryCount: 1 })),
        tiles: Array.from({ length: 361 }, (_, i) => ({ tileId: String(i + 1), x: i % 19, y: Math.floor(i / 19), ownerCountryId: corners[i] ?? null, timerEndsAt: null, timerGeneration: 0, lastClickCountryId: null })),
    };
    const events: GameChange[] = [];
    let version = initialSnapshot.stateVersion;
    type PayloadEvent = GameChange extends infer E ? E extends GameChange ? Omit<E, "version" | "eventId" | "confirmedAt"> : never : never;
    function emit(at: number, batch: PayloadEvent[]) {
        if (!batch.length) return;
        version++;
        batch.forEach((event, i) => events.push({ ...event, version, eventId: `${version}-${i}`, confirmedAt: start + at }));
    }
    emit(1000, [{ type: "click", payload: { cellId: "0-0", countryId: "1", timerEndsAt: start + 5000, timerGeneration: 0 } }]);
    emit(5000, [{ type: "timer_end", payload: { cellId: "0-0", timerGeneration: 1 } }]);
    let owned = 1;
    let at = 6000;
    // Connected diagonal waves from the upper-left corner, ending at 217/361.
    for (let wave = 1; owned < 217; wave++) {
        const batch: PayloadEvent[] = [];
        for (let y = 0; y < 19 && owned < 217; y++) {
            const x = wave - y;
            if (x < 0 || x >= 19 || (x === 18 && y === 0) || (x === 0 && y === 18) || (x === 18 && y === 18)) continue;
            batch.push({ type: "captured", payload: { cellId: `${x}-${y}`, countryId: "1", prevCountry: null, timerGeneration: 1 } });
            owned++;
        }
        emit(at, batch);
        if (wave === 2) {
            // A release and recapture exercise both ownership directions.
            emit(at + 250, [{ type: "released", payload: { cellId: "1-0", prevCountry: "1", timerGeneration: 2 } }]);
            emit(at + 500, [{ type: "captured", payload: { cellId: "1-0", countryId: "1", prevCountry: null, timerGeneration: 3 } }]);
        }
        if (wave === 18) {
            emit(at + 250, [{ type: "click", payload: { cellId: "18-0", countryId: "1", timerEndsAt: start + at + 4250, timerGeneration: 0 } }]);
            at += 4250;
            emit(at, [{ type: "captured", payload: { cellId: "18-0", countryId: "1", prevCountry: "2", timerGeneration: 1 } },
                { type: "fallen", payload: { countryId: "2", killer: "1" } }]);
            owned++;
        }
        if (owned >= 217) {
            // The synthetic final capture and game_end share a version.
            const last = events[events.length - 1];
            const sequence = events.filter((event) => event.version === last.version).length;
            events.push({ version: last.version, eventId: `${last.version}-${sequence}`, confirmedAt: last.confirmedAt, type: "game_end", payload: { countryId: "1" } });
            return { initialSnapshot, events, endAt: last.confirmedAt };
        }
        at += 1000;
    }
    throw new Error("리플레이 시연 생성 실패");
}

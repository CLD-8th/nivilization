import { parseChanges } from "../api/changes";
import { parseSnapshot } from "../api/snapshot";
import type { GameChange, GameChanges } from "../types/changes";
import type { GameSnapshot } from "../types/snapshot";
import { applyChanges } from "./applyChanges";
import { snapshotToBoard } from "./snapshotMapper";

// Internal adapter contract, not the REP-003 wire format.
export interface ReplayData {
    initialSnapshot: GameSnapshot;
    events: GameChange[];
    endAt: number;
}

export interface ReplayBatch {
    at: number;
    delta: GameChanges;
}

export interface ReplayScope {
    endAt: number;
    batchCount: number;
}

const CHECKPOINT_INTERVAL = 16;

export function createReplay(data: ReplayData) {
    // Copy once so playback does not share mutable input objects with the source.
    const initial = parseSnapshot({ data: structuredClone(data.initialSnapshot) });
    snapshotToBoard(initial);
    for (const country of initial.countries) {
        const count = initial.tiles.filter((tile) => tile.ownerCountryId === country.countryId).length;
        if (country.territoryCount !== count || (!country.isAlive && count !== 0)) throw new Error("초기 영토 수 불일치");
    }
    const startAt = initial.serverTime;
    const endAt = data.endAt;
    if (!Number.isSafeInteger(endAt) || endAt < startAt) throw new Error("리플레이 시간 범위 오류");
    const events = structuredClone(data.events);
    const validated = parseChanges({ data: {
        stateVersion: events.at(-1)?.version ?? initial.stateVersion,
        serverTime: endAt, changes: events,
    } }, initial.stateVersion);
    const batches: ReplayBatch[] = [];
    for (const event of validated.changes) {
        if (event.confirmedAt < startAt || event.confirmedAt > endAt) throw new Error("리플레이 이벤트 시간 범위 오류");
        const previous = batches.at(-1);
        if (previous?.delta.stateVersion === event.version) {
            // A version is atomic: no partial capture/fallen/game_end frame.
            previous.at = Math.max(previous.at, event.confirmedAt);
            previous.delta.serverTime = previous.at;
            previous.delta.changes.push(event);
        } else {
            batches.push({ at: event.confirmedAt, delta: { stateVersion: event.version, serverTime: event.confirmedAt, changes: [event] } });
        }
    }
    const checkpoints = new Map<number, GameSnapshot>([[0, initial]]);
    const eliminations = new Map<string, ReplayScope>();
    let snapshot = initial;
    let winnerCountryId: string | undefined;
    let previousAt = startAt;
    for (let i = 0; i < batches.length; i++) {
        const batch = batches[i];
        if (batch.at < previousAt) throw new Error("리플레이 이벤트 시간 순서 오류");
        if (winnerCountryId) throw new Error("게임 종료 후 이벤트가 존재합니다.");
        previousAt = batch.at;
        snapshot = applyChanges(snapshot, batch.delta);
        for (const event of batch.delta.changes) {
            if (event.type === "fallen") {
                if (eliminations.has(event.payload.countryId)) throw new Error("중복 멸망 이벤트");
                eliminations.set(event.payload.countryId, { endAt: batch.at, batchCount: i + 1 });
            }
            if (event.type === "game_end") {
                if (winnerCountryId) throw new Error("중복 게임 종료 이벤트");
                winnerCountryId = event.payload.countryId;
            }
        }
        if ((i + 1) % CHECKPOINT_INTERVAL === 0) checkpoints.set(i + 1, snapshot);
    }
    const full: ReplayScope = { endAt, batchCount: batches.length };
    function batchCountAt(at: number, scope: ReplayScope = full) {
        if (!Number.isFinite(at)) throw new Error("리플레이 탐색 시간 오류");
        const time = Math.max(startAt, Math.min(scope.endAt, at));
        let low = 0, high = scope.batchCount;
        while (low < high) {
            const mid = Math.floor((low + high) / 2);
            if (batches[mid].at <= time) low = mid + 1;
            else high = mid;
        }
        return low;
    }
    function snapshotAtBatch(count: number) {
        if (!Number.isInteger(count) || count < 0 || count > batches.length) throw new Error("리플레이 버전 범위 오류");
        const checkpoint = Math.floor(count / CHECKPOINT_INTERVAL) * CHECKPOINT_INTERVAL;
        let result = checkpoints.get(checkpoint)!;
        for (let i = checkpoint; i < count; i++) result = applyChanges(result, batches[i].delta);
        return result;
    }
    return { startAt, full, batches, eliminations, winnerCountryId, batchCountAt, snapshotAtBatch };
}

export type ReplayEngine = ReturnType<typeof createReplay>;

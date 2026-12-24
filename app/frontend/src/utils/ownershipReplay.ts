import type { ReplayHistoryEvent } from "../api/replay";
import type { GameResultData } from "../api/lifecycle";
import type { GameSnapshot } from "../types/snapshot";
import { SERVER_NATIONS, snapshotToBoard } from "./snapshotMapper";

// RDS history lacks atomic state versions and timers. Reconstruct only ownership,
// using a confirmed ended snapshot as the anchor, not mock IDs or assumed corners.
export function reconstructOwnership(final: GameSnapshot, events: readonly ReplayHistoryEvent[], result: GameResultData) {
    if (final.gameStatus !== "ENDED") throw new Error("종료된 게임판이 아직 없습니다.");
    const board = snapshotToBoard(final);
    const end = events.filter((event) => event.eventType === "game_end");
    if (end.length !== 1 || end[0].countryId !== result.winnerCountryId) throw new Error("종료 기록과 결과가 일치하지 않습니다.");
    const endIndex = events.indexOf(end[0]);
    const ids = new Set(final.countries.map((country) => country.countryId));
    if (result.countries.length !== ids.size || result.countries.some((country) => !ids.has(country.countryId))) throw new Error("국가 목록 불일치");
    const owners = new Map(final.tiles.map((tile) => [tile.tileId, tile.ownerCountryId]));
    for (const country of result.countries) {
        const count = final.tiles.filter((tile) => tile.ownerCountryId === country.countryId).length;
        if (count !== country.territoryCount || count !== final.countries.find((c) => c.countryId === country.countryId)?.territoryCount) throw new Error("최종 영토 수 불일치");
    }
    const histories = new Map<string, { index: number; owner: string | null }[]>();
    for (let i = events.length - 1; i >= 0; i--) {
        const event = events[i];
        if (event.eventType !== "captured" && event.eventType !== "released") continue;
        const tileId = event.tileId;
        const before = event.previousCountryId;
        const after = event.eventType === "captured" ? event.countryId : null;
        if (i > endIndex || !tileId || !owners.has(tileId) || owners.get(tileId) !== after ||
            (before !== null && !ids.has(before)) || (after !== null && !ids.has(after)) ||
            (event.eventType === "captured" && after === null) || (event.eventType === "released" && before === null)) {
            throw new Error("영토 변경 기록과 최종 게임판이 일치하지 않습니다.");
        }
        const history = histories.get(tileId) ?? [];
        history.push({ index: i, owner: after });
        histories.set(tileId, history);
        owners.set(tileId, before);
    }
    for (const history of histories.values()) history.reverse();
    return {
        boardAt(count: number) {
            return { ...board, tiles: board.tiles.map((tile) => {
                const history = histories.get(tile.id) ?? [];
                let lo = 0, hi = history.length;
                while (lo < hi) {
                    const mid = (lo + hi) >>> 1;
                    if (history[mid].index < count) lo = mid + 1;
                    else hi = mid;
                }
                const owner = lo === 0 ? owners.get(tile.id) : history[lo - 1].owner;
                return { ...tile, owner: owner == null ? "neutral" as const : SERVER_NATIONS[owner] };
            }) };
        },
    };
}

export type OwnershipReplay = ReturnType<typeof reconstructOwnership>;

import type { GameBoardData, NationOwner, TileOwner } from "../types/gameBoard";
import { TILE_OWNER_LABELS } from "../types/gameBoard";

export const MOCK_NATIONS = ["han", "wei", "shu", "wu"] as const;
export type TerritoryCounts = Record<TileOwner, number>;
export interface ReplayFrame {
    at: number;
    board: GameBoardData;
    message: string;
}
export interface EliminationRecord {
    nation: NationOwner;
    at: number;
    frameIndex: number;
    previousTerritory: number;
}
export interface MockLifecycle {
    startedAt: number;
    history: ReplayFrame[];
    eliminated: Partial<Record<NationOwner, EliminationRecord>>;
    winner?: NationOwner;
    endedAt?: number;
}

export function territoryCounts(board: GameBoardData): TerritoryCounts {
    const counts: TerritoryCounts = { han: 0, wei: 0, shu: 0, wu: 0, neutral: 0 };
    for (const tile of board.tiles) counts[tile.owner]++;
    return counts;
}

export function createLifecycle(board: GameBoardData, now: number): MockLifecycle {
    return { startedAt: now, history: [{ at: now, board, message: "게임 시작" }], eliminated: {} };
}

// 첫 점령 전인 0칸 국가는 생존 상태다. 영토가 1칸 이상에서 0칸으로 감소하면 멸망.
// 화면 시연용 승리 조건: 나머지 세 국가가 모두 멸망해야 한다.
// 실제 종료 점령률·판정은 서버 계약이 확정된 뒤 대체한다.
export function recordOwnership(lifecycle: MockLifecycle, board: GameBoardData, at: number, message: string): MockLifecycle {
    const last = lifecycle.history[lifecycle.history.length - 1];
    if (last.board === board || lifecycle.winner) return lifecycle;
    const before = territoryCounts(last.board);
    const counts = territoryCounts(board);
    const time = Math.max(at, last.at);
    const eliminated = { ...lifecycle.eliminated };
    const lost = MOCK_NATIONS.filter((nation) => before[nation] > 0 && counts[nation] === 0 && !eliminated[nation]);
    for (const nation of lost) {
        eliminated[nation] = { nation, at: time, frameIndex: lifecycle.history.length, previousTerritory: before[nation] };
    }
    const alive = MOCK_NATIONS.filter((nation) => counts[nation] > 0);
    const winner = alive.length === 1 && MOCK_NATIONS.every((nation) => nation === alive[0] || Boolean(eliminated[nation])) ? alive[0] : undefined;
    const suffix = [...lost.map((nation) => `${TILE_OWNER_LABELS[nation]} 멸망`), ...(winner ? [`${TILE_OWNER_LABELS[winner]} 승리`] : [])];
    return {
        ...lifecycle,
        eliminated,
        winner,
        endedAt: winner ? time : undefined,
        history: [...lifecycle.history, { at: time, board, message: [message, ...suffix].join(" · ") }],
    };
}

export function replayFrames(lifecycle: MockLifecycle, nation?: NationOwner): ReplayFrame[] {
    if (!nation) return lifecycle.history;
    const record = lifecycle.eliminated[nation];
    return record ? lifecycle.history.slice(0, record.frameIndex + 1) : [];
}

export function formatGameTime(ms: number) {
    const seconds = Math.max(0, Math.floor(ms / 1000));
    const h = Math.floor(seconds / 3600);
    const m = Math.floor(seconds / 60) % 60;
    return [h, m, seconds % 60].map((part) => String(part).padStart(2, "0")).join(":");
}

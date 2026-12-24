import type { GameBoardData, GameTileData, NationOwner, TileInteractionState } from "../types/gameBoard";
import { TILE_OWNER_LABELS } from "../types/gameBoard";
import { MOCK_GAME_BOARD } from "./gameBoard";
import { createLifecycle, MOCK_NATIONS, recordOwnership, territoryCounts } from "./mockLifecycle";
import type { MockLifecycle } from "./mockLifecycle";

// Mock 전용 시연값. 실제 공식·수치는 서버 계약으로 교체한다.
export const MOCK_CONTEST_MS = 8000;
export const MOCK_MAX_CONTEST_MS = 20000;
export const LOCAL_MOCK_PLAYER = "local-player";
export function simulatedPlayerId(nation: NationOwner, slot: number) {
    return `mock-${nation}-${slot}`;
}

// 연장량은 누적 배정 시간과 이번 경합의 참가자 수에 반비례한다.
// 총 배정 시간 상한은 경합 시작 후 20초이며 마지막 클릭은 상한에서도 갱신한다.
export function mockExtensionMs(allocatedMs: number, participantCount: number) {
    return Math.max(0, Math.min(MOCK_MAX_CONTEST_MS - allocatedMs,
        Math.floor(MOCK_CONTEST_MS * MOCK_CONTEST_MS / Math.max(MOCK_CONTEST_MS, allocatedMs) / Math.max(1, participantCount))));
}

interface MockContest {
    lastClick: NationOwner;
    endsAt: number;
    allocatedMs: number;
    players: readonly string[];
}

export interface MockGameState {
    board: GameBoardData;
    lifecycle: MockLifecycle;
    nation: NationOwner;
    locked: Partial<Record<string, readonly string[]>>;
    contests: Partial<Record<string, MockContest>>;
    now: number;
    message: string;
}

export function createMockGame(nation: NationOwner, now: number): MockGameState {
    return {
        board: MOCK_GAME_BOARD,
        lifecycle: createLifecycle(MOCK_GAME_BOARD, now),
        nation,
        locked: {},
        contests: {},
        now,
        message: "첫 점령: 원하는 빈 칸을 클릭하세요.",
    };
}

export function hasAdjacentTerritory(board: GameBoardData, tile: GameTileData, nation: NationOwner) {
    return board.tiles.some((other) => other.owner === nation &&
        Math.abs(other.row - tile.row) + Math.abs(other.col - tile.col) === 1);
}

export function getTileInteraction(state: MockGameState, tile: GameTileData, nation = state.nation, playerId = LOCAL_MOCK_PLAYER): TileInteractionState {
    const finished = Boolean(state.lifecycle.winner || state.lifecycle.eliminated[nation]);
    const locked = state.locked[tile.id]?.includes(playerId) ?? false;
    const hasTerritory = state.board.tiles.some((other) => other.owner === nation);
    const adjacent = hasAdjacentTerritory(state.board, tile, nation);
    const firstClaim = !hasTerritory && tile.owner === "neutral";
    const eligible = adjacent || firstClaim;
    const contest = state.contests[tile.id];
    return {
        canClick: !finished && !locked && eligible,
        isExpansionTarget: !finished && !locked && adjacent && tile.owner !== nation,
        reason: finished ? "게임 종료 또는 소속 국가 멸망" : locked ? "소유권 변경 전에는 다시 클릭할 수 없습니다." : firstClaim ? "첫 점령: 원하는 빈 칸 선택 가능" : !hasTerritory ? "첫 점령은 빈 칸에서만 가능합니다." : adjacent ? "클릭 가능" : "내 영토와 상하좌우로 인접하지 않습니다.",
        locked,
        remainingSeconds: contest ? Math.max(0, Math.ceil((contest.endsAt - state.now) / 1000)) : undefined,
        lastClick: contest?.lastClick,
        participantCount: contest?.players.length,
    };
}

function changeOwner(board: GameBoardData, id: string, owner: NationOwner): GameBoardData {
    return { ...board, tiles: board.tiles.map((tile) => tile.id === id ? { ...tile, owner } : tile) };
}

// 소유권 연속 유지 기간의 시작 프레임. 같은 시각에 획득한 경우에는
// 기록 순서, 이후 행·열 순서로 결정해 Mock 판정을 재현 가능하게 한다.
function acquiredFrame(lifecycle: MockLifecycle, id: string, owner: NationOwner) {
    let i = lifecycle.history.length - 1;
    while (i >= 0 && lifecycle.history[i].board.tiles.some((tile) => tile.id === id && tile.owner === owner)) i--;
    return i + 1;
}

export function removeDisconnectedTerritory(board: GameBoardData, nation: NationOwner, lifecycle: MockLifecycle): GameBoardData {
    const remaining = new Map(board.tiles.filter((tile) => tile.owner === nation).map((tile) => [`${tile.row},${tile.col}`, tile]));
    const groups: GameTileData[][] = [];
    while (remaining.size) {
        const seed = remaining.values().next().value!;
        const group = [seed];
        remaining.delete(`${seed.row},${seed.col}`);
        for (let i = 0; i < group.length; i++) {
            const { row, col } = group[i];
            for (const key of [`${row - 1},${col}`, `${row + 1},${col}`, `${row},${col - 1}`, `${row},${col + 1}`]) {
                const neighbor = remaining.get(key);
                if (neighbor) { group.push(neighbor); remaining.delete(key); }
            }
        }
        groups.push(group);
    }
    if (groups.length <= 1) return board;
    const ranked = groups.map((group) => ({ group, oldest: Math.min(...group.map((tile) => acquiredFrame(lifecycle, tile.id, nation))), first: Math.min(...group.map((tile) => tile.row * board.cols + tile.col)) }));
    ranked.sort((a, b) => b.group.length - a.group.length || a.oldest - b.oldest || a.first - b.first);
    const keep = new Set(ranked[0].group.map((tile) => tile.id));
    return { ...board, tiles: board.tiles.map((tile) => tile.owner === nation && !keep.has(tile.id) ? { ...tile, owner: "neutral" } : tile) };
}

// 서버를 모사하는 로컬 판정 함수. 만료 시 인접성을 다시 검사한다.
export function advanceMockGame(state: MockGameState, now: number): MockGameState {
    if (state.lifecycle.winner) return state;
    const active = Object.entries(state.contests);
    if (!active.length) return state;
    const next = { ...state, now, contests: { ...state.contests }, locked: { ...state.locked } };
    for (const [id, contest] of active.sort((a, b) => (a[1]?.endsAt ?? 0) - (b[1]?.endsAt ?? 0))) {
        if (next.lifecycle.winner) break;
        if (!contest || contest.endsAt > now || next.contests[id] !== contest) continue;
        delete next.contests[id];
        const tile = next.board.tiles.find((item) => item.id === id);
        if (next.lifecycle.eliminated[contest.lastClick] || !tile || !hasAdjacentTerritory(next.board, tile, contest.lastClick)) {
            next.message = "Mock 판정: 인접 조건 불충족으로 기존 소유권 유지";
            continue;
        }
        if (tile.owner !== contest.lastClick) {
            const before = next.board;
            const captured = changeOwner(before, id, contest.lastClick);
            next.board = tile.owner === "neutral" ? captured : removeDisconnectedTerritory(captured, tile.owner, next.lifecycle);
            let neutralized = 0;
            for (let i = 0; i < before.tiles.length; i++) {
                const old = before.tiles[i], changed = next.board.tiles[i];
                if (old.owner !== changed.owner) {
                    delete next.locked[old.id];
                    delete next.contests[old.id];
                    if (changed.owner === "neutral") neutralized++;
                }
            }
            next.message = `Mock 판정: ${TILE_OWNER_LABELS[contest.lastClick]} 점령 완료${neutralized ? ` · 분리 영토 ${neutralized}칸 미점령 전환` : ""}`;
            next.lifecycle = recordOwnership(next.lifecycle, next.board, contest.endsAt, next.message);
            for (const [key, pending] of Object.entries(next.contests)) {
                if (pending && next.lifecycle.eliminated[pending.lastClick]) delete next.contests[key];
            }
        } else {
            next.message = "Mock 판정: 기존 소유권 유지";
        }
    }
    if (next.lifecycle.winner) next.contests = {};
    return next;
}

export function clickMockTile(previous: MockGameState, id: string, now: number, nation = previous.nation, playerId = LOCAL_MOCK_PLAYER): MockGameState {
    const state = advanceMockGame(previous, now);
    const tile = state.board.tiles.find((item) => item.id === id);
    if (!tile) return state;
    const interaction = getTileInteraction(state, tile, nation, playerId);
    if (!interaction.canClick) return { ...state, message: interaction.reason };
    if (tile.owner === "neutral") {
        const board = changeOwner(state.board, id, nation);
        const first = !state.board.tiles.some((other) => other.owner === nation);
        const message = first ? `첫 점령: (${tile.row + 1}, ${tile.col + 1}) · 이제 인접 타일로 확장하세요.` : `Mock 판정: 미점령 타일 (${tile.row + 1}, ${tile.col + 1}) 점령`;
        const locked = { ...state.locked }, contests = { ...state.contests };
        delete locked[id]; delete contests[id];
        return { ...state, now, board, locked, contests, lifecycle: recordOwnership(state.lifecycle, board, now, message), message };
    }
    const active = state.contests[id];
    const players = [...(active?.players ?? []), playerId];
    const allocated = active?.allocatedMs ?? 0;
    const extension = active ? mockExtensionMs(allocated, players.length) : MOCK_CONTEST_MS;
    return {
        ...state,
        now,
        locked: { ...state.locked, [id]: [...(state.locked[id] ?? []), playerId] },
        contests: { ...state.contests, [id]: { lastClick: nation, endsAt: (active?.endsAt ?? now) + extension, allocatedMs: allocated + extension, players } },
        message: `Mock 클릭: ${TILE_OWNER_LABELS[nation]} (${tile.row + 1}, ${tile.col + 1}) ${active ? `연장 ${(extension / 1000).toFixed(2)}초` : "경합 시작"} · ${players.length}명 참여`,
    };
}

// 개발용 시연: 아직 첫 점령을 하지 않은 국가에 빈 타일 한 칸을 배치한다.
// 사용자가 직접 시연을 실행한 경우에만 호출된다. 실제 서버 규칙과 별개다.
export function simulateFirstClaim(previous: MockGameState, nation: NationOwner, now: number): MockGameState {
    const state = advanceMockGame(previous, now);
    if (state.lifecycle.winner || state.lifecycle.eliminated[nation]) return state;
    if (state.board.tiles.some((tile) => tile.owner === nation)) return state;
    const index = MOCK_NATIONS.indexOf(nation);
    const row = index < 2 ? Math.floor(state.board.rows / 4) : Math.floor(state.board.rows * 3 / 4);
    const col = index % 2 === 0 ? Math.floor(state.board.cols / 4) : Math.floor(state.board.cols * 3 / 4);
    const distance = (tile: GameTileData) => Math.abs(tile.row - row) + Math.abs(tile.col - col);
    const tile = state.board.tiles.filter((item) => item.owner === "neutral").sort((a, b) => distance(a) - distance(b))[0];
    if (!tile) return { ...state, message: "첫 점령 시연: 빈 칸이 없습니다." };
    const board = changeOwner(state.board, tile.id, nation);
    const message = `개발용 첫 점령 시연: ${TILE_OWNER_LABELS[nation]} (${tile.row + 1}, ${tile.col + 1})`;
    return { ...state, board, now, message, lifecycle: recordOwnership(state.lifecycle, board, now, message) };
}

// 개발자 시연: 선택한 국가의 남은 영토를 생존 국가에 이전한다.
// 실제 게임 규칙을 재현하는 기능이 아니다. 소유권 변경은 리플레이에 기록된다.
export function simulateElimination(previous: MockGameState, target: NationOwner, now: number, recipient?: NationOwner): MockGameState {
    const state = advanceMockGame(previous, now);
    if (state.lifecycle.winner || state.lifecycle.eliminated[target]) return state;
    const counts = territoryCounts(state.board);
    const other = recipient && recipient !== target && counts[recipient] > 0
        ? recipient : MOCK_NATIONS.find((nation) => nation !== target && counts[nation] > 0);
    if (counts[target] === 0) return { ...state, message: "멸망 시연 전에 대상 국가의 첫 점령을 진행하세요." };
    if (!other) return { ...state, message: "영토를 받을 다른 국가의 첫 점령을 진행하세요." };
    const board = { ...state.board, tiles: state.board.tiles.map((tile) => tile.owner === target ? { ...tile, owner: other } : tile) };
    const locked = { ...state.locked };
    const contests = { ...state.contests };
    for (const tile of state.board.tiles) {
        if (tile.owner === target) { delete locked[tile.id]; delete contests[tile.id]; }
        if (contests[tile.id]?.lastClick === target) delete contests[tile.id];
    }
    const message = `개발용 멸망 시연: ${TILE_OWNER_LABELS[target]}`;
    const lifecycle = recordOwnership(state.lifecycle, board, now, message);
    return { ...state, board, locked, contests: lifecycle.winner ? {} : contests, lifecycle, now, message };
}

export function simulateGameEnd(previous: MockGameState, winner: NationOwner, now: number): MockGameState {
    const state = advanceMockGame(previous, now);
    if (state.lifecycle.eliminated[winner] || state.lifecycle.winner) return state;
    const counts = territoryCounts(state.board);
    const unplaced = MOCK_NATIONS.filter((nation) => !state.lifecycle.eliminated[nation] && counts[nation] === 0);
    if (counts.neutral < unplaced.length) return { ...state, message: "게임 종료 시연: 미배치 국가를 점령시킬 빈 칸이 부족합니다." };
    // 종료 시연을 누른 경우에만 미배치 국가를 먼저 배치해 멸망 기록을 각각 남긴다.
    const seeded = unplaced.reduce((game, nation) => simulateFirstClaim(game, nation, now), state);
    return MOCK_NATIONS.filter((nation) => nation !== winner).reduce((game, nation, index) =>
        simulateElimination(game, nation, now + index, winner), seeded);
}

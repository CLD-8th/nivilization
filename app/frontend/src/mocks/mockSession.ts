import type { MockGameState } from "./gameInteraction";
import { advanceMockGame } from "./gameInteraction";
import type { NationOwner } from "../types/gameBoard";

// Mock 전용 메모리 세션: 화면 이동 동안 동일 전쟁을 유지한다.
// 새 Mock 시작 또는 브라우저 새로고침 시 기록은 초기화될 수 있다.
let current: MockGameState | undefined;
export function rememberMockGame(game: MockGameState) { current = game; }
export function readMockGame() { return current; }
export function resetMockGame() { current = undefined; }
export function resumeMockGame(nation: NationOwner, now: number): MockGameState | undefined {
    if (!current || current.lifecycle.winner || current.lifecycle.eliminated[nation]) return undefined;
    const game = advanceMockGame(current, now);
    return { ...game, nation, now, message: "기존 전쟁에 복귀했습니다." };
}

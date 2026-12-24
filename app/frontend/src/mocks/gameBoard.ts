import type { GameBoardData } from "../types/gameBoard";

export const BOARD_ROWS = 19;
export const BOARD_COLS = 19;

// 개발용 새 게임은 모든 타일이 미점령인 상태에서 시작한다.
export const MOCK_GAME_BOARD: GameBoardData = {
    rows: BOARD_ROWS,
    cols: BOARD_COLS,
    tiles: Array.from({ length: BOARD_ROWS * BOARD_COLS }, (_, index) => {
        const row = Math.floor(index / BOARD_COLS);
        const col = index % BOARD_COLS;

        return {
            id: `${row}-${col}`,
            row,
            col,
            owner: "neutral",
        };
    }),
};

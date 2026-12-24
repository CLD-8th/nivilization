import type { GameBoardData, NationOwner, TileInteractionState } from "../types/gameBoard";
import type { GameSnapshot } from "../types/snapshot";

export const SERVER_NATIONS: Readonly<Record<string, NationOwner>> = {
    "1": "wei", "2": "shu", "3": "wu", "4": "han",
};

function nation(id: string): NationOwner {
    const value = SERVER_NATIONS[id];
    if (!value) throw new Error(`지원하지 않는 국가 ID: ${id}`);
    return value;
}

export function snapshotToBoard(snapshot: GameSnapshot): GameBoardData {
    const { width, height } = snapshot.gameSettings;
    if (width !== 19 || height !== 19) {
        throw new Error(`지원하지 않는 게임판 크기: ${width} × ${height}`);
    }
    const ids = new Set<string>();
    const coordinates = new Set<string>();
    const countryIds = new Set(snapshot.countries.map((c) => c.countryId));
    for (const id of countryIds) nation(id);
    if (countryIds.size !== snapshot.countries.length || snapshot.tiles.length !== width * height) {
        throw new Error(`게임판 응답이 불완전합니다 (${snapshot.tiles.length}/${width * height}칸).`);
    }
    const tiles = snapshot.tiles.map((tile) => {
        const key = `${tile.y}-${tile.x}`;
        if (tile.x < 0 || tile.y < 0 || tile.x >= width || tile.y >= height ||
            ids.has(tile.tileId) || coordinates.has(key)) {
            throw new Error("타일 ID 또는 좌표가 잘못되었습니다.");
        }
        ids.add(tile.tileId);
        coordinates.add(key);
        for (const id of [tile.ownerCountryId, tile.lastClickCountryId]) {
            if (id !== null && !countryIds.has(id)) throw new Error(`등록되지 않은 국가 ID: ${id}`);
        }
        return { id: tile.tileId, row: tile.y, col: tile.x,
            owner: tile.ownerCountryId === null ? "neutral" as const : nation(tile.ownerCountryId) };
    });
    tiles.sort((a, b) => a.row - b.row || a.col - b.col);
    return { rows: height, cols: width, tiles };
}

export function snapshotToInteractions(snapshot: GameSnapshot, serverTime: number): Record<string, TileInteractionState> {
    const result: Record<string, TileInteractionState> = {};
    for (const tile of snapshot.tiles) {
        result[tile.tileId] = {
            canClick: false,
            isExpansionTarget: false,
            locked: false,
            reason: "서버 조회 전용 · 클릭 API 미연동",
            remainingSeconds: tile.timerEndsAt === null ? undefined : Math.max(0, Math.ceil((tile.timerEndsAt - serverTime) / 1000)),
            lastClick: tile.lastClickCountryId === null ? undefined : nation(tile.lastClickCountryId),
        };
    }
    return result;
}

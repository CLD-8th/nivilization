export type TileOwner = "han" | "wei" | "shu" | "wu" | "neutral";

// 화면 표시용 모델. 서버 countryId 및 스냅샷 응답 형식과는 별개다.
export interface GameTileData {
    id: string;
    row: number;
    col: number;
    owner: TileOwner;
}

export interface GameBoardData {
    rows: number;
    cols: number;
    tiles: GameTileData[];
}

export const TILE_OWNER_LABELS: Record<TileOwner, string> = {
    han: "한나라",
    wei: "위나라",
    shu: "촉나라",
    wu: "오나라",
    neutral: "미점령",
};

export type NationOwner = Exclude<TileOwner, "neutral">;

export interface TileInteractionState {
    canClick: boolean;
    isExpansionTarget: boolean;
    reason: string;
    locked: boolean;
    remainingSeconds?: number;
    lastClick?: NationOwner;
    participantCount?: number;
}

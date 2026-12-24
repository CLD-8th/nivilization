export interface SnapshotCountry {
    countryId: string;
    name: string;
    isAlive: boolean;
    territoryCount: number;
}

export interface SnapshotTile {
    tileId: string;
    x: number;
    y: number;
    ownerCountryId: string | null;
    timerEndsAt: number | null;
    timerGeneration: number;
    lastClickCountryId: string | null;
}

export interface GameSnapshot {
    gameStatus: string;
    stateVersion: number;
    serverTime: number;
    gameSettings: {
        width: number;
        height: number;
        threshold: number;
        initialTime: number;
        maxTime: number;
    };
    countries: SnapshotCountry[];
    tiles: SnapshotTile[];
}

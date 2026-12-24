import type { GameSnapshot, SnapshotTile } from "../types/snapshot";

export function clickEligibility(snapshot: GameSnapshot, tile: SnapshotTile, countryId: string, serverTime: number): string | undefined {
    if (snapshot.gameStatus !== "RUNNING") return "진행 중인 게임이 아닙니다.";
    if (!snapshot.countries.some((country) => country.countryId === countryId && country.isAlive)) return "생존 국가 선택이 필요합니다.";
    if (tile.timerEndsAt !== null && tile.timerEndsAt <= serverTime) return "서버의 판정을 기다리는 중입니다.";
    if (tile.ownerCountryId === countryId) return undefined;
    const adjacent = snapshot.tiles.some((other) => other.ownerCountryId === countryId &&
        Math.abs(other.x - tile.x) + Math.abs(other.y - tile.y) === 1);
    return adjacent ? undefined : "자국 영토와 인접하지 않은 칸입니다.";
}

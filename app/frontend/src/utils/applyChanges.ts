import type { GameChanges } from "../types/changes";
import type { GameSnapshot, SnapshotTile } from "../types/snapshot";

// Input is validated by parseChanges. Never mutate the last successful snapshot.
export function applyChanges(snapshot: GameSnapshot, delta: GameChanges): GameSnapshot {
    if (delta.changes.length === 0) {
        return { ...snapshot, serverTime: delta.serverTime, stateVersion: delta.stateVersion };
    }
    const tiles = snapshot.tiles.slice();
    const indices = new Map(tiles.map((tile, index) => [`${tile.x}-${tile.y}`, index]));
    const countries = new Map(snapshot.countries.map((country) => [country.countryId, country]));
    let gameStatus = snapshot.gameStatus;
    let ownershipChanged = false;
    let countriesChanged = false;

    function requireCountry(id: string) {
        const country = countries.get(id);
        if (!country) throw new Error(`등록되지 않은 국가 ID: ${id}`);
        return country;
    }
    function updateTile(cellId: string, generation: number, update: (tile: SnapshotTile) => SnapshotTile) {
        const index = indices.get(cellId);
        if (index === undefined) throw new Error(`등록되지 않은 좌표: ${cellId}`);
        const tile = tiles[index];
        if (generation < tile.timerGeneration) throw new Error(`이전 타이머 세대: ${cellId}`);
        tiles[index] = update(tile);
    }
    for (const event of delta.changes) {
        switch (event.type) {
            case "click": {
                const p = event.payload;
                requireCountry(p.countryId);
                updateTile(p.cellId, p.timerGeneration, (tile) => {
                    if (p.timerGeneration !== tile.timerGeneration) throw new Error("클릭 타이머 세대 불일치");
                    return { ...tile, timerEndsAt: p.timerEndsAt, lastClickCountryId: p.countryId };
                });
                break;
            }
            case "captured": {
                const p = event.payload;
                requireCountry(p.countryId);
                updateTile(p.cellId, p.timerGeneration, (tile) => {
                    if (tile.ownerCountryId !== (p.prevCountry ?? null)) throw new Error("이전 소유 국가 불일치");
                    return { ...tile, ownerCountryId: p.countryId, timerGeneration: p.timerGeneration, timerEndsAt: null, lastClickCountryId: null };
                });
                ownershipChanged = true;
                break;
            }
            case "released": {
                const p = event.payload;
                updateTile(p.cellId, p.timerGeneration, (tile) => {
                    if (tile.ownerCountryId !== p.prevCountry) throw new Error("해제 대상 소유 국가 불일치");
                    return { ...tile, ownerCountryId: null, timerGeneration: p.timerGeneration, timerEndsAt: null, lastClickCountryId: null };
                });
                ownershipChanged = true;
                break;
            }
            case "fallen": {
                const p = event.payload;
                requireCountry(p.killer);
                const country = requireCountry(p.countryId);
                countries.set(p.countryId, { ...country, isAlive: false });
                countriesChanged = true;
                break;
            }
            case "timer_end": {
                const p = event.payload;
                updateTile(p.cellId, p.timerGeneration, (tile) => {
                    if (p.timerGeneration <= tile.timerGeneration) throw new Error("종료 타이머 세대 불일치");
                    return { ...tile, timerGeneration: p.timerGeneration, timerEndsAt: null, lastClickCountryId: null };
                });
                break;
            }
            case "game_end":
                requireCountry(event.payload.countryId);
                gameStatus = "ENDED";
                break;
        }
    }
    if (ownershipChanged || countriesChanged) {
        const counts = new Map<string, number>();
        for (const tile of tiles) {
            if (tile.ownerCountryId !== null) counts.set(tile.ownerCountryId, (counts.get(tile.ownerCountryId) ?? 0) + 1);
        }
        for (const [id, country] of countries) {
            const territoryCount = counts.get(id) ?? 0;
            if (!country.isAlive && territoryCount !== 0) throw new Error("멸망 국가의 영토가 남아 있습니다.");
            if (country.territoryCount !== territoryCount) countries.set(id, { ...country, territoryCount });
        }
    }
    return {
        ...snapshot, gameStatus, stateVersion: delta.stateVersion, serverTime: delta.serverTime,
        countries: ownershipChanged || countriesChanged ? [...countries.values()] : snapshot.countries,
        tiles,
    };
}

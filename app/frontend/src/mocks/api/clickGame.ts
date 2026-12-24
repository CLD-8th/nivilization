import type { GameChange, GameChanges } from "../../types/changes";
import type { GameSnapshot } from "../../types/snapshot";
import type { ClickReceipt } from "../../api/click";
import { makeSnapshot } from "./fixtures";

type Result = { data: ClickReceipt; replay: boolean } | { status: number; code: string };

// Test server for click scenarios only; independent from the production reducer.
// Simplifies timer extension and adjudication; does not simulate connectivity or multiplayer.
export class MockClickGame {
    private readonly state: GameSnapshot;
    private readonly events: GameChange[] = [];
    private readonly clicked = new Set<string>();
    private readonly receipts = new Map<string, { tileId: string; generation: number; countryId: string; data: ClickReceipt }>();

    private outcome: { winnerCountryId: string; endedAt: number } | undefined;

    constructor(now: number, nearVictory = false) {
        this.state = makeSnapshot(now, now);
        this.state.tiles[1] = { ...this.state.tiles[1], timerEndsAt: null, timerGeneration: 0, lastClickCountryId: null };
        if (nearVictory) {
            // Leave (1, 0) neutral and keep the other countries' initial territories.
            const needed = Math.ceil(this.state.tiles.length * this.state.gameSettings.threshold) - 1;
            let owned = this.state.tiles.filter((tile) => tile.ownerCountryId === "1").length;
            for (const tile of this.state.tiles) {
                if (owned >= needed) break;
                if (tile.ownerCountryId !== null || (tile.x === 1 && tile.y === 0)) continue;
                tile.ownerCountryId = "1";
                owned += 1;
            }
            for (const tile of this.state.tiles) {
                tile.timerEndsAt = null;
                tile.lastClickCountryId = null;
            }
            this.updateTerritoryCounts();
        }
    }

    private updateTerritoryCounts() {
        this.state.countries = this.state.countries.map((country) => ({ ...country, territoryCount: this.state.tiles.filter((tile) => tile.ownerCountryId === country.countryId).length }));
    }

    getOutcome() {
        return this.outcome;
    }

    private tick(now: number) {
        this.state.serverTime = now;
        if (this.state.gameStatus === "ENDED") return;
        // Adjudicate overdue timers in expiration order, not board traversal order.
        const due = this.state.tiles.filter((tile) => tile.timerEndsAt !== null && tile.timerEndsAt <= now)
            .sort((a, b) => (a.timerEndsAt ?? 0) - (b.timerEndsAt ?? 0));
        for (const tile of due) {
            if (tile.timerEndsAt === null || tile.timerEndsAt > now) continue;
            const prev = tile.ownerCountryId;
            const next = tile.lastClickCountryId;
            const cellId = `${tile.x}-${tile.y}`;
            const version = ++this.state.stateVersion;
            const eventId = `${version}-0`;
            const confirmedAt = tile.timerEndsAt;
            tile.timerGeneration += 1;
            tile.timerEndsAt = null;
            tile.lastClickCountryId = null;
            if (next !== null && prev !== next) {
                tile.ownerCountryId = next;
                this.events.push({ version, eventId, confirmedAt, type: "captured", payload: { cellId, countryId: next, prevCountry: prev, timerGeneration: tile.timerGeneration } });
                this.updateTerritoryCounts();
                const winner = this.state.countries.find((country) => country.countryId === next);
                if (winner && winner.territoryCount / this.state.tiles.length >= this.state.gameSettings.threshold) {
                    this.state.gameStatus = "ENDED";
                    this.outcome = { winnerCountryId: next, endedAt: confirmedAt };
                    this.events.push({ version, eventId: `${version}-1`, confirmedAt, type: "game_end", payload: { countryId: next } });
                    break;
                }
            } else {
                this.events.push({ version, eventId, confirmedAt, type: "timer_end", payload: { cellId, timerGeneration: tile.timerGeneration } });
            }
        }
    }

    snapshot(now: number): GameSnapshot {
        this.tick(now);
        return structuredClone(this.state);
    }

    changes(now: number): GameChanges {
        this.tick(now);
        return { stateVersion: this.state.stateVersion, serverTime: now, changes: this.events.slice() };
    }

    click(tileId: string, countryId: string, generation: number, key: string, now: number): Result {
        this.tick(now);
        const previous = this.receipts.get(key);
        if (previous && now - previous.data.acceptedAt <= 60_000) {
            if (previous.tileId !== tileId || previous.generation !== generation || previous.countryId !== countryId) return { status: 409, code: "IDEMPOTENCY_KEY_REUSED" };
            return { data: previous.data, replay: true };
        }
        if (this.state.gameStatus === "ENDED") return { status: 409, code: "GAME_ALREADY_FINISHED" };
        const tile = this.state.tiles.find((t) => t.tileId === tileId);
        if (!tile) return { status: 404, code: "TILE_NOT_FOUND" };
        if (generation !== tile.timerGeneration) return { status: 409, code: "STALE_TIMER_GENERATION" };
        if (tile.ownerCountryId !== countryId && !this.state.tiles.some((t) => t.ownerCountryId === countryId && Math.abs(t.x - tile.x) + Math.abs(t.y - tile.y) === 1)) return { status: 409, code: "CELL_NOT_ADJACENT" };
        const clickKey = `${tileId}:${generation}:${countryId}`;
        if (this.clicked.has(clickKey)) return { status: 409, code: "CELL_ALREADY_CLICKED" };
        this.clicked.add(clickKey);
        tile.timerEndsAt = now + 10_000;
        tile.lastClickCountryId = countryId;
        const version = ++this.state.stateVersion;
        const data: ClickReceipt = { code: "ACCEPTED", acceptedAt: now, timerEndsAt: tile.timerEndsAt, timerGeneration: generation, stateVersion: version };
        this.receipts.set(key, { tileId, generation, countryId, data });
        this.events.push({ version, eventId: `${version}-0`, confirmedAt: now, type: "click", payload: { cellId: `${tile.x}-${tile.y}`, countryId, timerEndsAt: tile.timerEndsAt, timerGeneration: generation } });
        return { data, replay: false };
    }
}

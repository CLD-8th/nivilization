import { readApiError } from "./ApiError";
import type { GameSnapshot } from "../types/snapshot";

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}
function number(value: unknown): value is number {
    return typeof value === "number" && Number.isFinite(value);
}
function integer(value: unknown): value is number {
    return number(value) && Number.isSafeInteger(value) && value >= 0;
}
function id(value: unknown): value is string {
    return typeof value === "string" && /^[0-9]+$/.test(value);
}

export function parseSnapshot(body: unknown): GameSnapshot {
    const data = record(body) ? body.data : undefined;
    if (!record(data) || !record(data.gameSettings) ||
        typeof data.gameStatus !== "string" || !integer(data.stateVersion) ||
        !integer(data.serverTime) || !Array.isArray(data.countries) || !Array.isArray(data.tiles)) {
        throw new Error("게임 스냅샷 응답 형식이 올바르지 않습니다.");
    }
    const s = data.gameSettings;
    if (!integer(s.width) || !integer(s.height) || s.width === 0 || s.height === 0 ||
        !number(s.threshold) || !number(s.initialTime) || !number(s.maxTime)) {
        throw new Error("게임판 설정이 올바르지 않습니다.");
    }
    if (!data.countries.every((c: unknown) => record(c) && id(c.countryId) &&
        typeof c.name === "string" && typeof c.isAlive === "boolean" && integer(c.territoryCount))) {
        throw new Error("국가 데이터 형식이 올바르지 않습니다.");
    }
    if (!data.tiles.every((t: unknown) => record(t) && id(t.tileId) && integer(t.x) && integer(t.y) &&
        (t.ownerCountryId === null || id(t.ownerCountryId)) &&
        (t.timerEndsAt === null || integer(t.timerEndsAt)) && integer(t.timerGeneration) &&
        (t.lastClickCountryId === null || id(t.lastClickCountryId)))) {
        throw new Error("타일 데이터 형식이 올바르지 않습니다.");
    }
    return data as unknown as GameSnapshot;
}

export async function getGameSnapshot(gameId: string, signal: AbortSignal): Promise<GameSnapshot> {
    const response = await fetch(`/api/v1/games/${encodeURIComponent(gameId)}/snapshot`, {
        credentials: "same-origin",
        headers: { Accept: "application/json" },
        cache: "no-store",
        signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
    });
    if (!response.ok) {
        throw await readApiError(response, "게임 상태 조회 실패");
    }
    const body: unknown = await response.json();
    return parseSnapshot(body);
}

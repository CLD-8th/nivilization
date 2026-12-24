import { readApiError } from "./ApiError";
import type { GameChange, GameChanges } from "../types/changes";

export class ChangesResyncError extends Error {
    constructor(message: string) {
        super(message);
        this.name = "ChangesResyncError";
    }
}

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}
function integer(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}
function id(value: unknown): value is string {
    return typeof value === "string" && /^[0-9]+$/.test(value);
}
function cell(value: unknown): value is string {
    return typeof value === "string" && /^(0|[1-9][0-9]*)-(0|[1-9][0-9]*)$/.test(value);
}

function validEvent(value: unknown): value is GameChange {
    if (!record(value) || !integer(value.version) || typeof value.eventId !== "string" ||
        !integer(value.confirmedAt) || !record(value.payload)) return false;
    const p = value.payload;
    const tile = cell(p.cellId) && integer(p.timerGeneration);
    switch (value.type) {
        case "click": return tile && id(p.countryId) && integer(p.timerEndsAt);
        case "captured": return tile && id(p.countryId) && (p.prevCountry === undefined || p.prevCountry === null || id(p.prevCountry));
        case "released": return tile && id(p.prevCountry);
        case "fallen": return id(p.countryId) && id(p.killer);
        case "timer_end": return tile;
        case "game_end": return id(p.countryId);
        default: return false;
    }
}

export function parseChanges(body: unknown, sinceVersion: number): GameChanges {
    const data = record(body) ? body.data : undefined;
    if (!integer(sinceVersion) || !record(data) || !integer(data.stateVersion) ||
        !integer(data.serverTime) || !Array.isArray(data.changes) || data.stateVersion < sinceVersion) {
        throw new ChangesResyncError("변경분 응답 형식 또는 버전이 올바르지 않습니다.");
    }
    let version = sinceVersion;
    let sequence = -1;
    for (const event of data.changes as unknown[]) {
        if (!validEvent(event)) throw new ChangesResyncError("지원하지 않는 변경 이벤트입니다.");
        if (event.version === version + 1) {
            version = event.version;
            sequence = 0;
        } else if (event.version === version && version > sinceVersion) {
            sequence += 1;
        } else {
            throw new ChangesResyncError("변경 이벤트 버전이 연속적이지 않습니다.");
        }
        if (event.eventId !== `${version}-${sequence}`) {
            throw new ChangesResyncError("변경 이벤트가 중복되거나 순서가 올바르지 않습니다.");
        }
    }
    if (version !== data.stateVersion) throw new ChangesResyncError("변경 이벤트가 누락되었습니다.");
    return data as unknown as GameChanges;
}

export async function getGameChanges(gameId: string, sinceVersion: number, signal: AbortSignal): Promise<GameChanges> {
    const query = new URLSearchParams({ sinceVersion: String(sinceVersion) });
    const response = await fetch(`/api/v1/games/${encodeURIComponent(gameId)}/changes?${query}`, {
        credentials: "same-origin",
        headers: { Accept: "application/json" },
        cache: "no-store",
        signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
    });
    if (!response.ok) {
        const error = await readApiError(response, "게임 변경분 조회 실패");

        if (error.status === 409 && error.code === "SNAPSHOT_REQUIRED") {
            throw new ChangesResyncError("서버에서 전체 스냅샷 재조회를 요청했습니다.");
        }

        throw error;
    }
    const body: unknown = await response.json().catch((error: unknown) => {
        if (!(error instanceof SyntaxError)) {
            throw error;
        }

        throw new ChangesResyncError("변경분 JSON을 읽을 수 없습니다.");
    });
    return parseChanges(body, sinceVersion);
}

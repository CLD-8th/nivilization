export interface EliminationData {
    countryId: string;
    eliminatedAt: number;
    killerCountryId: string;
    cause: string;
    replayRange: { from: number; to: number };
}

export interface ResultCountry {
    countryId: string;
    name: string;
    territoryCount: number;
    territoryRatio: number;
}

export interface GameResultData {
    winnerCountryId: string;
    endedAt: number;
    countries: ResultCountry[];
}

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}
function positiveId(value: unknown): string | undefined {
    if (typeof value === "number" && Number.isSafeInteger(value) && value > 0) return String(value);
    if (typeof value === "string" && /^[1-9][0-9]*$/.test(value)) return value;
    return undefined;
}
function nonnegativeInt(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}
function timestamp(value: unknown): value is number {
    return nonnegativeInt(value) && value <= 8_640_000_000_000_000;
}
function payload(body: unknown): Record<string, unknown> {
    if (!record(body) || !record(body.data)) throw new Error("서버 응답 형식이 올바르지 않습니다.");
    return body.data;
}

export function parseElimination(body: unknown, expectedCountryId: string): EliminationData {
    const data = payload(body);
    const countryId = positiveId(data.countryId);
    const killerCountryId = positiveId(data.killerCountryId);
    const range = data.replayRange;
    if (!countryId || countryId !== expectedCountryId || !killerCountryId ||
        !timestamp(data.eliminatedAt) || typeof data.cause !== "string" || !record(range) ||
        !timestamp(range.from) || !timestamp(range.to) || range.from > range.to || range.to !== data.eliminatedAt) {
        throw new Error("국가 멸망 정보 형식이 올바르지 않습니다.");
    }
    return { countryId, killerCountryId, eliminatedAt: data.eliminatedAt, cause: data.cause,
        replayRange: { from: range.from, to: range.to } };
}

export function parseGameResult(body: unknown): GameResultData {
    const data = payload(body);
    const winnerCountryId = positiveId(data.winnerCountryId);
    if (!winnerCountryId || !timestamp(data.endedAt) || !Array.isArray(data.countries)) {
        throw new Error("게임 결과 형식이 올바르지 않습니다.");
    }
    const ids = new Set<string>();
    const countries = data.countries.map((value: unknown): ResultCountry => {
        if (!record(value)) throw new Error("국가 결과 형식 오류");
        const countryId = positiveId(value.countryId);
        if (!countryId || ids.has(countryId) || typeof value.name !== "string" ||
            !nonnegativeInt(value.territoryCount) || typeof value.territoryRatio !== "number" ||
            !Number.isFinite(value.territoryRatio) || value.territoryRatio < 0 || value.territoryRatio > 1) {
            throw new Error("국가 결과 형식 오류");
        }
        ids.add(countryId);
        return { countryId, name: value.name, territoryCount: value.territoryCount, territoryRatio: value.territoryRatio };
    });
    if (!ids.has(winnerCountryId)) throw new Error("승리 국가 정보가 없습니다.");
    return { winnerCountryId, endedAt: data.endedAt, countries };
}

async function getJson(path: string, signal: AbortSignal): Promise<unknown> {
    const response = await fetch(path, {
        credentials: "same-origin", headers: { Accept: "application/json" }, cache: "no-store",
        signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
    });
    if (!response.ok) {
        const requestId = response.headers.get("X-Request-Id");
        throw new Error(`정보 조회 실패 (HTTP ${response.status})${requestId ? ` · 요청 ID: ${requestId}` : ""}`);
    }
    return response.json() as Promise<unknown>;
}

export async function getElimination(gameId: string, countryId: string, signal: AbortSignal): Promise<EliminationData> {
    return parseElimination(await getJson(`/api/v1/games/${encodeURIComponent(gameId)}/countries/${encodeURIComponent(countryId)}/elimination`, signal), countryId);
}

export async function getGameResult(gameId: string, signal: AbortSignal): Promise<GameResultData> {
    return parseGameResult(await getJson(`/api/v1/games/${encodeURIComponent(gameId)}/result`, signal));
}

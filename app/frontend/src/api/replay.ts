// REP-003 as implemented in merged backend REP-003. This is an event-history client,
// the server does not expose initial state or versions.
export type ReplayQuery =
    | { scope: "full"; from?: number; to?: number }
    | { scope: "elimination"; countryId: string; from: number; to: number };

export interface ReplayHistoryEvent {
    eventId: string;
    eventType: string;
    eventAt: number;
    tileId: string | null;
    userId: string | null;
    countryId: string | null;
    previousCountryId: string | null;
    killerCountryId: string | null;
}

export type ReplayHistory =
    | { status: "PROCESSING" }
    | { status: "READY"; events: ReplayHistoryEvent[] };

export class ReplayApiError extends Error {
    readonly status: number;
    readonly code: string;

    constructor(status: number, code: string, message: string) {
        super(message);
        this.name = "ReplayError";
        this.status = status;
        this.code = code;
    }
}

const MAX_PAGE_EVENTS = 1_000;

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}
function positiveId(value: unknown): value is string {
    return typeof value === "string" && /^[1-9][0-9]*$/.test(value);
}
function nullableId(value: unknown): value is string | null {
    return value === null || positiveId(value);
}
function epoch(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}
function invalidResponse(): never {
    throw new Error("리플레이 서버 응답 형식이 올바르지 않습니다.");
}
export function parseEvent(value: unknown): ReplayHistoryEvent {
    if (!isRecord(value) || !positiveId(value.eventId) ||
        typeof value.eventType !== "string" || !value.eventType.trim() || !epoch(value.eventAt) ||
        !nullableId(value.tileId) || !nullableId(value.userId) || !nullableId(value.countryId) ||
        !nullableId(value.previousCountryId) || !nullableId(value.killerCountryId)) invalidResponse();
    return {
        eventId: value.eventId, eventType: value.eventType, eventAt: value.eventAt,
        tileId: value.tileId, userId: value.userId, countryId: value.countryId,
        previousCountryId: value.previousCountryId, killerCountryId: value.killerCountryId,
    };
}

// Cursors remain opaque and every page uses exactly the same query parameters.
// Preserve the server's ordering, including distinct records within one millisecond.
export async function getReplayHistory(gameId: string, query: ReplayQuery, signal: AbortSignal): Promise<ReplayHistory> {
    if (!positiveId(gameId) || (query.scope !== "full" && query.scope !== "elimination") ||
        (query.from !== undefined && !epoch(query.from)) || (query.to !== undefined && !epoch(query.to)) ||
        (query.from !== undefined && query.to !== undefined && query.from > query.to) ||
        (query.scope === "elimination" && (!positiveId(query.countryId) || !epoch(query.from) || !epoch(query.to)))) {
        throw new Error("리플레이 조회 조건이 올바르지 않습니다.");
    }
    const params = new URLSearchParams({ scope: query.scope });
    if (query.scope === "elimination") params.set("countryId", query.countryId);
    if (query.from !== undefined) params.set("from", String(query.from));
    if (query.to !== undefined) params.set("to", String(query.to));
    const events: ReplayHistoryEvent[] = [];
    const ids = new Set<string>();
    const cursors = new Set<string>();
    for (;;) {
        const requestSignal = AbortSignal.any([signal, AbortSignal.timeout(30_000)]);
        const response = await fetch(`/api/v1/games/${encodeURIComponent(gameId)}/replay?${params}`, {
            credentials: "same-origin", cache: "no-store", headers: { Accept: "application/json" }, signal: requestSignal,
        });
        const body: unknown = await response.json().catch((error: unknown) => {
            if (requestSignal.aborted) throw error;
            return null;
        });
        if (!response.ok) {
            const error = isRecord(body) && isRecord(body.error) ? body.error : undefined;
            throw new ReplayApiError(response.status, typeof error?.code === "string" ? error.code : "REPLAY_REQUEST_FAILED",
                typeof error?.message === "string" ? error.message : `리플레이 조회 실패 (HTTP ${response.status})`);
        }
        if (!isRecord(body) || !isRecord(body.data)) invalidResponse();
        const data = body.data;
        // 서버는 같은 version의 이벤트를 페이지 경계에서 자르지 않으므로 한 페이지가 100건을 넘을 수 있다(관측 최대 134건).
        if (!Array.isArray(data.events) || data.events.length > MAX_PAGE_EVENTS) invalidResponse();
        if (data.status === "PROCESSING") {
            if (data.events.length !== 0 || data.nextCursor !== null) invalidResponse();
            return { status: "PROCESSING" }; // discard any partial history
        }
        if (data.status !== "READY" || (data.nextCursor !== null &&
            (typeof data.nextCursor !== "string" || !data.nextCursor.trim() || data.nextCursor.length > 512))) invalidResponse();
        for (const raw of data.events) {
            const event = parseEvent(raw);
            if (ids.has(event.eventId) || (events.length > 0 && event.eventAt < events[events.length - 1].eventAt)) invalidResponse();
            if (events.length >= 200_000) throw new Error("리플레이 기록이 브라우저 재생 한도를 초과했습니다.");
            ids.add(event.eventId);
            events.push(event);
        }
        if (data.nextCursor === null) return { status: "READY", events };
        if (data.events.length === 0 || cursors.has(data.nextCursor)) invalidResponse();
        cursors.add(data.nextCursor);
        params.set("cursor", data.nextCursor);
    }
}

// 서버가 S3에 저장해 둔 기록 파일의 내려받기 주소. 아직 없거나 조회에 실패하면 null이다(화면이 직접 만든 파일로 대신한다).
export async function getReplayFileUrl(gameId: string): Promise<string | null> {
    if (!positiveId(gameId)) return null;
    try {
        const response = await fetch(`/api/v1/games/${encodeURIComponent(gameId)}/replay/file`, {
            credentials: "same-origin", cache: "no-store", headers: { Accept: "application/json" },
            signal: AbortSignal.timeout(10_000),
        });
        if (!response.ok) return null;
        const body: unknown = await response.json();
        const url = isRecord(body) && isRecord(body.data) ? body.data.url : undefined;
        return typeof url === "string" && url.startsWith("https://") ? url : null;
    } catch {
        return null;
    }
}

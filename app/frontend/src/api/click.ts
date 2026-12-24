export interface ClickReceipt {
    code: "ACCEPTED";
    acceptedAt: number;
    timerEndsAt: number;
    timerGeneration: number;
    stateVersion: number;
}

export class ClickError extends Error {
    readonly code: string;
    readonly uncertain: boolean;
    constructor(code: string, uncertain: boolean, message: string) {
        super(message);
        this.name = "ClickError";
        this.code = code;
        this.uncertain = uncertain;
    }
}

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}
function integer(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

export async function clickTile(gameId: string, tileId: string, timerGeneration: number, key: string, signal: AbortSignal): Promise<ClickReceipt> {
    const response = await fetch(`/api/v1/games/${encodeURIComponent(gameId)}/tiles/${encodeURIComponent(tileId)}/click`, {
        method: "POST",
        credentials: "same-origin",
        headers: { Accept: "application/json", "Content-Type": "application/json", "Idempotency-Key": key },
        body: JSON.stringify({ timerGeneration }),
        signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
    });
    const body: unknown = await response.json().catch(() => undefined);
    if (!response.ok) {
        const error = record(body) && record(body.error) ? body.error : undefined;
        const code = typeof error?.code === "string" ? error.code : `HTTP_${response.status}`;
        const uncertain = response.status >= 500 || response.status === 408 || !error;
        throw new ClickError(code, uncertain, `클릭 요청 실패 (HTTP ${response.status} · ${code})`);
    }
    const data = record(body) ? body.data : undefined;
    if (!record(data) || data.code !== "ACCEPTED" || !integer(data.acceptedAt) ||
        !integer(data.timerEndsAt) || !integer(data.timerGeneration) || !integer(data.stateVersion) ||
        data.timerGeneration !== timerGeneration) {
        throw new ClickError("INVALID_RESPONSE", true, "클릭 승인 응답 형식이 올바르지 않습니다.");
    }
    return data as unknown as ClickReceipt;
}

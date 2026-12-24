export class ApiError extends Error {
    readonly status: number;
    readonly code: string | undefined;
    readonly requestId: string | undefined;
    readonly retryAfterMs: number | undefined;

    constructor(
        message: string,
        status: number,
        code?: string,
        requestId?: string,
        retryAfterMs?: number
    ) {
        super(message);
        this.name = "ApiError";
        this.status = status;
        this.code = code;
        this.requestId = requestId;
        this.retryAfterMs = retryAfterMs;
    }
}

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" &&
        value !== null &&
        !Array.isArray(value);
}

function parseRetryAfter(value: string | null): number | undefined {
    if (!value) return undefined;

    if (/^\d+$/.test(value.trim())) {
        const ms = Number(value) * 1000;
        return Number.isFinite(ms) ? ms : undefined;
    }

    const time = Date.parse(value);
    return Number.isFinite(time)
        ? Math.max(0, time - Date.now())
        : undefined;
}

export async function readApiError(
    response: Response,
    label: string
): Promise<ApiError> {
    const body: unknown = await response.json().catch(() => undefined);
    const error = record(body) && record(body.error)
        ? body.error
        : undefined;

    const code = typeof error?.code === "string"
        ? error.code
        : undefined;

    const requestId = response.headers.get("X-Request-Id") ?? undefined;

    return new ApiError(
        `${label} (HTTP ${response.status})${requestId ? ` · 요청 ID: ${requestId}` : ""}`,
        response.status,
        code,
        requestId,
        parseRetryAfter(response.headers.get("Retry-After"))
    );
}

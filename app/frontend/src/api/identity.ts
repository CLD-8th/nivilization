import type { IdentityData } from "../types/identity";

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function id(value: unknown): value is string {
    return typeof value === "string" && /^[1-9][0-9]*$/.test(value);
}

export function parseIdentity(body: unknown): IdentityData {
    const data = record(body) ? body.data : undefined;
    if (!record(data) || !id(data.userId) || !(data.gameId === null || id(data.gameId)) ||
        !(data.countryId === null || id(data.countryId)) ||
        !(data.gameStatus === null || typeof data.gameStatus === "string") ||
        !(data.countryStatus === null || typeof data.countryStatus === "string") ||
        (data.gameId === null && (data.gameStatus !== null || data.countryId !== null || data.countryStatus !== null)) ||
        (data.gameId !== null && data.gameStatus === null) ||
        ((data.countryId === null) !== (data.countryStatus === null))) {
        throw new Error("올바르지 않은 사용자 식별 응답입니다.");
    }
    return { userId: data.userId, gameId: data.gameId, gameStatus: data.gameStatus,
        countryId: data.countryId, countryStatus: data.countryStatus };
}

async function requestIdentity(): Promise<Response> {
    return fetch("/api/v1/identity", {
        method: "POST", credentials: "same-origin", headers: { Accept: "application/json" },
        cache: "no-store", signal: AbortSignal.timeout(10000),
    });
}

async function resolveIdentity(): Promise<IdentityData> {
    let response = await requestIdentity();
    if (response.status === 401) {
        // GAM-001 clears the invalid HttpOnly cookie. Retry only once, after the response.
        const body: unknown = await response.json().catch(() => null);
        if (record(body) && record(body.error) && body.error.code === "IDENTITY_INVALID") {
            response = await requestIdentity();
        }
    }
    if (!response.ok) throw new Error(`사용자 식별 요청 실패 (HTTP ${response.status})`);
    return parseIdentity(await response.json());
}

// StrictMode and simultaneous consumers share only the in-flight request, never cached identity.
let pending: Promise<IdentityData> | undefined;
export function identifyUser(): Promise<IdentityData> {
    pending ??= resolveIdentity().finally(() => { pending = undefined; });
    return pending;
}

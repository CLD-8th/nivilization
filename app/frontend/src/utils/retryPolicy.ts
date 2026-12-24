export const BASE_RETRY_MS = 3000;
export const MAX_RETRY_MS = 12000;
export const POLL_INTERVAL_MS = 1000;
export const POLL_JITTER_MS = 100;

export function getRetryDelay(
    failureCount: number,
    retryAfterMs = 0
): number {
    const exponent = Math.min(
        2,
        Math.max(0, failureCount - 1)
    );

    const base = Math.min(
        9000,
        BASE_RETRY_MS * 2 ** exponent
    );

    const jittered = Math.round(
        base * (1 + Math.random() / 3)
    );

    return Math.min(
        2147483647,
        Math.max(
            Math.min(MAX_RETRY_MS, jittered),
            retryAfterMs
        )
    );
}

export function getPollInterval(): number {
    return Math.round(
        POLL_INTERVAL_MS +
        (Math.random() * 2 - 1) * POLL_JITTER_MS
    );
}

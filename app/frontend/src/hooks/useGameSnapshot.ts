import { useCallback, useEffect, useRef, useState } from "react";
import { getGameSnapshot } from "../api/snapshot";
import { ApiError } from "../api/ApiError";
import { getRetryDelay, getPollInterval } from "../utils/retryPolicy";
import { ChangesResyncError, getGameChanges } from "../api/changes";
import { applyChanges } from "../utils/applyChanges";
import { snapshotToBoard } from "../utils/snapshotMapper";
import type { GameBoardData } from "../types/gameBoard";
import type { GameSnapshot } from "../types/snapshot";
import type { GameConnectionStatus } from "../types/connection";

interface RecoveryMetrics {
    lastConfirmedToFailureMs?: number;
    recoveryMs: number;
}

interface SnapshotState {
    gameId: string;
    snapshot?: GameSnapshot;
    board?: GameBoardData;
    receivedAt?: number;
    lastConfirmedAt?: number;
    connectionStatus: GameConnectionStatus;
    error?: string;
    recoveryMetrics?: RecoveryMetrics;
}

type Committed = Pick<SnapshotState, "snapshot" | "board" | "receivedAt" | "lastConfirmedAt"> & {
    snapshot: GameSnapshot;
    board: GameBoardData;
    receivedAt: number;
    lastConfirmedAt: number;
};

interface PollControl {
    gameId: string;
    requestSnapshot: () => void;
    requestChanges: () => void;
    canInteract: (snapshot: GameSnapshot | undefined) => boolean;
}

export function useGameSnapshot(gameId: string) {
    const [state, setState] = useState<SnapshotState>();
    const [clock, setClock] = useState(0);
    const control = useRef<PollControl | null>(null);

    useEffect(() => {
        if (!gameId) return;
        let disposed = false;
        let online = navigator.onLine;
        let inputAllowed = false;
        let next: ReturnType<typeof setTimeout> | undefined;
        let active: AbortController | undefined;
        let committed: Committed | undefined;
        let needsSnapshot = true;
        let failureCount = 0;
        let retryNotBefore = 0;
        let refreshQueued = false;
        let outage: { detectedAt: number; lastConfirmedToFailureMs?: number } | undefined;
        let recoveryMetrics: RecoveryMetrics | undefined;
        const ticker = setInterval(() => setClock(performance.now()), 250);

        function markInterruption(requireSnapshot = false) {
            inputAllowed = false;
            if (requireSnapshot || !committed) {
                needsSnapshot = true;
            }
            if (!outage) {
                const now = performance.now();
                outage = { detectedAt: now, lastConfirmedToFailureMs: committed ? Math.max(0, now - committed.receivedAt) : undefined };
            }
        }

        function publish(connectionStatus: GameConnectionStatus, error?: string) {
            if (!disposed) setState({ gameId, ...committed, connectionStatus, error, recoveryMetrics });
        }

        function cancelTimer() {
            if (next !== undefined) clearTimeout(next);
            next = undefined;
        }

        function schedule(wait: number) {
            cancelTimer();
            if (disposed || !online || active) return;
            const delay = Math.max(
                wait,
                retryNotBefore - performance.now(),
                0
            );

            next = setTimeout(() => {
                next = undefined;
                void poll();
            }, delay);
        }

        async function fullSnapshot(signal: AbortSignal) {
            const snapshot = await getGameSnapshot(gameId, signal);
            return { snapshot, board: snapshotToBoard(snapshot) };
        }

        async function poll() {
            if (disposed || active) return;
            if (!online || !navigator.onLine) { onOffline(); return; }
            const controller = new AbortController();
            active = controller;
            refreshQueued = false;
            let readSnapshot = false;
            const started = performance.now();
            let wait = 1000;
            try {
                let candidate: { snapshot: GameSnapshot; board: GameBoardData };
                if (needsSnapshot || !committed) {
                    inputAllowed = false;
                    publish("recovering", "최신 게임 상태를 조회하고 있습니다.");
                    readSnapshot = true;
                    candidate = await fullSnapshot(controller.signal);
                } else {
                    try {
                        const delta = await getGameChanges(gameId, committed.snapshot.stateVersion, controller.signal);
                        if (controller.signal.aborted) return;
                        try {
                            const snapshot = applyChanges(committed.snapshot, delta);
                            const board = snapshot.tiles === committed.snapshot.tiles ? committed.board : snapshotToBoard(snapshot);
                            candidate = { snapshot, board };
                        } catch (error) {
                            throw new ChangesResyncError(error instanceof Error ? error.message : "변경분 적용 실패");
                        }
                    } catch (error) {
                        if (controller.signal.aborted || !(error instanceof ChangesResyncError)) throw error;
                        markInterruption(true);
                        publish("recovering", error.message);
                        readSnapshot = true;
                        candidate = await fullSnapshot(controller.signal);
                    }
                }
                // Discard responses from a canceled or offline request, even if fetch completed.
                if (disposed || controller.signal.aborted) return;
                if (!navigator.onLine) { onOffline(); return; }
                if (needsSnapshot && !readSnapshot) {
                    wait = 0;
                    return;
                }

                const receivedAt = performance.now();
                // Publish version and board together, only after validating the entire response.
                committed = { ...candidate, receivedAt, lastConfirmedAt: Date.now() };
                needsSnapshot = false;
                failureCount = 0;
                retryNotBefore = 0;

                if (refreshQueued) {
                    inputAllowed = false;
                    publish("recovering", "최신 변경분을 다시 확인하고 있습니다.");
                    setClock(receivedAt);
                    wait = 0;
                    return;
                }
                if (outage) {
                    recoveryMetrics = { lastConfirmedToFailureMs: outage.lastConfirmedToFailureMs,
                        recoveryMs: Math.max(0, receivedAt - outage.detectedAt) };
                    if (import.meta.env.DEV) console.info("[connection-recovery]", recoveryMetrics);
                    outage = undefined;
                }
                publish("normal");
                setClock(receivedAt);
                inputAllowed = true;
                wait = Math.max(0, getPollInterval() - (receivedAt - started));
            } catch (error) {
                if (disposed || controller.signal.aborted) return;
                if (!navigator.onLine) { onOffline(); return; }
                markInterruption();
                const message = error instanceof Error ? error.message : "게임 상태 조회 실패";
                publish("disconnected", message);
                failureCount += 1;

                const retryAfterMs = error instanceof ApiError
                    ? error.retryAfterMs ?? 0
                    : 0;

                wait = getRetryDelay(failureCount, retryAfterMs);
                retryNotBefore = performance.now() + wait;

                if (import.meta.env.DEV) {
                    console.info("[sync-retry]", {
                        kind: needsSnapshot ? "snapshot" : "changes",
                        failureCount,
                        retryAfterMs: wait
                    });
                }
            } finally {
                active = undefined;
                // Online/manual recovery waits for the canceled poll to settle before starting a new one.
                if (!disposed && online) schedule(controller.signal.aborted ? 0 : wait);
            }
        }

        function onOffline() {
            online = false;
            markInterruption(true);
            cancelTimer();
            active?.abort();
            publish("disconnected", "인터넷 연결이 끊겼습니다. 온라인으로 돌아오면 자동으로 동기화합니다.");
        }

        function requestSync(forceSnapshot: boolean) {
            if (disposed) return;
            if (!navigator.onLine) { onOffline(); return; }

            online = true;
            markInterruption(forceSnapshot);

            // Preserve the scheduled backoff and server Retry-After.
            if (failureCount > 0 && next !== undefined) return;

            publish("recovering", "게임 상태를 다시 동기화하고 있습니다.");

            if (active) {
                // A click rejection may have arrived after the active read started.
                // Merge refresh requests into one follow-up read.
                refreshQueued = true;
                return;
            }

            schedule(0);
        }

        function requestSnapshot() {
            requestSync(true);
        }

        function requestChanges() {
            requestSync(false);
        }

        const currentControl: PollControl = { gameId, requestSnapshot, requestChanges,
            canInteract: (snapshot) => !disposed && online && navigator.onLine && inputAllowed && snapshot === committed?.snapshot };
        control.current = currentControl;
        window.addEventListener("offline", onOffline);
        window.addEventListener("online", requestSnapshot);
        if (online) schedule(0);
        else {
            // Keep the initial state update asynchronous, including in StrictMode.
            next = setTimeout(() => { next = undefined; if (!disposed && !online) onOffline(); }, 0);
        }
        return () => {
            disposed = true;
            inputAllowed = false;
            active?.abort();
            cancelTimer();
            clearInterval(ticker);
            window.removeEventListener("offline", onOffline);
            window.removeEventListener("online", requestSnapshot);
            if (control.current === currentControl) control.current = null;
        };
    }, [gameId]);

    const current = state?.gameId === gameId ? state : undefined;
    const connectionStatus = current?.connectionStatus ?? "recovering";
    const serverTime = current?.snapshot && current.receivedAt !== undefined
        ? current.snapshot.serverTime + (connectionStatus === "normal" ? Math.max(0, clock - current.receivedAt) : 0)
        : undefined;
    const requestSnapshot = useCallback(() => {
        if (control.current?.gameId === gameId) control.current.requestSnapshot();
    }, [gameId]);
    const requestChanges = useCallback(() => {
        if (control.current?.gameId === gameId) control.current.requestChanges();
    }, [gameId]);
    const canInteract = useCallback((snapshot: GameSnapshot | undefined) => control.current?.gameId === gameId && control.current.canInteract(snapshot), [gameId]);
    return { ...current, serverTime, connectionStatus, requestSnapshot, requestChanges, canInteract };
}

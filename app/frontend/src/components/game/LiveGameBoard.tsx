import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import GameBoard from "./GameBoard";
import type { useGameSnapshot } from "../../hooks/useGameSnapshot";
import { snapshotToInteractions } from "../../utils/snapshotMapper";
import { clickEligibility } from "../../utils/clickEligibility";
import { clickTile, ClickError } from "../../api/click";
import { TILE_OWNER_LABELS, type GameBoardData } from "../../types/gameBoard";
import { CONNECTION_LABELS } from "../../types/connection";
import "./LiveGameBoard.css";

// Visual placeholder only: these IDs and colors are never sent to the server.
const PLACEHOLDER: GameBoardData = {
    rows: 19, cols: 19,
    tiles: Array.from({ length: 361 }, (_, i) => ({
        id: `placeholder-${i}`, row: Math.floor(i / 19), col: i % 19, owner: "neutral",
    })),
};

type Attempt = { generation: number; key: string; retryUntil: number; status: "pending" | "accepted" | "uncertain"; version?: number; retryDeadline: number };
const MESSAGES: Record<string, string> = {
    IDENTITY_REQUIRED: "다시 접속해 주세요.", IDENTITY_INVALID: "사용자 식별 정보가 유효하지 않습니다.",
    STATE_WRITE_FORBIDDEN: "현재 서버에서는 클릭할 수 없습니다.", GAME_NOT_FOUND: "게임이 존재하지 않습니다.",
    TILE_NOT_FOUND: "타일이 존재하지 않습니다.", GAME_NOT_STARTED: "게임 시작 전입니다.",
    GAME_ALREADY_FINISHED: "게임이 종료되었습니다.", NO_COUNTRY_MEMBERSHIP: "먼저 국가를 선택하세요.",
    COUNTRY_NOT_ALIVE: "이미 멸망한 국가입니다.", CELL_NOT_ADJACENT: "인접하지 않은 칸입니다.",
    STALE_TIMER_GENERATION: "타일 상태가 변경되어 다시 동기화합니다.",
    CLICK_AFTER_TIMER_EXPIRED: "타이머 판정이 진행 중입니다.", CELL_ALREADY_CLICKED: "이번 경합에서 이미 클릭했습니다.",
    IDEMPOTENCY_KEY_REUSED: "클릭 요청 키 충돌이 발생했습니다.", INVALID_REQUEST: "클릭 요청 형식 오류입니다.",
};
const CHANGES_RESYNC = new Set([
    "STALE_TIMER_GENERATION",
    "CLICK_AFTER_TIMER_EXPIRED",
    "CELL_NOT_ADJACENT",
    "COUNTRY_NOT_ALIVE",
    "GAME_ALREADY_FINISHED"
]);

const SNAPSHOT_RESYNC = new Set([
    "TILE_NOT_FOUND",
    "GAME_NOT_FOUND"
]);

function newKey(): string {
    if (typeof crypto.randomUUID === "function") return crypto.randomUUID();
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

export default function LiveGameBoard({ gameId, countryId, gameState, inspectEnabled = true }: { gameId: string; countryId: string; gameState: ReturnType<typeof useGameSnapshot>; inspectEnabled?: boolean }) {
    const { snapshot, board, serverTime, error, connectionStatus, lastConfirmedAt, recoveryMetrics, requestSnapshot, requestChanges, canInteract } = gameState;
    const attempts = useRef(new Map<string, Attempt>());
    const [visibleAttempts, setVisibleAttempts] = useState<ReadonlyMap<string, Attempt>>(new Map());
    const [notice, setNotice] = useState("");
    const [inspected, setInspected] = useState<{ id: string; left: number; top?: number; bottom?: number }>();
    useEffect(() => {
        const clear = () => setInspected(undefined);
        window.addEventListener("resize", clear);
        return () => window.removeEventListener("resize", clear);
    }, []);
    const [sessionBlocked, setSessionBlocked] = useState(false);
    const controllerRef = useRef<AbortController | null>(null);
    useEffect(() => {
        const controller = new AbortController();
        controllerRef.current = controller;
        return () => controller.abort();
    }, []);

    const ready = Boolean(gameId && snapshot && board && serverTime !== undefined);
    const blocked = !ready || connectionStatus !== "normal" || Boolean(error);
    const heading = !gameId ? "게임 정보 없음" : connectionStatus === "disconnected" ? "게임 상태 연결 장애" : "게임 상태 동기화 중";
    const message = !gameId ? "다시 접속해 주세요." : error ? error : "서버의 초기 상태를 기다리고 있습니다.";
    const interactions = snapshot && serverTime !== undefined ? snapshotToInteractions(snapshot, serverTime) : undefined;
    if (interactions && snapshot && serverTime !== undefined) {
        for (const tile of snapshot.tiles) {
            const state = interactions[tile.tileId];
            const reason = blocked || sessionBlocked ? "현재 클릭할 수 없습니다." : clickEligibility(snapshot, tile, countryId, serverTime);
            const attempt = visibleAttempts.get(tile.tileId);
            const current = attempt?.generation === tile.timerGeneration ? attempt : undefined;
            const waiting = current?.status === "pending" || current?.status === "accepted";
            const expired = current?.status === "uncertain" && serverTime >= current.retryUntil;
            state.canClick = !reason && !waiting && !expired;
            state.isExpansionTarget = state.canClick && tile.ownerCountryId !== countryId;
            state.locked = Boolean(waiting || expired);
            state.reason = reason ?? (current?.status === "pending" ? "클릭 요청 중" : current?.status === "accepted" ?
                (current.version !== undefined && snapshot.stateVersion < current.version ? "서버 변경분 대기 중" : "이번 경합에서 이미 클릭함") :
                expired ? "재시도 기한 만료 · 다음 경합까지 대기" : current?.status === "uncertain" ? "같은 요청 키로 재시도" :
                tile.ownerCountryId === countryId ? "방어 가능" : "인접 칸 클릭 가능");
        }
    }

    const inspectedTile = inspectEnabled && !blocked && inspected ? board?.tiles.find((tile) => tile.id === inspected.id) : undefined;
    const inspectedState = inspectedTile ? interactions?.[inspectedTile.id] : undefined;

    function inspect(id: string, anchor: HTMLElement) {
        const rect = anchor.getBoundingClientRect();
        const fitsBelow = rect.top + 240 < window.innerHeight;
        setInspected({ id, left: rect.right + 8, top: fitsBelow ? rect.top : undefined, bottom: fitsBelow ? undefined : Math.max(8, window.innerHeight - rect.bottom) });
    }

    function publish(tileId: string, attempt?: Attempt) {
        if (attempt) attempts.current.set(tileId, attempt);
        else attempts.current.delete(tileId);
        setVisibleAttempts(new Map(attempts.current));
    }

    async function handleClick(tileId: string) {
        const controller = controllerRef.current;
        if (!controller || controller.signal.aborted || blocked || !canInteract(snapshot) || sessionBlocked || !snapshot || serverTime === undefined) return;
        const tile = snapshot.tiles.find((item) => item.tileId === tileId);
        if (!tile || clickEligibility(snapshot, tile, countryId, serverTime)) return;
        const previous = attempts.current.get(tileId);
        const same = previous?.generation === tile.timerGeneration ? previous : undefined;
        if (same && (same.status !== "uncertain" || (serverTime >= same.retryUntil || performance.now() >= same.retryDeadline))) return;
        if (!same && !globalThis.crypto?.getRandomValues) {
            setNotice("안전한 클릭 요청 키를 생성할 수 없습니다.");
            return;
        }
        const attempt: Attempt = same ? { ...same, status: "pending" } : {
            generation: tile.timerGeneration, key: newKey(), retryUntil: serverTime + 50_000, retryDeadline: performance.now() + 50_000, status: "pending",
        };
        // Synchronous ref guard also blocks two clicks before React re-renders.
        publish(tileId, attempt);
        setNotice("클릭 요청 중입니다.");
        try {
            const receipt = await clickTile(gameId, tileId, attempt.generation, attempt.key, controller.signal);
            if (controller.signal.aborted || attempts.current.get(tileId)?.key !== attempt.key) return;
            // Never merge POST stateVersion or timer into the polling cursor. GAM-005 owns the state.
            publish(tileId, { ...attempt, status: "accepted", version: receipt.stateVersion });
            setNotice("클릭 승인 · 서버 변경분을 기다립니다.");
        } catch (err) {
            if (controller.signal.aborted || attempts.current.get(tileId)?.key !== attempt.key) return;
            if (!(err instanceof ClickError) || err.uncertain) {
                publish(tileId, { ...attempt, status: "uncertain" });
                setNotice("클릭 결과를 확인할 수 없습니다. 같은 칸을 다시 누르면 같은 요청 키로 재시도합니다.");
                return;
            }
            if (err.code === "CELL_ALREADY_CLICKED") publish(tileId, { ...attempt, status: "accepted" });
            else publish(tileId);
            if (SNAPSHOT_RESYNC.has(err.code)) {
                requestSnapshot();
            } else if (CHANGES_RESYNC.has(err.code)) {
                requestChanges();
            }
            if (["IDENTITY_REQUIRED", "IDENTITY_INVALID", "NO_COUNTRY_MEMBERSHIP", "STATE_WRITE_FORBIDDEN"].includes(err.code)) setSessionBlocked(true);
            setNotice(MESSAGES[err.code] ?? err.message);
        }
    }

    return (
        <>
            <div className="game-board-frame live-board-frame">
                <div className="live-board-map" aria-hidden={blocked ? true : undefined} inert={blocked}>
                    <GameBoard board={board ?? PLACEHOLDER} interactions={interactions} onTileClick={ready && !blocked ? (id) => { void handleClick(id); } : undefined}
                        onInspect={inspectEnabled ? inspect : undefined} onInspectEnd={() => setInspected(undefined)} />
                </div>
                {blocked && (
                    <div className="live-board-overlay">
                        <div className="live-board-panel" role="status" aria-live="polite">
                            <h2>{heading}</h2>
                            <p>{message}</p>
                            <p>{ready ? "마지막 정상 수신 상태입니다. 조작할 수 없습니다." : "격자는 화면 틀일 뿐 실제 영토 상태가 아닙니다."}</p>
                            {lastConfirmedAt !== undefined && <p>마지막 확인: {new Date(lastConfirmedAt).toLocaleTimeString("ko-KR")}</p>}
                            {gameId && <p>최신 상태 확인에 성공한 뒤 조작을 재개합니다.</p>}
                            {gameId && connectionStatus === "disconnected" && <button type="button" className="live-board-retry" onClick={requestChanges}>다시 연결</button>}
                            <Link to="/">처음으로</Link>
                        </div>
                    </div>
                )}
                {inspected && inspectedTile && inspectedState && (
                    <aside role="tooltip" className="game-tile-tooltip live-tile-tooltip" style={{ left: `clamp(8px, ${inspected.left}px, calc(100vw - 250px))`, top: inspected.top, bottom: inspected.bottom }}>
                        <h3>R{inspectedTile.row + 1} C{inspectedTile.col + 1} · {TILE_OWNER_LABELS[inspectedTile.owner]}</h3>
                        <dl><div><dt>소유 국가</dt><dd>{TILE_OWNER_LABELS[inspectedTile.owner]}</dd></div>
                            <div><dt>남은 시간</dt><dd>{inspectedState.remainingSeconds === undefined ? "—" : inspectedState.remainingSeconds === 0 ? "판정 대기" : `${inspectedState.remainingSeconds}초`}</dd></div>
                            <div><dt>마지막 클릭</dt><dd>{inspectedState.lastClick ? TILE_OWNER_LABELS[inspectedState.lastClick] : "—"}</dd></div>
                            <div><dt>클릭</dt><dd className={inspectedState.canClick ? "game-tip-available" : "game-tip-unavailable"}>{inspectedState.canClick ? "가능" : "불가"}</dd></div></dl>
                        <p>{inspectedState.reason}</p>
                    </aside>
                )}
            </div>
            {ready && !blocked && snapshot && (
                <p className="live-board-status" role="status" aria-live="polite">{CONNECTION_LABELS[connectionStatus]} · {snapshot.gameStatus === "RUNNING" ? "게임 진행 중" : snapshot.gameStatus === "READY" ? "게임 시작 전" : "게임 상태 확인"}{import.meta.env.DEV && ` · v${snapshot.stateVersion}`}{import.meta.env.DEV && recoveryMetrics && ` · 차단~복구 ${(recoveryMetrics.recoveryMs / 1000).toFixed(2)}초`}{notice ? ` · ${notice}` : ""}{sessionBlocked && <> · <Link to="/">다시 접속</Link></>}</p>
            )}
        </>
    );
}

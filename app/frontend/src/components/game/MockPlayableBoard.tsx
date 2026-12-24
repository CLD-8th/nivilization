import { useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import type { NationOwner } from "../../types/gameBoard";
import { advanceMockGame, clickMockTile, createMockGame, getTileInteraction, simulateElimination, simulateFirstClaim, simulateGameEnd, simulatedPlayerId } from "../../mocks/gameInteraction";
import type { MockGameState } from "../../mocks/gameInteraction";
import { rememberMockGame } from "../../mocks/mockSession";
import { isConnectionBlocked } from "../../types/connection";
import type { GameConnectionStatus } from "../../types/connection";
import ConnectionOverlay from "../overlays/ConnectionOverlay";
import EliminationOverlay from "../overlays/EliminationOverlay";
import GameBoard from "./GameBoard";
import GameMenu from "./GameMenu";
import TileTooltip from "./TileTooltip";

interface MockPlayableBoardProps {
    nation: NationOwner;
    initialGame?: MockGameState;
    menuOpen: boolean;
    rulesOpen: boolean;
    connectionStatus: GameConnectionStatus;
    onConnectionChange: (status: GameConnectionStatus) => void;
    onCloseMenu: () => void;
    onOpenRules: () => void;
}

// 이 컴포넌트는 개발용 Mock 경로에서만 마운트된다.
function MockPlayableBoard({ nation, initialGame, menuOpen, rulesOpen, connectionStatus, onConnectionChange, onCloseMenu, onOpenRules }: MockPlayableBoardProps) {
    const navigate = useNavigate();
    const [game, setGame] = useState(() => initialGame ?? createMockGame(nation, Date.now()));
    // game은 Mock 서버의 최신 상태, snapshot은 장애 직전 화면에 보인 상태다.
    const [snapshot, setSnapshot] = useState<{ game: MockGameState; confirmedAt: number } | null>(null);
    const blocked = isConnectionBlocked(connectionStatus);
    const displayedGame = blocked && snapshot ? snapshot.game : game;
    const startedAt = game.lifecycle.startedAt;
    const elimination = game.lifecycle.eliminated[nation];
    const winner = game.lifecycle.winner;

    useEffect(() => {
        rememberMockGame(game);
        if (!blocked && game.lifecycle.winner) navigate("/result?mock=true", { replace: true });
    }, [game, navigate, blocked]);
    const [inspected, setInspected] = useState<{ id: string; anchor: HTMLElement } | null>(null);
    const hoverTimer = useRef<number | null>(null);
    const hasContest = Object.keys(game.contests).length > 0;

    useEffect(() => {
        if (!hasContest) return;
        const timer = window.setInterval(() => {
            const now = Date.now();
            setGame((previous) => advanceMockGame(previous, now));
        }, 200);
        return () => window.clearInterval(timer);
    }, [hasContest]);

    useEffect(() => {
        if (connectionStatus !== "recovering") return;
        // 화면 전환을 보여주기 위한 Mock 동기화. 실제 장애 복구 소요 시간과 무관하다.
        const timer = window.setTimeout(() => {
            const now = Date.now();
            setGame((previous) => advanceMockGame(previous, now));
            setSnapshot(null);
            onConnectionChange("normal");
        }, 1200);
        return () => window.clearTimeout(timer);
    }, [connectionStatus, onConnectionChange]);

    const interactions = useMemo(() => Object.fromEntries(displayedGame.board.tiles.map((tile) => {
        const interaction = getTileInteraction(displayedGame, tile);
        return [tile.id, blocked ? { ...interaction, canClick: false, isExpansionTarget: false, reason: "마지막 확인 상태 · 연결 복구 후 입력 가능" } : interaction];
    })), [displayedGame, blocked]);
    const inspectedTile = inspected ? displayedGame.board.tiles.find((tile) => tile.id === inspected.id) : undefined;

    useEffect(() => () => {
        if (hoverTimer.current !== null) window.clearTimeout(hoverTimer.current);
    }, []);

    function clearInspection() {
        if (hoverTimer.current !== null) window.clearTimeout(hoverTimer.current);
        hoverTimer.current = null;
        setInspected(null);
    }

    function inspect(id: string, anchor: HTMLElement, immediate: boolean) {
        if (blocked) return;
        clearInspection();
        if (immediate) setInspected({ id, anchor });
        else hoverTimer.current = window.setTimeout(() => setInspected({ id, anchor }), 200);
    }

    function simulateConnection(status: "delayed" | "disconnected") {
        if (blocked || elimination || winner) return;
        clearInspection();
        onCloseMenu();
        if (status === "disconnected") setSnapshot({ game, confirmedAt: Date.now() });
        onConnectionChange(status);
    }

    function handleClick(id: string) {
        if (blocked) return;
        const now = Date.now();
        setGame((previous) => clickMockTile(previous, id, now));
    }

    return (
        <>
            <div className="connection-board" inert={blocked}><GameBoard board={displayedGame.board} interactions={interactions} onTileClick={handleClick} onInspect={inspect} onInspectEnd={clearInspection} /></div>
            {!blocked && menuOpen && !elimination && !winner && <GameMenu game={game} onSimulateClick={(target, slot, id) => { clearInspection(); const now = Date.now(); setGame((previous) => clickMockTile(previous, id, now, target, simulatedPlayerId(target, slot))); }} board={game.board} startedAt={startedAt} lifecycle={game.lifecycle} nation={nation} onClose={onCloseMenu} onOpenRules={() => { clearInspection(); onOpenRules(); }} onSimulateFirstClaim={(target) => { clearInspection(); const now = Date.now(); setGame((previous) => simulateFirstClaim(previous, target, now)); }} onSimulateElimination={(target) => { clearInspection(); const now = Date.now(); setGame((previous) => simulateElimination(previous, target, now)); }} onSimulateEnd={() => { clearInspection(); const now = Date.now(); setGame((previous) => simulateGameEnd(previous, nation, now)); }} onSimulateDelay={() => simulateConnection("delayed")} onSimulateDisconnect={() => simulateConnection("disconnected")} onReplay={(target) => { rememberMockGame(game); navigate(`/replay/elimination?mock=true&country=${target}`); }} />}
            {!blocked && !elimination && !winner && !rulesOpen && inspected && inspectedTile && <TileTooltip tile={inspectedTile} interaction={interactions[inspected.id]} anchor={inspected.anchor} />}
            {!blocked && elimination && !winner && <EliminationOverlay record={elimination} startedAt={startedAt} onReplay={() => { rememberMockGame(game); navigate(`/replay/elimination?mock=true&country=${nation}`); }} onReselect={() => { rememberMockGame(game); navigate("/country?mock=true&resume=true"); }} />}
            {!blocked && connectionStatus === "normal" && <span className="game-board-announcement" role="status">{game.message}</span>}
            <ConnectionOverlay status={connectionStatus} lastConfirmedAt={snapshot?.confirmedAt} onRecover={() => { if (connectionStatus === "disconnected") onConnectionChange("recovering"); }} onRestoreNormal={() => onConnectionChange("normal")} onDisconnect={() => simulateConnection("disconnected")} />
        </>
    );
}

export default MockPlayableBoard;

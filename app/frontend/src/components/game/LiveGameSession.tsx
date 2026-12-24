import { useEffect, useRef, useState } from "react";
import { Navigate, useNavigate } from "react-router-dom";
import { useGameSnapshot } from "../../hooks/useGameSnapshot";
import type { IdentityData } from "../../types/identity";
import type { GameSnapshot } from "../../types/snapshot";
import { CONNECTION_LABELS, type GameConnectionStatus } from "../../types/connection";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import { SERVER_NATIONS } from "../../utils/snapshotMapper";
import LiveGameBoard from "./LiveGameBoard";
import { isGameEnded } from "../../utils/sessionRouting";
import LiveEliminationOverlay from "../overlays/LiveEliminationOverlay";
import RulesModal from "../overlays/RulesModal";

function ConnectionIndicator({ status }: { status: GameConnectionStatus }) {
    return <span className={`live-connection live-connection--${status}`}><span aria-hidden="true" />{CONNECTION_LABELS[status]}</span>;
}

function WarInfo({ snapshot, countryId, status, onClose, onRules }: {
    snapshot?: GameSnapshot; countryId: string; status: GameConnectionStatus; onClose: () => void; onRules: () => void;
}) {
    const total = snapshot ? snapshot.gameSettings.width * snapshot.gameSettings.height : 0;
    const own = snapshot?.countries.find((country) => country.countryId === countryId);
    const ranked = [...(snapshot?.countries ?? [])].sort((a, b) => Number(b.isAlive) - Number(a.isAlive) || b.territoryCount - a.territoryCount || a.countryId.localeCompare(b.countryId));
    const percent = (count: number) => total ? count / total * 100 : 0;
    const neutral = snapshot?.tiles.filter((tile) => tile.ownerCountryId === null).length;
    return (
        <aside id="live-game-info" className="game-info-menu live-game-info" aria-labelledby="live-game-info-heading">
            <div className="game-menu-heading"><h2 id="live-game-info-heading">전쟁 현황</h2><button type="button" aria-label="전쟁 현황 닫기" onClick={onClose}>×</button></div>
            <div className="game-menu-summary">
                <div><span>나의 영토</span><strong data-testid="live-own-territory">{own ? `${own.territoryCount}칸` : "—"}</strong></div>
                <div><span>나의 점령률</span><strong>{own ? `${percent(own.territoryCount).toFixed(1)}%` : "—"}</strong></div>
                <div><span>미점령 영토</span><strong>{neutral === undefined ? "—" : `${neutral}칸`}</strong></div>
            </div>
            {status !== "normal" && <p className="live-info-warning">{snapshot ? "마지막 정상 수신 상태입니다." : "아직 서버 상태를 받지 못했습니다."}</p>}
            <h3>국가별 영토 순위</h3>
            {snapshot ? <ol className="game-menu-ranking">{ranked.map((country) => {
                const rank = 1 + ranked.filter((other) => other.isAlive && other.territoryCount > country.territoryCount).length;
                const nation = SERVER_NATIONS[country.countryId] ?? "neutral";
                return <li key={country.countryId} data-testid={`live-rank-${country.countryId}`}>
                    <div className="game-menu-rank-label"><span className={`game-menu-dot game-tile--${nation}`} aria-hidden="true" /><span>{country.isAlive ? `${rank}. ` : ""}{country.name}{country.countryId === countryId ? " (나)" : ""}{!country.isAlive ? " · 멸망" : ""}</span><strong>{country.territoryCount}칸</strong></div>
                    <div className="game-menu-track" aria-hidden="true"><span className={`game-tile--${nation}`} style={{ width: `${Math.min(100, percent(country.territoryCount))}%` }} /></div>
                    <small className="live-rank-percent">{percent(country.territoryCount).toFixed(1)}%</small>
                </li>;
            })}</ol> : <p className="game-menu-note">게임 상태를 기다리고 있습니다.</p>}
            <div className="game-menu-actions"><button type="button" onClick={onRules}>게임 규칙 다시 보기 <span aria-hidden="true">›</span></button></div>
        </aside>
    );
}

export default function LiveGameSession({ identity }: { identity?: IdentityData }) {
    const navigate = useNavigate();
    const gameId = identity?.gameId ?? "";
    const countryId = identity?.countryId ?? "";
    const gameState = useGameSnapshot(gameId);
    const { snapshot, error, connectionStatus } = gameState;
    const [menuOpen, setMenuOpen] = useState(false);
    const [rulesOpen, setRulesOpen] = useState(false);
    const menuButton = useRef<HTMLButtonElement>(null);
    const country = snapshot?.countries.find((item) => item.countryId === countryId);
    const nation = SERVER_NATIONS[countryId];
    const eliminated = Boolean(country && !country.isAlive && snapshot?.gameStatus === "RUNNING");
    const showMenu = menuOpen && !eliminated;
    const showRules = rulesOpen && !eliminated;
    useEffect(() => {
        if (!showMenu) return;
        function onKeyDown(event: KeyboardEvent) {
            if (event.key === "Escape") {
                setMenuOpen(false);
                menuButton.current?.focus();
            }
        }
        window.addEventListener("keydown", onKeyDown);
        return () => window.removeEventListener("keydown", onKeyDown);
    }, [showMenu]);
    // Only the server-confirmed state may trigger a transition. End of game takes precedence.
    if (gameId && isGameEnded(snapshot?.gameStatus)) {
        return <Navigate replace to={`/result?gameId=${encodeURIComponent(gameId)}`} />;
    }
    return (
        <main className="game-page live-game-page">
            <header className="game-page-header">
                <div className="game-page-identity">
                    {nation && <span className={`game-page-country-mark game-tile--${nation}`} aria-hidden="true" />}
                    <div><small>나의 국가</small><h1>{country?.name ?? (nation ? TILE_OWNER_LABELS[nation] : "국가 미선택")}</h1></div>
                </div>
                <span className="game-page-brand">NIVILIZATION</span>
                <div className="game-page-header-actions">
                    <span className="game-page-status" role="status"><ConnectionIndicator status={connectionStatus} /></span>
                    <button ref={menuButton} className="game-menu-toggle" type="button" aria-label={showMenu ? "게임 메뉴 닫기" : "게임 메뉴 열기"} aria-expanded={showMenu} aria-controls={showMenu ? "live-game-info" : undefined} disabled={eliminated} onClick={() => setMenuOpen((previous) => !previous)}>{showMenu ? "×" : "☰"}</button>
                </div>
            </header>
            <section className="game-page-content" aria-label="게임 지도">
                <LiveGameBoard gameId={gameId} countryId={countryId} gameState={gameState} inspectEnabled={!showMenu && !showRules && !eliminated} />
            </section>
            <footer className="game-page-footer"><span>NIVILIZATION</span><span>{snapshot ? `${snapshot.gameSettings.width} × ${snapshot.gameSettings.height}` : ""}</span></footer>
            {showMenu && <WarInfo snapshot={snapshot} countryId={countryId} status={connectionStatus}
                onClose={() => { setMenuOpen(false); menuButton.current?.focus(); }} onRules={() => { setMenuOpen(false); setRulesOpen(true); }} />}
            <RulesModal open={showRules} mockMode={false} onClose={() => { setRulesOpen(false); menuButton.current?.focus(); }} />
            {identity && gameId && country && eliminated && (
                <LiveEliminationOverlay key={`${gameId}-${countryId}`} gameId={gameId} country={country}
                    canReselect={!error} onReselect={() => navigate("/country", {
                        replace: true, state: { identity: { ...identity, countryStatus: "ELIMINATED" } },
                    })} />
            )}
        </main>
    );
}

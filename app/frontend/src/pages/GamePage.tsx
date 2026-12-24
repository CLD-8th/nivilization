import { useCallback, useEffect, useRef, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import GameBoard from "../components/game/GameBoard";
import LiveGameSession from "../components/game/LiveGameSession";
import type { IdentityData } from "../types/identity";
import MockPlayableBoard from "../components/game/MockPlayableBoard";
import RulesModal from "../components/overlays/RulesModal";
import { resumeMockGame, readMockGame } from "../mocks/mockSession";
import { CONNECTION_LABELS, isConnectionBlocked } from "../types/connection";
import type { GameConnectionStatus } from "../types/connection";
import type { NationOwner } from "../types/gameBoard";
import { MOCK_GAME_BOARD } from "../mocks/gameBoard";
import { MOCK_COUNTRIES } from "../mocks/countries";
import type { Country } from "../types/country";
import "./GamePage.css";

interface GamePageState {
    mockMode?: boolean;
    country?: Country;
    identity?: IdentityData;
}

function GamePage({ identity }: { identity?: IdentityData }) {
    const location = useLocation();
    const [menuOpen, setMenuOpen] = useState(false);
    const [rulesOpen, setRulesOpen] = useState(false);
    const menuButton = useRef<HTMLButtonElement>(null);
    const [connection, setConnection] = useState<{ key: string; status: GameConnectionStatus }>({ key: location.key, status: "normal" });
    const connectionStatus = connection.key === location.key ? connection.status : "normal";
    const blocked = isConnectionBlocked(connectionStatus);
    const changeConnection = useCallback((status: GameConnectionStatus) => {
        setConnection({ key: location.key, status });
    }, [location.key]);

    function closeMenu() {
        setMenuOpen(false);
        menuButton.current?.focus();
    }

    useEffect(() => {
        if (!menuOpen) return;
        function onKeyDown(event: KeyboardEvent) {
            if (event.key === "Escape") {
                setMenuOpen(false);
                menuButton.current?.focus();
            }
        }
        window.addEventListener("keydown", onKeyDown);
        return () => window.removeEventListener("keydown", onKeyDown);
    }, [menuOpen]);
    const routeState = location.state as GamePageState | null;
    const params = new URLSearchParams(location.search);
    const isMockMode = import.meta.env.DEV && (
        routeState?.mockMode === true ||
        params.get("mock") === "true"
    );
    const mockCountryId = params.get("country") ?? routeState?.country?.countryId;
    const mockCountry = isMockMode
        ? MOCK_COUNTRIES.find((country) => country.countryId === mockCountryId)
        : undefined;

    const displayedCountry = mockCountry;
    const nation = mockCountry?.countryId;
    const playableNation: NationOwner | undefined =
        nation === "han" || nation === "wei" || nation === "shu" || nation === "wu" ? nation : undefined;

    const resumeRequested = isMockMode && params.get("resume") === "true";
    const [initialGame] = useState(() => resumeRequested && playableNation ? resumeMockGame(playableNation, Date.now()) : undefined);
    const saved = resumeRequested ? readMockGame() : undefined;
    const canResume = !resumeRequested || Boolean(initialGame);

    if (!isMockMode) return <LiveGameSession key={`${identity?.gameId ?? ""}-${identity?.countryId ?? ""}`} identity={identity} />;

    return (
        <main className="game-page">
            <header className="game-page-header">
                <div className="game-page-identity">
                    {displayedCountry ? (
                        <>
                            <span
                                className="game-page-country-mark"
                                style={{ backgroundColor: displayedCountry.color }}
                                aria-hidden="true"
                            />
                            <div><small>나의 국가</small><h1>{displayedCountry.name}</h1></div>
                        </>
                    ) : (
                        <h1>국가 미선택</h1>
                    )}
                </div>
                <span className="game-page-brand">NIVILIZATION</span>
                <div className="game-page-header-actions">
                    <span className="game-page-status" role="status">{playableNation && canResume ? <span className={`game-connection-status game-connection-status--${connectionStatus}`}><span className="game-connection-dot" aria-hidden="true" />Mock · {CONNECTION_LABELS[connectionStatus]}</span> : "개발용 Mock"}</span>
                    {playableNation && canResume && <button ref={menuButton} className="game-menu-toggle" type="button" aria-label={menuOpen ? "게임 메뉴 닫기" : "게임 메뉴 열기"} disabled={blocked} aria-expanded={menuOpen && !blocked} aria-controls={menuOpen ? "game-info-menu" : undefined} onClick={() => setMenuOpen((previous) => !previous)}>{menuOpen ? "×" : "☰"}</button>}
                </div>
            </header>

            <section className="game-page-content" aria-label="게임 지도">
                <div className="game-board-frame">
                    {playableNation && canResume ? (
                        <MockPlayableBoard key={`${playableNation}-${location.key}`} nation={playableNation} initialGame={initialGame} menuOpen={menuOpen} rulesOpen={rulesOpen} connectionStatus={connectionStatus} onConnectionChange={changeConnection} onCloseMenu={closeMenu} onOpenRules={() => { setMenuOpen(false); setRulesOpen(true); }} />
                    ) : (
                        <div className="game-page-choose">
                            <GameBoard board={MOCK_GAME_BOARD} />
                            <div className="game-page-choose-overlay">
                                <p>{resumeRequested ? "복귀 가능한 게임 또는 국가를 확인해 주세요." : "플레이하려면 먼저 국가를 선택하세요."}</p>
                                <Link className="game-page-choose-link" to={saved?.lifecycle.winner ? "/result?mock=true" : saved ? "/country?mock=true&resume=true" : "/country?mock=true"}>{saved?.lifecycle.winner ? "게임 결과 보기" : "국가 선택하기"} →</Link>
                            </div>
                        </div>
                    )}
                </div>
            </section>

            <footer className="game-page-footer">
                <span>{playableNation ? "Mock · 첫 점령은 빈 칸, 이후 테두리 표시 칸" : "국가 선택 후 클릭 가능"}</span>
                {!blocked && (
                    <Link className="game-page-preview-link" to={mockCountry ? "/?mock=true" : "/country?mock=true"}>
                        {mockCountry ? "Mock 처음으로" : "국가 선택하기"}
                    </Link>
                )}
                <span>19 × 19</span>
            </footer>
            <RulesModal open={rulesOpen} mockMode={isMockMode} onClose={() => { setRulesOpen(false); menuButton.current?.focus(); }} />
        </main>
    );
}

export default GamePage;

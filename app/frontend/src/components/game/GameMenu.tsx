import { useEffect, useState } from "react";
import type { GameBoardData, TileOwner, NationOwner } from "../../types/gameBoard";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import { MOCK_NATIONS } from "../../mocks/mockLifecycle";
import type { MockLifecycle } from "../../mocks/mockLifecycle";
import { getTileInteraction, simulatedPlayerId } from "../../mocks/gameInteraction";
import type { MockGameState } from "../../mocks/gameInteraction";
import { MOCK_COUNTRIES } from "../../mocks/countries";

interface GameMenuProps {
    board: GameBoardData;
    game: MockGameState;
    onSimulateClick: (nation: NationOwner, slot: number, id: string) => void;
    startedAt: number;
    lifecycle: MockLifecycle;
    nation: NationOwner;
    onSimulateFirstClaim: (target: NationOwner) => void;
    onSimulateElimination: (target: NationOwner) => void;
    onSimulateEnd: () => void;
    onSimulateDelay: () => void;
    onSimulateDisconnect: () => void;
    onReplay: (target: NationOwner) => void;
    onClose: () => void;
    onOpenRules: () => void;
}

const OWNERS = ["han", "wei", "shu", "wu", "neutral"] as const;

function GameMenu({ board, game, onSimulateClick, startedAt, lifecycle, nation, onClose, onOpenRules, onSimulateFirstClaim, onSimulateElimination, onSimulateEnd, onReplay, onSimulateDelay, onSimulateDisconnect }: GameMenuProps) {
    const [slot, setSlot] = useState(1);
    const [tileId, setTileId] = useState("");
    const [target, setTarget] = useState<NationOwner>(nation);
    const alive = MOCK_NATIONS.filter((country) => !lifecycle.eliminated[country]);
    const selectedTarget = alive.includes(target) ? target : alive[0];
    const options = selectedTarget ? board.tiles.filter((tile) => tile.owner !== "neutral" && getTileInteraction(game, tile, selectedTarget, simulatedPlayerId(selectedTarget, slot)).canClick)
        .sort((a, b) => Number(Boolean(game.contests[b.id])) - Number(Boolean(game.contests[a.id]))) : [];
    const chosenTile = options.find((tile) => tile.id === tileId) ?? options[0];
    const [now, setNow] = useState(() => Date.now());
    const [fullscreen, setFullscreen] = useState(() => Boolean(document.fullscreenElement));
    const [fullscreenError, setFullscreenError] = useState("");

    useEffect(() => {
        const timer = window.setInterval(() => setNow(Date.now()), 1000);
        const onChange = () => setFullscreen(Boolean(document.fullscreenElement));
        document.addEventListener("fullscreenchange", onChange);
        return () => {
            window.clearInterval(timer);
            document.removeEventListener("fullscreenchange", onChange);
        };
    }, []);

    const elapsed = Math.max(0, Math.floor((now - startedAt) / 1000));
    const time = [Math.floor(elapsed / 3600), Math.floor(elapsed / 60) % 60, elapsed % 60]
        .map((unit) => String(unit).padStart(2, "0")).join(":");
    const counts: Record<TileOwner, number> = { han: 0, wei: 0, shu: 0, wu: 0, neutral: 0 };
    for (const tile of board.tiles) counts[tile.owner]++;
    const total = board.tiles.length;
    const canSeed = selectedTarget !== undefined && counts[selectedTarget] === 0 && counts.neutral > 0;
    const canEliminate = selectedTarget !== undefined && counts[selectedTarget] > 0 && alive.some((country) => country !== selectedTarget && counts[country] > 0);
    const players = MOCK_COUNTRIES.reduce((sum, country) => sum + (country.playerCount ?? 0), 0);
    const percent = (owner: TileOwner) => total ? 100 * counts[owner] / total : 0;

    async function toggleFullscreen() {
        setFullscreenError("");
        try {
            if (document.fullscreenElement) await document.exitFullscreen();
            else if (document.documentElement.requestFullscreen) await document.documentElement.requestFullscreen();
            else setFullscreenError("이 브라우저에서는 전체 화면을 지원하지 않습니다.");
        } catch {
            setFullscreenError("전체 화면 전환을 완료하지 못했습니다.");
        }
    }

    return (
        <aside id="game-info-menu" className="game-info-menu" aria-label="게임 현황">
            <div className="game-menu-heading"><h2>게임 현황</h2><button type="button" onClick={onClose} aria-label="게임 메뉴 닫기">×</button></div>
            <div className="game-menu-summary">
                <div><span>진행 시간</span><strong>{time}</strong></div>
                <div><span>참여 인원 (예시)</span><strong>{players}명</strong></div>
            </div>
            <h3>국가별 점령 현황</h3>
            <ul className="game-menu-ranking">
                {OWNERS.map((owner) => (
                    <li key={owner}>
                        <div className="game-menu-rank-label">
                            <span className={`game-menu-dot game-tile--${owner}`} aria-hidden="true" />
                            <span>{TILE_OWNER_LABELS[owner]}{owner !== "neutral" && lifecycle.eliminated[owner] ? " · 멸망" : owner !== "neutral" && counts[owner] === 0 ? " · 미배치" : ""}</span>
                            <small>{counts[owner]}칸</small>
                            <strong>{percent(owner).toFixed(1)}%</strong>
                        </div>
                        <div className="game-menu-track" aria-hidden="true"><span className={`game-tile--${owner}`} style={{ width: `${percent(owner)}%` }} /></div>
                        {owner !== "neutral" && <small className="game-menu-players">참여 {MOCK_COUNTRIES.find((country) => country.countryId === owner)?.playerCount ?? 0}명 (예시)</small>}
                    </li>
                ))}
            </ul>
            <div className="game-menu-actions">
                <button type="button" onClick={onOpenRules}>게임 방법 <span aria-hidden="true">›</span></button>
                <button type="button" onClick={() => void toggleFullscreen()}>{fullscreen ? "전체 화면 종료" : "전체 화면 전환"} <span aria-hidden="true">⛶</span></button>
                {fullscreenError && <small role="status">{fullscreenError}</small>}
            </div>
            {MOCK_NATIONS.some((country) => lifecycle.eliminated[country]) && <div className="game-menu-actions"><h3>국가별 멸망 리플레이</h3>{MOCK_NATIONS.filter((country) => lifecycle.eliminated[country]).map((country) => <button key={country} type="button" onClick={() => onReplay(country)}>{TILE_OWNER_LABELS[country]} 리플레이 <span>›</span></button>)}</div>}
            <div className="game-menu-actions">
                <h3>개발용 시연</h3>
                <label htmlFor="mock-elimination-country">시연할 국가</label>
                <select id="mock-elimination-country" value={selectedTarget ?? ""} onChange={(event) => setTarget(event.target.value as NationOwner)}>{alive.map((country) => <option key={country} value={country}>{TILE_OWNER_LABELS[country]}{country === nation ? " (내 국가)" : ""}</option>)}</select>
                <button type="button" disabled={!canSeed} onClick={() => selectedTarget && onSimulateFirstClaim(selectedTarget)}>선택 국가 첫 점령 시연</button>
                <label htmlFor="mock-actor-slot">가상 사용자 (선택 국가)</label>
                <select id="mock-actor-slot" value={slot} onChange={(event) => setSlot(Number(event.target.value))}>{[1, 2, 3].map((n) => <option key={n} value={n}>가상 사용자 {n}</option>)}</select>
                <label htmlFor="mock-target-tile">경합할 소유 타일</label>
                <select id="mock-target-tile" value={chosenTile?.id ?? ""} onChange={(event) => setTileId(event.target.value)} disabled={!chosenTile}>
                    {!chosenTile && <option value="">클릭 가능한 소유 타일 없음</option>}
                    {options.map((tile) => <option key={tile.id} value={tile.id}>R{tile.row + 1} C{tile.col + 1} · {TILE_OWNER_LABELS[tile.owner]}{game.contests[tile.id] ? " · 경합 중" : ""}</option>)}
                </select>
                <button type="button" disabled={!selectedTarget || !chosenTile} onClick={() => { if (selectedTarget && chosenTile) onSimulateClick(selectedTarget, slot, chosenTile.id); }}>가상 사용자 타일 클릭</button>
                <small>동일 사용자·타일은 소유권 변경 전 재클릭할 수 없습니다. 가상 사용자도 인접 조건을 따릅니다.</small>
                <button type="button" disabled={!canEliminate} onClick={() => selectedTarget && onSimulateElimination(selectedTarget)}>국가 멸망 시연</button>
                {!canEliminate && <small>멸망 시연은 대상 국가와 다른 국가가 각각 1칸 이상 점령한 뒤 가능합니다.</small>}
                <button type="button" onClick={onSimulateEnd}>게임 종료 시연 (내 국가 승리)</button>
                <small>시연용: 첫 점령은 빈 칸 1개 배치 · 종료 시연은 미배치 국가를 먼저 배치한 뒤 멸망 처리</small>
            </div>
            <div className="game-menu-actions">
                <h3>연결 상태 시연</h3>
                <button type="button" onClick={onSimulateDelay}>응답 지연 시연</button>
                <button type="button" onClick={onSimulateDisconnect}>연결 장애 시연</button>
                <small>실제 네트워크 변경 없이 SCR-010 화면을 테스트합니다.</small>
            </div>
            <p className="game-menu-note">개발용 Mock · 점령률은 현재 게임판 기준</p>
        </aside>
    );
}

export default GameMenu;

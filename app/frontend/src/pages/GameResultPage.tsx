import { Link, useSearchParams } from "react-router-dom";
import { formatGameTime, MOCK_NATIONS, territoryCounts } from "../mocks/mockLifecycle";
import { readMockGame } from "../mocks/mockSession";
import { TILE_OWNER_LABELS } from "../types/gameBoard";
import LiveGameResult from "./LiveGameResult";
import "./GameLifecycle.css";

function GameResultPage() {
    const [params] = useSearchParams();
    const isMockMode = import.meta.env.DEV && params.get("mock") === "true";
    const game = isMockMode ? readMockGame() : undefined;
    if (!isMockMode) return <LiveGameResult gameId={params.get("gameId") ?? ""} />;
    const winner = game?.lifecycle.winner;
    if (!game || !winner) return <main className="lifecycle-page lifecycle-center"><h1>게임 종료</h1><p>종료된 Mock 기록이 없거나 서버 결과 API가 연결되지 않았습니다.</p><Link to="/">처음으로</Link></main>;
    const lifecycle = game.lifecycle;
    const counts = territoryCounts(game.board);
    const total = game.board.tiles.length;
    const nations = [...MOCK_NATIONS].sort((a, b) => counts[b] - counts[a] || (lifecycle.eliminated[b]?.at ?? 0) - (lifecycle.eliminated[a]?.at ?? 0));
    return (
        <main className="lifecycle-page lifecycle-result">
            <header className="lifecycle-header"><span>눈치 전쟁</span><span>NIVILIZATION / RESULT</span><small>개발용 Mock</small></header>
            <section className="lifecycle-result-card">
                <div className={`lifecycle-emblem game-tile--${winner}`} aria-hidden="true">{TILE_OWNER_LABELS[winner][0]}</div>
                <small className="lifecycle-kicker">VICTORY</small><h1>{TILE_OWNER_LABELS[winner]} 승리</h1>
                <p>전쟁이 종료되었습니다. · {formatGameTime((lifecycle.endedAt ?? lifecycle.startedAt) - lifecycle.startedAt)}</p>
                <h2>최종 국가별 현황</h2>
                <div className="lifecycle-ranks">{nations.map((nation) => <div key={nation} className="lifecycle-result-rank"><div className="lifecycle-rank-line"><i className={`game-tile--${nation}`} /><b>{TILE_OWNER_LABELS[nation]}</b><small>{nation === winner ? "승리" : `멸망 ${formatGameTime((lifecycle.eliminated[nation]?.at ?? lifecycle.startedAt) - lifecycle.startedAt)}`}</small><strong>{counts[nation]}칸 · {(100 * counts[nation] / total).toFixed(1)}%</strong></div><div className="lifecycle-track"><span className={`game-tile--${nation}`} style={{ width: `${100 * counts[nation] / total}%` }} /></div>{lifecycle.eliminated[nation] && <Link to={`/replay/elimination?mock=true&country=${nation}`}>{TILE_OWNER_LABELS[nation]} 멸망 리플레이 →</Link>}</div>)}</div>
                <small>미점령 {counts.neutral}칸 · {(100 * counts.neutral / total).toFixed(1)}%</small>
                <div className="lifecycle-actions"><Link className="lifecycle-primary" to="/replay?mock=true">전체 리플레이</Link><Link to="/?mock=true">메인으로 돌아가기</Link></div>
                <small>Mock 판정 기준: 마지막 생존 국가 승리 · 실제 서버 규칙 미연동</small>
            </section>
        </main>
    );
}
export default GameResultPage;

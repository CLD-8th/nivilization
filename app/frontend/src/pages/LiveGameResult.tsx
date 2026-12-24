import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { getGameResult, type GameResultData } from "../api/lifecycle";
import { SERVER_NATIONS } from "../utils/snapshotMapper";
import "./GameLifecycle.css";

type State = { gameId: string; attempt: number; data: GameResultData } | { gameId: string; attempt: number; error: string };

export default function LiveGameResult({ gameId }: { gameId: string }) {
    const [attempt, setAttempt] = useState(0);
    const [state, setState] = useState<State>();
    const valid = /^[1-9][0-9]*$/.test(gameId);
    useEffect(() => {
        if (!valid) return;
        const controller = new AbortController();
        getGameResult(gameId, controller.signal).then((data) => {
            if (!controller.signal.aborted) setState({ gameId, attempt, data });
        }).catch((error: unknown) => {
            if (!controller.signal.aborted) setState({ gameId, attempt, error: error instanceof Error ? error.message : "결과 조회 실패" });
        });
        return () => controller.abort();
    }, [gameId, attempt, valid]);
    const current = state?.gameId === gameId && state.attempt === attempt ? state : undefined;
    const result = current && "data" in current ? current.data : undefined;
    if (!valid || !result) return <main className="lifecycle-page lifecycle-center">
        <h1>게임 종료</h1>
        <p role="status">{!valid ? "게임 ID를 확인할 수 없습니다." : current && "error" in current ? current.error : "게임 결과 조회 중"}</p>
        {valid && current && "error" in current && <button type="button" onClick={() => setAttempt((n) => n + 1)}>다시 조회</button>}
        <Link to="/">처음으로</Link>
    </main>;
    const winner = result.countries.find((country) => country.countryId === result.winnerCountryId);
    const winnerNation = SERVER_NATIONS[result.winnerCountryId];
    const countries = [...result.countries].sort((a, b) => b.territoryCount - a.territoryCount || a.countryId.localeCompare(b.countryId));
    return (
        <main className="lifecycle-page lifecycle-result">
            <header className="lifecycle-header"><span>눈치 전쟁</span><span>NIVILIZATION / RESULT</span><small>서버 확정 결과</small></header>
            <section className="lifecycle-result-card">
                <div className={`lifecycle-emblem game-tile--${winnerNation ?? "neutral"}`} aria-hidden="true">{winner?.name[0]}</div>
                <small className="lifecycle-kicker">VICTORY</small><h1>{winner?.name} 승리</h1>
                <p>전쟁이 종료되었습니다. · {new Date(result.endedAt).toLocaleString("ko-KR")}</p>
                <h2>최종 국가별 현황</h2>
                <div className="lifecycle-ranks">{countries.map((country) => {
                    const nation = SERVER_NATIONS[country.countryId] ?? "neutral";
                    const ratio = (country.territoryRatio * 100).toFixed(1);
                    return <div key={country.countryId} className="lifecycle-result-rank">
                        <div className="lifecycle-rank-line"><i className={`game-tile--${nation}`} /><b>{country.name}</b><small>{country.countryId === result.winnerCountryId ? "승리" : country.territoryCount === 0 ? "영토 없음" : "종료"}</small><strong>{country.territoryCount}칸 · {ratio}%</strong></div>
                        <div className="lifecycle-track"><span className={`game-tile--${nation}`} style={{ width: `${ratio}%` }} /></div>
                    </div>;
                })}</div>
                <div className="lifecycle-actions"><Link to={`/replay?gameId=${encodeURIComponent(gameId)}`}>전체 리플레이 보기</Link><Link className="lifecycle-primary" to="/">메인으로 돌아가기</Link></div>
            </section>
        </main>
    );
}

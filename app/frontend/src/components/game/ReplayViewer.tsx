import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import type { NationOwner } from "../../types/gameBoard";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import type { MockLifecycle } from "../../mocks/mockLifecycle";
import { formatGameTime, MOCK_NATIONS, replayFrames, territoryCounts } from "../../mocks/mockLifecycle";
import GameBoard from "./GameBoard";
import "../../pages/GameLifecycle.css";

interface ReplayViewerProps {
    lifecycle: MockLifecycle;
    nation?: NationOwner;
    backTo: string;
    backLabel: string;
}

function ReplayViewer({ lifecycle, nation, backTo, backLabel }: ReplayViewerProps) {
    const frames = replayFrames(lifecycle, nation);
    const [index, setIndex] = useState(0);
    const [playing, setPlaying] = useState(false);
    const [speed, setSpeed] = useState(1);
    const last = frames.length - 1;
    const current = frames[Math.min(index, last)];
    const active = playing && index < last;
    useEffect(() => {
        if (!active) return;
        // 사건 간 긴 공백은 시연에서 압축하며, 연속 사건도 눈으로 확인할 수 있게 한다.
        const delay = Math.min(2000, Math.max(400, frames[index + 1].at - frames[index].at)) / speed;
        const timer = window.setTimeout(() => setIndex((previous) => Math.min(last, previous + 1)), delay);
        return () => window.clearTimeout(timer);
    }, [active, frames, index, last, speed]);
    if (!current) return <main className="lifecycle-page"><p>리플레이 기록이 없습니다.</p><Link to={backTo}>{backLabel}</Link></main>;
    const counts = territoryCounts(current.board);
    const total = current.board.tiles.length;
    function seek(value: number) { setPlaying(false); setIndex(Math.max(0, Math.min(last, value))); }
    const title = nation ? `${TILE_OWNER_LABELS[nation]} 멸망 리플레이` : "전체 전쟁 리플레이";
    return (
        <main className="lifecycle-page replay-page">
            <header className="lifecycle-header"><Link to={backTo}>← {backLabel}</Link><span>NIVILIZATION / REPLAY</span><small>개발용 Mock</small></header>
            <section className="replay-heading"><h1>{title}</h1><p>{nation ? "게임 시작부터 해당 국가 멸망 시점까지" : "게임 시작부터 최종 종료까지"} · 읽기 전용</p></section>
            {nation && <nav className="lifecycle-tabs" aria-label="국가별 멸망 리플레이">{MOCK_NATIONS.map((country) => lifecycle.eliminated[country] ? <Link key={country} className={country === nation ? "active" : ""} aria-current={country === nation ? "page" : undefined} to={`/replay/elimination?mock=true&country=${country}`}><i className={`game-tile--${country}`} />{TILE_OWNER_LABELS[country]}</Link> : <span key={country}><i className={`game-tile--${country}`} />{TILE_OWNER_LABELS[country]} · {lifecycle.winner === country ? "승리" : "생존"}</span>)}</nav>}
            <div className="replay-workspace">
                <div className="replay-board"><GameBoard board={current.board} /></div>
                <aside className="replay-events">
                    <h2>{nation ? `${TILE_OWNER_LABELS[nation]} 영토 변화` : "전쟁 현황"}</h2>
                    {nation && <div className="replay-focus"><span className={`game-menu-dot game-tile--${nation}`} /> <strong>{counts[nation]}칸</strong><small>{(100 * counts[nation] / total).toFixed(1)}%</small></div>}
                    <div className="lifecycle-ranks">{MOCK_NATIONS.map((country) => <div key={country}><div className="lifecycle-rank-line"><i className={`game-tile--${country}`} />{TILE_OWNER_LABELS[country]}<strong>{counts[country]}칸</strong></div><div className="lifecycle-track"><span className={`game-tile--${country}`} style={{ width: `${100 * counts[country] / total}%` }} /></div></div>)}</div>
                    <h2>전쟁 기록</h2><ol>{frames.map((frame, i) => <li key={i}><button type="button" onClick={() => seek(i)} aria-current={i === index ? "step" : undefined}><small>{formatGameTime(frame.at - lifecycle.startedAt)}</small>{frame.message}</button></li>)}</ol>
                </aside>
            </div>
            <section className="replay-controls" aria-label="리플레이 재생 컨트롤">
                <div className="replay-time"><strong>{formatGameTime(current.at - lifecycle.startedAt)}</strong><span>{index + 1} / {frames.length} 사건</span><span>{formatGameTime(frames[last].at - lifecycle.startedAt)}</span></div>
                <input aria-label="전쟁 기록 탐색" type="range" min={0} max={last} value={index} onChange={(event) => seek(Number(event.target.value))} />
                <div className="lifecycle-actions"><button type="button" onClick={() => seek(index - 1)} disabled={index === 0}>이전</button><button className="lifecycle-primary" type="button" disabled={last === 0} onClick={() => { if (active) setPlaying(false); else { if (index === last) setIndex(0); setPlaying(true); } }}>{active ? "Ⅱ 정지" : "▶ 재생"}</button><button type="button" onClick={() => seek(index + 1)} disabled={index === last}>다음</button><label>배속 <select value={speed} onChange={(event) => setSpeed(Number(event.target.value))}><option value={1}>1×</option><option value={2}>2×</option><option value={4}>4×</option></select></label></div>
                <small>기록된 소유권 변경 사건을 재생합니다. 긴 대기 구간은 압축하며, 타이머·클릭 자체는 기록하지 않습니다.</small>
            </section>
        </main>
    );
}
export default ReplayViewer;

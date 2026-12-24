import { useMemo } from "react";
import { Link } from "react-router-dom";
import { useReplay, REPLAY_SPEEDS, type ReplaySpeed } from "../../hooks/useReplay";
import { makeReplayDemo } from "../../mocks/replayDemo";
import { formatGameTime } from "../../mocks/mockLifecycle";
import type { GameChange } from "../../types/changes";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import { createReplay, type ReplayEngine, type ReplayScope } from "../../utils/replayEngine";
import { SERVER_NATIONS, snapshotToBoard, snapshotToInteractions } from "../../utils/snapshotMapper";
import GameBoard from "./GameBoard";
import "../../pages/GameLifecycle.css";
import "./EventReplayViewer.css";

function name(id: string) {
    const nation = SERVER_NATIONS[id];
    return nation ? TILE_OWNER_LABELS[nation] : id;
}

function describe(event: GameChange): string {
    switch (event.type) {
        case "click": return `${name(event.payload.countryId)} 클릭 (${event.payload.cellId})`;
        case "captured": return `${name(event.payload.countryId)} 점령 (${event.payload.cellId})`;
        case "released": return `${name(event.payload.prevCountry)} 영토 해방 (${event.payload.cellId})`;
        case "fallen": return `${name(event.payload.countryId)} 멸망 · ${name(event.payload.killer)}에 의해 멸망`;
        case "timer_end": return `타이머 종료 (${event.payload.cellId})`;
        case "game_end": return `게임 종료 · ${name(event.payload.countryId)} 승리`;
    }
}

export function EventReplayPlayer({ engine, scope, countryId }: { engine: ReplayEngine; scope: ReplayScope; countryId?: string }) {
    const duration = scope.endAt - engine.startAt;
    const player = useReplay(duration);
    const at = engine.startAt + player.elapsed;
    const count = engine.batchCountAt(at, scope);
    const snapshot = useMemo(() => engine.snapshotAtBatch(count), [engine, count]);
    const board = useMemo(() => snapshotToBoard(snapshot), [snapshot]);
    // Use the replay clock, never Date.now(), to calculate countdowns.
    const interactions = useMemo(() => snapshotToInteractions(snapshot, at), [snapshot, at]);
    const batches = useMemo(() => engine.batches.slice(0, scope.batchCount), [engine, scope]);
    const previous = batches.filter((batch) => batch.at < at).at(-1);
    const next = batches.find((batch) => batch.at > at);
    const total = board.tiles.length;
    const focus = snapshot.countries.find((country) => country.countryId === countryId);
    return (
        <main className="lifecycle-page replay-page event-replay-page">
            <header className="lifecycle-header"><Link to="/">← 처음으로</Link><span>NIVILIZATION / REPLAY</span><small>개발용 이벤트 Mock</small></header>
            <section className="replay-heading"><h1>{countryId ? `${name(countryId)} 멸망 리플레이` : "전체 전쟁 리플레이"}</h1><p>가상 이벤트 기록 · 실제 서버 기록이 아님 · 읽기 전용</p></section>
            <nav className="lifecycle-tabs" aria-label="리플레이 범위">
                <Link className={!countryId ? "active" : ""} aria-current={!countryId ? "page" : undefined} to="/replay?mock=true&demo=events">전체</Link>
                {[...engine.eliminations.keys()].map((id) => <Link key={id} className={countryId === id ? "active" : ""} aria-current={countryId === id ? "page" : undefined} to={`/replay/elimination?mock=true&demo=events&country=${id}`}><i className={`game-tile--${SERVER_NATIONS[id]}`} />{name(id)} 멸망</Link>)}
            </nav>
            <div className="replay-workspace">
                <div className="replay-board"><GameBoard board={board} interactions={interactions} /></div>
                <aside className="replay-events">
                    <h2>전쟁 현황 · v{snapshot.stateVersion}</h2>
                    {focus && <div className="replay-focus"><strong>{focus.territoryCount}칸</strong><small>{focus.isAlive ? "생존" : "멸망"}</small></div>}
                    <div className="lifecycle-ranks">{snapshot.countries.map((country) => <div key={country.countryId}><div className="lifecycle-rank-line"><i className={`game-tile--${SERVER_NATIONS[country.countryId]}`} />{name(country.countryId)}<small>{!country.isAlive ? "멸망" : count === engine.full.batchCount && engine.winnerCountryId === country.countryId ? "승리" : "생존"}</small><strong>{country.territoryCount}칸</strong></div><div className="lifecycle-track"><span className={`game-tile--${SERVER_NATIONS[country.countryId]}`} style={{ width: `${100 * country.territoryCount / total}%` }} /></div></div>)}</div>
                    <h2>전쟁 기록</h2>
                    <ol><li><button type="button" aria-current={count === 0 ? "step" : undefined} onClick={() => player.seek(0)}><small>00:00:00</small>게임 시작</button></li>{batches.map((batch, index) => <li key={batch.delta.stateVersion}><button type="button" aria-current={count === index + 1 ? "step" : undefined} onClick={() => player.seek(batch.at - engine.startAt)}><small>{formatGameTime(batch.at - engine.startAt)} · v{batch.delta.stateVersion}</small>{batch.delta.changes.length > 4 ? <>{batch.delta.changes.length}개 이벤트 · {describe(batch.delta.changes[0])}{batch.delta.changes.some((event) => event.type === "game_end") ? " · 게임 종료" : ""}</> : batch.delta.changes.map(describe).join(" · ")}</button></li>)}</ol>
                </aside>
            </div>
            <section className="replay-controls" aria-label="리플레이 재생 컨트롤">
                <div className="replay-time"><strong>{formatGameTime(player.elapsed)}</strong><span>{count} / {scope.batchCount} 버전</span><span>{formatGameTime(duration)}</span></div>
                <input aria-label="리플레이 시간 탐색" aria-valuetext={formatGameTime(player.elapsed)} type="range" min={0} max={duration} step={1} value={Math.floor(player.elapsed)} onChange={(event) => player.seek(Number(event.target.value))} />
                <div className="lifecycle-actions">
                    <button type="button" onClick={() => player.seek(0)} disabled={player.elapsed === 0}>처음</button>
                    <button type="button" disabled={player.elapsed === 0} onClick={() => player.seek(previous ? previous.at - engine.startAt : 0)}>이전 사건</button>
                    <button className="lifecycle-primary" type="button" disabled={duration === 0} onClick={player.toggle}>{player.playing ? "Ⅱ 일시정지" : player.elapsed >= duration ? "↻ 다시 재생" : "▶ 재생"}</button>
                    <button type="button" disabled={player.elapsed >= duration} onClick={() => player.seek(next ? next.at - engine.startAt : duration)}>다음 사건</button>
                    <label>배속 <select value={player.speed} onChange={(event) => player.setSpeed(Number(event.target.value) as ReplaySpeed)}>{REPLAY_SPEEDS.map((speed) => <option key={speed} value={speed}>{speed}×</option>)}</select></label>
                </div>
                <small>기록 시간 기준 재생 · 같은 버전의 이벤트는 한 번에 반영합니다. · 실제 REP-003 API 미연동</small>
            </section>
        </main>
    );
}

// A separate, explicit development route keeps fabricated history out of live results.
export default function EventReplayViewer({ countryId }: { countryId?: string }) {
    const result = useMemo(() => {
        try { return { engine: createReplay(makeReplayDemo()) }; }
        catch (error) { return { error: error instanceof Error ? error.message : "리플레이 데이터 오류" }; }
    }, []);
    if (!result.engine) return <main className="lifecycle-page lifecycle-center"><h1>리플레이 오류</h1><p role="alert">{result.error}</p><Link to="/">처음으로</Link></main>;
    const scope = countryId === undefined ? result.engine.full : result.engine.eliminations.get(countryId);
    if (!scope) return <main className="lifecycle-page lifecycle-center"><h1>멸망 기록 없음</h1><Link to="/replay?mock=true&demo=events">전체 시연 리플레이</Link></main>;
    return <EventReplayPlayer key={countryId ?? "full"} engine={result.engine} scope={scope} countryId={countryId} />;
}

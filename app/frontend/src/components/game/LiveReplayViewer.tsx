import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { getReplayFileUrl, getReplayHistory, type ReplayHistoryEvent } from "../../api/replay";
import { getElimination, getGameResult } from "../../api/lifecycle";
import { getGameSnapshot } from "../../api/snapshot";
import { useReplay, REPLAY_SPEEDS, type ReplaySpeed } from "../../hooks/useReplay";
import { formatGameTime } from "../../mocks/mockLifecycle";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import { SERVER_NATIONS } from "../../utils/snapshotMapper";
import { reconstructOwnership, type OwnershipReplay } from "../../utils/ownershipReplay";
import { buildTimeline } from "../../utils/replayTimeline";
import { buildReplayFile, replayFileName, serializeReplayFile, type ReplayFile } from "../../utils/replayFile";
import GameBoard from "./GameBoard";
import "../../pages/GameLifecycle.css";
import "./EventReplayViewer.css";

export type Data = { events: ReplayHistoryEvent[]; ownership?: OwnershipReplay; mapNote?: string; file?: ReplayFile };
type State = { attempt: number; status: "PROCESSING" } | { attempt: number; status: "READY"; data: Data } | { attempt: number; status: "ERROR"; message: string };

function countryName(id: string | null) {
    if (id === null) return "미점령";
    const nation = SERVER_NATIONS[id];
    return nation ? TILE_OWNER_LABELS[nation] : `국가 ${id}`;
}
function describe(event: ReplayHistoryEvent, coordinates: ReadonlyMap<string, string>) {
    const coordinate = event.tileId === null ? undefined : coordinates.get(event.tileId);
    const tile = coordinate !== undefined ? ` · 좌표 ${coordinate}` : event.tileId ? ` · 타일 ${event.tileId}` : "";
    switch (event.eventType) {
        case "click": return `${countryName(event.countryId)} 클릭${tile}`;
        case "captured": return `${countryName(event.countryId)} 점령${tile}`;
        case "released": return `${countryName(event.previousCountryId)} 영토 해방${tile}`;
        case "fallen": return `${countryName(event.countryId)} 멸망 · ${countryName(event.killerCountryId)}`;
        case "timer_end": return `타이머 종료${tile}`;
        case "game_end": return `${countryName(event.countryId)} 승리 · 게임 종료`;
        default: return `${event.eventType}${tile}`;
    }
}

function throughElimination(events: ReplayHistoryEvent[], countryId: string) {
    const index = events.findIndex((event) => event.eventType === "fallen" && event.countryId === countryId);
    if (index < 0) throw new Error("서버 기록에서 해당 국가의 멸망 사건을 찾을 수 없습니다.");
    return events.slice(0, index + 1);
}

async function load(gameId: string, countryId: string | undefined, signal: AbortSignal): Promise<Data | "PROCESSING"> {
    // The full history has no lower bound; this avoids dropping the first second
    // when persisted event timestamps have lower precision than REP-001.
    let scoped: ReplayHistoryEvent[] | undefined;
    if (countryId) {
        try {
            const detail = await getElimination(gameId, countryId, signal);
            const history = await getReplayHistory(gameId, { scope: "elimination", countryId, ...detail.replayRange }, signal);
            if (history.status === "PROCESSING") return "PROCESSING";
            scoped = throughElimination(history.events, countryId);
        } catch (error) {
            if (signal.aborted) throw error;
            // REP-001 depends on Redis retention. Full RDS history can still be used.
        }
    }
    let full: ReplayHistoryEvent[];
    try {
        const history = await getReplayHistory(gameId, { scope: "full" }, signal);
        if (history.status === "PROCESSING") return scoped ? { events: scoped, mapNote: "전체 기록 준비 중 · 영토 지도 복원 불가" } : "PROCESSING";
        full = history.events;
    } catch (error) {
        if (signal.aborted || !scoped) throw error;
        return { events: scoped, mapNote: "전체 기록 조회 실패 · 영토 지도 복원 불가" };
    }
    const events = countryId ? throughElimination(full, countryId) : full;
    if (!full.some((event) => event.eventType === "game_end")) {
        return { events, mapNote: "종료 기록이 없어 영토 지도는 아직 복원할 수 없습니다." };
    }
    try {
        const [snapshot, result] = await Promise.all([getGameSnapshot(gameId, signal), getGameResult(gameId, signal)]);
        const ownership = reconstructOwnership(snapshot, full, result);
        // 기록 파일은 국가별 구간이 아니라 항상 전체 기록으로 만든다.
        return { events, ownership, file: buildReplayFile(gameId, snapshot, result, full) };
    } catch (error) {
        if (signal.aborted) throw error;
        return { events, mapNote: `영토 지도 복원 불가 · ${error instanceof Error ? error.message : "최종 상태 조회 실패"}` };
    }
}

// 서버가 S3에 저장한 파일이 있으면 그 주소로, 없으면 화면이 가진 기록으로 파일을 만들어 저장한다.
async function saveReplayFile(file: ReplayFile) {
    const url = await getReplayFileUrl(file.gameId);
    if (url) {
        const anchor = document.createElement("a");
        anchor.href = url;
        anchor.rel = "noopener";
        document.body.appendChild(anchor);
        anchor.click();
        anchor.remove();
        return;
    }
    saveLocalReplayFile(file);
}

function saveLocalReplayFile(file: ReplayFile) {
    const url = URL.createObjectURL(new Blob([serializeReplayFile(file)], { type: "application/json" }));
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = replayFileName(file);
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

// gameId가 없으면 파일에서 올린 기록이다(서버 조회 링크 없이 재생만 한다).
export function Player({ data, gameId, countryId }: { data: Data; gameId?: string; countryId?: string }) {
    const { events, ownership, mapNote } = data;
    const start = events.length ? events[0].eventAt - 1 : 0;
    // 재생은 사건 사이의 빈 시간을 줄인 시간축으로 하고, 화면의 시간 표시는 실제 게임 시간을 쓴다.
    const timeline = useMemo(() => buildTimeline(events.map((event) => event.eventAt)), [events]);
    const duration = timeline.duration;
    const player = useReplay(duration);
    const count = timeline.countAt(player.elapsed);
    const realNow = count > 0 ? events[count - 1].eventAt - start : 0;
    const realTotal = events.length ? events[events.length - 1].eventAt - start : 0;
    const board = useMemo(() => ownership?.boardAt(count), [ownership, count]);
    // The reconstructed board preserves GAM-004 tile IDs and x/y coordinates.
    const coordinates = useMemo(() => new Map(ownership?.boardAt(0).tiles.map(
        (tile) => [tile.id, `${tile.col}-${tile.row}`] as const,
    ) ?? []), [ownership]);
    const previous = count > 0 ? events[count - 1].eventAt : start;
    // Previous/next are recorded time groups, not fabricated server versions.
    let previousIndex = count - 1;
    while (previousIndex >= 0 && events[previousIndex].eventAt === previous) previousIndex--;
    const previousSeek = previousIndex >= 0 ? timeline.positions[previousIndex] : 0;
    const offset = Math.max(0, Math.min(events.length - 1, count - 1) - 49);
    const visible = events.slice(offset, offset + 100);
    const eliminations = useMemo(() => [...new Set(events.filter((e) => e.eventType === "fallen" && e.countryId !== null).map((e) => e.countryId!))], [events]);
    const link = gameId === undefined ? "" : `/replay?gameId=${encodeURIComponent(gameId)}`;
    const backTo = gameId === undefined || countryId ? "/" : `/result?gameId=${encodeURIComponent(gameId)}`;
    const backLabel = gameId === undefined || countryId ? "처음으로" : "게임 결과";
    return <main className="lifecycle-page replay-page event-replay-page">
        <header className="lifecycle-header"><Link to={backTo}>← {backLabel}</Link><span>NIVILIZATION / REPLAY</span><small>{gameId === undefined ? "기록 파일" : "실제 서버 기록"}</small></header>
        <section className="replay-heading"><h1>{countryId ? `${countryName(countryId)} 멸망 리플레이` : "전체 전쟁 리플레이"}</h1><p>{ownership ? "최종 게임판과 영토 기록으로 복원한 지도" : "서버 이벤트 기록"} · 타이머 및 상태 버전 미제공 · 읽기 전용</p></section>
        {gameId !== undefined && <nav className="lifecycle-tabs" aria-label="리플레이 범위"><Link className={!countryId ? "active" : ""} to={link}>전체</Link>{eliminations.map((id) => <Link key={id} className={countryId === id ? "active" : ""} to={`/replay/elimination?gameId=${encodeURIComponent(gameId)}&country=${encodeURIComponent(id)}`}>{countryName(id)} 멸망</Link>)}</nav>}
        <div className="replay-workspace">
            {board ? <div className="replay-board"><GameBoard board={board} /></div> : <div className="lifecycle-center"><p>{mapNote ?? "영토 지도 데이터가 없습니다."}</p><small>기록된 사건은 오른쪽에서 확인할 수 있습니다.</small></div>}
            <aside className="replay-events"><h2>전쟁 기록</h2>
                {board && <div className="lifecycle-ranks">{Object.entries(SERVER_NATIONS).map(([id, nation]) => {
                    const owned = board.tiles.filter((tile) => tile.owner === nation).length;
                    return <div key={id}><div className="lifecycle-rank-line"><i className={`game-tile--${nation}`} />{countryName(id)}<strong>{owned}칸</strong></div><div className="lifecycle-track"><span className={`game-tile--${nation}`} style={{ width: `${100 * owned / board.tiles.length}%` }} /></div></div>;
                })}</div>}
                {!events.length && <p>기록된 사건이 없습니다.</p>}
                <small>{events.length > 100 ? `현재 시점 주변 최대 100건 · 전체 ${events.length}건` : `전체 ${events.length}건`}</small>
                <ol>{visible.map((event, index) => <li key={event.eventId}><button type="button" aria-current={count === offset + index + 1 ? "step" : undefined} onClick={() => player.seek(timeline.positions[offset + index])}><small>{formatGameTime(event.eventAt - start)} · #{event.eventId}</small>{describe(event, coordinates)}</button></li>)}</ol>
            </aside>
        </div>
        <section className="replay-controls" aria-label="리플레이 재생 컨트롤">
            <div className="replay-time"><strong>{formatGameTime(realNow)}</strong><span>{count} / {events.length} 사건</span><span>{formatGameTime(realTotal)}</span></div>
            <input aria-label="리플레이 시간 탐색" type="range" min={0} max={duration} step={1} value={Math.floor(player.elapsed)} onChange={(event) => player.seek(Number(event.target.value))} />
            <div className="lifecycle-actions"><button type="button" onClick={() => player.seek(0)} disabled={player.elapsed === 0}>처음</button><button type="button" onClick={() => player.seek(previousSeek)} disabled={count === 0}>이전 사건</button><button className="lifecycle-primary" type="button" onClick={player.toggle} disabled={!duration}>{player.playing ? "Ⅱ 일시정지" : player.elapsed >= duration ? "↻ 다시 재생" : "▶ 재생"}</button><button type="button" onClick={() => player.seek(count < events.length ? timeline.positions[count] : duration)} disabled={count >= events.length}>다음 사건</button>{data.file && gameId !== undefined && <button type="button" onClick={() => void saveReplayFile(data.file!)}>기록 파일 저장</button>}<label>배속 <select value={player.speed} onChange={(event) => player.setSpeed(Number(event.target.value) as ReplaySpeed)}>{REPLAY_SPEEDS.map((speed) => <option key={speed} value={speed}>{speed}×</option>)}</select></label></div>
            <small>첫 기록 직전부터 재생 · 사건 사이의 빈 시간은 최대 1초로 줄여 재생(시간 표시는 실제 게임 시간) · 같은 기록 시각은 함께 표시 · 서버의 원자적 버전 및 실제 타이머는 복원하지 않습니다.</small>
        </section>
    </main>;
}

export default function LiveReplayViewer({ gameId, countryId }: { gameId: string; countryId?: string }) {
    const [attempt, setAttempt] = useState(0);
    const [state, setState] = useState<State>();
    const valid = /^[1-9][0-9]*$/.test(gameId) && (countryId === undefined || /^[1-9][0-9]*$/.test(countryId));
    useEffect(() => {
        if (!valid) return;
        const controller = new AbortController();
        load(gameId, countryId, controller.signal).then((data) => {
            if (!controller.signal.aborted) setState(data === "PROCESSING" ? { attempt, status: "PROCESSING" } : { attempt, status: "READY", data });
        }).catch((error: unknown) => {
            if (!controller.signal.aborted) setState({ attempt, status: "ERROR", message: error instanceof Error ? error.message : "리플레이 조회 실패" });
        });
        return () => controller.abort();
    }, [gameId, countryId, attempt, valid]);
    const current = state?.attempt === attempt ? state : undefined;
    if (current?.status === "READY") return <Player data={current.data} gameId={gameId} countryId={countryId} />;
    return <main className="lifecycle-page lifecycle-center"><h1>{countryId ? "국가 멸망 리플레이" : "전체 리플레이"}</h1><p role="status">{!valid ? "게임 또는 국가 ID가 올바르지 않습니다." : current?.status === "PROCESSING" ? "서버에서 리플레이 기록을 준비 중입니다. 게임 종료 및 기록 저장 후 다시 조회하세요." : current?.status === "ERROR" ? current.message : "서버 기록을 조회하고 있습니다."}</p>{valid && current && <button type="button" onClick={() => setAttempt((n) => n + 1)}>다시 조회</button>}<Link to={countryId ? "/" : `/result?gameId=${encodeURIComponent(gameId)}`}>돌아가기</Link></main>;
}

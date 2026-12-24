import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import Modal from "../common/Modal";
import { getElimination, type EliminationData } from "../../api/lifecycle";
import type { SnapshotCountry } from "../../types/snapshot";
import { SERVER_NATIONS } from "../../utils/snapshotMapper";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import "../../pages/GameLifecycle.css";

function formatDuration(ms: number) {
    const seconds = Math.max(0, Math.floor(ms / 1000));
    return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
        .map((part) => String(part).padStart(2, "0")).join(":");
}

type State = { attempt: number; data: EliminationData } | { attempt: number; error: string };

export default function LiveEliminationOverlay({ gameId, country, canReselect, onReselect }: {
    gameId: string; country: SnapshotCountry; canReselect: boolean; onReselect: () => void;
}) {
    const [attempt, setAttempt] = useState(0);
    const [state, setState] = useState<State>();
    const countryId = country.countryId;
    useEffect(() => {
        const controller = new AbortController();
        getElimination(gameId, countryId, controller.signal).then((data) => {
            if (!controller.signal.aborted) setState({ attempt, data });
        }).catch((error: unknown) => {
            if (!controller.signal.aborted) setState({ attempt, error: error instanceof Error ? error.message : "멸망 정보 조회 실패" });
        });
        return () => controller.abort();
    }, [gameId, countryId, attempt]);
    const current = state?.attempt === attempt ? state : undefined;
    const detail = current && "data" in current ? current.data : undefined;
    const nation = SERVER_NATIONS[countryId];
    const killer = detail ? SERVER_NATIONS[detail.killerCountryId] : undefined;
    return (
        <Modal open closable={false} onClose={() => undefined} title="국가 멸망" className="lifecycle-modal">
            <div className="lifecycle-center">
                <div className={`lifecycle-emblem game-tile--${nation ?? "neutral"}`} aria-hidden="true">{country.name[0]}</div>
                <h2>{country.name} 국가가 멸망했습니다.</h2>
                <p>서버에서 국가 멸망을 확정했습니다. 생존 국가로 다시 도전할 수 있습니다.</p>
                <div className="lifecycle-metrics"><div><small>생존 시간</small><strong>{detail ? formatDuration(detail.eliminatedAt - detail.replayRange.from) : "—"}</strong></div><div><small>최종 영토</small><strong>{country.territoryCount}칸</strong></div></div>
                {detail && <p>멸망시킨 국가: {killer ? TILE_OWNER_LABELS[killer] : detail.killerCountryId}</p>}
                {!current && <p role="status">멸망 상세 정보 조회 중</p>}
                {current && "error" in current && <><p role="alert">{current.error}</p><button type="button" onClick={() => setAttempt((n) => n + 1)}>다시 조회</button></>}
                <button type="button" className="lifecycle-primary" disabled={!canReselect} onClick={onReselect}>다른 국가로 도전하기</button>
                {!canReselect && <p role="status">서버 상태를 다시 확인하는 중입니다.</p>}
                <Link to={`/replay/elimination?gameId=${encodeURIComponent(gameId)}&country=${encodeURIComponent(countryId)}`}>멸망 리플레이 보기</Link>
                <small>기록 저장이 완료된 뒤 재생할 수 있습니다.</small>
            </div>
        </Modal>
    );
}

import Modal from "../common/Modal";
import type { EliminationRecord } from "../../mocks/mockLifecycle";
import { formatGameTime } from "../../mocks/mockLifecycle";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import "../../pages/GameLifecycle.css";

interface EliminationOverlayProps {
    record: EliminationRecord;
    startedAt: number;
    onReplay: () => void;
    onReselect: () => void;
}

function EliminationOverlay({ record, startedAt, onReplay, onReselect }: EliminationOverlayProps) {
    return (
        <Modal open closable={false} onClose={() => undefined} title="국가 멸망" className="lifecycle-modal">
            <div className="lifecycle-center">
                <div className={`lifecycle-emblem game-tile--${record.nation}`} aria-hidden="true">{TILE_OWNER_LABELS[record.nation][0]}</div>
                <h2>{TILE_OWNER_LABELS[record.nation]}가 멸망했습니다.</h2>
                <p>모든 영토를 상실했습니다. 생존 국가로 다시 참전할 수 있습니다.</p>
                <div className="lifecycle-metrics"><div><small>생존 시간</small><strong>{formatGameTime(record.at - startedAt)}</strong></div><div><small>최종 영토</small><strong>0칸</strong></div></div>
                <button type="button" className="lifecycle-primary" onClick={onReselect}>다른 국가로 참전하기</button>
                <button type="button" onClick={onReplay}>{TILE_OWNER_LABELS[record.nation]} 멸망 리플레이</button>
            </div>
        </Modal>
    );
}
export default EliminationOverlay;

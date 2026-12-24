import Modal from "../common/Modal";
import type { GameConnectionStatus } from "../../types/connection";
import "./ConnectionOverlay.css";

interface ConnectionOverlayProps {
    status: GameConnectionStatus;
    lastConfirmedAt?: number;
    onRecover: () => void;
    onRestoreNormal: () => void;
    onDisconnect: () => void;
}

function ConnectionOverlay({ status, lastConfirmedAt, onRecover, onRestoreNormal, onDisconnect }: ConnectionOverlayProps) {
    if (status === "normal") return null;
    if (status === "delayed") return (
        <aside className="connection-delay-banner">
            <span role="status">서버 응답이 지연되고 있습니다. <small>Mock · 현재 입력 가능</small></span>
            <button type="button" onClick={onRestoreNormal}>정상 전환</button>
            <button type="button" onClick={onDisconnect}>장애 시연</button>
        </aside>
    );
    const recovering = status === "recovering";
    return (
        <Modal open closable={false} onClose={() => undefined} title={recovering ? "게임 상태를 동기화하고 있습니다." : "서비스 연결이 원활하지 않습니다."} className="connection-modal">
            <div className="connection-modal-content">
                {recovering ? <span className="connection-spinner" aria-hidden="true" /> : <span className="connection-symbol" aria-hidden="true">△</span>}
                <p role="status">{recovering ? "최신 상태를 확인한 후 플레이를 재개합니다." : "연결이 복구될 때까지 게임 조작이 제한됩니다."}</p>
                <div className="connection-stale">
                    <strong>마지막 확인 지도 · 최신 정보가 아닙니다.</strong>
                    {lastConfirmedAt !== undefined && <small>마지막 확인: {new Date(lastConfirmedAt).toLocaleTimeString("ko-KR")}</small>}
                </div>
                {!recovering && <button type="button" className="connection-recover-button" onClick={onRecover}>연결 복구 시연</button>}
                <small>개발용 Mock · 실제 네트워크 장애 또는 복구 시간 측정이 아닙니다.</small>
            </div>
        </Modal>
    );
}

export default ConnectionOverlay;

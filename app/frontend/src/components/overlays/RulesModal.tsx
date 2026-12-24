import Modal from "../common/Modal";
import Button from "../common/Button";
import type { TileOwner } from "../../types/gameBoard";
import "./RulesModal.css";

interface RulesModalProps {
    open: boolean;
    onClose: () => void;
    mockMode?: boolean;
}

type RuleTile = { owner: TileOwner; text?: string; target?: boolean; marker?: TileOwner; locked?: boolean };
interface Rule {
    title: string;
    description: string;
    example: string;
    tiles: RuleTile[];
}

const tile = (owner: TileOwner, extra: Omit<RuleTile, "owner"> = {}): RuleTile => ({ owner, ...extra });

function getRules(mockMode: boolean): Rule[] {
    return [
        {
            title: "국가 선택",
            description: "한·위·촉·오 중 하나를 선택하세요. 소속 국가가 생존하는 동안에는 국가를 변경할 수 없습니다.",
            example: "한·위·촉·오 국가 색상",
            tiles: [tile("han", { text: "漢" }), tile("wei", { text: "魏" }), tile("shu", { text: "蜀" }), tile("wu", { text: "吳" })],
        },
        {
            title: "첫 점령과 영토 확장",
            description: mockMode
                ? "첫 점령은 원하는 빈 칸에서 시작합니다. 이후에는 내 영토와 상하좌우로 인접한 칸을 클릭할 수 있습니다. 인접한 미점령 칸은 즉시 점령됩니다."
                : "내 영토와 상하좌우로 인접한 미점령 칸을 점령할 수 있습니다. 최초 배치 및 클릭 가능 여부는 서버의 게임 규칙을 따릅니다.",
            example: "한나라 영토 옆 테두리 표시 칸으로 확장",
            tiles: [tile("neutral"), tile("neutral", { target: true }), tile("neutral"), tile("neutral", { target: true }), tile("han"), tile("neutral", { target: true }), tile("neutral"), tile("neutral", { target: true }), tile("neutral")],
        },
        {
            title: "경합과 마지막 클릭",
            description: mockMode
                ? "인접한 소유 타일을 최초 클릭하면 8초 경합이 시작됩니다. 타이머가 끝날 때 인접 조건을 다시 확인한 뒤 마지막 클릭 국가로 소유권을 변경합니다."
                : "경합 중 타일의 타이머가 종료되면 서버가 마지막 클릭 국가와 인접 조건을 확인해 소유권을 판정합니다. 숫자는 남은 시간, 우측 상단 색상은 마지막 클릭 국가입니다.",
            example: "위나라 영토, 남은 시간 5초, 마지막 클릭 한나라",
            tiles: [tile("wei", { text: "5", marker: "han" }), tile("han")],
        },
        {
            title: "타이머 연장과 클릭 제한",
            description: mockMode
                ? "경합 중 다른 사용자가 클릭하면 누적 시간과 참여자 수에 따라 연장량이 감소합니다. 총 배정 시간은 시연용 20초가 상한이며, 마지막 클릭 국가는 갱신됩니다. 같은 사용자는 소유권 변경 전 동일 타일을 다시 클릭할 수 없습니다."
                : "타일을 클릭하면 누적 시간과 클릭 참여자 수에 따라 타이머가 연장되며 최대 시간이 적용됩니다. 한 사용자는 소유권 변경 전까지 같은 타일을 한 번만 클릭할 수 있습니다. 다른 타일은 별도로 클릭할 수 있습니다.",
            example: "잠금 표시가 있는 타일은 재클릭 제한",
            tiles: [tile("wei", { text: "3", marker: "han", locked: true }), tile("neutral", { target: true })],
        },
        {
            title: "영토 연결성",
            description: "영토가 상하좌우 기준으로 분리되면 가장 큰 연결 영역만 유지하고 나머지는 미점령으로 돌아갑니다. 크기가 같으면 가장 오래 소유한 칸이 있는 영역을 유지합니다.",
            example: "분리된 한나라 영토 중 작은 영역은 미점령으로 전환",
            tiles: [tile("han"), tile("han"), tile("wei"), tile("neutral")],
        },
        {
            title: "국가 멸망과 재참전",
            description: mockMode
                ? "첫 점령을 하지 않은 국가는 멸망하지 않습니다. 한 번이라도 영토를 확보한 국가가 모든 칸을 잃으면 멸망합니다. 멸망 리플레이를 확인하거나 생존 국가로 재참전할 수 있습니다."
                : "모든 영토를 잃은 국가는 멸망합니다. 멸망 국가는 다시 선택할 수 없으며 게임 진행 중에는 생존 국가로 재참전할 수 있습니다.",
            example: "한나라 영토 상실 예시",
            tiles: [tile("han"), tile("wei"), tile("wei")],
        },
        {
            title: "게임 종료와 리플레이",
            description: mockMode
                ? "나머지 세 국가가 모두 멸망하면 마지막 생존 국가가 승리합니다. 결과 화면에서 국가별 멸망 리플레이와 전체 리플레이를 확인할 수 있습니다."
                : "승리 조건을 충족하면 서버가 게임을 종료하고 승자를 판정합니다. 종료 후 전체 리플레이와 멸망 국가별 기록을 확인할 수 있습니다. 승리 점령률 등 구체적인 수치는 서버 규칙을 따릅니다.",
            example: "오나라 승리 예시",
            tiles: [tile("wu"), tile("wu", { text: "勝" }), tile("wu")],
        },
    ];
}

function RuleExample({ rule }: { rule: Rule }) {
    return (
        <div className="rules-example" role="img" aria-label={rule.example}>
            <div className={`rules-example-grid rules-example-grid--${rule.tiles.length}`} aria-hidden="true">
                {rule.tiles.map((item, index) => (
                    <span key={index} className={`rules-tile rules-tile--${item.owner}${item.target ? " rules-tile--target" : ""}${item.locked ? " rules-tile--locked" : ""}`}>
                        {item.text}
                        {item.marker && <span className={`rules-tile-marker rules-tile--${item.marker}`} />}
                        {item.locked && <span className="rules-tile-lock">▣</span>}
                    </span>
                ))}
            </div>
        </div>
    );
}

function RulesModal({ open, onClose, mockMode = false }: RulesModalProps) {
    const rules = getRules(mockMode);
    return (
        <Modal open={open} onClose={onClose} title="게임 방법" className="rules-modal">
            <div className="rules-intro">
                <p>마지막 순간, 영토의 주인이 되어라.</p>
                {mockMode && <span className="rules-mode">개발용 Mock · 서버 미연동</span>}
            </div>
            <ol className="rules-list">
                {rules.map((rule, index) => (
                    <li key={rule.title} className="rules-item">
                        <RuleExample rule={rule} />
                        <div className="rules-text">
                            <h3><span className="rules-number" aria-hidden="true">{String(index + 1).padStart(2, "0")}</span>{rule.title}</h3>
                            <p>{rule.description}</p>
                        </div>
                    </li>
                ))}
            </ol>
            <div className="rules-notice">
                <p>{mockMode ? "초기 8초, 총 배정 시간 상한 20초, 연장 공식, 첫 점령 예외, 마지막 생존 국가 승리는 Mock 시연 규칙입니다. 실제 수치 및 정책은 서버 확정 규칙을 따릅니다." : "타이머 증가량·상한, 영토 연결성 처리, 최초 배치 및 종료 기준의 세부 정책은 서버 확정 규칙을 따릅니다."}</p>
                <p>게임 중 이 안내를 열어도 경합 시간은 멈추지 않습니다.</p>
            </div>
            <Button variant="primary" className="rules-confirm" onClick={onClose}>확인</Button>
        </Modal>
    );
}

export default RulesModal;

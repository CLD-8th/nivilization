import { Link, useSearchParams } from "react-router-dom";
import ReplayViewer from "../components/game/ReplayViewer";
import EventReplayViewer from "../components/game/EventReplayViewer";
import LiveReplayViewer from "../components/game/LiveReplayViewer";
import { MOCK_NATIONS } from "../mocks/mockLifecycle";
import { readMockGame } from "../mocks/mockSession";
import "./GameLifecycle.css";

function EliminationReplayPage() {
    const [params] = useSearchParams();
    if (import.meta.env.DEV && params.get("mock") === "true" && params.get("demo") === "events") {
        return <EventReplayViewer countryId={params.get("country") ?? ""} />;
    }
    const gameId = params.get("gameId");
    const countryId = params.get("country");
    if (gameId !== null) return <LiveReplayViewer key={`${gameId}:${countryId ?? ""}`} gameId={gameId} countryId={countryId ?? ""} />;
    const game = import.meta.env.DEV && params.get("mock") === "true" ? readMockGame() : undefined;
    const nation = MOCK_NATIONS.find((country) => country === params.get("country"));
    if (!game || !nation || !game.lifecycle.eliminated[nation]) return <main className="lifecycle-page lifecycle-center"><h1>국가 멸망 리플레이</h1><p>해당 국가의 멸망 기록이 없거나 서버 리플레이 API가 연결되지 않았습니다.</p><Link to="/">처음으로</Link></main>;
    const ownEliminated = Boolean(game.lifecycle.eliminated[game.nation]);
    const backTo = game.lifecycle.winner ? "/result?mock=true" : ownEliminated ? "/country?mock=true&resume=true" : `/game?mock=true&country=${game.nation}&resume=true`;
    const backLabel = game.lifecycle.winner ? "게임 결과" : ownEliminated ? "국가 재선택" : "게임 복귀";
    return <ReplayViewer key={nation} lifecycle={game.lifecycle} nation={nation} backTo={backTo} backLabel={backLabel} />;
}
export default EliminationReplayPage;

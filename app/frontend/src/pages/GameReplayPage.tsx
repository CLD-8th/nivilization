import { Link, useSearchParams } from "react-router-dom";
import ReplayViewer from "../components/game/ReplayViewer";
import EventReplayViewer from "../components/game/EventReplayViewer";
import LiveReplayViewer from "../components/game/LiveReplayViewer";
import { readMockGame } from "../mocks/mockSession";
import "./GameLifecycle.css";

function GameReplayPage() {
    const [params] = useSearchParams();
    if (import.meta.env.DEV && params.get("mock") === "true" && params.get("demo") === "events") {
        return <EventReplayViewer />;
    }
    const gameId = params.get("gameId");
    if (gameId !== null) return <LiveReplayViewer key={gameId} gameId={gameId} />;
    const game = import.meta.env.DEV && params.get("mock") === "true" ? readMockGame() : undefined;
    if (!game?.lifecycle.winner) return <main className="lifecycle-page lifecycle-center"><h1>전체 리플레이</h1><p>종료된 게임 기록이 없거나 서버 리플레이 API가 연결되지 않았습니다.</p><Link to="/">처음으로</Link></main>;
    return <ReplayViewer lifecycle={game.lifecycle} backTo="/result?mock=true" backLabel="게임 결과" />;
}
export default GameReplayPage;

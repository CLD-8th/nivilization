import { useEffect, useState } from "react";
import { Link, Navigate, useLocation, useSearchParams } from "react-router-dom";
import { identifyUser } from "../../api/identity";
import type { IdentityData } from "../../types/identity";
import { sessionDestination, sessionUrl } from "../../utils/sessionRouting";
import CountrySelectPage from "../../pages/CountrySelectPage";
import GamePage from "../../pages/GamePage";
import GameResultPage from "../../pages/GameResultPage";
import "../../pages/GameLifecycle.css";

type RoutePage = "country" | "game" | "result";
type Recovery = { key: string; attempt: number; identity: IdentityData } | { key: string; attempt: number; error: string };

function VerifiedSession({ page }: { page: RoutePage }) {
    const location = useLocation();
    const [attempt, setAttempt] = useState(0);
    const [recovery, setRecovery] = useState<Recovery>();
    const key = location.key;

    useEffect(() => {
        let active = true;
        identifyUser().then((identity) => {
            if (active) setRecovery({ key, attempt, identity });
        }).catch((error: unknown) => {
            if (active) setRecovery({ key, attempt, error: error instanceof Error ? error.message : "사용자 식별 실패" });
        });
        // Shared identity POST is not aborted on StrictMode cleanup; stale results are ignored.
        return () => { active = false; };
    }, [key, attempt]);

    const current = recovery?.key === key && recovery.attempt === attempt ? recovery : undefined;
    if (!current || "error" in current) return (
        <main className="lifecycle-page lifecycle-center">
            <h1>게임 접속</h1>
            <p role="status">{current && "error" in current ? current.error : "서버에서 접속 정보를 확인하는 중입니다."}</p>
            {current && "error" in current && <button type="button" onClick={() => setAttempt((n) => n + 1)}>다시 연결</button>}
            <Link to="/">처음으로</Link>
        </main>
    );
    const destination = sessionDestination(current.identity);
    if (destination.path === "/") return <Navigate replace to="/" state={{ notice: destination.notice }} />;
    if (destination.path !== `/${page}` || destination.path === "/result") {
        return <Navigate replace to={sessionUrl(destination)} state={{ identity: current.identity }} />;
    }
    return page === "country" ? <CountrySelectPage identity={current.identity} /> : <GamePage identity={current.identity} />;
}

export default function SessionRoute({ page }: { page: RoutePage }) {
    const location = useLocation();
    const [params] = useSearchParams();
    const state = location.state as { mockMode?: boolean } | null;
    const mock = import.meta.env.DEV && (params.get("mock") === "true" || (page !== "result" && state?.mockMode === true));
    if (mock) return page === "country" ? <CountrySelectPage /> : page === "game" ? <GamePage /> : <GameResultPage />;
    // A concrete historical result remains addressable even after GAM-001 moves to a new game.
    if (page === "result" && params.has("gameId")) return <GameResultPage />;
    return <VerifiedSession key={page} page={page} />;
}

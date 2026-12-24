import type { IdentityData } from "../types/identity";

export function isGameEnded(status: string | null | undefined): boolean {
    return status === "ENDED" || status === "FINISHED";
}

export type SessionDestination =
    | { path: "/game" | "/country" }
    | { path: "/result"; gameId: string }
    | { path: "/"; notice: string };

export function sessionDestination(identity: IdentityData): SessionDestination {
    if (!identity.gameId) return { path: "/", notice: "현재 진행 중인 게임이 없습니다." };
    if (isGameEnded(identity.gameStatus)) return { path: "/result", gameId: identity.gameId };
    if (identity.gameStatus === "READY") return { path: "/", notice: "아직 게임이 시작되지 않았습니다." };
    if (identity.gameStatus !== "RUNNING") return { path: "/", notice: "게임 상태를 확인할 수 없습니다." };
    if (!identity.countryId || identity.countryStatus === "ELIMINATED") return { path: "/country" };
    if (identity.countryStatus === "ALIVE") return { path: "/game" };
    return { path: "/", notice: "소속 국가의 상태를 확인해 주세요." };
}

export function sessionUrl(destination: SessionDestination): string {
    return destination.path === "/result" ? `/result?gameId=${encodeURIComponent(destination.gameId)}` : destination.path;
}

export type GameConnectionStatus = "normal" | "delayed" | "disconnected" | "recovering";

export const CONNECTION_LABELS: Record<GameConnectionStatus, string> = {
    normal: "연결 정상",
    delayed: "응답 지연",
    disconnected: "연결 장애",
    recovering: "복구 중",
};

export function isConnectionBlocked(status: GameConnectionStatus) {
    return status === "disconnected" || status === "recovering";
}

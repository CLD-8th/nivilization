
import { useCallback, useEffect, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import Button from "../components/common/Button";
import DecorativeMap from "../components/game/DecorativeMap";
import RulesModal from "../components/overlays/RulesModal";
import { identifyUser } from "../api/identity";
import { ApiError } from "../api/ApiError";
import {
    getReplayFileDownloadUrl,
    getReplayFileList,
    type ReplayFile,
    type ReplayFileKind,
} from "../api/replayFiles";
import { sessionDestination, sessionUrl } from "../utils/sessionRouting";

import "./EntryPage.css";


type ConnectionStatus = "idle" | "connected" | "error";

const replayKindLabels: Record<ReplayFileKind, string> = {
    FIRST_FALLEN: "첫 번째 멸망 리플레이",
    SECOND_FALLEN: "두 번째 멸망 리플레이",
    FINAL: "최종 리플레이",
};

function formatReplayDate(value: number): string {
    return new Date(value).toLocaleString("ko-KR");
}

function getCountryName(countryId: string | null): string {
    if (countryId === null) return "마지막 두 국가 공용";

    const names: Record<string, string> = {
        "1": "위",
        "2": "촉",
        "3": "오",
        "4": "한",
    };

    return names[countryId] ?? `${countryId}번 국가`;
}

function formatFileSize(size: number | null): string {
    if (size === null) return "크기 확인 중";
    if (size < 1024) return `${size} B`;
    if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
    return `${(size / (1024 * 1024)).toFixed(1)} MB`;
}

function replayErrorMessage(error: unknown): string {
    if (error instanceof ApiError) {
        if (error.code === "SHARED_STATE_UNAVAILABLE") {
            return "현재 환경에서는 리플레이 파일을 조회할 수 없습니다.";
        }
        if (error.code === "REPLAY_FILE_NOT_READY") {
            return "리플레이 파일이 아직 준비되지 않았습니다.";
        }
        if (error.code === "REPLAY_FILE_NOT_FOUND") {
            return "리플레이 파일이 없거나 보관 기간이 만료됐습니다.";
        }
    }

    return "리플레이 요청에 실패했습니다. 잠시 후 다시 시도해 주세요.";
}


function EntryPage() {
    const navigate = useNavigate();
    const location = useLocation();
    const isMockMode = import.meta.env.DEV &&
        new URLSearchParams(location.search).get("mock") === "true";

    function startMock() {
        if (!import.meta.env.DEV) return;
        navigate("/country?mock=true", { state: { mockMode: true } });
    }

    const [isRulesOpen, setIsRulesOpen] = useState(false);
    const [isLoading, setIsLoading] = useState(false);
    const [notice, setNotice] = useState(() => {
        const state = location.state as { notice?: unknown } | null;
        return typeof state?.notice === "string" ? state.notice : "";
    });

    const [connectionStatus, setConnectionStatus] =
        useState<ConnectionStatus>("idle");

    const [replayGames, setReplayGames] = useState<Awaited<
        ReturnType<typeof getReplayFileList>
    >["games"]>([]);
    const [replayLoading, setReplayLoading] = useState(!isMockMode);
    const [replayError, setReplayError] = useState("");
    const [downloadingFile, setDownloadingFile] = useState<string | null>(null);
    const [downloadError, setDownloadError] = useState("");

    const loadReplayFiles = useCallback(async (signal: AbortSignal) => {
        try {
            const result = await getReplayFileList(20, signal);
            if (!signal.aborted) setReplayGames(result.games);
        } catch (error) {
            if (!signal.aborted) {
                setReplayError(replayErrorMessage(error));
            }
        } finally {
            if (!signal.aborted) setReplayLoading(false);
        }
    }, []);

    useEffect(() => {
        if (isMockMode) return;

        const controller = new AbortController();

        getReplayFileList(20, controller.signal)
            .then((result) => {
                if (!controller.signal.aborted) {
                    setReplayGames(result.games);
                }
            })
            .catch((error: unknown) => {
                if (!controller.signal.aborted) {
                    setReplayError(replayErrorMessage(error));
                }
            })
            .finally(() => {
                if (!controller.signal.aborted) {
                    setReplayLoading(false);
                }
            });

        return () => controller.abort();
    }, [isMockMode]);

    function refreshReplayFiles() {
        setReplayLoading(true);
        setReplayError("");
        void loadReplayFiles(new AbortController().signal);
    }

    async function handleReplayDownload(
        gameId: string,
        file: ReplayFile
    ) {
        const key = `${gameId}:${file.kind}`;

        if (downloadingFile !== null || file.status !== "READY") return;

        setDownloadingFile(key);
        setDownloadError("");

        try {
            const result = await getReplayFileDownloadUrl(gameId, file.kind);
            window.location.assign(result.url);
        } catch (error) {
            setDownloadError(replayErrorMessage(error));
        } finally {
            setDownloadingFile(null);
        }
    }

    async function handleStart() {
        if (isLoading) return;
        if (isMockMode) {
            startMock();
            return;
        }

        setIsLoading(true);
        setNotice("");

        try {
            const identity = await identifyUser();

            setConnectionStatus("connected");

            const destination = sessionDestination(identity);
            if (destination.path === "/") setNotice(destination.notice);
            else navigate(sessionUrl(destination), { state: { identity } });
        } catch (error) {
            console.error("Identity request failed:", error);

            setConnectionStatus("error");
            setNotice(
                "서버에 연결할 수 없습니다. 다시 시도해 주세요.",
            );
        } finally {
            setIsLoading(false);
        }
    }

    const connectionLabel = isMockMode ? "개발용 Mock · 서버 미연동" : {
        idle: "서비스 연결 미확인",
        connected: "서비스 연결 확인",
        error: "서비스 연결 오류",
    }[connectionStatus];

    return (
        <main className="entry-page">
            <div
                className="entry-background"
                aria-hidden="true"
            >
                <DecorativeMap />
                <div className="entry-background-dim" />
            </div>

            <section className="entry-content">
                <div className="entry-card">
                    <span className="entry-label">
                        NIVILIZATION
                    </span>

                    <div className="entry-heading">
                        <h1 className="entry-title">
                            눈치 전쟁
                        </h1>

                        <p className="entry-description">
                            마지막 순간, 영토의 주인이 되어라.
                        </p>
                    </div>

                    {notice && (
                        <p
                            className="entry-notice"
                            role="status"
                        >
                            {notice}
                        </p>
                    )}

                    <div className="entry-actions">
                        <Button
                            variant="primary"
                            className="entry-button"
                            onClick={handleStart}
                            disabled={isLoading}
                            aria-busy={isLoading}
                        >
                            {isLoading ? (
                                <>
                                    <span
                                        className="entry-spinner"
                                        aria-hidden="true"
                                    />
                                    연결 중
                                </>
                            ) : (
                                <>
                                    <svg
                                        width="20"
                                        height="20"
                                        viewBox="0 0 24 24"
                                        aria-hidden="true"
                                    >
                                        <path
                                            d="M8 5V19L20 12Z"
                                            fill="currentColor"
                                        />
                                    </svg>
                                    {isMockMode ? "Mock 게임 시작" : "게임 시작"}
                                </>
                            )}
                        </Button>

                        {import.meta.env.DEV && !isMockMode && (
                            <Button
                                variant="secondary"
                                className="entry-button entry-mock-button"
                                disabled={isLoading}
                                onClick={startMock}
                            >
                                개발용 Mock 시작
                            </Button>
                        )}

                        <Button
                            variant="secondary"
                            className="entry-button entry-rules-button"
                            onClick={() => setIsRulesOpen(true)}
                        >
                            <svg
                                width="20"
                                height="20"
                                viewBox="0 0 24 24"
                                fill="none"
                                stroke="currentColor"
                                strokeWidth="2"
                                aria-hidden="true"
                            >
                                <rect
                                    x="5"
                                    y="3"
                                    width="14"
                                    height="18"
                                    rx="2"
                                />
                                <path d="M9 8H15M9 12H15M9 16H13" />
                            </svg>

                            게임 방법
                        </Button>

                        <Button
                            variant="secondary"
                            className="entry-button entry-replay-file-button"
                            onClick={() => navigate("/replay/file")}
                        >
                            리플레이 파일 올리기
                        </Button>
                    </div>
                </div>
                {!isMockMode && (
                    <section
                        className="entry-replay-panel"
                        aria-labelledby="entry-replay-title"
                    >
                        <div className="entry-replay-heading">
                            <div>
                                <h2 id="entry-replay-title">
                                    최근 게임 리플레이
                                </h2>
                                <p>
                                    종료된 게임의 리플레이 파일을 내려받을 수 있습니다.
                                </p>
                            </div>

                            <Button
                                variant="secondary"
                                className="entry-replay-refresh"
                                onClick={refreshReplayFiles}
                                disabled={replayLoading}
                            >
                                {replayLoading ? "조회 중" : "새로고침"}
                            </Button>
                        </div>

                        {replayLoading && (
                            <p className="entry-replay-message" role="status">
                                리플레이 목록을 불러오는 중입니다.
                            </p>
                        )}

                        {replayError && (
                            <div className="entry-replay-error" role="alert">
                                <span>{replayError}</span>
                                <Button
                                    variant="secondary"
                                    onClick={refreshReplayFiles}
                                >
                                    다시 시도
                                </Button>
                            </div>
                        )}

                        {!replayLoading && !replayError && replayGames.length === 0 && (
                            <p className="entry-replay-message">
                                아직 등록된 리플레이가 없습니다.
                            </p>
                        )}

                        {replayGames.length > 0 && (
                            <div className="entry-replay-list">
                                {replayGames.map((game) => (
                                    <article
                                        className="entry-replay-game"
                                        key={game.gameId}
                                    >
                                        <div className="entry-replay-game-header">
                                            <div>
                                                <h3>게임 #{game.gameId}</h3>
                                                <p>
                                                    시작 {formatReplayDate(game.startedAt)}
                                                    <span aria-hidden="true"> · </span>
                                                    종료 {formatReplayDate(game.endedAt)}
                                                </p>
                                            </div>

                                            <span
                                                className={`entry-replay-game-status entry-replay-status-${game.status.toLowerCase()}`}
                                            >
                                                {game.status === "READY" ? "파일 준비 완료" : "파일 생성 중"}
                                            </span>
                                        </div>

                                        {game.files.length === 0 ? (
                                            <p className="entry-replay-message">
                                                리플레이 파일 정보를 생성하고 있습니다.
                                            </p>
                                        ) : (
                                            <ul className="entry-replay-files">
                                                {game.files.map((file) => {
                                                    const key = `${game.gameId}:${file.kind}`;
                                                    const isDownloading = downloadingFile === key;

                                                    return (
                                                        <li
                                                            className="entry-replay-file"
                                                            key={file.kind}
                                                        >
                                                            <div className="entry-replay-file-info">
                                                                <strong>
                                                                    {replayKindLabels[file.kind]}
                                                                </strong>
                                                                <span>
                                                                    {getCountryName(file.countryId)}
                                                                    {" · "}
                                                                    {formatFileSize(file.fileSize)}
                                                                </span>
                                                                {file.expiresAt !== null && (
                                                                    <span>
                                                                        만료 {formatReplayDate(file.expiresAt)}
                                                                    </span>
                                                                )}
                                                            </div>

                                                            <div className="entry-replay-file-action">
                                                                <span
                                                                    className={`entry-replay-file-status entry-replay-status-${file.status.toLowerCase()}`}
                                                                >
                                                                    {file.status === "READY" ? "준비 완료" : "생성 중"}
                                                                </span>

                                                                <Button
                                                                    variant="secondary"
                                                                    className="entry-replay-download"
                                                                    disabled={
                                                                        file.status !== "READY" ||
                                                                        downloadingFile !== null
                                                                    }
                                                                    onClick={() => {
                                                                        void handleReplayDownload(game.gameId, file);
                                                                    }}
                                                                >
                                                                    {isDownloading ? "요청 중..." : "다운로드"}
                                                                </Button>
                                                            </div>
                                                        </li>
                                                    );
                                                })}
                                            </ul>
                                        )}
                                    </article>
                                ))}
                            </div>
                        )}

                        {downloadError && (
                            <p className="entry-replay-error-message" role="alert">
                                {downloadError}
                            </p>
                        )}
                    </section>
                )}
            </section>

            <footer className="entry-footer">
                <div
                    className="entry-connection"
                    role="status"
                >
                    <span
                        className={`connection-dot connection-dot-${connectionStatus}`}
                        aria-hidden="true"
                    />
                    {connectionLabel}
                </div>

                <span className="entry-brand">
                    19 × 19
                </span>
            </footer>

            <RulesModal
                open={isRulesOpen}
                mockMode={isMockMode}
                onClose={() => setIsRulesOpen(false)}
            />
        </main>
    );
}

export default EntryPage;

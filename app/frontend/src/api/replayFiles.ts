import { readApiError } from "./ApiError";

export type ReplayFileKind =
    | "FIRST_FALLEN"
    | "SECOND_FALLEN"
    | "FINAL";

export type ReplayFileStatus = "PROCESSING" | "READY";

export interface ReplayFile {
    kind: ReplayFileKind;
    countryId: string | null;
    status: ReplayFileStatus;
    fileSize: number | null;
    expiresAt: number | null;
}

export interface ReplayGame {
    gameId: string;
    startedAt: number;
    endedAt: number;
    status: ReplayFileStatus;
    files: ReplayFile[];
}

export interface ReplayFileList {
    games: ReplayGame[];
}

export interface ReplayDownloadUrl {
    url: string;
    expiresAt: number;
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" &&
        value !== null &&
        !Array.isArray(value);
}

function positiveId(value: unknown): value is string {
    return typeof value === "string" &&
        /^[1-9][0-9]*$/.test(value);
}

function epoch(value: unknown): value is number {
    return typeof value === "number" &&
        Number.isSafeInteger(value) &&
        value > 0;
}

function validFileSize(value: unknown): value is number {
    return typeof value === "number" &&
        Number.isSafeInteger(value) &&
        value >= 0;
}

function isReplayKind(value: unknown): value is ReplayFileKind {
    return value === "FIRST_FALLEN" ||
        value === "SECOND_FALLEN" ||
        value === "FINAL";
}

function isStatus(value: unknown): value is ReplayFileStatus {
    return value === "PROCESSING" || value === "READY";
}

function invalidResponse(): never {
    throw new Error("리플레이 파일 서버 응답 형식이 올바르지 않습니다.");
}

async function readData(
    response: Response,
    label: string
): Promise<Record<string, unknown>> {
    if (!response.ok) {
        throw await readApiError(response, label);
    }

    const body: unknown = await response.json().catch(() => null);

    if (!isRecord(body) || !isRecord(body.data)) {
        invalidResponse();
    }

    return body.data;
}

function parseReplayFile(value: unknown): ReplayFile {
    if (!isRecord(value) ||
        !isReplayKind(value.kind) ||
        !isStatus(value.status) ||
        !(value.countryId === null || positiveId(value.countryId)) ||
        !(value.fileSize === null || validFileSize(value.fileSize)) ||
        !(value.expiresAt === null || epoch(value.expiresAt))) {
        invalidResponse();
    }

    return {
        kind: value.kind,
        countryId: value.countryId,
        status: value.status,
        fileSize: value.fileSize,
        expiresAt: value.expiresAt,
    };
}

function parseReplayGame(value: unknown): ReplayGame {
    if (!isRecord(value) ||
        !positiveId(value.gameId) ||
        !epoch(value.startedAt) ||
        !epoch(value.endedAt) ||
        !isStatus(value.status) ||
        !Array.isArray(value.files) ||
        value.files.length > 3) {
        invalidResponse();
    }

    return {
        gameId: value.gameId,
        startedAt: value.startedAt,
        endedAt: value.endedAt,
        status: value.status,
        files: value.files.map(parseReplayFile),
    };
}

function requestSignal(signal?: AbortSignal): AbortSignal {
    const timeout = AbortSignal.timeout(15_000);

    return signal
        ? AbortSignal.any([signal, timeout])
        : timeout;
}

export async function getReplayFileList(
    limit = 20,
    signal?: AbortSignal
): Promise<ReplayFileList> {
    if (!Number.isInteger(limit) || limit < 1 || limit > 50) {
        throw new Error("리플레이 목록 조회 범위가 올바르지 않습니다.");
    }

    const response = await fetch(
        `/api/v1/replay-files?limit=${limit}`,
        {
            method: "GET",
            credentials: "same-origin",
            cache: "no-store",
            headers: { Accept: "application/json" },
            signal: requestSignal(signal),
        }
    );

    const data = await readData(response, "리플레이 파일 목록 조회 실패");

    if (!Array.isArray(data.games)) {
        invalidResponse();
    }

    return { games: data.games.map(parseReplayGame) };
}

export async function getReplayFileDownloadUrl(
    gameId: string,
    kind: ReplayFileKind,
    signal?: AbortSignal
): Promise<ReplayDownloadUrl> {
    if (!positiveId(gameId) || !isReplayKind(kind)) {
        throw new Error("리플레이 다운로드 요청 값이 올바르지 않습니다.");
    }

    const response = await fetch(
        `/api/v1/replay-files/${encodeURIComponent(gameId)}/${kind}/download-url`,
        {
            method: "GET",
            credentials: "same-origin",
            cache: "no-store",
            headers: { Accept: "application/json" },
            signal: requestSignal(signal),
        }
    );

    const data = await readData(response, "리플레이 다운로드 URL 발급 실패");

    if (typeof data.url !== "string" || !epoch(data.expiresAt)) {
        invalidResponse();
    }

    let parsedUrl: URL;

    try {
        parsedUrl = new URL(data.url);
    } catch {
        invalidResponse();
    }

    if (parsedUrl.protocol !== "https:") {
        invalidResponse();
    }

    return {
        url: data.url,
        expiresAt: data.expiresAt,
    };
}

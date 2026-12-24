import { parseEvent, type ReplayHistoryEvent } from "../api/replay";
import { parseGameResult, type GameResultData } from "../api/lifecycle";
import { parseSnapshot } from "../api/snapshot";
import type { GameSnapshot } from "../types/snapshot";
import { reconstructOwnership, type OwnershipReplay } from "./ownershipReplay";

// 리플레이 기록 파일. 서버 없이도 지도를 복원해 재생할 수 있도록
// 종료된 게임판(snapshot), 게임 결과(result), 사건 목록(events)을 한 파일에 담는다.
export const REPLAY_FILE_FORMAT = "nivilization-replay";
export const REPLAY_FILE_VERSION = 1;
// 브라우저에서 다시 읽을 수 있는 크기의 상한(파일 한 개)
export const REPLAY_FILE_MAX_BYTES = 20 * 1024 * 1024;
const MAX_EVENTS = 200_000;

export interface ReplayFile {
    format: typeof REPLAY_FILE_FORMAT;
    version: typeof REPLAY_FILE_VERSION;
    gameId: string;
    savedAt: number;
    snapshot: GameSnapshot;
    result: GameResultData;
    events: ReplayHistoryEvent[];
}

export interface LoadedReplayFile {
    file: ReplayFile;
    ownership: OwnershipReplay;
}

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function buildReplayFile(
    gameId: string,
    snapshot: GameSnapshot,
    result: GameResultData,
    events: ReplayHistoryEvent[],
    savedAt: number = Date.now(),
): ReplayFile {
    return { format: REPLAY_FILE_FORMAT, version: REPLAY_FILE_VERSION, gameId, savedAt, snapshot, result, events };
}

export function replayFileName(file: ReplayFile) {
    return `nivilization-replay-game${file.gameId}.json`;
}

export function serializeReplayFile(file: ReplayFile) {
    return JSON.stringify(file);
}

// 올린 파일의 내용을 검사하고 지도 복원까지 끝낸다. 형식이 맞지 않으면 이유가 담긴 오류를 던진다.
export function parseReplayFile(text: string): LoadedReplayFile {
    let raw: unknown;
    try {
        raw = JSON.parse(text);
    } catch {
        throw new Error("리플레이 파일을 읽을 수 없습니다. JSON 형식이 아닙니다.");
    }
    if (!record(raw) || raw.format !== REPLAY_FILE_FORMAT) throw new Error("리플레이 기록 파일이 아닙니다.");
    if (raw.version !== REPLAY_FILE_VERSION) throw new Error(`지원하지 않는 파일 버전입니다(${String(raw.version)}).`);
    if (typeof raw.gameId !== "string" || !/^[1-9][0-9]*$/.test(raw.gameId) ||
        typeof raw.savedAt !== "number" || !Number.isSafeInteger(raw.savedAt) ||
        !Array.isArray(raw.events) || raw.events.length > MAX_EVENTS) {
        throw new Error("리플레이 파일의 기본 정보가 올바르지 않습니다.");
    }
    const snapshot = parseSnapshot({ data: raw.snapshot });
    const result = parseGameResult({ data: raw.result });
    const events: ReplayHistoryEvent[] = [];
    const ids = new Set<string>();
    for (const value of raw.events) {
        const event = parseEvent(value);
        if (ids.has(event.eventId) || (events.length > 0 && event.eventAt < events[events.length - 1].eventAt)) {
            throw new Error("리플레이 사건 목록의 순서가 올바르지 않습니다.");
        }
        ids.add(event.eventId);
        events.push(event);
    }
    const file: ReplayFile = {
        format: REPLAY_FILE_FORMAT, version: REPLAY_FILE_VERSION, gameId: raw.gameId, savedAt: raw.savedAt,
        snapshot, result, events,
    };
    // 종료 기록, 최종 영토 수, 영토 변경 기록이 서로 맞는지 확인하며 지도를 복원한다.
    return { file, ownership: reconstructOwnership(snapshot, events, result) };
}

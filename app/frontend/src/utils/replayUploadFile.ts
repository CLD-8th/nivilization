import { parseEvent, type ReplayHistoryEvent } from "../api/replay";
import { REPLAY_FILE_FORMAT, parseReplayFile } from "./replayFile";
import type { GameBoardData, NationOwner } from "../types/gameBoard";
import type { OwnershipReplay } from "./ownershipReplay";
import { SERVER_NATIONS } from "./snapshotMapper";

const MAX_EVENTS = 200_000;
const BOARD_WIDTH = 19;
const BOARD_HEIGHT = 19;

type RecordValue = Record<string, unknown>;
type FinalTile = {
    tileId: string;
    x: number;
    y: number;
    countryId: string | null;
};
type TileChange = { index: number; owner: string | null };
type ServerReplayKind = "FIRST_FALLEN" | "SECOND_FALLEN" | "FINAL";
type ParsedReplayUpload = { events: ReplayHistoryEvent[]; ownership: OwnershipReplay; countryId?: string };

function record(value: unknown): value is RecordValue {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function fail(message: string): never {
    throw new Error(message);
}

function positiveId(value: unknown): value is string {
    return typeof value === "string" && /^[1-9][0-9]*$/.test(value);
}

function positiveInteger(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

function nonnegativeInteger(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function nation(id: string): NationOwner {
    const value = SERVER_NATIONS[id];
    if (!value) fail(`지원하지 않는 국가 ID: ${id}`);
    return value;
}

function fromLegacyFile(text: string): ParsedReplayUpload {
    const { file, ownership } = parseReplayFile(text);
    return { events: file.events, ownership };
}

/**
 * Accepts browser-exported nivilization-replay files and server-generated
 * FIRST_FALLEN, SECOND_FALLEN, and FINAL files. All are normalized for Player.
 */
export function parseReplayUploadFile(text: string): ParsedReplayUpload {
    let raw: unknown;
    try {
        raw = JSON.parse(text);
    } catch {
        // Reuse the existing parser's established JSON syntax error message.
        return fromLegacyFile(text);
    }

    if (record(raw) && raw.format === REPLAY_FILE_FORMAT) {
        return fromLegacyFile(text);
    }

    if (record(raw) && (raw.kind === "FINAL" || raw.kind === "FIRST_FALLEN" || raw.kind === "SECOND_FALLEN")) {
        return parseServerReplay(raw);
    }

    // Preserve the existing validation messages for all other/unknown formats.
    return fromLegacyFile(text);
}

function parseServerReplay(raw: RecordValue): ParsedReplayUpload {
    if (raw.formatVersion !== 1) {
        fail(`지원하지 않는 서버 리플레이 파일 버전입니다(${String(raw.formatVersion)}).`);
    }
    const kind = raw.kind as ServerReplayKind;
    const isFinal = kind === "FINAL";
    let eliminatedCountryId: string | undefined;
    if (isFinal) {
        if (raw.countryId !== null) fail("전체 게임 리플레이(FINAL)의 countryId는 null이어야 합니다.");
    } else {
        const countryId = raw.countryId;
        if (!positiveId(countryId)) fail("멸망 리플레이 파일의 countryId가 올바르지 않습니다.");
        eliminatedCountryId = countryId;
    }
    if (!(positiveId(raw.gameId) || positiveInteger(raw.gameId))) {
        fail("서버 리플레이의 게임 ID가 올바르지 않습니다.");
    }
    if (!positiveInteger(raw.startedAt) || !positiveInteger(raw.endedAt) || raw.endedAt < raw.startedAt) {
        fail("서버 리플레이의 게임 시간이 올바르지 않습니다.");
    }
    if (!record(raw.map) || raw.map.width !== BOARD_WIDTH || raw.map.height !== BOARD_HEIGHT) {
        fail(`지원하지 않는 게임판 크기입니다. ${BOARD_WIDTH} × ${BOARD_HEIGHT} 게임판만 재생할 수 있습니다.`);
    }

    if (!Array.isArray(raw.countries) || raw.countries.length !== 4) {
        fail("서버 리플레이의 국가 목록이 올바르지 않습니다.");
    }
    const countryIds = new Set<string>();
    for (const value of raw.countries) {
        if (!record(value) || !positiveId(value.countryId) ||
            typeof value.name !== "string" || !value.name.trim() || countryIds.has(value.countryId)) {
            fail("서버 리플레이의 국가 데이터가 올바르지 않습니다.");
        }
        nation(value.countryId);
        countryIds.add(value.countryId);
    }
    if (countryIds.size !== 4 || Object.keys(SERVER_NATIONS).some((id) => !countryIds.has(id))) {
        fail("서버 리플레이의 국가 구성이 현재 게임과 일치하지 않습니다.");
    }

    if (!Array.isArray(raw.initialTiles) || raw.initialTiles.length !== BOARD_WIDTH * BOARD_HEIGHT) {
        fail("서버 리플레이의 초기 지도 타일 수가 올바르지 않습니다.");
    }
    const initialTiles: FinalTile[] = [];
    const tileIds = new Set<string>();
    const coordinates = new Set<string>();
    const initialOwners = new Map<string, string | null>();

    for (const value of raw.initialTiles) {
        if (!record(value) || !positiveId(value.tileId) ||
            !nonnegativeInteger(value.x) || !nonnegativeInteger(value.y) ||
            value.x >= BOARD_WIDTH || value.y >= BOARD_HEIGHT ||
            !(value.countryId === null || positiveId(value.countryId))) {
            fail("서버 리플레이의 초기 타일 데이터가 올바르지 않습니다.");
        }
        if (tileIds.has(value.tileId) || coordinates.has(`${value.x}-${value.y}`)) {
            fail("서버 리플레이에 중복 타일 ID 또는 좌표가 있습니다.");
        }
        if (value.countryId !== null && !countryIds.has(value.countryId)) {
            fail(`초기 지도에 등록되지 않은 국가 ID가 있습니다: ${value.countryId}`);
        }

        tileIds.add(value.tileId);
        coordinates.add(`${value.x}-${value.y}`);
        initialOwners.set(value.tileId, value.countryId);
        initialTiles.push({
            tileId: value.tileId,
            x: value.x,
            y: value.y,
            countryId: value.countryId,
        });
    }
    if (coordinates.size !== BOARD_WIDTH * BOARD_HEIGHT) {
        fail("서버 리플레이의 초기 지도가 완전하지 않습니다.");
    }

    if (!Array.isArray(raw.events) || raw.events.length === 0 || raw.events.length > MAX_EVENTS) {
        fail("서버 리플레이의 사건 목록이 비어 있거나 재생 한도를 초과했습니다.");
    }

    const events: ReplayHistoryEvent[] = [];
    const eventIds = new Set<string>();
    const histories = new Map<string, TileChange[]>();
    const currentOwners = new Map(initialOwners);
    let previousEventAt = 0;

    for (let index = 0; index < raw.events.length; index++) {
        const event = parseEvent(raw.events[index]);
        if (eventIds.has(event.eventId)) {
            fail(`중복된 리플레이 사건 ID가 있습니다: ${event.eventId}`);
        }
        if (event.eventAt < previousEventAt) {
            fail("서버 리플레이의 사건 시간 순서가 올바르지 않습니다.");
        }
        previousEventAt = event.eventAt;
        eventIds.add(event.eventId);

        for (const id of [event.countryId, event.previousCountryId, event.killerCountryId]) {
            if (id !== null && !countryIds.has(id)) {
                fail(`사건에 등록되지 않은 국가 ID가 있습니다: ${id}`);
            }
        }
        if (event.tileId !== null && !tileIds.has(event.tileId)) {
            fail(`사건에 존재하지 않는 타일 ID가 있습니다: ${event.tileId}`);
        }

        if (event.eventType === "captured" || event.eventType === "released") {
            if (event.tileId === null) {
                fail("영토 변경 사건의 타일 정보가 없습니다.");
            }
            // A capture may take a previously neutral tile, so its previous
            // country ID is allowed to be null. A release must have an owner.
            if (event.eventType === "captured" && event.countryId === null) {
                fail("점령 사건에 새 소유 국가가 없습니다.");
            }
            if (event.eventType === "released" && event.previousCountryId === null) {
                fail("영토 해방 사건의 이전 국가 정보가 없습니다.");
            }

            const tileId = event.tileId;
            const actualOwner = currentOwners.get(tileId);
            if (actualOwner !== event.previousCountryId) {
                fail(`영토 변경 기록이 초기 지도와 일치하지 않습니다. 타일 ID: ${tileId}`);
            }
            const nextOwner = event.eventType === "captured" ? event.countryId : null;
            currentOwners.set(tileId, nextOwner);
            const changes = histories.get(tileId) ?? [];
            changes.push({ index, owner: nextOwner });
            histories.set(tileId, changes);
        }

        events.push(event);
    }

    if (isFinal) {
        const endEvents = events.filter((event) => event.eventType === "game_end");
        if (endEvents.length !== 1 || events[events.length - 1].eventType !== "game_end" ||
            endEvents[0].countryId === null) {
            fail("전체 게임 종료 사건(game_end)이 올바르지 않습니다.");
        }
    } else {
        const fallenEvents = events.filter((event) => event.eventType === "fallen");
        const expectedFallenCount = kind === "FIRST_FALLEN" ? 1 : 2;
        const lastEvent = events[events.length - 1];
        if (fallenEvents.length !== expectedFallenCount || lastEvent.eventType !== "fallen" ||
            lastEvent.countryId !== eliminatedCountryId) {
            fail(`${kind} 파일의 마지막 멸망 사건 또는 국가 정보가 올바르지 않습니다.`);
        }
    }

    const sortedTiles = [...initialTiles].sort((a, b) => a.y - b.y || a.x - b.x);
    const initialBoard: GameBoardData = {
        rows: BOARD_HEIGHT,
        cols: BOARD_WIDTH,
        tiles: sortedTiles.map((tile) => ({
            id: tile.tileId,
            row: tile.y,
            col: tile.x,
            owner: tile.countryId === null ? "neutral" : nation(tile.countryId),
        })),
    };

    const ownership: OwnershipReplay = {
        boardAt(count: number) {
            const eventCount = Math.max(0, Math.min(events.length, Math.floor(count)));
            return {
                ...initialBoard,
                tiles: initialBoard.tiles.map((tile) => {
                    const changes = histories.get(tile.id) ?? [];
                    let low = 0;
                    let high = changes.length;
                    while (low < high) {
                        const middle = (low + high) >>> 1;
                        if (changes[middle].index < eventCount) low = middle + 1;
                        else high = middle;
                    }
                    const ownerId = low === 0
                        ? initialOwners.get(tile.id) ?? null
                        : changes[low - 1].owner;
                    return {
                        ...tile,
                        owner: ownerId === null ? "neutral" as const : nation(ownerId),
                    };
                }),
            };
        },
    };

    return { events, ownership, ...(eliminatedCountryId ? { countryId: eliminatedCountryId } : {}) };
}

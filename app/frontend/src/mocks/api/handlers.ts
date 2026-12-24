import { http, HttpResponse, delay } from "msw";
import { countries, mockSnapshot, mockChanges } from "./fixtures";
import { MockClickGame } from "./clickGame";
import { lifecycleSnapshot, lifecycleChanges } from "./lifecycleGame";

// Session scenarios persist only within this tab; normal MSW scenarios keep their old behavior.
const explicitScenario = new URLSearchParams(window.location.search).get("scenario");
const SESSION_KEY = "niv-msw-session-scenario";
const scenario = explicitScenario ?? sessionStorage.getItem(SESSION_KEY) ?? "ok";
const sessionMode = scenario.startsWith("session-");
if (sessionMode) sessionStorage.setItem(SESSION_KEY, scenario);
else sessionStorage.removeItem(SESSION_KEY);
const selectionKey = `${SESSION_KEY}:${scenario}:country`;
const GAME_ID = "1";
const defaultCountry = scenario === "session-eliminated" ? "2" : scenario === "session-alive" || scenario === "session-ended" ? "1" : null;
const savedCountry = sessionMode ? sessionStorage.getItem(selectionKey) : null;
let selectedCountryId: string | null = savedCountry === null ? defaultCountry : savedCountry || null;
let changesCalls = 0;
const sessionLifecycle = scenario === "session-eliminated" || scenario === "session-ended";
const startedKey = `${SESSION_KEY}:${scenario}:started`;
const savedStart = sessionLifecycle ? sessionStorage.getItem(startedKey) : null;
let startedAt: number | undefined = sessionLifecycle ? (savedStart ? Number(savedStart) : Date.now() - 6000) : undefined;
if (sessionLifecycle && startedAt !== undefined) sessionStorage.setItem(startedKey, String(startedAt));
const clickMode = ["click", "clickstale", "clicklost", "clickforbidden", "clickwin"].includes(scenario);
let clickGame: MockClickGame | undefined;
let forcedStale = false;
let identityCalls = 0;
const lifecycleMode = /^(fallen|finished)(resync|rep503)?$/.test(scenario) || sessionLifecycle;
const finishedMode = scenario.startsWith("finished") || scenario === "session-ended";
function currentLifecycle() {
    if (clickGame) return clickGame.snapshot(Date.now());
    return lifecycleMode && startedAt !== undefined ? lifecycleSnapshot(startedAt, Date.now(), finishedMode) : undefined;
}

// The recover scenario fails both reads until the same simulated outage ends.
let recoveryUntil = 0;

function failure(status: number, code: string, message: string) {
    return HttpResponse.json({ error: { code, message } }, { status });
}

export const handlers = [
    http.post("/api/v1/identity", () => {
        const call = ++identityCalls;
        if (scenario === "session-invalid" && call === 1) return failure(401, "IDENTITY_INVALID", "만료된 테스트 쿠키");
        if (scenario === "session-error" && call === 1) return failure(503, "SHARED_STATE_UNAVAILABLE", "식별 조회 장애");
        if (scenario === "session-none") return HttpResponse.json({ data: { userId: "1", gameId: null, gameStatus: null, countryId: null, countryStatus: null } });
        if (scenario === "session-ready") return HttpResponse.json({ data: { userId: "1", gameId: GAME_ID, gameStatus: "READY", countryId: null, countryStatus: null } });
        if (scenario === "session-malformed") return HttpResponse.json({ data: { userId: "1", gameId: 1 } });
        const live = currentLifecycle();
        const eliminated = live?.countries.some((country) => country.countryId === selectedCountryId && !country.isAlive);
        return HttpResponse.json({ data: {
            userId: "1", gameId: GAME_ID, gameStatus: live?.gameStatus ?? "RUNNING",
            countryId: selectedCountryId, countryStatus: selectedCountryId ? (eliminated ? "ELIMINATED" : "ALIVE") : null,
        } });
    }),
    http.get("/api/v1/games/:gameId/countries", ({ params }) => {
        if (params.gameId !== GAME_ID) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        return HttpResponse.json({ data: { countries: currentLifecycle()?.countries ?? countries } });
    }),
    http.patch("/api/v1/games/:gameId/participants/me/country", async ({ request, params }) => {
        if (params.gameId !== GAME_ID) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        const body = await request.json() as { countryId?: string } | null;
        const id = body?.countryId;
        const live = currentLifecycle();
        const available = live?.countries ?? countries;
        const target = available.find((country) => country.countryId === id);
        if (!id || !target) return failure(404, "COUNTRY_NOT_FOUND", "국가 없음");
        if (live?.gameStatus === "ENDED") return failure(409, "GAME_ALREADY_FINISHED", "게임 종료");
        if (!target.isAlive) return failure(409, "COUNTRY_NOT_ALIVE", "멸망 국가 선택 불가");
        const oldAlive = available.some((country) => country.countryId === selectedCountryId && country.isAlive);
        if (selectedCountryId && selectedCountryId !== id && oldAlive) return failure(409, "COUNTRY_ALREADY_SELECTED", "생존 중 국가 변경 불가");
        selectedCountryId = id;
        if (sessionMode) sessionStorage.setItem(selectionKey, id);
        return HttpResponse.json({ data: { countryId: id, selectedAt: Date.now() } });
    }),
    http.get("/api/v1/games/:gameId/snapshot", async ({ params }) => {
        if (params.gameId !== GAME_ID) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        await delay(350);
        if (scenario === "500") {
            return failure(500, "INTERNAL_SERVER_ERROR", "테스트용 서버 오류");
        }
        if (scenario === "503" || (scenario === "recover" && Date.now() < recoveryUntil)) return failure(503, "SHARED_STATE_UNAVAILABLE", "테스트용 공유 상태 장애");
        const now = Date.now();
        startedAt ??= now;
        if (clickMode) {
            clickGame ??= new MockClickGame(now, scenario === "clickwin");
            return HttpResponse.json({ data: clickGame.snapshot(now) });
        }
        return HttpResponse.json({ data: lifecycleMode ? lifecycleSnapshot(startedAt, now, finishedMode) : mockSnapshot(startedAt, now) });
    }),
    http.get("/api/v1/games/:gameId/changes", async ({ params, request }) => {
        if (params.gameId !== GAME_ID) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        const raw = new URL(request.url).searchParams.get("sinceVersion");
        if (raw === null || !/^\d{1,15}$/.test(raw)) return failure(400, "INVALID_REQUEST", "버전 형식 오류");
        const since = Number(raw);
        const call = ++changesCalls;
        await delay(200);
        if (scenario === "recover" && call === 3) recoveryUntil = Date.now() + 7000;
        if (scenario === "recover" && Date.now() < recoveryUntil) {
            return failure(503, "SHARED_STATE_UNAVAILABLE", "테스트용 공유 상태 장애");
        }
        if (scenario === "change500") return failure(500, "INTERNAL_SERVER_ERROR", "테스트용 변경분 오류");
        if (startedAt === undefined) return failure(409, "SNAPSHOT_REQUIRED", "스냅샷 필요");
        const data = clickGame ? clickGame.changes(Date.now()) : lifecycleMode ? lifecycleChanges(startedAt, Date.now(), finishedMode) : mockChanges(startedAt, Date.now());
        if (lifecycleMode && scenario.endsWith("resync") && since < 2 && data.stateVersion === 2) return failure(409, "SNAPSHOT_REQUIRED", "종료 상태 스냅샷 재조회");
        if (since > data.stateVersion || (scenario === "resync" && call === 2)) {
            return failure(409, "SNAPSHOT_REQUIRED", "테스트용 스냅샷 재조회");
        }
        return HttpResponse.json({ data: { ...data, changes: data.changes.filter((event) => event.version > since) } });
    }),
    http.post("/api/v1/games/:gameId/tiles/:tileId/click", async ({ params, request }) => {
        if (params.gameId !== GAME_ID) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        if (!clickMode || !clickGame) return failure(400, "INVALID_REQUEST", "클릭 전용 MSW 시나리오를 사용하세요.");
        if (!selectedCountryId) return failure(409, "NO_COUNTRY_MEMBERSHIP", "국가 선택 필요");
        const key = request.headers.get("Idempotency-Key");
        const body = await request.json().catch(() => null) as { timerGeneration?: number } | null;
        const generation = body?.timerGeneration;
        if (!key || typeof generation !== "number" || !Number.isSafeInteger(generation) || generation < 0) return failure(400, "INVALID_REQUEST", "클릭 형식 오류");
        await delay(250);
        if (scenario === "clickforbidden") return failure(403, "STATE_WRITE_FORBIDDEN", "테스트용 쓰기 차단");
        if (scenario === "clickstale" && !forcedStale) {
            forcedStale = true;
            return failure(409, "STALE_TIMER_GENERATION", "테스트용 세대 불일치");
        }
        const result = clickGame.click(String(params.tileId), selectedCountryId, generation, key, Date.now());
        if ("code" in result) return failure(result.status, result.code, "테스트용 클릭 거부");
        if (scenario === "clicklost" && !result.replay) return HttpResponse.error();
        return HttpResponse.json({ data: result.data });
    }),
    http.get("/api/v1/games/:gameId/countries/:countryId/elimination", ({ params }) => {
        if (params.gameId !== GAME_ID || startedAt === undefined) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        const live = currentLifecycle();
        if (!live?.countries.some((country) => country.countryId === params.countryId && !country.isAlive)) return failure(404, "COUNTRY_NOT_FOUND", "멸망 기록 없음");
        if (scenario.endsWith("rep503") && Date.now() < startedAt + 10000) { return failure(503, "SHARED_STATE_UNAVAILABLE", "상세 조회 장애"); }
        return HttpResponse.json({ data: { countryId: Number(params.countryId), eliminatedAt: startedAt + 5000,
            killerCountryId: 1, cause: "ALL_TERRITORY_LOST", replayRange: { from: startedAt, to: startedAt + 5000 } } });
    }),
    http.get("/api/v1/games/:gameId/result", ({ params }) => {
        if (params.gameId !== GAME_ID || startedAt === undefined) return failure(404, "GAME_NOT_FOUND", "게임 없음");
        const live = currentLifecycle();
        if (live?.gameStatus !== "ENDED") return failure(409, "GAME_NOT_FINISHED", "게임 진행 중");
        if (scenario.endsWith("rep503") && Date.now() < startedAt + 10000) { return failure(503, "SHARED_STATE_UNAVAILABLE", "결과 조회 장애"); }
        const outcome = clickGame?.getOutcome();
        return HttpResponse.json({ data: { winnerCountryId: Number(outcome?.winnerCountryId ?? "1"), endedAt: outcome?.endedAt ?? startedAt + 5000,
            countries: live.countries.map((country) => ({ countryId: Number(country.countryId), name: country.name,
                territoryCount: country.territoryCount, territoryRatio: Math.round(country.territoryCount / live.tiles.length * 10000) / 10000 })) } });
    }),
    // Unhandled API calls must not accidentally reach the real server.
    http.all("/api/v1/*", () => failure(501, "NOT_IMPLEMENTED", "이 테스트에는 구현되지 않은 API입니다.")),
];

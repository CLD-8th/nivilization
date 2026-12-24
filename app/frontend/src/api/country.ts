
import type {
    CountrySelectionRequest,
    CountrySelectionData,
    CountrySelectionResponse,
} from "../types/country";

export class CountrySelectionError extends Error {
    readonly status: number;

    constructor(status: number, message: string) {
        super(message);

        this.name = "CountrySelectionError";
        this.status = status;
    }
}

function errorCode(body: unknown): string | undefined {
    if (typeof body !== "object" || body === null || !("error" in body)) return undefined;
    const error = body.error;
    if (typeof error !== "object" || error === null || !("code" in error)) return undefined;
    return typeof error.code === "string" ? error.code : undefined;
}

export async function selectCountry(
    gameId: string,
    countryId: string,
): Promise<CountrySelectionData> {
    const body: CountrySelectionRequest = {
        countryId,
    };

    const response = await fetch(
        `/api/v1/games/${encodeURIComponent(gameId)}/participants/me/country`,
        {
            method: "PATCH",
            credentials: "same-origin",

            headers: {
                "Content-Type": "application/json",
                Accept: "application/json",
            },

            body: JSON.stringify(body),
            signal: AbortSignal.timeout(10000),
        },
    );

    if (!response.ok) {
        let message = "국가 선택에 실패했습니다.";

        switch (response.status) {
            case 401:
                message = "사용자 식별이 필요합니다.";
                break;

            case 404:
                message = "게임 또는 국가를 찾을 수 없습니다.";
                break;

            case 409:
                message =
                    "현재 선택할 수 없는 국가이거나 이미 소속된 국가가 있습니다.";
                break;
        }

        // The same HTTP status may describe different game-state conflicts.
        // Preserve the status-based fallback for unknown or malformed error bodies.
        const body: unknown = await response.json().catch(() => undefined);
        switch (errorCode(body)) {
            case "COUNTRY_ALREADY_SELECTED":
                message = "이미 국가를 선택했습니다. 생존 중에는 국가를 변경할 수 없습니다.";
                break;
            case "COUNTRY_NOT_ALIVE":
                message = "이미 멸망한 국가입니다. 생존한 국가를 선택해 주세요.";
                break;
            case "GAME_ALREADY_FINISHED":
                message = "이미 종료된 게임입니다. 처음 화면으로 돌아가 다시 접속해 주세요.";
                break;
        }

        throw new CountrySelectionError(
            response.status,
            message,
        );
    }

    const result: CountrySelectionResponse =
        await response.json();

    if (
        typeof result.data?.countryId !== "string" ||
        typeof result.data?.selectedAt !== "number"
    ) {
        throw new Error("올바르지 않은 국가 선택 응답입니다.");
    }

    return result.data;
}

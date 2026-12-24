// API-GAM-002: 국가 목록 조회
export interface CountryListItem {
    countryId: string;
    name: string;
    isAlive: boolean;
    territoryCount: number;
}

interface CountryListResponse {
    data: { countries: CountryListItem[] };
}

export async function getCountries(
    gameId: string,
    signal: AbortSignal,
): Promise<CountryListItem[]> {
    const response = await fetch(
        `/api/v1/games/${encodeURIComponent(gameId)}/countries`,
        {
            method: "GET",
            credentials: "same-origin",
            headers: { Accept: "application/json" },
            signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
        },
    );

    if (!response.ok) {
        throw new Error(`국가 목록 조회에 실패했습니다. (${response.status})`);
    }

    const result: CountryListResponse = await response.json();
    const countries = result.data?.countries;
    if (!Array.isArray(countries) || !countries.every((item) =>
        item != null &&
        typeof item.countryId === "string" &&
        typeof item.name === "string" &&
        typeof item.isAlive === "boolean" &&
        typeof item.territoryCount === "number"
    )) {
        throw new Error("올바르지 않은 국가 목록 응답입니다.");
    }

    return countries;
}

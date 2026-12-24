
export type CountryStatus = "ALIVE" | "ELIMINATED";

// 화면 표시용 데이터 모델
export interface Country {
    countryId: string;
    name: string;
    color: string;
    status: CountryStatus;
    playerCount?: number;
    maxPlayers?: number;
}

// API-GAM-003 요청
export interface CountrySelectionRequest {
    countryId: string;
}

// API-GAM-003 응답 데이터
export interface CountrySelectionData {
    countryId: string;
    selectedAt: number;
}

export interface CountrySelectionResponse {
    data: CountrySelectionData;
}

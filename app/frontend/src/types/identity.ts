
export interface IdentityData {
    userId: string;
    gameId: string | null;
    gameStatus: string | null;
    countryId: string | null;
    countryStatus: string | null;
}

export interface IdentityResponse {
    data: IdentityData;
}

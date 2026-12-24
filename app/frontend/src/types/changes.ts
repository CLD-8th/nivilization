export type GameChange = {
    version: number;
    eventId: string;
    confirmedAt: number;
} & (
    | { type: "click"; payload: { cellId: string; countryId: string; timerEndsAt: number; timerGeneration: number } }
    | { type: "captured"; payload: { cellId: string; countryId: string; prevCountry?: string | null; timerGeneration: number } }
    | { type: "released"; payload: { cellId: string; prevCountry: string; timerGeneration: number } }
    | { type: "fallen"; payload: { countryId: string; killer: string } }
    | { type: "timer_end"; payload: { cellId: string; timerGeneration: number } }
    | { type: "game_end"; payload: { countryId: string } }
);

export interface GameChanges {
    stateVersion: number;
    serverTime: number;
    changes: GameChange[];
}

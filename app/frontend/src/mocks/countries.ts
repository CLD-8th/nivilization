import type { Country } from "../types/country";

// 개발용 ID만 사용한다. 실제 서버의 국가 ID 및 정원과는 별개다.
export const MOCK_COUNTRIES: Country[] = [
    { countryId: "han", name: "한나라", color: "#D64C4C", status: "ALIVE", playerCount: 12 },
    { countryId: "wei", name: "위나라", color: "#4578D4", status: "ALIVE", playerCount: 18 },
    { countryId: "shu", name: "촉나라", color: "#D6AD3B", status: "ALIVE", playerCount: 9 },
    { countryId: "wu", name: "오나라", color: "#45966A", status: "ALIVE", playerCount: 25 },
];

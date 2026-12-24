import { useEffect, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import Button from "../components/common/Button";
import CountryCard from "../components/game/CountryCard";

import { readMockGame, resetMockGame } from "../mocks/mockSession";
import type { NationOwner } from "../types/gameBoard";
import { MOCK_COUNTRIES } from "../mocks/countries";
import { selectCountry } from "../api/country";
import { getCountries, type CountryListItem } from "../api/countryList";
import type { Country } from "../types/country";

import type { IdentityData } from "../types/identity";

import "./CountrySelectPage.css";

interface CountryPageState {
    identity?: IdentityData;
    mockMode?: boolean;
}

const SERVER_COUNTRY_IDS: Partial<Record<string, NationOwner>> = {
    "1": "wei",
    "2": "shu",
    "3": "wu",
    "4": "han",
};

type CountryListState =
    | { gameId: string; attempt: number; status: "success"; items: CountryListItem[] }
    | { gameId: string; attempt: number; status: "error"; message: string };

function CountrySelectPage({ identity }: { identity?: IdentityData }) {
    const navigate = useNavigate();
    const location = useLocation();

    const routeState =
        location.state as CountryPageState | null;

    // 개발 환경에서만 명시적으로 Mock 모드 사용
    const isMockMode =
        import.meta.env.DEV &&
        (
            routeState?.mockMode === true ||
            new URLSearchParams(location.search)
                .get("mock") === "true"
        );

    const gameId = identity?.gameId;
    const [countryList, setCountryList] = useState<CountryListState | null>(null);
    const [attempt, setAttempt] = useState(0);

    useEffect(() => {
        if (isMockMode || !gameId) return;

        const controller = new AbortController();
        getCountries(gameId, controller.signal)
            .then((items) => {
                if (!controller.signal.aborted) {
                    setCountryList({ gameId, attempt, status: "success", items });
                }
            })
            .catch((error: unknown) => {
                if (!controller.signal.aborted) {
                    setCountryList({
                        gameId,
                        attempt,
                        status: "error",
                        message: error instanceof Error ? error.message : "국가 목록 조회에 실패했습니다.",
                    });
                }
            });

        return () => controller.abort();
    }, [gameId, isMockMode, attempt]);

    const currentList = !isMockMode && countryList?.gameId === gameId && countryList?.attempt === attempt
        ? countryList
        : null;
    const isListLoading = !isMockMode && Boolean(gameId) && !currentList;
    const liveCountries: Country[] = currentList?.status === "success"
        ? currentList.items.map((item) => ({
            countryId: item.countryId,
            name: item.name,
            // 기존 UI 팔레트만 재사용한다. 실제 국가 정보는 서버 응답을 사용한다.
            color: MOCK_COUNTRIES.find((country) => country.countryId === SERVER_COUNTRY_IDS[item.countryId])?.color ?? "#808080",
            status: item.isAlive ? "ALIVE" : "ELIMINATED",
        }))
        : [];

    const resumeRequested = isMockMode && new URLSearchParams(location.search).get("resume") === "true";
    const savedGame = resumeRequested ? readMockGame() : undefined;
    const countries = isMockMode
        ? MOCK_COUNTRIES.map((country) => savedGame?.lifecycle.eliminated[country.countryId as NationOwner] ? { ...country, status: "ELIMINATED" as const } : country)
        : liveCountries;

    const isReselection =
        identity?.countryStatus === "ELIMINATED" || Boolean(savedGame?.lifecycle.eliminated[savedGame.nation]);

    const [selectedCountryId, setSelectedCountryId] =
        useState<string | null>(null);

    const [isSubmitting, setIsSubmitting] =
        useState(false);

    const [notice, setNotice] = useState("");

    const selectedCountry = countries.find(
        (country) =>
            country.countryId === selectedCountryId,
    );

    function handleSelect(countryId: string) {
        setSelectedCountryId(countryId);
        setNotice("");
    }

    async function handleConfirm() {
        if (!selectedCountry || selectedCountry.status === "ELIMINATED" || isSubmitting) {
            return;
        }

        setNotice("");

        // 실제 서버 요청 없는 개발용 화면 테스트
        if (isMockMode) {
            if (savedGame?.lifecycle.winner) { navigate("/result?mock=true"); return; }
            if (resumeRequested && !savedGame) { setNotice("기존 Mock 기록이 없습니다. 처음부터 시작해 주세요."); return; }
            if (savedGame && !savedGame.lifecycle.eliminated[savedGame.nation]) { setNotice("생존 중에는 국가를 변경할 수 없습니다."); return; }
            if (!resumeRequested) resetMockGame();
            navigate(`/game?mock=true&country=${encodeURIComponent(selectedCountry.countryId)}${resumeRequested ? "&resume=true" : ""}`, {
                state: {
                    mockMode: true,
                    country: selectedCountry,
                },
            });

            return;
        }

        if (!identity?.gameId) {
            setNotice(
                "게임 정보를 확인할 수 없습니다. 다시 접속해 주세요.",
            );

            return;
        }

        setIsSubmitting(true);

        try {
            const result = await selectCountry(
                identity.gameId,
                selectedCountry.countryId,
            );

            const updatedIdentity: IdentityData = {
                ...identity,
                countryId: result.countryId,
                countryStatus: "ALIVE",
            };

            navigate("/game", {
                state: {
                    identity: updatedIdentity,
                },
            });
        } catch (error) {
            setNotice(
                error instanceof Error
                    ? error.message
                    : "국가 선택에 실패했습니다.",
            );
        } finally {
            setIsSubmitting(false);
        }
    }

    return (
        <main className="country-page">
            <header className="country-page-header">
                <span className="country-page-brand">
                    눈치 전쟁
                </span>

                <span className="country-connection">
                    <span
                        className="country-connection-dot"
                        aria-hidden="true"
                    />

                    {isMockMode
                        ? "개발용 Mock 모드"
                        : currentList?.status === "success"
                            ? "서버 연결 확인"
                            : currentList?.status === "error"
                                ? "국가 목록 조회 오류"
                                : isListLoading ? "국가 목록 조회 중" : "서버 연결 미확인"}
                </span>
            </header>

            <section className="country-page-content">
                <div className="country-page-heading">
                    <span className="country-page-label">
                        SELECT NATION
                    </span>

                    <h1>
                        {isReselection
                            ? "새로운 국가를 선택하세요."
                            : "어느 국가에 참여하시겠습니까?"}
                    </h1>

                    <p>
                        선택한 국가가 생존하는 동안에는
                        소속을 변경할 수 없습니다.
                    </p>
                </div>

                {isReselection && (
                    <p
                        className="country-page-notice"
                        role="status"
                    >
                        소속 국가가 멸망했습니다.
                        새로운 국가를 선택할 수 있습니다.
                    </p>
                )}

                {isMockMode && (
                    <p className="country-mock-notice">
                        개발용 임시 데이터입니다.
                        실제 게임에는 참여하지 않습니다.
                    </p>
                )}

                {countries.length > 0 ? (
                    <div className={`country-grid${isMockMode ? " country-grid-mock" : ""}`}>
                        {countries.map((country) => (
                            <CountryCard
                                key={country.countryId}
                                country={country}
                                selected={
                                    country.countryId ===
                                    selectedCountryId
                                }
                                disabled={isSubmitting}
                                onSelect={handleSelect}
                            />
                        ))}
                    </div>
                ) : (
                    <div className="country-empty">
                        <h2>
                            {isListLoading ? "국가 목록을 불러오는 중입니다." : "표시할 국가가 없습니다."}
                        </h2>
                        <p role="status">
                            {isListLoading
                                ? "잠시만 기다려 주세요."
                                : currentList?.status === "error"
                                    ? currentList.message
                                    : !isMockMode && !gameId
                                        ? "게임 정보를 확인할 수 없습니다. 다시 접속해 주세요."
                                        : "참여할 수 있는 국가 정보를 확인해 주세요."}
                        </p>
                        {currentList?.status === "error" && (
                            <Button variant="secondary" onClick={() => setAttempt((value) => value + 1)}>
                                다시 조회
                            </Button>
                        )}
                    </div>
                )}

                {notice && (
                    <p
                        className="country-page-notice"
                        role="alert"
                    >
                        {notice}
                    </p>
                )}

                <div className="country-page-actions">
                    <Button
                        variant="secondary"
                        disabled={isSubmitting}
                        onClick={() => navigate(isMockMode ? "/?mock=true" : "/")}
                    >
                        ← 돌아가기
                    </Button>

                    <span className="country-selection-summary">
                        {selectedCountry
                            ? `선택한 국가: ${selectedCountry.name}`
                            : "참여할 국가를 선택하세요."}
                    </span>

                    <Button
                        variant="primary"
                        className="country-confirm-button"
                        disabled={
                            !selectedCountry ||
                            selectedCountry.status === "ELIMINATED" ||
                            isSubmitting
                        }
                        onClick={handleConfirm}
                        aria-busy={isSubmitting}
                    >
                        {isSubmitting
                            ? "참여 요청 중"
                            : "국가 선택 완료 →"}
                    </Button>
                </div>
            </section>

            <footer className="country-page-footer">
                NIVILIZATION
            </footer>
        </main>
    );
}

export default CountrySelectPage;

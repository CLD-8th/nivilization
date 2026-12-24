
import type { Country } from "../../types/country";
import "./CountryCard.css";

interface CountryCardProps {
    country: Country;
    selected: boolean;
    disabled?: boolean;
    onSelect: (countryId: string) => void;
}

function CountryCard({
                         country,
                         selected,
                         disabled = false,
                         onSelect,
                     }: CountryCardProps) {
    const isEliminated =
        country.status === "ELIMINATED";

    const isDisabled = disabled || isEliminated;

    const statusLabel = isEliminated
        ? "멸망"
        : selected
            ? "선택됨"
            : "참여 가능";

    return (
        <button
            type="button"
            className={[
                "country-card",
                selected ? "country-card-selected" : "",
                isEliminated
                    ? "country-card-eliminated"
                    : "",
            ].filter(Boolean).join(" ")}
            disabled={isDisabled}
            aria-pressed={selected}
            onClick={() => onSelect(country.countryId)}
        >
            <div className="country-card-header">
                <svg
                    className="country-symbol"
                    viewBox="0 0 64 72"
                    aria-hidden="true"
                >
                    <polygon
                        points="32,2 62,19 62,53 32,70 2,53 2,19"
                        fill={country.color}
                        stroke="currentColor"
                        strokeWidth="2"
                    />
                </svg>

                <div className="country-card-info">
                    <h2 className="country-name">
                        {country.name}
                    </h2>
                </div>
            </div>

            <div className="country-card-divider" />

            <div className="country-card-footer">
                <span
                    className={[
                        "country-card-status",
                        isDisabled
                            ? "country-status-disabled"
                            : "",
                    ].join(" ")}
                >
                    {statusLabel}
                </span>

                {selected && (
                    <span
                        className="country-selected-mark"
                        aria-hidden="true"
                    >
                        ✓
                    </span>
                )}
            </div>
        </button>
    );
}

export default CountryCard;

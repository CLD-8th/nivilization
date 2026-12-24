import type { GameTileData, TileInteractionState } from "../../types/gameBoard";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";

interface GameTileProps {
    tile: GameTileData;
    interaction?: TileInteractionState;
    onClick?: (id: string) => void;
    onInspect?: (id: string, anchor: HTMLElement, immediate: boolean) => void;
    onInspectEnd?: () => void;
}

function GameTile({ tile, interaction, onClick, onInspect, onInspectEnd }: GameTileProps) {
    const base = `game-tile game-tile--${tile.owner}`;
    if (!interaction || !onClick) {
        const remaining = interaction?.remainingSeconds;
        const lastClick = interaction?.lastClick;
        const label = [TILE_OWNER_LABELS[tile.owner], remaining !== undefined ? `남은 시간 ${remaining}초` : "", lastClick ? `마지막 클릭 ${TILE_OWNER_LABELS[lastClick]}` : ""].filter(Boolean).join(" · ");
        return (
            <span style={{ position: "relative" }} className={`${base}${remaining !== undefined && remaining <= 3 ? " game-tile--urgent" : ""}`} data-row={tile.row} data-col={tile.col} aria-hidden="true" title={interaction ? label : undefined}>
                {remaining !== undefined && <span className="game-tile-timer" aria-hidden="true">{remaining || "…"}</span>}
                {lastClick && <span className={`game-tile-marker game-tile--${lastClick}`} aria-hidden="true" />}
            </span>
        );
    }

    const { canClick, isExpansionTarget, locked, remainingSeconds, lastClick, reason } = interaction;
    const label = [
        `R${tile.row + 1} C${tile.col + 1}`, TILE_OWNER_LABELS[tile.owner],
        remainingSeconds !== undefined ? `남은 시간 ${remainingSeconds}초` : "",
        lastClick ? `마지막 클릭 ${TILE_OWNER_LABELS[lastClick]}` : "",
        reason,
    ].filter(Boolean).join(" · ");

    return (
        <button
            type="button"
            className={`${base} game-tile--interactive${canClick ? " game-tile--eligible" : ""}${isExpansionTarget ? " game-tile--target" : ""}${locked ? " game-tile--locked" : ""}${remainingSeconds !== undefined && remainingSeconds <= 3 ? " game-tile--urgent" : ""}`}
            data-row={tile.row}
            data-col={tile.col}
            aria-label={label}
            aria-disabled={!canClick}
            title={onInspect ? undefined : label}
            tabIndex={canClick ? 0 : -1}
            onClick={() => onClick(tile.id)}
            onPointerEnter={(event) => onInspect?.(tile.id, event.currentTarget, false)}
            onPointerLeave={() => onInspectEnd?.()}
            onFocus={(event) => onInspect?.(tile.id, event.currentTarget, true)}
            onBlur={() => onInspectEnd?.()}
        >
            {remainingSeconds !== undefined && <span className="game-tile-timer" aria-hidden="true">{remainingSeconds || "…"}</span>}
            {lastClick && <span className={`game-tile-marker game-tile--${lastClick}`} aria-hidden="true" />}
            {locked && <span className="game-tile-lock" aria-hidden="true">▣</span>}
        </button>
    );
}

export default GameTile;

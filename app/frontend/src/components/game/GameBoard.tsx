import type { CSSProperties } from "react";
import type { GameBoardData, TileOwner, TileInteractionState } from "../../types/gameBoard";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";
import GameTile from "./GameTile";
import "./GameBoard.css";

interface GameBoardProps {
    board: GameBoardData;
    interactions?: Record<string, TileInteractionState>;
    onTileClick?: (id: string) => void;
    onInspect?: (id: string, anchor: HTMLElement, immediate: boolean) => void;
    onInspectEnd?: () => void;
}

function GameBoard({ board, interactions, onTileClick, onInspect, onInspectEnd }: GameBoardProps) {
    const style = {
        "--board-rows": board.rows,
        "--board-cols": board.cols,
    } as CSSProperties;

    const counts: Record<TileOwner, number> = {
        han: 0, wei: 0, shu: 0, wu: 0, neutral: 0,
    };
    for (const tile of board.tiles) counts[tile.owner] += 1;

    const summary = (Object.keys(counts) as TileOwner[])
        .map((owner) => `${TILE_OWNER_LABELS[owner]} ${counts[owner]}칸`)
        .join(", ");

    return (
        <div
            className="game-board"
            style={style}
            role={onTileClick ? "group" : "img"}
            aria-label={`${board.rows}행 ${board.cols}열 게임 지도. ${summary}`}
        >
            {board.tiles.map((tile) => (
                <GameTile
                    key={tile.id}
                    tile={tile}
                    interaction={interactions?.[tile.id]}
                    onClick={onTileClick}
                    onInspect={onInspect}
                    onInspectEnd={onInspectEnd}
                />
            ))}
        </div>
    );
}

export default GameBoard;

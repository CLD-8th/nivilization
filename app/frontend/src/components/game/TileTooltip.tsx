import { useLayoutEffect, useRef } from "react";
import type { GameTileData, TileInteractionState } from "../../types/gameBoard";
import { TILE_OWNER_LABELS } from "../../types/gameBoard";

interface TileTooltipProps {
    tile: GameTileData;
    interaction: TileInteractionState;
    anchor: HTMLElement;
}

function TileTooltip({ tile, interaction, anchor }: TileTooltipProps) {
    const ref = useRef<HTMLDivElement>(null);

    useLayoutEffect(() => {
        const tooltip = ref.current;
        if (!tooltip) return;
        function position() {
            if (!tooltip) return;
            const rect = anchor.getBoundingClientRect();
            const { width, height } = tooltip.getBoundingClientRect();
            const gap = 8;
            const x = rect.right + gap + width <= window.innerWidth - gap ? rect.right + gap : rect.left - gap - width;
            tooltip.style.left = `${Math.max(gap, Math.min(x, window.innerWidth - width - gap))}px`;
            tooltip.style.top = `${Math.max(gap, Math.min(rect.top, window.innerHeight - height - gap))}px`;
        }
        position();
        window.addEventListener("resize", position);
        document.addEventListener("fullscreenchange", position);
        return () => {
            window.removeEventListener("resize", position);
            document.removeEventListener("fullscreenchange", position);
        };
    }, [anchor, interaction.reason, interaction.lastClick, interaction.remainingSeconds]);

    return (
        <div ref={ref} className="game-tile-tooltip" role="tooltip">
            <h3>타일 R{tile.row + 1} · C{tile.col + 1}</h3>
            <dl>
                <div><dt>현재 소유</dt><dd><span className={`game-menu-dot game-tile--${tile.owner}`} aria-hidden="true" /> {TILE_OWNER_LABELS[tile.owner]}</dd></div>
                <div><dt>마지막 클릭</dt><dd>{interaction.lastClick ? <><span className={`game-menu-dot game-tile--${interaction.lastClick}`} aria-hidden="true" /> {TILE_OWNER_LABELS[interaction.lastClick]}</> : "—"}</dd></div>
                <div><dt>남은 시간</dt><dd>{interaction.remainingSeconds === undefined ? "—" : `${interaction.remainingSeconds}초`}</dd></div>
                {interaction.participantCount !== undefined && <div><dt>경합 참여자</dt><dd>{interaction.participantCount}명</dd></div>}
                <div><dt>클릭 가능 여부</dt><dd className={interaction.canClick ? "game-tip-available" : "game-tip-unavailable"}>{interaction.canClick ? "가능" : "제한"}</dd></div>
            </dl>
            {!interaction.canClick && <p>{interaction.reason}</p>}
        </div>
    );
}

export default TileTooltip;

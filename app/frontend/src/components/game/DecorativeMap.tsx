const BOARD_SIZE = 19;
const TILE_SIZE = 24;
const GAP = 2;
const BOARD_PIXELS = BOARD_SIZE * TILE_SIZE - GAP;

const COLORS = {
    han: "var(--game-nation-han)",
    wei: "var(--game-nation-wei)",
    shu: "var(--game-nation-shu)",
    wu: "var(--game-nation-wu)",
    neutral: "var(--game-neutral)",
};

// Decorative only: this does not represent the current game state.
function getTileColor(row: number, col: number) {
    const boundaryX = 9 + Math.sin(row * 0.8) * 1.7;
    const boundaryY = 9 + Math.sin(col * 0.55) * 1.6;

    if (Math.abs(col - boundaryX) < 1 || Math.abs(row - boundaryY) < 0.7) {
        return COLORS.neutral;
    }
    if (row < boundaryY) {
        return col < boundaryX ? COLORS.han : COLORS.wei;
    }
    return col < boundaryX ? COLORS.shu : COLORS.wu;
}

const tiles = Array.from({ length: BOARD_SIZE * BOARD_SIZE }, (_, index) => {
    const row = Math.floor(index / BOARD_SIZE);
    const col = index % BOARD_SIZE;
    return {
        id: `decorative-${row}-${col}`,
        x: col * TILE_SIZE,
        y: row * TILE_SIZE,
        color: getTileColor(row, col),
    };
});

function DecorativeMap() {
    return (
        <svg
            className="decorative-map"
            viewBox={`0 0 ${BOARD_PIXELS} ${BOARD_PIXELS}`}
            preserveAspectRatio="xMidYMid meet"
            aria-hidden="true"
            focusable="false"
        >
            {tiles.map((tile) => (
                <rect
                    key={tile.id}
                    x={tile.x}
                    y={tile.y}
                    width={TILE_SIZE - GAP}
                    height={TILE_SIZE - GAP}
                    fill={tile.color}
                />
            ))}
        </svg>
    );
}

export default DecorativeMap;

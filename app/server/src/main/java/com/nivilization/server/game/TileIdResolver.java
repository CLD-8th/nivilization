package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * API의 tileId를 Redis가 쓰는 칸 이름(`x-y`)으로 바꾼다(캐시 키 설계 2절). 변환 근거는 RDS `Tiles`다.
 * 타일은 판이 시작되면 바뀌지 않으므로 판마다 한 번 읽어서 메모리에 둔다. 클릭마다 RDS를 부르지 않고,
 * 한 번 읽은 판은 RDS가 잠시 느려도 클릭이 막히지 않는다. 최근에 쓴 판 몇 개만 남긴다.
 */
@Component
public class TileIdResolver {

    private static final int MAX_GAMES = 8;

    private final TileRepository tiles;
    private final Map<Long, Map<Long, String>> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, Map<Long, String>> eldest) {
                    return size() > MAX_GAMES;
                }
            });

    public TileIdResolver(TileRepository tiles) {
        this.tiles = tiles;
    }

    /** tileId에 해당하는 칸 이름. 그 판에 없는 tileId면 비어 있다. 타일이 하나도 없는 판이면 GAME_NOT_FOUND. */
    public Optional<String> cellId(long gameId, long tileId) {
        Map<Long, String> byTile = cache.get(gameId);
        if (byTile == null) {
            byTile = load(gameId);
            cache.put(gameId, byTile);
        }
        return Optional.ofNullable(byTile.get(tileId));
    }

    private Map<Long, String> load(long gameId) {
        List<TileRepository.TileRow> rows = tiles.findAllByGameId(gameId);
        if (rows.isEmpty()) {
            throw new ApiException(ErrorCode.GAME_NOT_FOUND);
        }
        Map<Long, String> byTile = new HashMap<>();
        for (TileRepository.TileRow row : rows) {
            byTile.put(row.tileId(), row.x() + "-" + row.y());
        }
        return Map.copyOf(byTile);
    }
}

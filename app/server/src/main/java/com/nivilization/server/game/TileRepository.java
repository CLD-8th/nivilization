package com.nivilization.server.game;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TileRepository {

    private final JdbcTemplate jdbcTemplate;

    public TileRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 게임 시작 당시의 타일 소유권을 조회한다.
     * 스냅샷 및 클릭용 TileRow는 변경하지 않는다.
     */
    public List<InitialTileRow> findInitialOwnershipByGameId(Long gameId) {
        String sql = """
                SELECT tile_id, initial_country_id
                FROM tiles
                WHERE game_id = ?
                ORDER BY tile_id
                """;

        return jdbcTemplate.query(sql, (rs, rowNum) ->
                new InitialTileRow(
                        rs.getLong("tile_id"),
                        rs.getObject("initial_country_id", Long.class)
                ),
                gameId
        );
    }

    public record InitialTileRow(
            Long tileId,
            Long initialCountryId
    ) {
    }

    public List<TileRow> findAllByGameId(Long gameId) {
        String sql = """
                SELECT tile_id, x, y
                FROM tiles
                WHERE game_id = ?
                ORDER BY y, x
                """;

        return jdbcTemplate.query(sql, (rs, rowNum) ->
                new TileRow(
                        rs.getLong("tile_id"),
                        rs.getInt("x"),
                        rs.getInt("y")
                ),
                gameId
        );
    }

    public record TileRow(
            Long tileId,
            int x,
            int y
    ) {
    }
}

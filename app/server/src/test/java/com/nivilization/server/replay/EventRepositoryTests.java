package com.nivilization.server.replay;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.MysqlTestSupport;
import com.nivilization.server.RedisTestSupport;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(properties = {"app.environment=onprem"})
class EventRepositoryTests {

    private static final long GAME_ID = 900003L;
    private static final long BASE_TIME = 1_800_000_000_000L;

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EventRepository eventRepository;

    private long tileId;

    @BeforeEach
    void prepare() {
        jdbc.update("DELETE FROM events WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM replays WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM tiles WHERE game_id = ?", GAME_ID);
        jdbc.update("DELETE FROM rules WHERE game_id = ?", GAME_ID);
        jdbc.update("""
                DELETE FROM game_transitions
                WHERE ended_game_id = ? OR next_game_id = ?
                """, GAME_ID, GAME_ID);
        jdbc.update("DELETE FROM games WHERE game_id = ?", GAME_ID);

        jdbc.update("""
                INSERT INTO games (game_id, status)
                VALUES (?, 'ENDED')
                """, GAME_ID);

        jdbc.update("""
                INSERT INTO tiles (game_id, initial_country_id, x, y)
                VALUES (?, NULL, 0, 0)
                """, GAME_ID);

        tileId = jdbc.queryForObject("""
                SELECT tile_id
                FROM tiles
                WHERE game_id = ? AND x = 0 AND y = 0
                """, Long.class, GAME_ID);
    }

    private long insertEvent(
            String streamId,
            String eventType,
            Long eventTileId,
            Long userId,
            Long countryId,
            Long previousCountryId,
            Long killerCountryId,
            long createdAt) {

        jdbc.update("""
                INSERT INTO events (
                    game_id, stream_id, event_type, tile_id, user_id,
                    country_id, previous_country_id, killer_country_id,
                    created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, FROM_UNIXTIME(? / 1000.0))
                """,
                GAME_ID,
                streamId,
                eventType,
                eventTileId,
                userId,
                countryId,
                previousCountryId,
                killerCountryId,
                createdAt
        );

        return jdbc.queryForObject("""
                SELECT event_id
                FROM events
                WHERE game_id = ? AND stream_id = ?
                """, Long.class, GAME_ID, streamId);
    }


    @Test
    void 클릭_기록은_제외하고_상태_변화만_eventId순으로_페이지_조회한다() {
        long clickId = insertEvent(
                "order-1", "click", tileId, 10L, 1L, null, null, BASE_TIME);
        long capturedId = insertEvent(
                "order-2", "captured", tileId, null, 1L, 2L, null, BASE_TIME);
        long releasedId = insertEvent(
                "order-3", "released", tileId, null, null, 1L, null, BASE_TIME);
        long fallenId = insertEvent(
                "order-4", "fallen", null, null, 2L, null, 1L, BASE_TIME + 1_000);

        List<EventRepository.ReplayEventRow> firstPage =
                eventRepository.findReplayEvents(
                        GAME_ID, null, null, null, null, 2);

        assertThat(firstPage)
                .extracting(EventRepository.ReplayEventRow::eventId)
                .containsExactly(capturedId, releasedId)
                .doesNotContain(clickId);

        EventRepository.ReplayEventRow last =
                firstPage.get(firstPage.size() - 1);

        List<EventRepository.ReplayEventRow> secondPage =
                eventRepository.findReplayEvents(
                        GAME_ID,
                        null,
                        null,
                        last.createdAt(),
                        last.eventId(),
                        2
                );

        assertThat(secondPage)
                .extracting(EventRepository.ReplayEventRow::eventId)
                .containsExactly(fallenId);

        EventRepository.ReplayEventRow secondLast =
                secondPage.get(secondPage.size() - 1);

        List<EventRepository.ReplayEventRow> thirdPage =
                eventRepository.findReplayEvents(
                        GAME_ID,
                        null,
                        null,
                        secondLast.createdAt(),
                        secondLast.eventId(),
                        2
                );

        assertThat(thirdPage).isEmpty();
    }


    @Test
    void from과_to_범위_안에서도_클릭은_제외한다() {
        long clickId = insertEvent(
                "range-click", "click", tileId, 10L, 1L, null, null,
                BASE_TIME);

        long fromId = insertEvent(
                "range-2", "captured", tileId, null, 1L, 2L, null,
                BASE_TIME);

        long toId = insertEvent(
                "range-3", "released", tileId, null, null, 1L, null,
                BASE_TIME + 1_000);

        insertEvent(
                "range-4", "fallen", null, null, 2L, null, 1L,
                BASE_TIME + 2_000);

        List<EventRepository.ReplayEventRow> rows =
                eventRepository.findReplayEvents(
                        GAME_ID,
                        BASE_TIME,
                        BASE_TIME + 1_000,
                        null,
                        null,
                        10
                );

        assertThat(rows)
                .extracting(EventRepository.ReplayEventRow::eventId)
                .containsExactly(fromId, toId)
                .doesNotContain(clickId);
    }

    @Test
    void 이벤트_유형별_필드와_null값을_올바르게_조회한다() {
        insertEvent(
                "fields-1", "captured", tileId, null, 1L, 2L, null,
                BASE_TIME);

        insertEvent(
                "fields-2", "released", tileId, null, null, 1L, null,
                BASE_TIME + 1_000);

        insertEvent(
                "fields-3", "fallen", null, null, 2L, null, 1L,
                BASE_TIME + 2_000);

        insertEvent(
                "fields-4", "game_end", null, null, 1L, null, null,
                BASE_TIME + 3_000);

        List<EventRepository.ReplayEventRow> rows =
                eventRepository.findReplayEvents(
                        GAME_ID, null, null, null, null, 10);

        assertThat(rows).hasSize(4);

        EventRepository.ReplayEventRow captured = rows.get(0);
        assertThat(captured.eventType()).isEqualTo("captured");
        assertThat(captured.tileId()).isEqualTo(tileId);
        assertThat(captured.userId()).isNull();
        assertThat(captured.countryId()).isEqualTo(1L);
        assertThat(captured.previousCountryId()).isEqualTo(2L);
        assertThat(captured.killerCountryId()).isNull();
        assertThat(captured.eventAt()).isEqualTo(BASE_TIME);

        EventRepository.ReplayEventRow released = rows.get(1);
        assertThat(released.eventType()).isEqualTo("released");
        assertThat(released.countryId()).isNull();
        assertThat(released.previousCountryId()).isEqualTo(1L);

        EventRepository.ReplayEventRow fallen = rows.get(2);
        assertThat(fallen.eventType()).isEqualTo("fallen");
        assertThat(fallen.countryId()).isEqualTo(2L);
        assertThat(fallen.killerCountryId()).isEqualTo(1L);

        EventRepository.ReplayEventRow gameEnd = rows.get(3);
        assertThat(gameEnd.eventType()).isEqualTo("game_end");
        assertThat(gameEnd.countryId()).isEqualTo(1L);
    }

    @Test
    void 게임_존재_여부와_멸망_이벤트를_조회한다() {
        insertEvent(
                "fallen-1", "fallen", null, null, 2L, null, 1L,
                BASE_TIME);

        assertThat(eventRepository.gameExists(GAME_ID)).isTrue();
        assertThat(eventRepository.gameExists(999999L)).isFalse();

        assertThat(eventRepository.hasFallenEvent(GAME_ID, 2L)).isTrue();
        assertThat(eventRepository.hasFallenEvent(GAME_ID, 3L)).isFalse();
    }
}

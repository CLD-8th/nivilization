package com.nivilization.server.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReplayServiceTests {

    private static final long GAME_ID = 900001L;

    @Mock
    EventRepository eventRepository;

    @Mock
    ReplayRepository replayRepository;

    ReplayService replayService;

    @BeforeEach
    void setUp() {
        replayService = new ReplayService(eventRepository, replayRepository);
    }

    private void readyGame() {
        when(eventRepository.gameExists(GAME_ID)).thenReturn(true);
        when(replayRepository.findStatus(GAME_ID)).thenReturn("READY");
    }

    private EventRepository.ReplayEventRow event(
            long eventId,
            LocalDateTime createdAt) {
        return new EventRepository.ReplayEventRow(
                eventId,
                "captured",
                1_800_000_000_000L,
                createdAt,
                null,
                10L,
                20L,
                1L,
                2L,
                null
        );
    }

    @Test
    void 리플레이_생성중이면_PROCESSING과_빈_목록을_반환한다() {
        when(eventRepository.gameExists(GAME_ID)).thenReturn(true);
        when(replayRepository.findStatus(GAME_ID)).thenReturn("PROCESSING");

        ReplayResponse response = replayService.find(
                GAME_ID, "full", null, null, null, null
        );

        assertThat(response.status()).isEqualTo("PROCESSING");
        assertThat(response.events()).isEmpty();
        assertThat(response.nextCursor()).isNull();
    }

    @Test
    void 리플레이가_READY이면_이벤트를_반환한다() {
        readyGame();

        LocalDateTime createdAt =
                LocalDateTime.of(2026, 12, 9, 12, 0, 0);

        when(eventRepository.findReplayEvents(
                eq(GAME_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(101)
        )).thenReturn(List.of(event(101L, createdAt)));

        ReplayResponse response = replayService.find(
                GAME_ID, "full", null, null, null, null
        );

        assertThat(response.status()).isEqualTo("READY");
        assertThat(response.events()).hasSize(1);
        assertThat(response.events().get(0).eventId()).isEqualTo("101");
        assertThat(response.events().get(0).tileId()).isEqualTo("10");
        assertThat(response.events().get(0).countryId()).isEqualTo("1");
        assertThat(response.events().get(0).previousCountryId()).isEqualTo("2");
        assertThat(response.nextCursor()).isNull();
    }

    @Test
    void 이벤트가_100개를_초과하면_다음_커서를_반환한다() {
        readyGame();

        LocalDateTime createdAt =
                LocalDateTime.of(2026, 12, 9, 12, 0, 0, 123_000_000);

        List<EventRepository.ReplayEventRow> rows = new ArrayList<>();
        for (long id = 1; id <= 101; id++) {
            rows.add(event(id, createdAt));
        }

        when(eventRepository.findReplayEvents(
                eq(GAME_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(101)
        )).thenReturn(rows);

        when(eventRepository.findReplayEvents(
                eq(GAME_ID),
                isNull(),
                isNull(),
                eq(createdAt),
                eq(100L),
                eq(101)
        )).thenReturn(List.of(rows.get(100)));

        ReplayResponse firstPage = replayService.find(
                GAME_ID, "full", null, null, null, null
        );

        assertThat(firstPage.events()).hasSize(100);
        assertThat(firstPage.events().get(99).eventId()).isEqualTo("100");
        assertThat(firstPage.nextCursor()).isNotBlank();

        String decodedCursor = new String(
                Base64.getUrlDecoder().decode(firstPage.nextCursor()),
                StandardCharsets.UTF_8
        );

        assertThat(decodedCursor).isEqualTo(
                "v1|" + GAME_ID + "|full||||" + createdAt + "|100"
        );

        assertThatThrownBy(() -> replayService.find(
                GAME_ID, "full", null, 1_000L, null, firstPage.nextCursor()
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(exception ->
                        assertThat(((ApiException) exception).code())
                                .isEqualTo(ErrorCode.INVALID_REQUEST));

        ReplayResponse secondPage = replayService.find(
                GAME_ID, "full", null, null, null, firstPage.nextCursor()
        );

        assertThat(secondPage.events()).hasSize(1);
        assertThat(secondPage.events().get(0).eventId()).isEqualTo("101");
        assertThat(secondPage.nextCursor()).isNull();

        verify(eventRepository).findReplayEvents(
                GAME_ID, null, null, createdAt, 100L, 101
        );
    }

    @Test
    void 멸망_리플레이는_국가와_재생_구간을_검증한다() {
        readyGame();

        when(eventRepository.hasFallenEvent(GAME_ID, 1L)).thenReturn(true);

        LocalDateTime createdAt =
                LocalDateTime.of(2026, 12, 9, 12, 0, 0);

        when(eventRepository.findReplayEvents(
                eq(GAME_ID),
                eq(1_000L),
                eq(2_000L),
                isNull(),
                isNull(),
                eq(101)
        )).thenReturn(List.of(event(101L, createdAt)));

        ReplayResponse response = replayService.find(
                GAME_ID, "elimination", 1L, 1_000L, 2_000L, null
        );

        assertThat(response.status()).isEqualTo("READY");
        assertThat(response.events()).hasSize(1);

        verify(eventRepository).hasFallenEvent(GAME_ID, 1L);
        verify(eventRepository).findReplayEvents(
                GAME_ID, 1_000L, 2_000L, null, null, 101
        );
    }

    @Test
    void 잘못된_커서는_INVALID_REQUEST를_반환한다() {
        readyGame();

        assertThatThrownBy(() -> replayService.find(
                GAME_ID, "full", null, null, null, "%%%invalid%%%"
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(exception ->
                        assertThat(((ApiException) exception).code())
                                .isEqualTo(ErrorCode.INVALID_REQUEST));
    }

    @Test
    void 전체_조회에_countryId가_포함되면_요청을_거부한다() {
        when(eventRepository.gameExists(GAME_ID)).thenReturn(true);

        assertThatThrownBy(() -> replayService.find(
                GAME_ID, "full", 1L, null, null, null
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(exception ->
                        assertThat(((ApiException) exception).code())
                                .isEqualTo(ErrorCode.INVALID_REQUEST));
    }

    @Test
    void 존재하지_않는_게임이면_GAME_NOT_FOUND를_반환한다() {
        when(eventRepository.gameExists(GAME_ID)).thenReturn(false);

        assertThatThrownBy(() -> replayService.find(
                GAME_ID, "full", null, null, null, null
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(exception ->
                        assertThat(((ApiException) exception).code())
                                .isEqualTo(ErrorCode.GAME_NOT_FOUND));
    }
}

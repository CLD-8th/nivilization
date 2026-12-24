package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.game.CountryDefinitions;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class ReplayService {

    private static final int PAGE_SIZE = 100;

    private final EventRepository eventRepository;
    private final ReplayRepository replayRepository;

    public ReplayService(
            EventRepository eventRepository,
            ReplayRepository replayRepository) {
        this.eventRepository = eventRepository;
        this.replayRepository = replayRepository;
    }

    public ReplayResponse find(
            Long gameId,
            String scope,
            Long countryId,
            Long from,
            Long to,
            String cursor) {

        if (gameId == null || gameId <= 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        if (!eventRepository.gameExists(gameId)) {
            throw new ApiException(ErrorCode.GAME_NOT_FOUND);
        }

        validateRequest(gameId, scope, countryId, from, to);

        // 리플레이 파일 생성이 끝나지 않았으면 PROCESSING 상태로 응답한다.
        String replayStatus = replayRepository.findStatus(gameId);

        if ("PROCESSING".equals(replayStatus)) {
            return new ReplayResponse("PROCESSING", List.of(), null);
        }

        if (!"READY".equals(replayStatus)) {
            throw new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
        }

        CursorPosition position = decodeCursor(
                cursor, gameId, scope, countryId, from, to
        );

        List<EventRepository.ReplayEventRow> rows =
                eventRepository.findReplayEvents(
                        gameId,
                        from,
                        to,
                        position == null ? null : position.createdAt(),
                        position == null ? null : position.eventId(),
                        PAGE_SIZE + 1
                );

        boolean hasNext = rows.size() > PAGE_SIZE;
        List<EventRepository.ReplayEventRow> page =
                new ArrayList<>(rows.subList(0, Math.min(rows.size(), PAGE_SIZE)));

        // 한 version에 속한 이벤트는 페이지 경계에서 분리하지 않는다.
        if (hasNext && !page.isEmpty()) {
            Long boundaryVersion = page.get(page.size() - 1).version();
            EventRepository.ReplayEventRow overflow = rows.get(PAGE_SIZE);

            if (boundaryVersion != null && boundaryVersion.equals(overflow.version())) {
                page.add(overflow);
                EventRepository.ReplayEventRow last = overflow;
                boolean foundNextVersion = false;

                while (true) {
                    List<EventRepository.ReplayEventRow> following =
                            eventRepository.findReplayEvents(
                                    gameId,
                                    from,
                                    to,
                                    last.createdAt(),
                                    last.eventId(),
                                    PAGE_SIZE + 1
                            );

                    if (following.isEmpty()) {
                        hasNext = false;
                        break;
                    }

                    for (EventRepository.ReplayEventRow row : following) {
                        if (!boundaryVersion.equals(row.version())) {
                            foundNextVersion = true;
                            break;
                        }
                        page.add(row);
                        last = row;
                    }

                    if (foundNextVersion) {
                        hasNext = true;
                        break;
                    }

                    if (following.size() < PAGE_SIZE + 1) {
                        hasNext = false;
                        break;
                    }
                }
            }
        }

        String nextCursor = null;
        if (hasNext && !page.isEmpty()) {
            nextCursor = encodeCursor(
                    page.get(page.size() - 1),
                    gameId, scope, countryId, from, to
            );
        }

        List<ReplayResponse.ReplayEvent> events = page.stream()
                .map(row -> new ReplayResponse.ReplayEvent(
                        String.valueOf(row.eventId()),
                        row.eventType(),
                        row.eventAt(),
                        row.version(),
                        asString(row.tileId()),
                        asString(row.userId()),
                        asString(row.countryId()),
                        asString(row.previousCountryId()),
                        asString(row.killerCountryId())
                ))
                .toList();

        return new ReplayResponse("READY", events, nextCursor);
    }

    private void validateRequest(
            Long gameId,
            String scope,
            Long countryId,
            Long from,
            Long to) {

        if (!"full".equals(scope) && !"elimination".equals(scope)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        if ((from != null && from <= 0)
                || (to != null && to <= 0)
                || (from != null && to != null && from > to)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        if ("full".equals(scope)) {
            if (countryId != null) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            return;
        }

        // 멸망 리플레이는 REP-001에서 받은 재생 구간을 전달한다.
        if (countryId == null || from == null || to == null
                || !isKnownCountry(countryId)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        if (!eventRepository.hasFallenEvent(gameId, countryId)) {
            throw new ApiException(ErrorCode.COUNTRY_NOT_FOUND);
        }
    }

    private boolean isKnownCountry(long countryId) {
        return CountryDefinitions.all().stream()
                .anyMatch(country ->
                        Long.parseLong(country.countryId()) == countryId);
    }

    private String encodeCursor(
            EventRepository.ReplayEventRow row,
            Long gameId,
            String scope,
            Long countryId,
            Long from,
            Long to) {

        String raw = String.join("|",
                "v1",
                gameId.toString(),
                scope,
                cursorValue(countryId),
                cursorValue(from),
                cursorValue(to),
                row.createdAt().toString(),
                Long.toString(row.eventId())
        );

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private CursorPosition decodeCursor(
            String token,
            Long gameId,
            String scope,
            Long countryId,
            Long from,
            Long to) {

        if (token == null) {
            return null;
        }

        try {
            if (token.isBlank() || token.length() > 512) {
                throw new IllegalArgumentException();
            }

            String raw = new String(
                    Base64.getUrlDecoder().decode(token),
                    StandardCharsets.UTF_8
            );

            String[] parts = raw.split("\\|", -1);

            if (parts.length != 8 || !"v1".equals(parts[0])) {
                throw new IllegalArgumentException();
            }

            if (!parts[1].equals(gameId.toString())
                    || !parts[2].equals(scope)
                    || !parts[3].equals(cursorValue(countryId))
                    || !parts[4].equals(cursorValue(from))
                    || !parts[5].equals(cursorValue(to))) {
                throw new IllegalArgumentException();
            }

            LocalDateTime createdAt = LocalDateTime.parse(parts[6]);
            long eventId = Long.parseLong(parts[7]);

            if (eventId <= 0) {
                throw new IllegalArgumentException();
            }

            return new CursorPosition(createdAt, eventId);

        } catch (RuntimeException e) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private static String cursorValue(Long value) {
        return value == null ? "" : value.toString();
    }

    private static String asString(Long value) {
        return value == null ? null : value.toString();
    }

    private record CursorPosition(
            LocalDateTime createdAt,
            long eventId
    ) {
    }
}

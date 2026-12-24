package com.nivilization.server.replay;

import com.nivilization.server.game.CountryDefinitions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * RDS 데이터를 독립적으로 재생 가능한 리플레이 JSON 파일로 변환한다.
 */
@Service
public class ReplayFileJsonService {

    private final ReplayFileDataRepository repository;
    private final ObjectMapper objectMapper;

    public ReplayFileJsonService(
            ReplayFileDataRepository repository,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public List<GeneratedReplayFile> createFiles(long gameId) {
        if (gameId <= 0) {
            throw new IllegalArgumentException("잘못된 gameId입니다.");
        }

        ReplayFileDataRepository.GameMetadata game =
                repository.findGameMetadata(gameId)
                        .orElseThrow(() -> new IllegalStateException(
                                "종료 게임 또는 시작 시각을 찾을 수 없습니다: " + gameId));

        if (game.mapWidth() <= 0 || game.mapHeight() <= 0
                || game.startedAtMillis() <= 0) {
            throw new IllegalStateException("게임 메타데이터가 올바르지 않습니다.");
        }

        int expectedTileCount = Math.multiplyExact(
                game.mapWidth(), game.mapHeight());

        List<ReplayFileDataRepository.InitialTile> tiles =
                repository.findInitialTiles(gameId);

        if (tiles.size() != expectedTileCount) {
            throw new IllegalStateException(
                    "초기 타일 수가 지도 크기와 일치하지 않습니다: gameId=" + gameId);
        }

        ReplayFileDataRepository.GameEndBoundary gameEnd =
                repository.findGameEnd(gameId)
                        .orElseThrow(() -> new IllegalStateException(
                                "게임 종료 이벤트가 아직 적재되지 않았습니다: " + gameId));

        validateBoundary(
                game.startedAt(),
                gameEnd.occurredAt(),
                game.startedAtMillis(),
                gameEnd.eventAt()
        );

        List<ReplayFileDataRepository.FallenEvent> fallenEvents =
                repository.findFirstTwoFallen(gameId);

        Set<Long> fallenCountries = new HashSet<>();
        for (ReplayFileDataRepository.FallenEvent fallen : fallenEvents) {
            validateBoundary(
                    game.startedAt(),
                    fallen.occurredAt(),
                    game.startedAtMillis(),
                    fallen.eventAt()
            );
            if (!isKnownCountry(fallen.countryId())
                    || !fallenCountries.add(fallen.countryId())) {
                throw new IllegalStateException(
                        "멸망 이벤트의 국가 정보가 올바르지 않습니다: gameId=" + gameId);
            }
        }

        List<CountryInfo> countries = CountryDefinitions.all().stream()
                .map(country -> new CountryInfo(
                        country.countryId(), country.name()))
                .toList();

        List<InitialTileInfo> initialTiles = tiles.stream()
                .map(tile -> new InitialTileInfo(
                        String.valueOf(tile.tileId()),
                        tile.x(),
                        tile.y(),
                        tile.initialCountryId() == null
                                ? null : String.valueOf(tile.initialCountryId())))
                .toList();

        List<FileSpec> specs = new ArrayList<>();

        if (!fallenEvents.isEmpty()) {
            specs.add(new FileSpec(
                    ReplayFileKind.FIRST_FALLEN,
                    fallenEvents.get(0).countryId(),
                    fallenEvents.get(0).occurredAt(),
                    fallenEvents.get(0).eventAt(),
                    fallenEvents.get(0).eventId()
            ));
        }

        if (fallenEvents.size() >= 2) {
            specs.add(new FileSpec(
                    ReplayFileKind.SECOND_FALLEN,
                    fallenEvents.get(1).countryId(),
                    fallenEvents.get(1).occurredAt(),
                    fallenEvents.get(1).eventAt(),
                    fallenEvents.get(1).eventId()
            ));
        }

        specs.add(new FileSpec(
                ReplayFileKind.FINAL,
                null,
                gameEnd.occurredAt(),
                gameEnd.eventAt(),
                gameEnd.eventId()
        ));

        List<GeneratedReplayFile> files = new ArrayList<>();

        for (FileSpec spec : specs) {
            List<ReplayFileDataRepository.ReplayFileEvent> rows =
                    repository.findEventsThrough(
                            gameId,
                            game.startedAt(),
                            spec.endedAt(),
                            spec.endEventId()
                    );

            boolean hasBoundaryEvent = rows.stream()
                    .anyMatch(event -> event.eventId() == spec.endEventId());

            if (!hasBoundaryEvent) {
                throw new IllegalStateException(
                        "리플레이 종료 이벤트를 찾을 수 없습니다: "
                                + gameId + "/" + spec.kind());
            }

            List<EventInfo> events = rows.stream()
                    .map(ReplayFileJsonService::toEventInfo)
                    .toList();

            ReplayFileDocument document = new ReplayFileDocument(
                    1,
                    String.valueOf(gameId),
                    spec.kind().name(),
                    spec.countryId() == null
                            ? null : String.valueOf(spec.countryId()),
                    game.startedAtMillis(),
                    spec.endedAtMillis(),
                    new MapInfo(game.mapWidth(), game.mapHeight()),
                    countries,
                    initialTiles,
                    events
            );

            try {
                byte[] bytes = objectMapper.writeValueAsBytes(document);
                String key = "replays/" + gameId + "/"
                        + spec.kind().name() + ".json";

                files.add(new GeneratedReplayFile(
                        spec.kind(),
                        spec.countryId(),
                        game.startedAt(),
                        spec.endedAt(),
                        key,
                        bytes
                ));
            } catch (JacksonException e) {
                throw new IllegalStateException(
                        "리플레이 JSON 직렬화에 실패했습니다: " + gameId, e);
            }
        }

        return List.copyOf(files);
    }

    private static EventInfo toEventInfo(
            ReplayFileDataRepository.ReplayFileEvent event) {
        return new EventInfo(
                String.valueOf(event.eventId()),
                event.eventType(),
                event.eventAt(),
                event.version(),
                asString(event.tileId()),
                asString(event.userId()),
                asString(event.countryId()),
                asString(event.previousCountryId()),
                asString(event.killerCountryId())
        );
    }

    private static String asString(Long value) {
        return value == null ? null : String.valueOf(value);
    }

    private static boolean isKnownCountry(long countryId) {
        return CountryDefinitions.all().stream()
                .anyMatch(country ->
                        Long.parseLong(country.countryId()) == countryId);
    }

    private static void validateBoundary(
            java.time.LocalDateTime startedAt,
            java.time.LocalDateTime endedAt,
            long startMillis,
            long endMillis) {
        if (endedAt.isBefore(startedAt) || endMillis < startMillis) {
            throw new IllegalStateException("리플레이 시간 구간이 올바르지 않습니다.");
        }
    }

    public enum ReplayFileKind {
        FIRST_FALLEN,
        SECOND_FALLEN,
        FINAL
    }

    public record GeneratedReplayFile(
            ReplayFileKind kind,
            Long countryId,
            java.time.LocalDateTime fromAt,
            java.time.LocalDateTime toAt,
            String objectKey,
            byte[] content
    ) {
        public long fileSize() {
            return content.length;
        }
    }

    private record FileSpec(
            ReplayFileKind kind,
            Long countryId,
            java.time.LocalDateTime endedAt,
            long endedAtMillis,
            long endEventId
    ) {
    }

    public record ReplayFileDocument(
            int formatVersion,
            String gameId,
            String kind,
            String countryId,
            long startedAt,
            long endedAt,
            MapInfo map,
            List<CountryInfo> countries,
            List<InitialTileInfo> initialTiles,
            List<EventInfo> events
    ) {
    }

    public record MapInfo(int width, int height) {
    }

    public record CountryInfo(String countryId, String name) {
    }

    public record InitialTileInfo(
            String tileId,
            int x,
            int y,
            String countryId
    ) {
    }

    public record EventInfo(
            String eventId,
            String eventType,
            long eventAt,
            Long version,
            String tileId,
            String userId,
            String countryId,
            String previousCountryId,
            String killerCountryId
    ) {
    }
}

package com.nivilization.server.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nivilization.server.RedisTestSupport;
import com.nivilization.server.common.redis.RedisKeys;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.environment=eks", "app.identity.cookie-secure=false"})
class SnapshotTests {

    private static final String GAME_ID = "42";
    private static final long TIMER_ENDS_AT = 1800000000000L;

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        RedisTestSupport.register(registry);
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    SnapshotService snapshotService;

    @Autowired
    MeterRegistry meterRegistry;

    @MockitoBean
    TileRepository tileRepository;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void prepareGame() {
        snapshotService.clearTileCache();

        redis.delete(List.of(
                RedisKeys.state(GAME_ID),
                RedisKeys.countries(GAME_ID),
                RedisKeys.territory(GAME_ID),
                RedisKeys.cells(GAME_ID, "1"),
                RedisKeys.cells(GAME_ID, "2"),
                RedisKeys.deadline(GAME_ID),
                RedisKeys.timergen(GAME_ID),
                RedisKeys.contest(GAME_ID, "0-0")
        ));

        redis.opsForHash().putAll(
                RedisKeys.state(GAME_ID),
                Map.of(
                        "status", "RUNNING",
                        "version", "7",
                        "width", "2",
                        "height", "1",
                        "threshold", "0.6",
                        "initialTime", "10",
                        "maxTime", "30"
                )
        );

        redis.opsForHash().put(
                RedisKeys.countries(GAME_ID), "1", "ALIVE");
        redis.opsForHash().put(
                RedisKeys.countries(GAME_ID), "2", "ELIMINATED");

        redis.opsForSet().add(
                RedisKeys.cells(GAME_ID, "1"), "0-0");

        redis.opsForHash().put(
                RedisKeys.territory(GAME_ID), "0-0", "1");

        redis.opsForZSet().add(
                RedisKeys.deadline(GAME_ID),
                "0-0",
                (double) TIMER_ENDS_AT
        );

        redis.opsForHash().put(
                RedisKeys.timergen(GAME_ID), "0-0", "3");

        redis.opsForHash().put(
                RedisKeys.contest(GAME_ID, "0-0"),
                "lastCountry",
                "2"
        );

        when(tileRepository.findAllByGameId(42L))
                .thenReturn(List.of(
                        new TileRepository.TileRow(101L, 0, 0),
                        new TileRepository.TileRow(102L, 1, 0)
                ));
    }

    private HttpResponse<String> getSnapshot(long gameId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port
                                + "/api/v1/games/" + gameId + "/snapshot"))
                .GET()
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void Redis와_MySQL의_게임정보를_결합해_스냅샷을_반환한다() throws Exception {
        HttpResponse<String> response = getSnapshot(42L);

        assertThat(response.statusCode()).isEqualTo(200);

        assertThat(response.body())
                .contains("\"gameStatus\":\"RUNNING\"")
                .contains("\"stateVersion\":7")
                .contains("\"width\":2")
                .contains("\"height\":1")
                .contains("\"countryId\":\"1\"")
                .contains("\"name\":\"위\"")
                .contains("\"territoryCount\":1")
                .contains("\"countryId\":\"2\"")
                .contains("\"isAlive\":false")
                .contains("\"tileId\":\"101\"")
                .contains("\"x\":0")
                .contains("\"y\":0")
                .contains("\"ownerCountryId\":\"1\"")
                .contains("\"timerEndsAt\":" + TIMER_ENDS_AT)
                .contains("\"timerGeneration\":3")
                .contains("\"lastClickCountryId\":\"2\"")
                .contains("\"tileId\":\"102\"");
    }

    @Test
    void 존재하지_않는_게임이면_404를_반환한다() throws Exception {
        HttpResponse<String> response = getSnapshot(999L);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GAME_NOT_FOUND");
    }

    @Test
    void 읽는_도중_클릭이_들어와도_재시도나_503_없이_읽은_시점의_상태를_반환한다() throws Exception {
        when(tileRepository.findAllByGameId(42L)).thenAnswer(invocation -> {
            // Redis 상태는 이미 한 번에 읽은 뒤다. 이 사이에 클릭이 들어와도 응답은 읽은 시점의 것이어야 한다
            redis.opsForHash().increment(RedisKeys.state(GAME_ID), "version", 1);

            return List.of(
                    new TileRepository.TileRow(101L, 0, 0),
                    new TileRepository.TileRow(102L, 1, 0)
            );
        });

        HttpResponse<String> response = getSnapshot(42L);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"stateVersion\":7");
        verify(tileRepository, times(1)).findAllByGameId(42L);
    }

    @Test
    void 클릭이_계속_들어와도_스냅샷이_503으로_실패하지_않는다() throws Exception {
        AtomicBoolean running = new AtomicBoolean(true);
        Thread clicker = new Thread(() -> {
            while (running.get()) {
                redis.opsForHash().increment(RedisKeys.state(GAME_ID), "version", 1);
                redis.opsForHash().put(RedisKeys.territory(GAME_ID), "1-0", "1");
                redis.opsForHash().delete(RedisKeys.territory(GAME_ID), "1-0");
            }
        });
        clicker.start();

        try {
            for (int i = 0; i < 300; i++) {
                HttpResponse<String> response = getSnapshot(42L);

                assertThat(response.statusCode())
                        .as("%d번째 요청", i + 1)
                        .isEqualTo(200);
            }
        } finally {
            running.set(false);
            clicker.join();
        }
    }

    @Test
    void 칸_목록은_판마다_한_번만_조회해_재사용한다() throws Exception {
        getSnapshot(42L);
        getSnapshot(42L);
        getSnapshot(42L);

        verify(tileRepository, times(1)).findAllByGameId(42L);
    }

    @Test
    void 같은_게임의_첫_스냅샷이_동시에_요청되어도_RDS_타일_목록은_한번만_조회한다()
            throws Exception {
        int requestCount = 8;
        CountDownLatch repositoryEntered = new CountDownLatch(1);
        CountDownLatch releaseRepository = new CountDownLatch(1);
        CountDownLatch allRequestsReady = new CountDownLatch(requestCount);
        CyclicBarrier startGate = new CyclicBarrier(requestCount);

        when(tileRepository.findAllByGameId(42L)).thenAnswer(invocation -> {
            repositoryEntered.countDown();
            assertThat(releaseRepository.await(10, TimeUnit.SECONDS)).isTrue();
            return List.of(
                    new TileRepository.TileRow(101L, 0, 0),
                    new TileRepository.TileRow(102L, 1, 0)
            );
        });

        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        try {
            List<Future<SnapshotResponse>> requests = new ArrayList<>();

            for (int i = 0; i < requestCount; i++) {
                requests.add(executor.submit(() -> {
                    allRequestsReady.countDown();
                    startGate.await(5, TimeUnit.SECONDS);
                    return snapshotService.findSnapshot(42L);
                }));
            }

            assertThat(allRequestsReady.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(repositoryEntered.await(5, TimeUnit.SECONDS)).isTrue();

            // 첫 RDS 조회를 대기시킨 상태에서 나머지 요청의 중복 조회 여부를 확인한다.
            Thread.sleep(300);
            verify(tileRepository, times(1)).findAllByGameId(42L);

            releaseRepository.countDown();

            for (Future<SnapshotResponse> request : requests) {
                assertThat(request.get(10, TimeUnit.SECONDS)).isNotNull();
            }

            verify(tileRepository, times(1)).findAllByGameId(42L);
        } finally {
            releaseRepository.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void 칸_수가_지도_크기와_다르면_기억하지_않고_매번_다시_조회한다() throws Exception {
        when(tileRepository.findAllByGameId(42L))
                .thenReturn(List.of(new TileRepository.TileRow(101L, 0, 0)));

        getSnapshot(42L);
        getSnapshot(42L);

        verify(tileRepository, times(2)).findAllByGameId(42L);
    }

    @Test
    void 처리_시간을_결과별로_기록한다() throws Exception {
        long okBefore = count("ok");
        long notFoundBefore = count("not_found");

        getSnapshot(42L);
        getSnapshot(999L);

        assertThat(count("ok")).isEqualTo(okBefore + 1);
        assertThat(count("not_found")).isEqualTo(notFoundBefore + 1);
    }

    private long count(String result) {
        var timer = meterRegistry.find("nivilization.snapshot.duration").tag("result", result).timer();
        return timer == null ? 0 : timer.count();
    }
}

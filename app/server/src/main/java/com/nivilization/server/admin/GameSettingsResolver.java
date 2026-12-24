package com.nivilization.server.admin;

import com.nivilization.server.common.AppProperties;
import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 새 판의 설정을 정한다. 요청 > 저장된 기본 설정(settings:default) > 코드 기본값 순서다.
 * 시작 칸을 정하지 않으면 바둑판의 네 모서리에서 국가 1~4가 시작한다(좌상단, 우상단, 좌하단, 우하단).
 */
@Component
public class GameSettingsResolver {

    // 코드 기본값. 판 크기 19×19는 화면이 지원하는 유일한 크기다. threshold는 캐시 키 설계의 예시 값 [가정]
    static final int DEFAULT_SIZE = 19;
    static final double DEFAULT_THRESHOLD = 0.6;
    static final int DEFAULT_INITIAL_TIME = 10;
    static final int DEFAULT_MAX_TIME = 30;
    private static final int DEFAULT_COUNTRY_COUNT = 4;

    private final DefaultGameSettingsRepository defaults;
    private final AppProperties properties;
    private final ObjectMapper mapper;

    public GameSettingsResolver(
            DefaultGameSettingsRepository defaults, AppProperties properties, ObjectMapper mapper) {
        this.defaults = defaults;
        this.properties = properties;
        this.mapper = mapper;
    }

    public GameSettings resolve(StartGameRequest request) {
        StartGameRequest req = request == null ? StartGameRequest.EMPTY : request;
        Map<String, String> saved = defaults.findDefaultSettings();

        int width = pick(req.width(), integer(saved, "width"), DEFAULT_SIZE);
        int height = pick(req.height(), integer(saved, "height"), DEFAULT_SIZE);
        double threshold = pick(req.threshold(), decimal(saved, "threshold"), DEFAULT_THRESHOLD);
        int initialTime = pick(req.initialTime(), integer(saved, "initialTime"), DEFAULT_INITIAL_TIME);
        int maxTime = pick(req.maxTime(), integer(saved, "maxTime"), DEFAULT_MAX_TIME);
        BigDecimal savedK = saved.containsKey("extendK") ? number(saved, "extendK") : null;
        BigDecimal extendK = savedK != null ? savedK : properties.extendK();

        List<StartGameRequest.CountryStart> countries = req.countries();
        if (countries == null) {
            countries = savedCountries(saved);
        }
        if (countries == null) {
            countries = cornerCountries(width, height);
        }
        return new GameSettings(width, height, threshold, initialTime, maxTime, extendK, countries);
    }

    /** 네 모서리에서 시작하는 국가 1~4. 좌상단, 우상단, 좌하단, 우하단 순서다. */
    static List<StartGameRequest.CountryStart> cornerCountries(int width, int height) {
        int right = width - 1;
        int bottom = height - 1;
        String[][] corners = {
                {"0-0"}, {right + "-0"}, {"0-" + bottom}, {right + "-" + bottom}};
        List<StartGameRequest.CountryStart> countries = new ArrayList<>();
        for (int i = 0; i < DEFAULT_COUNTRY_COUNT; i++) {
            countries.add(new StartGameRequest.CountryStart(String.valueOf(i + 1), List.of(corners[i])));
        }
        return countries;
    }

    private List<StartGameRequest.CountryStart> savedCountries(Map<String, String> saved) {
        String json = saved.get("startCells");
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(json, new TypeReference<List<StartGameRequest.CountryStart>>() { });
        } catch (JacksonException e) {
            throw broken();
        }
    }

    private static <T> T pick(T fromRequest, T fromSaved, T fallback) {
        if (fromRequest != null) {
            return fromRequest;
        }
        return fromSaved != null ? fromSaved : fallback;
    }

    private static Integer integer(Map<String, String> saved, String field) {
        return saved.containsKey(field) ? number(saved, field).intValueExact() : null;
    }

    private static Double decimal(Map<String, String> saved, String field) {
        return saved.containsKey(field) ? number(saved, field).doubleValue() : null;
    }

    private static BigDecimal number(Map<String, String> saved, String field) {
        try {
            return new BigDecimal(saved.get(field).trim());
        } catch (NumberFormatException | ArithmeticException e) {
            throw broken();
        }
    }

    // 저장된 기본 설정이 깨져 있으면 요청 잘못이 아니라 서버 상태 문제다
    private static ApiException broken() {
        return new ApiException(ErrorCode.SHARED_STATE_UNAVAILABLE);
    }
}

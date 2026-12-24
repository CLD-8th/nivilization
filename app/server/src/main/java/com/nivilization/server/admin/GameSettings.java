package com.nivilization.server.admin;

import java.math.BigDecimal;
import java.util.List;

/** 판을 만들 때 실제로 쓰는 값. 요청, 저장된 기본 설정, 코드 기본값을 합친 결과다. */
public record GameSettings(
        int width,
        int height,
        double threshold,
        int initialTime,
        int maxTime,
        BigDecimal extendK,
        List<StartGameRequest.CountryStart> countries) {
}

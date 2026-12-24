package com.nivilization.server.identity;

/**
 * 식별 결과와 이어서 진입할 화면을 정하는 상태. 해당 없는 값은 null이다.
 * userId는 숫자(BIGINT)이지만 화면의 숫자 정밀도 문제를 피하려고 문자열로 준다.
 */
public record IdentityResponse(
        String userId,
        String gameId,
        String gameStatus,
        String countryId,
        String countryStatus) {
}

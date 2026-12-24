package com.nivilization.server.game;

/**
 * API-GAM-006 응답. 승인은 타이머와 마지막 클릭 정보가 갱신되었다는 뜻이고 소유권 확정이 아니다.
 * 필드 이름 `code`는 캐시 키 설계 RK-11에 저장하는 값과 같게 맞춘 것이다 [가정]
 */
public record TileClickResponse(
        String code,
        long acceptedAt,
        long timerEndsAt,
        long timerGeneration,
        long stateVersion) {
}

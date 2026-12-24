package com.nivilization.server.common.error;

import org.springframework.http.HttpStatus;

/**
 * 오류 코드와 HTTP 상태. API 명세서 7절과 같게 유지한다.
 */
public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 형식이 올바르지 않습니다."),
    IDENTITY_REQUIRED(HttpStatus.UNAUTHORIZED, "사용자 식별 정보가 없습니다."),
    IDENTITY_INVALID(HttpStatus.UNAUTHORIZED, "사용자 식별 정보가 유효하지 않습니다."),
    GAME_NOT_FOUND(HttpStatus.NOT_FOUND, "게임을 찾을 수 없습니다."),
    TILE_NOT_FOUND(HttpStatus.NOT_FOUND, "타일을 찾을 수 없습니다."),
    COUNTRY_NOT_FOUND(HttpStatus.NOT_FOUND, "국가를 찾을 수 없습니다."),
    GAME_NOT_STARTED(HttpStatus.CONFLICT, "게임이 아직 시작되지 않았습니다."),
    GAME_ALREADY_FINISHED(HttpStatus.CONFLICT, "이미 끝난 게임입니다."),
    NO_COUNTRY_MEMBERSHIP(HttpStatus.CONFLICT, "소속 국가가 없습니다."),
    COUNTRY_NOT_ALIVE(HttpStatus.CONFLICT, "멸망한 국가입니다."),
    COUNTRY_ALREADY_SELECTED(HttpStatus.CONFLICT, "이미 국가를 선택했습니다."),
    CELL_ALREADY_CLICKED(HttpStatus.CONFLICT, "이미 클릭한 타일입니다."),
    CELL_NOT_ADJACENT(HttpStatus.CONFLICT, "인접하지 않은 타일입니다."),
    CLICK_AFTER_TIMER_EXPIRED(HttpStatus.CONFLICT, "타이머가 이미 끝났습니다."),
    STALE_TIMER_GENERATION(HttpStatus.CONFLICT, "타이머가 바뀌었습니다."),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "같은 멱등성 키를 다른 요청에 썼습니다."),
    SNAPSHOT_REQUIRED(HttpStatus.CONFLICT, "전체 상태를 다시 조회해야 합니다."),
    DEPLOYMENT_LOCKED(HttpStatus.LOCKED, "배포 중이라 새 판을 시작할 수 없습니다."),
    SHARED_STATE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "공유 상태에 접근할 수 없습니다."),
    STATE_WRITE_FORBIDDEN(HttpStatus.FORBIDDEN, "이 환경에서는 게임 상태를 바꿀 수 없습니다."),
    REPLAY_FILE_NOT_FOUND(HttpStatus.NOT_FOUND, "리플레이 파일을 찾을 수 없습니다."),
    REPLAY_FILE_NOT_READY(HttpStatus.CONFLICT, "리플레이 파일이 아직 준비되지 않았습니다.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}

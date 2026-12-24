package com.nivilization.server.common.error;

/**
 * 공통 응답 형식. 성공은 {"data": ...}, 오류는 {"error": {"code", "message"}} (API 명세서 2-2).
 */
public final class ApiResponse {

    private ApiResponse() {
    }

    public record Success<T>(T data) {
    }

    public record Failure(Error error) {
    }

    public record Error(String code, String message) {
    }

    public static <T> Success<T> ok(T data) {
        return new Success<>(data);
    }

    public static Failure fail(ErrorCode code) {
        return new Failure(new Error(code.name(), code.message()));
    }
}

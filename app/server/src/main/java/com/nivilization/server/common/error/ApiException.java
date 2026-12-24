package com.nivilization.server.common.error;

/**
 * 규칙 위반 등 예상한 오류. 던지면 오류 응답으로 바뀐다.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code) {
        super(code.message());
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}

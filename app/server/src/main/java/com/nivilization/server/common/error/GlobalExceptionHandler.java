package com.nivilization.server.common.error;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiResponse.Failure> handleApi(ApiException e) {
        return respond(e.code());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ApiResponse.Failure> handleInvalid(Exception e) {
        return respond(ErrorCode.INVALID_REQUEST);
    }

    // Redis ACL이 쓰기를 막으면(온프레미스 계정) NOPERM이 오고, 이를 403으로 바꾼다 (캐시 키 설계 5.1, 7절)
    @ExceptionHandler(RedisSystemException.class)
    ResponseEntity<ApiResponse.Failure> handleRedisSystem(RedisSystemException e) {
        if (String.valueOf(e.getMessage()).contains("NOPERM")) {
            return respond(ErrorCode.STATE_WRITE_FORBIDDEN);
        }
        return respond(ErrorCode.SHARED_STATE_UNAVAILABLE);
    }

    // RDS에 연결하지 못하면(스냅샷, 판 시작) 공통 형식의 503으로 돌려준다
    @ExceptionHandler(CannotGetJdbcConnectionException.class)
    ResponseEntity<ApiResponse.Failure> handleDatabaseDown(CannotGetJdbcConnectionException e) {
        return respond(ErrorCode.SHARED_STATE_UNAVAILABLE);
    }

    @ExceptionHandler(RedisConnectionFailureException.class)
    ResponseEntity<ApiResponse.Failure> handleRedisDown(RedisConnectionFailureException e) {
        return respond(ErrorCode.SHARED_STATE_UNAVAILABLE);
    }

    private ResponseEntity<ApiResponse.Failure> respond(ErrorCode code) {
        return ResponseEntity.status(code.status()).body(ApiResponse.fail(code));
    }
}

package com.nivilization.server.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.nivilization.server.common.error.ApiResponse;
import com.nivilization.server.common.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ErrorCodeTests {

    // API 명세서 7절에는 오류 코드가 22개 있다
    @Test
    void 오류_코드는_명세서와_같은_22개다() {
        assertThat(ErrorCode.values()).hasSize(22);
    }

    @Test
    void 상태_코드가_명세서와_같다() {
        assertThat(ErrorCode.IDEMPOTENCY_KEY_REUSED.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ErrorCode.DEPLOYMENT_LOCKED.status()).isEqualTo(HttpStatus.LOCKED);
        assertThat(ErrorCode.STATE_WRITE_FORBIDDEN.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(ErrorCode.SHARED_STATE_UNAVAILABLE.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void 오류_응답은_error_안에_code와_message를_둔다() {
        ApiResponse.Failure failure = ApiResponse.fail(ErrorCode.GAME_NOT_FOUND);
        assertThat(failure.error().code()).isEqualTo("GAME_NOT_FOUND");
        assertThat(failure.error().message()).isNotBlank();
    }
}

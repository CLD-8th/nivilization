package com.nivilization.server.identity;

import com.nivilization.server.common.error.ApiResponse;
import com.nivilization.server.common.error.ErrorCode;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/identity")
public class IdentityController {

    public static final String COOKIE_NAME = "NIV_ID";

    private final TokenService tokens;
    private final IdentityService identity;
    private final IdentityProperties properties;

    public IdentityController(TokenService tokens, IdentityService identity, IdentityProperties properties) {
        this.tokens = tokens;
        this.identity = identity;
        this.properties = properties;
    }

    // API-GAM-001: 쿠키가 없으면 새 사용자로 토큰을 발급하고, 있으면 같은 사용자로 확인한다
    @PostMapping
    ResponseEntity<?> identify(
            @CookieValue(name = COOKIE_NAME, required = false) String token) {
        String value;
        String userId;
        if (token == null || token.isBlank()) {
            TokenService.Issued issued = tokens.issue();
            value = issued.token();
            userId = issued.userId();
        } else {
            Optional<String> found = tokens.resolve(token);
            if (found.isEmpty()) {
                // 잘못된 쿠키는 거부하고 지운다. 화면이 다시 요청하면 새 사용자가 된다
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.SET_COOKIE, cookie("", 0).toString())
                        .body(ApiResponse.fail(ErrorCode.IDENTITY_INVALID));
            }
            value = token;
            userId = found.get();
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(value, properties.tokenTtl().getSeconds()).toString())
                .body(ApiResponse.ok(identity.describe(userId)));
    }

    ResponseCookie cookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
    }
}

package com.nivilization.server.identity;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 식별 토큰 쿠키 설정. 보관 기간과 쿠키 속성은 팀 미결이라 기본값은 가정이다 (ADR-004).
 * 로컬(http)에서는 cookieSecure=false로 둔다.
 */
@ConfigurationProperties("app.identity")
public record IdentityProperties(
        @DefaultValue("true") boolean cookieSecure,
        @DefaultValue("7d") Duration tokenTtl) {
}

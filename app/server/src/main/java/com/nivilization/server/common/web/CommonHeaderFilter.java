package com.nivilization.server.common.web;

import com.nivilization.server.common.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 모든 응답에 공통 헤더를 붙인다 (API 명세서 2-1).
 * X-Request-Id는 로그 추적용이고 Idempotency-Key와 다르다.
 * X-App-Version 헤더에는 현재 실행 중인 이미지의 Git 커밋 SHA가 포함된다.
 */
@Component
public class CommonHeaderFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID = "X-Request-Id";
    public static final String APP_ENVIRONMENT = "X-App-Environment";
    public static final String APP_VERSION = "X-App-Version";

    private final String environment;
    private final String version;

    public CommonHeaderFilter(AppProperties properties, BuildProperties build) {
        this.environment = properties.environment();
        this.version = build.getVersion();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = request.getHeader(REQUEST_ID);
        if (requestId == null || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString();
        }
        response.setHeader(REQUEST_ID, requestId);
        response.setHeader(APP_ENVIRONMENT, environment);
        response.setHeader(APP_VERSION, version);
        chain.doFilter(request, response);
    }
}

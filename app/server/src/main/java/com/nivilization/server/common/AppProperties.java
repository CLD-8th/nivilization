package com.nivilization.server.common;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 앱 설정. 환경(eks, onprem, local)은 응답 헤더와 쓰기 작업 허용 여부를 정한다.
 * 같은 이미지를 두 클러스터에 배포하므로 환경 차이는 이 값 하나로만 나눈다.
 * extendK는 타이머 연장 계수 K(초², ERD Rules.extend_k)의 기본값이다. 모든 판에 같은 값을 쓰고 판을 만들 때 판 해시에 복사한다. 처음 값 80은 [가정]이다.
 */
@ConfigurationProperties("app")
public record AppProperties(
        @DefaultValue("local") String environment,
        @DefaultValue("80") BigDecimal extendK) {

    public boolean isEks() {
        return "eks".equals(environment);
    }
}

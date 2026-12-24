package com.nivilization.server.replay;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * S3 리플레이 저장소 설정.
 * EKS에서는 환경변수 APP_REPLAY_*로 주입한다.
 */
@ConfigurationProperties("app.replay")
public record ReplayStorageProperties(
        @DefaultValue("") String bucket,
        @DefaultValue("ap-northeast-2") String region,
        @DefaultValue("false") boolean enabled,
        @DefaultValue("5") long presignMinutes,
        @DefaultValue("30") int retentionDays
) {
    public ReplayStorageProperties {
        if (enabled && (bucket == null || bucket.isBlank())) {
            throw new IllegalArgumentException(
                    "S3 리플레이가 활성화됐지만 버킷 이름이 없습니다.");
        }
        if (region == null || region.isBlank()) {
            throw new IllegalArgumentException("S3 리전이 비어 있습니다.");
        }
        if (presignMinutes < 1 || presignMinutes > 60) {
            throw new IllegalArgumentException(
                    "Presigned URL 만료 시간은 1~60분이어야 합니다.");
        }
        if (retentionDays < 1 || retentionDays > 3650) {
            throw new IllegalArgumentException(
                    "리플레이 보관 기간은 1~3650일이어야 합니다.");
        }
    }
}

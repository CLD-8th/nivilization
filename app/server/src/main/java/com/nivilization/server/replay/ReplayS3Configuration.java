package com.nivilization.server.replay;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * S3가 활성화된 환경에서 AWS 클라이언트를 생성한다.
 * EKS는 Pod Identity, 온프레미스는 IAM 사용자 자격 증명을 사용한다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "app.replay",
        name = "enabled",
        havingValue = "true"
)
public class ReplayS3Configuration {

    @Bean
    public AwsCredentialsProvider replayCredentialsProvider() {
        // EKS: Pod Identity
        // On-prem: 환경 변수 또는 AWS credentials 파일
        return DefaultCredentialsProvider.create();
    }

    @Bean(destroyMethod = "close")
    public S3Client replayS3Client(
            ReplayStorageProperties properties,
            AwsCredentialsProvider credentialsProvider) {

        return S3Client.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentialsProvider)
                .build();
    }

    @Bean(destroyMethod = "close")
    public S3Presigner replayS3Presigner(
            ReplayStorageProperties properties,
            AwsCredentialsProvider credentialsProvider) {

        return S3Presigner.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentialsProvider)
                .build();
    }
}

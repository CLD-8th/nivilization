package com.nivilization.server.replay;

import jakarta.annotation.PreDestroy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/**
 * S3에 기록 파일을 저장한다. 자격 증명은 SDK 기본 경로(EKS Pod Identity)를 쓰므로 코드에 키가 없다.
 * app.replay.bucket이 설정된 환경에서만 만들어진다.
 */
@Component
@ConditionalOnProperty(prefix = "app.replay", name = "bucket")
public class S3ReplayFileStore implements ReplayFileStore {

    private final String bucket;
    private final S3Client s3;
    private final S3Presigner presigner;

    public S3ReplayFileStore(ReplayStorageProperties properties) {
        this.bucket = properties.bucket();
        Region region = Region.of(properties.region());
        this.s3 = S3Client.builder().region(region).build();
        this.presigner = S3Presigner.builder().region(region).build();
    }

    @Override
    public void put(String key, byte[] json) {
        s3.putObject(
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType("application/json")
                        .build(),
                RequestBody.fromBytes(json));
    }

    @Override
    public String presignedDownloadUrl(String key, String fileName, Duration ttl) {
        String disposition = "attachment; filename=\"" + fileName + "\"; filename*=UTF-8''"
                + URLEncoder.encode(fileName, StandardCharsets.UTF_8);
        GetObjectRequest get = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .responseContentType("application/json")
                .responseContentDisposition(disposition)
                .build();
        return presigner.presignGetObject(
                GetObjectPresignRequest.builder()
                        .signatureDuration(ttl)
                        .getObjectRequest(get)
                        .build()
        ).url().toString();
    }

    @PreDestroy
    void close() {
        presigner.close();
        s3.close();
    }
}

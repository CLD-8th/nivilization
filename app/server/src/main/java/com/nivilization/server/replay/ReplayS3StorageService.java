package com.nivilization.server.replay;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/**
 * S3 리플레이 파일 업로드 및 임시 다운로드 주소 발급.
 * AWS 자격 증명은 SDK 기본 공급자 체인을 이용한다.
 */
@Service
@ConditionalOnProperty(
        prefix = "app.replay",
        name = "enabled",
        havingValue = "true"
)
public class ReplayS3StorageService {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final ReplayStorageProperties properties;

    public ReplayS3StorageService(
            S3Client s3,
            S3Presigner presigner,
            ReplayStorageProperties properties) {
        this.s3 = s3;
        this.presigner = presigner;
        this.properties = properties;
    }

    public void upload(String objectKey, byte[] content) {
        validateKey(objectKey);
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("빈 리플레이 파일은 업로드할 수 없습니다.");
        }

        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(objectKey)
                .contentType("application/json")
                .contentLength((long) content.length)
                .build();

        // 동일 게임·종류는 결정적인 키를 사용하므로 재시도 시 같은 객체를 덮어쓴다.
        s3.putObject(request, RequestBody.fromBytes(content));
    }

    public String createDownloadUrl(String objectKey, String fileName) {
        validateKey(objectKey);

        String safeFileName = fileName == null
                ? "replay.json"
                : fileName.replaceAll("[^A-Za-z0-9._-]", "_");

        GetObjectRequest getRequest = GetObjectRequest.builder()
                .bucket(properties.bucket())
                .key(objectKey)
                .responseContentDisposition(
                        "attachment; filename=\"" + safeFileName + "\"")
                .build();

        GetObjectPresignRequest presignRequest =
                GetObjectPresignRequest.builder()
                        .signatureDuration(
                                Duration.ofMinutes(properties.presignMinutes()))
                        .getObjectRequest(getRequest)
                        .build();

        return presigner.presignGetObject(presignRequest)
                .url()
                .toExternalForm();
    }

    private static void validateKey(String objectKey) {
        if (objectKey == null
                || !objectKey.startsWith("replays/")
                || objectKey.contains("..")
                || objectKey.startsWith("/")) {
            throw new IllegalArgumentException("허용되지 않는 S3 객체 키입니다.");
        }
    }
}

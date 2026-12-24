package com.nivilization.server.replay;

import java.time.Duration;

/** 리플레이 기록 파일을 두고 꺼내는 곳. 운영에서는 S3다. */
public interface ReplayFileStore {

    void put(String key, byte[] json);

    /** 내려받기용 임시 주소. 받으면 attachment로 저장된다. */
    String presignedDownloadUrl(String key, String fileName, Duration ttl);
}

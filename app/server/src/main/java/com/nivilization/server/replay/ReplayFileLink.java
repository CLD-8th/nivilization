package com.nivilization.server.replay;

/** 기록 파일 내려받기 주소(임시). url을 열면 파일이 저장된다. */
public record ReplayFileLink(String url, int expiresInSeconds, String fileName) {
}

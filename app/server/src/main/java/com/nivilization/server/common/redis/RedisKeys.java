package com.nivilization.server.common.redis;

import java.util.regex.Pattern;

/**
 * Redis 키 이름을 만드는 유일한 곳 (캐시 키 설계 2~3절).
 * 중괄호는 해시 태그로 실제 키에 들어가며, 한 게임의 키가 같은 슬롯에 놓이게 한다.
 * 한 Lua 스크립트에서 함께 쓰는 키는 모두 같은 gameId를 써야 한다.
 * ID는 문자열로만 다룬다. gameId, cellId의 형식은 팀 미결이다.
 */
public final class RedisKeys {

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]+");

    private RedisKeys() {
    }

    public static String state(String gameId) {
        return game(gameId, "state");
    }

    public static String countries(String gameId) {
        return game(gameId, "countries");
    }

    public static String fallen(String gameId) {
        return game(gameId, "fallen");
    }

    public static String players(String gameId) {
        return game(gameId, "players");
    }

    public static String territory(String gameId) {
        return game(gameId, "territory");
    }

    public static String ownedAt(String gameId) {
        return game(gameId, "ownedat");
    }

    public static String cells(String gameId, String countryId) {
        return game(gameId, "cells:" + safe(countryId));
    }

    public static String contest(String gameId, String cellId) {
        return game(gameId, "contest:" + safe(cellId));
    }

    // 스냅샷 Lua가 국가 ID, 칸 ID를 붙여 키를 만들 때 쓰는 접두어. 이름 규칙이 이 파일 밖으로 새지 않게 여기서 만든다
    public static String cellsPrefix(String gameId) {
        return game(gameId, "cells:");
    }

    public static String contestPrefix(String gameId) {
        return game(gameId, "contest:");
    }

    public static String deadline(String gameId) {
        return game(gameId, "deadline");
    }

    public static String timergen(String gameId) {
        return game(gameId, "timergen");
    }

    public static String clicked(String gameId, String cellId) {
        return game(gameId, "clicked:" + safe(cellId));
    }

    public static String req(String gameId, String requestId) {
        return game(gameId, "req:" + safe(requestId));
    }

    public static String events(String gameId) {
        return game(gameId, "events");
    }

    public static String changes(String gameId) {
        return game(gameId, "changes");
    }

    public static String defaultSettings() {
        return "settings:default";
    }

    public static String activeGames() {
        return "games:active";
    }

    // RDS 적재가 끝나지 않은 종료된 판 목록(RK-16). gameId → 종료 시각(ms)
    public static String drainingGames() {
        return "games:draining";
    }

    public static String deploymentLock() {
        return "deployment:lock";
    }

    // 사용자 식별용 전역 키. 캐시 키 설계에 아직 없는 제안이라 확정되면 이 두 줄만 고친다
    public static String token(String tokenHash) {
        return "token:" + safe(tokenHash);
    }

    public static String userSeq() {
        return "users:seq";
    }

    private static String game(String gameId, String kind) {
        return "game:{" + safe(gameId) + "}:" + kind;
    }

    // 콜론과 중괄호가 ID에 들어가면 키 구조가 깨지므로 영문, 숫자, 하이픈만 허용한다
    private static String safe(String id) {
        if (id == null || !SAFE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("ID는 영문, 숫자, 하이픈만 쓸 수 있음: " + id);
        }
        return id;
    }
}

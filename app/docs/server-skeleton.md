# 서버 뼈대

`server/`가 어떻게 생겼는지 파일별로 적음. 구현 상태는 [API 개발 순서](api/README.md)의 표를 봄.

## 실행

```
docker compose up -d                 # 로컬 Redis와 MySQL
cd server && ./gradlew bootRun       # 서버 (Java 21)
./gradlew test                       # 시험 (도커가 필요함. Testcontainers가 Redis를 띄움)
```

판을 시작하면 `Games`, `Rules`, `Tiles`가 MySQL에 저장되고, 스냅샷(GAM-004)이 `Tiles`를 거기서 읽음. 스키마(`server/src/main/resources/db/schema.sql`)는 서버가 시작할 때 자동으로 적용함(`DB_INIT_MODE`). RDS도 같음. 이미 있는 테이블의 컬럼을 고쳤으면 로컬은 `docker compose down -v` 뒤에 다시 올리고, RDS는 `ALTER`를 직접 적용함.

환경 변수(없으면 기본값)

| 변수 | 기본값 | 뜻 |
|---|---|---|
| `APP_ENVIRONMENT` | local | eks, onprem, local. onprem은 게임 상태 쓰기를 거부함 |
| `APP_EXTEND_K` | 80 | 타이머 연장 계수 K의 기본값(초²). 판을 만들 때 판 해시에 복사함 |
| `APP_IDENTITY_COOKIE_SECURE` | true | 로컬 http에서는 false로 둠. 아니면 브라우저가 쿠키를 저장하지 않음 |
| `APP_IDENTITY_TOKEN_TTL` | 7일 `[가정]` | 식별 토큰 보관 기간 |
| `APP_JUDGE_ENABLED`, `APP_JUDGE_INTERVAL_MS` | true, 200 | 만료 판정 주기 작업을 켜고 끔(시험은 끔), 확인 주기(ms) |
| `REDIS_HOST`, `REDIS_PORT` | localhost, 6379 | Redis 주소 |
| `REDIS_SSL` | false | Redis TLS. ElastiCache는 TLS가 필수라 EKS에서는 true |
| `DB_INIT_MODE` | always | 서버가 시작할 때 `db/schema.sql`을 실행해 테이블을 만든다. never로 끔 |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | 로컬 MySQL | RDS 연결. RDS는 암호화 연결이 필수라 주소 뒤에 `?sslMode=REQUIRED`를 붙임([배포 설정](deploy.md)) |

## 파일

| 파일 | 역할 |
|---|---|
| `build.gradle`, `settings.gradle` | 빌드 설정. Spring Boot 4.1.3, Java 21. `-PappVersion=<커밋 앞 7자리>`로 버전을 넘김 |
| `application.yml` | Redis 주소, 환경 값, actuator 설정(앱과 같은 포트) |
| `ServerApplication` | 앱 시작점 |
| `common/AppProperties` | 환경 값(eks, onprem, local). 두 클러스터가 같은 이미지라 환경 차이는 이 값 하나로 구분 |
| `common/error/ErrorCode` | 오류 코드 20개와 HTTP 상태(API 명세서 7절) |
| `common/error/ApiResponse` | 성공 `{data}`, 오류 `{error:{code,message}}` 형식(2-2절) |
| `common/error/ApiException` | 규칙 위반을 던지는 예외 |
| `common/error/GlobalExceptionHandler` | 예외를 오류 응답으로 바꿈. Redis `NOPERM`은 403 `STATE_WRITE_FORBIDDEN`, 연결 실패는 503 |
| `common/web/CommonHeaderFilter` | 모든 응답에 `X-Request-Id`, `X-App-Environment`, `X-App-Version`을 붙임(2-1절) |
| `common/redis/RedisKeys` | Redis 키 이름을 만드는 유일한 곳(캐시 키 설계 2~3절). ID는 문자열로만 다룸 |
| `identity/*` | 익명 토큰 발급과 확인(`TokenService`, 쿠키 `NIV_ID`, Redis에는 해시만 저장), 식별 API(GAM-001) |
| `admin/AdminGameController`, `GameStarter` | 새 판 시작(ADM-001). RDS에 먼저 저장해 판 번호(`game_id`)를 받고 `start_game.lua`로 Redis를 만듦. Redis가 실패하면 RDS 기록을 지움. 배포 잠금 중이면 423 |
| `admin/GameSettingsResolver`, `DefaultGameSettingsRepository` | 새 판의 설정을 요청 > 저장된 기본 설정(Redis `settings:default`) > 코드 기본값 순서로 정함. 시작 칸 기본값은 네 모서리 |
| `admin/GameRecordRepository` | `Games`, `Rules`, `Tiles`를 한 트랜잭션으로 저장하고 지움(JDBC) |
| `admin/DeploymentLock*` | 배포 잠금 설정(ADM-003). Redis 전역 키 `deployment:lock` |
| `game/CountryListService`, `CountryDefinitions` | 국가 목록(GAM-002). 이름은 위, 촉, 오, 한 고정 목록 |
| `game/CountrySelectionService` | 국가 선택과 재선택(GAM-003). `select_country.lua` |
| `game/SnapshotService`, `TileRepository` | 전체 스냅샷(GAM-004). Redis 상태와 MySQL `Tiles`를 합치고, 읽는 동안 `stateVersion`이 바뀌면 다시 읽음 |
| `game/ChangesService`, `ChangesController` | 변경분 조회(GAM-005). `changes.lua`가 상태 version과 변경분을 한 번에 읽고, 응답 본문까지 만들어 그대로 돌려줌(1초마다 불리는 경로라 다시 파싱하지 않음) |
| `timer/GameFinisher` | 끝난 판 정리(캐시 키 설계 6.5). 칸 키 삭제, 상태 키 24시간·이벤트 7일 만료, `games:draining`에 올리고 `games:active`에서 뺌(마지막). 다시 실행해도 같은 결과(멱등) |
| `timer/JudgeService`, `JudgeScheduler` | 타이머가 끝난 칸을 판정(캐시 키 설계 5.2, 5.3). `judge.lua`가 점령, 방어 성공, 인접 재확인, 땅이 끊길 때 가장 큰 덩어리만 남기기, 멸망, 승리를 한 번에 처리하고 변경분과 이벤트를 남김. 주기 작업이 200ms마다 진행 중인 판을 확인하고, 끝난 판은 정리하며 상태 키가 없는 판은 목록에서 뺌 |
| `game/TileClickController`, `TileClickService`, `TileIdResolver` | 타일 클릭(GAM-006). `tileId`를 칸(`x-y`)으로 바꾸고(RDS `Tiles`, 판마다 한 번 읽어 메모리에 둠) `click.lua`로 검사부터 기록까지 한 번에 처리. 순서는 환경 403, 형식 400, 사용자 401, 타일 404, 클릭 검사 409 |
| `replay/EliminationController`, `EliminationService` | 멸망 정보 조회(REP-001). Redis `fallen`의 `killer`, `fallenAt`과 판 시작 시각으로 리플레이 구간을 만듦 |
| `replay/GameResultController`, `GameResultService` | 최종 결과 조회(REP-002). 판이 끝난 뒤 Redis에 남은 승자와 국가별 칸 수를 읽음(24시간). 그 뒤의 영구 조회는 구현 전 |
| `resources/lua/*.lua` | `start_game.lua`, `select_country.lua`, `click.lua`, `changes.lua`, `judge.lua`. 시각은 Redis `TIME`만 씀 |

## 패키지

구현한 기능 패키지(`admin`, `identity`, `game`, `timer`, `replay`)는 클래스를 한 폴더에 둠. 나머지는 `package-info.java`만 있음.

| 패키지 | API | 비고 |
|---|---|---|
| `identity` | GAM-001 | 토큰은 Redis에 해시로 저장(ADR-004) |
| `game` | GAM-002~006 | GAM-002~006 구현 |
| `timer` | 타이머 만료 판정 | 쓰기 작업이라 `eks`와 `local`에서만 실행(온프레미스는 건너뜀) |
| `admin` | ADM-001~004 | ADM-001, 003 구현, ADM-004 진행중 |
| `replay` | REP-001, 002 | 멸망·결과 조회 구현(Redis에서 읽음). REP-003과 리플레이 저장은 미착수 |
| `event` | 이벤트 적재 워커 | Redis Stream → RDS |
| `system` | SYS-001~004 | actuator 설정으로 제공 |

## 일부러 넣지 않은 것

- `Countries` 저장: ERD의 `country_id`(전체 유일)와 서버의 국가 번호(판마다 1~4)가 맞지 않음. 국가 이름은 고정 목록에서 읽음
- Dockerfile: 이미지 구성은 CI 작업 때 정함
- 감시 Pod: 이미지 구성이 문서에 없음

관련: [docs 목차](README.md), [폴더 구조](structure.md), [API 개발 순서](api/README.md), 노션 캐시 키 설계와 API 명세서(루트 README의 링크)

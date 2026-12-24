# API

서버와 화면이 맞춰 쓰는 API 계약 폴더임. 원본은 노션 API 명세서이고, 이곳은 개발 순서와 진행 상태를 적는 사본임. 어긋나면 노션이 기준임.

## 개발 순서

선행이 끝난 API부터 만듦. 선행 근거는 API 명세서 3절, 캐시 키 설계 4절, 정합성 설계 12절(CT)임.

| 단계 | API | 선행 | 담당 | 상태 | 이슈 |
|---|---|---|---|---|---|
| 0 | 서버 뼈대(`server/`), 공통 응답·오류 형식, 로컬 Redis | 없음 | LETUED | 완료 | #9 |
| 1 | API-SYS-001 Liveness | 뼈대 | LETUED | 완료 | #9 |
| 1 | API-SYS-002 Readiness | 뼈대 | LETUED | 완료 | #9 |
| 1 | API-SYS-003 버전·빌드 정보 | 뼈대 | LETUED | 완료 | #9 |
| 1 | API-SYS-004 지표 노출 | 뼈대 | LETUED | 완료 | #9 |
| 2 | API-GAM-001 식별 | 뼈대 | LETUED | 구현 | #13 |
| 2 | API-ADM-001 신규 판 시작 | 뼈대 | LETUED | 구현 | #12, #48, #53 |
| 3 | API-GAM-002 국가 목록 | ADM-001 | dmoon0220 | 구현 | #31 |
| 3 | API-GAM-003 국가 선택 | GAM-001 | dmoon0220 | 구현 | #17 |
| 3 | API-GAM-004 스냅샷 | ADM-001 | dmoon0220 | 구현 | #34 |
| 3 | API-ADM-003 배포 중 신규 판 제한 | ADM-001 | dmoon0220 | 구현 | #35 |
| 3 | API-ADM-004 게임 설정 변경 | ADM-001 | dmoon0220 | 구현 | #36, #46 |
| 4 | API-GAM-006 타일 클릭 | GAM-001, GAM-003, GAM-004 | LETUED | 구현 | #43, #57, #61 |
| 4 | 타이머 만료 판정, 국가 멸망, 판 종료 | GAM-006 | LETUED | 구현 | #55, #58 |
| 4 | API-GAM-005 변경분 | GAM-004, GAM-006 | LETUED | 구현 | #52 |
| 4 | API-ADM-002 판 종료 처리 | 타이머 만료 판정 | LETUED | 미착수 | |
| 5 | 이벤트 기록(Redis Streams → RDS) | GAM-006 | LETUED | 구현 | |
| 5 | API-REP-001, 002 멸망·결과 조회 | 판 종료 처리 | dmoon0220 | 구현 | #39, #60, #64 |
| 5 | API-REP-003 리플레이 조회 | 이벤트 기록 | dmoon0220 | 구현(이벤트 적재 연동 대기) | #62 |
| 5 | 리플레이 파일 목록 조회 (`GET /api/v1/replay-files`) | 이벤트 기록, 파일 메타데이터 저장 | dmoon0220 | 구현 | PR #104 |
| 5 | 리플레이 파일 다운로드 URL 조회 (`GET /api/v1/replay-files/{gameId}/{kind}/download-url`) | 파일 메타데이터, 파일 상태 READY | dmoon0220 | 구현 | PR #104 |

- 단계 안의 API는 서로 독립이라 동시에 진행할 수 있음
- 4단계가 정합성 검증(CT-003~011)의 대상임. 화면(`frontend/`)은 스냅샷, 변경분, 칸 클릭, 멸망·종료 화면, 세션 복구, 연결 장애 복구까지 연결됨(janghanyoung #49, #56, #61, #64, #65, #66). 12/09에 실서버로 판 시작부터 클릭, 점령, 종료 결과 화면, 새로고침 복구, 서버 중단 뒤 자동 복구까지 확인함
- `이슈` 칸은 구현한 PR(또는 결정을 남긴 이슈) 번호임
- GAM-006은 `/tiles/{tileId}/click`까지 연결됨. `tileId`는 RDS `Tiles`로 칸 이름(`x-y`)으로 바꾸고, 판마다 한 번 읽어 메모리에 둠. 화면의 클릭 호출도 연결됨(#61)
- GAM-005, GAM-006의 요청과 응답은 구현 전에 `examples/`에 먼저 정함. 화면은 이 예시를 보고 동시에 만듦
- ADM-001은 본문 없이도 시작함(19×19, 네 모서리 시작). 설정을 저장하는 ADM-004는 진행 중이고, 저장 형식은 `settings:default`(#46)
- ID(`gameId`, `countryId`, `tileId` 등)는 값이 숫자여도 JSON에서는 문자열로 내림

## 결정 대기 (구현하면서 걸린 것)

| 항목 | 현재 처리 | 정할 곳 |
|---|---|---|
| 국가 이름·색 | 이름은 위, 촉, 오, 한 고정 목록(`CountryDefinitions`, 번호 1~4). 색은 ERD와 API에 없고 화면이 `countryId`로 정함 | 번호와 색의 짝(화면), 나라를 늘릴 때 `Countries` 데이터로 |
| `games:active` 점수 | 종료 예정 시각이어야 하나 정해지지 않아 시작 시각을 넣음 | 캐시 키 설계 RK-13 |
| 관리자 인증 | 아직 없음. 외부에 열면 안 됨 | API 명세서 8절 |
| 판 시작 제한 | 배포 잠금 중이면 ADM-001이 423으로 거부함. 동시 진행 판 수 제한은 없음. 진행 중인 판이 여러 개면 새로 접속한 사용자는 가장 오래된 판을 받음(12/09 확인). 시연 때는 판을 하나만 시작함 | 판 수 제한이 필요해지면 |
| 토큰 저장(GAM-001) | Redis 전역 키 `token:<SHA-256 해시>` → userId, `users:seq`(번호 발급). 쿠키 `NIV_ID`, HttpOnly, SameSite=Lax, 보관 7일 `[가정]`(접속할 때마다 연장). 토큰 원본은 저장하지 않음 | 캐시 키 설계(da-goong), 쿠키 속성·보관 기간은 ADR-004 |
| 사용자 번호 | RDS 없이 Redis `INCR`로 발급. RDS `Users.user_id`와 이어 붙이는 방법은 ERD 확정 때 | ERD(Han019) |
| 변경분의 `type` | `click`, `captured`, `released`, `fallen`, `timer_end`, `game_end`. 명세서에는 앞의 `click`, `released`가 없음 `[제안]`. 의미와 `payload`는 `examples/API-GAM-005.json` | API 명세서 3-1, 캐시 키 설계 RK-14 |
| 클릭 응답 필드 이름 | 승인 결과를 `code`(`ACCEPTED`)로 둠. RK-11에 저장하는 값과 같음 | API 명세서 GAM-006 |
| `tileId` 변환 | 판을 만들 때 RDS `Tiles`에 저장하고(ADM-001), 클릭 때 판마다 한 번 읽어 메모리에 둠(최근 8판). DB를 비우고 다시 만들면 서버를 다시 시작해야 함(로컬) | - |
| `Countries` 저장 | ERD `country_id`(전체 유일 PK)와 서버 국가 번호(판마다 1~4)가 맞지 않아 저장하지 않음. 국가 이름은 고정 목록 | ERD(Han019) |
| 변경분 `payload`의 ID 형식 | 캐시 키 설계 RK-14 예시는 숫자(`"countryId":1`). 스냅샷과 같게 문자열로 정함 | 캐시 키 설계 RK-14(da-goong) |
| 변경분 응답의 `serverTime` | 명세서에 없음. 화면의 카운트다운을 서버 시계에 맞추려고 넣음 `[제안]` | API 명세서 GAM-005 |
| 끊긴 쪽의 진행 중이던 경합 | 빈 땅이 된 칸의 경합(타이머, 누른 기록)은 지우고 새로 시작함 `[가정]` | 캐시 키 설계 5.3 |
| 판정 주기 | 200ms마다 진행 중인 판을 확인함(`app.judge.interval-ms`) `[제안]` | 부하 시험 뒤 |
| 판이 끝난 뒤 정리(6.5) | 구현됨. 판정이 `ENDED`로 만들면 바로 칸 키를 지우고, 상태 키는 24시간, 이벤트는 7일 뒤 만료되게 하고, `games:draining`에 올린 뒤 `games:active`에서 뺌. 도중에 실패하면 주기 작업이 `ENDED` 판을 찾아 이어서 정리함. 끝난 판의 스냅샷과 변경분은 24시간 동안 읽힘. 수동 종료(ADM-002)는 `ENDED`로 바꾸는 부분만 더하면 같은 정리를 탐 | - |
| 끝난 뒤 새 판 | 운영자가 `POST /admin/games`로 시작함. 끝난 판이 진행 목록에서 빠지므로 새로 접속한 사용자는 새 판을 받음 | FR-010 |
| 끊긴 땅의 동점 처리 | 칸 수가 같으면 가장 오래 가진 칸이 있는 덩어리를 남김 `[가정]`. 나중에 정함 | 캐시 키 설계 5.3 |
| 시작 칸 위치 | 관리자가 판을 시작할 때 임의로 정할 수 있고, 정하지 않으면 바둑판의 네 모서리(국가 1~4)에서 시작함(구현됨) | - |
| 판 시작 기본값 | 요청 > 저장된 기본 설정(`settings:default`) > 코드 기본값(19×19, 임계값 0.6 `[가정]`, 처음 10초, 최대 30초, 연장 계수 80 `[가정]`). 19×19는 화면이 지원하는 유일한 크기 | 기획(임계값, 시간) |
| ADM-004 기본 설정 저장 | 별도 테이블 없이 Redis 전역 키(`settings:default`)에 저장 `[제안]`. 읽는 저장소(#46)와 ADM-001 반영(#53)은 끝남. 변경 API는 진행 중. 변경은 진행 중인 판이 없을 때만 | #36 |
| 진행 중인 판이 있을 때의 오류 코드 | 공통 오류 코드에 없음. `409 GAME_IN_PROGRESS` 추가 예정 | API 명세서 7절 |
| REP-001, 002 응답 형식 | REP-002의 ID(`winnerCountryId`, `countryId`)가 숫자로 내려옴. 우리 규칙은 ID를 문자열로 내리는 것. 멸망하지 않은 국가의 REP-001은 404나 409가 아니라 `503 SHARED_STATE_UNAVAILABLE`. 화면은 숫자와 문자열을 모두 받아서 지금은 영향이 없음 | dmoon0220(수정 요청 예정) |
| 리플레이 저장(#62) | 판당 최대 3개 JSON 파일을 S3에 저장함. `FIRST_FALLEN`과 `SECOND_FALLEN`은 게임 시작부터 해당 국가의 멸망 확정 시점까지, `FINAL`은 게임 시작부터 게임 종료까지의 상태 변경 이벤트를 포함함. 파일별 메타데이터와 상태(`PROCESSING`/`READY`)는 `replay_files`에 저장하고, 기존 `Replays`는 Redis Streams → RDS 이벤트 적재 완료 상태로 유지함. S3 업로드 워커와 파일 목록 조회 API 및 개별 다운로드 URL API를 추가함. 기존 REP-003 이벤트 페이지 조회 API는 유지함 | ADR-012(형식, 보관), S3 인프라 |
| 최종 영토 수 | 판이 끝나고 24시간은 Redis에서 조회(REP-002). 그 뒤에는 `Events`의 `captured`, `released`, `fallen`으로 계산함. `game_end`에는 영토 수 컬럼이 없음 | #62 |
| `Events` 컬럼 | 고유번호 `event_id`(PK), 중복 방지 `stream_id`(`UNIQUE(game_id, stream_id)`), 발생 시각 `created_at`(서버 기준). `sequence`는 삭제됨. 페이지네이션은 `(created_at, event_id)` `[제안]` | ERD(Han019) |

## 요청·응답 예시

`examples/`에 API ID별 JSON 파일로 둠. 화면은 서버가 완성되기 전에 이 예시로 개발함.

| 파일 | API |
|---|---|
| [API-GAM-001](examples/API-GAM-001.json) | 식별 |
| [API-GAM-002](examples/API-GAM-002.json) | 국가 목록 |
| [API-GAM-003](examples/API-GAM-003.json) | 국가 선택 |
| [API-GAM-004](examples/API-GAM-004.json) | 스냅샷 |
| [API-GAM-005](examples/API-GAM-005.json) | 변경분 조회 |
| [API-GAM-006](examples/API-GAM-006.json) | 타일 클릭 |
| [API-ADM-001](examples/API-ADM-001.json) | 판 시작 |
| [API-REP-001](examples/API-REP-001.json) | 국가 멸망 정보 조회 |
| [API-REP-002](examples/API-REP-002.json) | 게임 최종 결과 조회 |
| [API-REP-003](examples/API-REP-003.json) | 리플레이 이벤트 조회 |
| [API-ADM-003](examples/API-ADM-003.json) | 배포 잠금 |

## 리플레이 파일 API

기존 API-REP-003 이벤트 페이지 조회와 별도로, S3에 저장된 리플레이 파일을 조회하고 다운로드하는 API 2개를 제공함.

| 기능 | Method | Endpoint | 설명 |
|---|---|---|---|
| 리플레이 파일 목록 조회 | GET | `/api/v1/replay-files?limit=20` | 최근 게임의 리플레이 파일 및 메타데이터 조회 |
| 리플레이 파일 다운로드 URL 조회 | GET | `/api/v1/replay-files/{gameId}/{kind}/download-url` | 지정한 게임·파일 종류의 S3 다운로드 URL 반환 |

### 1. 리플레이 파일 목록 조회

- Query Parameter: `limit` (기본값 20, 허용 범위 1~50)
- 응답: `data.games[]`
- 게임 정보: `gameId`, `startedAt`, `endedAt`, `status`, `files`
- 파일 정보: `kind`, `countryId`, `status`, `fileSize`, `expiresAt`
- 파일 종류: `FIRST_FALLEN`, `SECOND_FALLEN`, `FINAL`
- 처리 상태: `PROCESSING`, `READY`

### 2. 리플레이 파일 다운로드 URL 조회

- Path Parameter: `gameId` (양의 정수), `kind` (파일 종류)
- 허용 종류: `FIRST_FALLEN`, `SECOND_FALLEN`, `FINAL`
- 응답: `data.url`, `data.expiresAt`
- 다운로드 URL은 S3 Presigned URL이며 유효기간은 서버 설정을 따름.
- 파일이 존재하지 않거나 만료된 경우 `REPLAY_FILE_NOT_FOUND`
- 파일 생성이 완료되지 않은 경우 `REPLAY_FILE_NOT_READY`

### 파일 생성 및 저장 구조

| 파일 종류 | 기록 구간 | 국가 ID |
|---|---|---|
| `FIRST_FALLEN` | 게임 시작 ~ 첫 번째 국가 멸망 확정 | 첫 번째 멸망 국가 |
| `SECOND_FALLEN` | 게임 시작 ~ 두 번째 국가 멸망 확정 | 두 번째 멸망 국가 |
| `FINAL` | 게임 시작 ~ 게임 종료 | null |

- 게임당 최대 3개 JSON 파일을 S3에 저장함.
- 파일별 메타데이터와 처리 상태는 `replay_files`에서 관리함.
- 기존 `Replays`는 Redis Streams 이벤트의 RDS 적재 완료 상태를 관리함.
- 기존 `/api/v1/games/{gameId}/replay` 이벤트 조회 API는 유지함.
- `ReplayFileController`는 `app.replay.enabled=true` 설정에서 활성화됨.

API ID는 원본 Notion 명세에서 확정한 뒤 이 문서와 동기화함.

## 규칙

- 명세가 바뀌면 노션을 먼저 고치고, 이곳의 순서와 예시를 같이 고침
- 번호는 재사용하지 않음


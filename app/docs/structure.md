# 폴더 구조

```
app/
├─ server/             게임 서버 (Java, Spring Boot, Gradle)
├─ frontend/           화면 (React, Vite)
├─ docs/               개발 문서
│  └─ api/             API 개발 순서, 요청·응답 예시
├─ docker-compose.yml  로컬 시험용 Redis, MySQL
├─ Dockerfile          이미지 빌드(서버와 화면을 한 이미지에)
└─ .github/            PR 양식, 워크플로
```

구조를 바꾸려면 이 문서를 같이 고치는 PR로 올림.

| 폴더 | 담당 | 규칙 |
|---|---|---|
| `server/` | dmoon0220, LETUED | 서버 코드만 둠 |
| `frontend/` | janghanyoung | 화면 코드만 둠. 서버 코드를 import하지 않음 |
| `docs/api/` | dmoon0220, LETUED | 서버와 화면이 만나는 곳은 API 계약뿐임. 화면은 이 폴더를 보고 개발함 |

## server/ 패키지

기능별로 나눔. 이름은 API 분류(`API-<분류>-<순번>`)와 맞춤.

| 패키지 | API 분류 | 내용 |
|---|---|---|
| `common` | - | 응답 형식, 오류 코드, 공통 헤더, Redis 키 이름 |
| `identity` | GAM | 서버 발급 토큰 쿠키, 사용자 확인 |
| `game` | GAM | 국가 선택, 지도, 변경분, 칸 클릭 |
| `timer` | GAM | 타이머와 점령 확정 |
| `admin` | ADM | 판 시작·종료, 배포 잠금, 게임 설정 |
| `replay` | REP | 멸망·결과·리플레이 조회 |
| `event` | - | 이벤트를 Redis Stream에서 RDS로 적재 |
| `system` | SYS | 상태 확인, 버전, 지표 |

기능 패키지 안은 지금 하위 패키지 없이 평평하게 둠(`admin`, `identity`, `game`). 클래스가 늘어 불편해지면 그때 나누고, 문제가 생기면 이슈로 남김.

관련: [서버 뼈대](server-skeleton.md), [docs 목차](README.md), [API 개발 순서](api/README.md), [작업 규칙](workflow.md)

# app

Nivilization(눈치 전쟁)의 게임 서버와 화면을 담는 저장소임. 이미지 빌드(CI)도 여기서 함.

- 배포 설정은 manifests 저장소, 인프라는 infra 저장소에 있음
- 변경은 브랜치에서 PR로 올려 작성자 외 팀원이 확인한 뒤 병합함. 팀장(LETUED)의 PR은 팀장이 직접 확인하고 병합할 수 있음

## 폴더

```
app/
├─ server/   게임 서버 (Java, Spring Boot)
├─ frontend/ 화면 (React, Vite)
├─ docs/     개발 문서
└─ .github/  PR 양식, 워크플로
```

폴더별 담당과 규칙은 [docs/structure.md](docs/structure.md)에 있음.

## 문서

개발 문서는 [docs/](docs/README.md)에서 봄.

| 문서 | 위치 |
|---|---|
| 폴더 구조와 패키지 | [docs/structure.md](docs/structure.md) |
| 서버 뼈대 설명과 실행 방법 | [docs/server-skeleton.md](docs/server-skeleton.md) |
| 서버 배포 설정 | [docs/deploy.md](docs/deploy.md) |
| 작업 규칙(브랜치, PR, 이슈) | [docs/workflow.md](docs/workflow.md) |
| API 개발 순서와 진행 상태 | [docs/api/README.md](docs/api/README.md) |

설계 문서(노션)는 노션이 기준임.

| 문서 | 링크 |
|---|---|
| API 명세서 | 팀 내부 문서(비공개) |
| 정합성 설계 (CT-001~020) | 팀 내부 문서(비공개) |
| 캐시 키 설계 | 팀 내부 문서(비공개) |
| ERD 및 데이터 사전 | 팀 내부 문서(비공개) |
| ADR | 팀 내부 문서(비공개) |

# 배포 할 일

12/11 배포 점검까지 할 일을 순서대로 적은 표임. 앱 저장소의 [API 개발 순서](https://github.com/<github_org>/project3-team05-nivilization-app/blob/main/docs/api/README.md)와 같은 방식임. 선행이 끝난 행부터 하나씩 맡아 PR로 올리고, 병합하면 이 표의 상태와 근거를 고침.

**점검 기준**: 두 클러스터(EKS, 온프레미스)의 Argo CD Application이 `Synced`, `Healthy`이고 commit 한 번이 양쪽에 같은 버전으로 반영됨.

상태는 완료, 구현(PR이 열린 상태), 진행중, 미착수, 막힘 다섯 가지임. 이 표는 12/10 16:20 기준임.

## 작업하는 법

1. 상태가 미착수이고 선행이 끝난 행을 고름
2. 담당을 정하고 상태를 `진행중`으로 고친 뒤 팀에 알림
3. 한 행 = PR 하나. 끝나면 `완료`, 근거 칸에 PR 번호나 확인한 출력(캡처 위치)을 적음
4. 막히면 상태를 `막힘`으로 바꾸고 이유를 한 줄로 적음. 새로 정할 일은 아래 "결정 대기"에 올림
5. 인프라 변경은 `apply`까지 해야 반영된 것임. 병합만으로 완료로 적지 않음(적용 여부는 `aws` 명령 출력으로 확인)

## 1. 환경 켜기 (매일 아침, 앱을 올리기 전)

인프라 일부는 매일 저녁에 끄고 아침에 다시 켬. 12/10 아침에는 RDS가 중지되어 있었고 노드그룹이 0개였으며, `network`는 저녁에 지웠다가 아침에 다시 만들었음. ElastiCache, ALB, EKS 컨트롤 플레인은 계속 켜져 있음.

| 단계 | 작업 | 선행 | 담당 | 상태 | 근거 |
|---|---|---|---|---|---|
| 1-1 | `network` 재생성 | - | da-goong | 완료 | 12/10 09:23 |
| 1-2 | RDS 시작(5~10분) | - | Han019 | 완료 | 12/10은 Han019이 오기 전에 LETUED이 09:32에 시작함. 10:40경 `available` 확인 |
| 1-3 | EKS 노드 켜기(`desiredSize=2`) | 1-1 | Han019 | 완료 | 12/10은 LETUED이 09:32에 노드 개수를 2로 바꿈 |
| 1-4 | 노드 2개 `Ready` 확인 | 1-3 | Han019 | 완료 | 12/10 `kubectl get nodes`에서 2개 `Ready` |
| 1-5 | 저녁에 끄는 절차와 확인(노드 0개와 RDS 중지는 Han019, `network` 삭제는 da-goong). 어드민 EC2를 멈추기 전에 `docker image prune -af`, `docker builder prune -af`로 이미지를 정리하고 `df -h /` 확인(러너 디스크) | Han019, da-goong | 미착수 | 점검 증거 7 |

명령(CloudShell):

```
aws rds start-db-instance --db-instance-identifier team05-prod-db --region ap-northeast-2
aws rds wait db-instance-available --db-instance-identifier team05-prod-db --region ap-northeast-2
aws eks update-nodegroup-config --cluster-name team05-prod-eks --nodegroup-name team05-prod-ng --scaling-config minSize=0,maxSize=3,desiredSize=2 --region ap-northeast-2
```

노드 개수를 명령으로 바꾸면 Terraform의 `node_desired_size`와 값이 달라짐. 다음 `apply` 때 맞춰야 함. 서버는 시작할 때 스키마를 만들기 때문에 RDS가 먼저 켜져 있어야 함.

## 2. 이미지

| 단계 | 작업 | 선행 | 담당 | 상태 | 근거 |
|---|---|---|---|---|---|
| 2-1 | ECR 저장소 `team05/nivilization` | - | da-goong | 완료 | 12/08 확인 |
| 2-2 | 푸시 역할 `team05-prod-gha-ecr-push` | - | da-goong | 완료 | 12/10 `aws iam list-roles`. 신뢰 조건의 저장소 번호가 실제와 달라 이미지 CI의 AWS 로그인이 실패해서 da-goong이 고침 |
| 2-3 | `Dockerfile`(서버와 화면을 한 이미지에, 앱 저장소) | - | LETUED | 완료 | 앱 #78 |
| 2-4 | GitHub 저장소 변수 `AWS_ROLE_ARN` 등록 | 2-2 | LETUED | 완료 | Settings > Variables에 등록함. 역할 주소에 계정 번호가 들어가서 저장소에는 적지 않음 |
| 2-5 | 이미지 CI(main 병합 시 빌드, ECR 푸시, 태그는 커밋 앞 7자리) | 2-3, 2-4 | LETUED | 완료 | 앱 #80, 첫 실행 성공(2분 14초) |
| 2-6 | 첫 이미지를 ECR에 올림(CI 또는 수동) | 2-3 | LETUED | 완료 | 태그 `2f37d39` |
| 2-7 | 화면 빌드·시험 CI(`npm ci`, `build`, `lint`, E2E) | - | janghanyoung | 미착수 | |
| 2-8 | Actions 사용량 소진에 따라 앱 워크플로를 self-hosted runner(어드민 EC2, 라벨 `team05`)로 실행 | 2-5 | LETUED | 완료 | 앱 #82, #83. 12/10 이미지 CI가 자동으로 `490fac2`를 ECR에 올림(2분 41초). 매니페스트와 인프라 저장소에는 러너가 없음 |

## 3. 매니페스트(이 저장소)

| 단계 | 작업 | 선행 | 담당 | 상태 | 근거 |
|---|---|---|---|---|---|
| 3-1 | `base`, `overlays`(eks, onprem), Argo CD Application | - | LETUED | 완료 | #1 |
| 3-2 | 교안 점검 기준 보완(무중단 배포, `ignoreDifferences`, 온프레미스 `imagePullSecrets`, `DB_INIT_MODE=never`, SSH 주소) | 3-1 | LETUED | 완료 | #2 |
| 3-3 | `ECR_REGISTRY` 자리 표시를 실제 주소로 | 2-6 | LETUED | 완료 | #6 |
| 3-4 | `newTag`만 바꾸는 PR 절차 확인(두 overlay에 태그가 없어야 함) | 3-3 | LETUED | 완료 | #6, #12. `newTag`는 `base` 한 곳이고 현재 `490fac2` |
| 3-5 | 클러스터별 `nivilization-secret`(DB, Redis 주소와 비밀번호) | 1-2 | LETUED | 진행중 | EKS는 12/10에 만듦(키 4개 확인). `DB_USERNAME`, `DB_PASSWORD`는 3-6의 ESO가 채우고 `DB_URL`, `REDIS_HOST`는 수동 값임. 온프레미스는 Han019이 같은 방법으로 만들어야 함 |
| 3-6 | `ExternalSecret`으로 DB 비밀번호 받기 | 4-4 | da-goong | 완료 | #10. `team05/prod/db`의 `username`, `password`를 `nivilization-secret`에 합침(`creationPolicy: Merge`). 12/10 `ClusterSecretStore` `Valid`, `ExternalSecret` `SecretSynced` 확인 |

## 4. EKS

| 단계 | 작업 | 선행 | 담당 | 상태 | 근거 |
|---|---|---|---|---|---|
| 4-1 | LB Controller용 IAM 역할과 Pod Identity | - | Han019 | 완료 | infra #20, 12/10 Pod Identity 확인 |
| 4-2 | LB Controller 설치 | 1-4, 4-1 | da-goong | 완료 | #16 병합(Argo CD Application, 차트 1.14.0). 클러스터에서 Deployment `1/1` 확인(PR 본문). `argocd/alb-controller-eks.yaml`을 클러스터에 적용했는지, 직접 설치한 것이 남아 있는지 확인 필요 |
| 4-3 | TargetGroupBinding(대상 그룹에 Pod 등록) | 4-2 | da-goong | 완료 | #16 병합. `tg-eks`(대상 이름으로 참조)에 Pod 2개 `healthy` 확인(PR 본문). 병합 뒤 `nivilization-eks`가 `Synced`인지 확인 필요 |
| 4-7 | `tg-game` TargetGroupBinding(게임 API 경로 대상 그룹) | 4-3 | LETUED | 구현 | #17. ALB의 게임 API 규칙이 `tg-game`으로 보내므로, 연결하지 않으면 그 경로는 대상이 없어 실패함 |
| 4-4 | ESO 역할과 설치 | - | da-goong | 완료 | infra #21(역할). 12/10 `external-secrets` Application `Synced`, `Healthy`, CRD 25개. 적용 전에는 #10의 리소스 때문에 `nivilization-eks`가 `OutOfSync`였음 |
| 4-5 | Argo CD 설치(교안과 같은 버전), Deploy key, 저장소 Secret | 1-4 | da-goong | 완료 | `argocd` 파드 7개 `Running`. Deploy key와 저장소 Secret은 12/10에 LETUED이 등록함 |
| 4-6 | `nivilization-eks` Application 적용 | 3-3, 4-5 | da-goong | 완료 | 12/10 10:47경 적용, `Synced`와 `Healthy`, 파드 2개 `1/1`(서버 로그에서 RDS와 Redis 접속 확인). 14:41에 `490fac2`로 교체됨(7장) |

## 5. ALB와 화면

| 단계 | 작업 | 선행 | 담당 | 상태 | 근거 |
|---|---|---|---|---|---|
| 5-1 | 게임 경로 규칙, 가중치 규칙(온프레미스 0, EKS 100) | - | da-goong | 완료 | infra #19, 12/09 apply |
| 5-2 | ALB 헬스 체크 경로를 `/actuator/health/readiness`로 | - | da-goong | 완료 | `health_path` 변수 |
| 5-3 | 화면용 `/` 규칙 추가(EKS 대상 그룹으로) | 2-3 | da-goong | 완료 | 지금은 기본 응답 404 |
| 5-4 | 도메인에서 화면이 열리는지 확인 | 4-3, 5-3 | da-goong | 미착수 | `nivilization.<base_domain>` |

## 6. 온프레미스

Han019님이 맡음. LETUED은 교안 절차 확인과 점검 증거 수집을 도움.

| 단계 | 작업 | 선행 | 담당 | 상태 | 근거 |
|---|---|---|---|---|---|
| 6-1 | 노드 `Ready`, 터널(`wg show`) 확인 | - | Han019 | 완료 | VM이 집 공유기 뒤에 있음. 출력을 캡처해 둠 |
| 6-2 | Argo CD 설치(교안 STEP 5~10), Deploy key, 저장소 Secret | 6-1 | Han019 | 완료 | |
| 6-3 | `ecr-pull` Secret과 6시간 갱신 cron(`@reboot` 포함) | 6-1 | Han019 | 완료 | 읽기 전용 IAM 사용자 `team05-ecr-pull`, 강사가 제공한 시크릿 `team05/prod/onprem-ecr-pull` |
| 6-4 | `nivilization-onprem` Application 적용 | 3-3, 6-2, 6-3 | Han019 | 완료 | 12/10 14:31 생성, `Synced`, `Healthy`(Argo CD 화면 캡처). 이미지 태그 `490fac2` 확인(Han019) |
| 6-5 | ALB 온프레미스 대상 그룹 `healthy`(NodePort 30080) | 6-4 | Han019 | 완료 | 12/10 `tg-onprem` 대상 2개 `Healthy`(콘솔 캡처). 허브 보안 그룹 규칙은 infra #17에서 추가함 |

온프레미스에 접속하지 않고 AWS에서 확인하는 방법:

```
# 허브 EC2에서 온프레미스 쪽이 마지막으로 응답한 시각을 확인(허브에는 Session Manager로 접속)
sudo wg show all latest-handshakes
# 온프레미스 대상 그룹 상태
aws elbv2 describe-target-health --target-group-arn <온프레미스 대상 그룹> --region ap-northeast-2 --query 'TargetHealthDescriptions[].TargetHealth.State'
```

## 7. 점검 증거 (12/11)

| # | 증거 | 방법 | 상태 |
|---|---|---|---|
| 1 | 두 Application `Synced`, `Healthy` | 각 클러스터에서 `kubectl -n argocd get applications` | 진행중(EKS 완료, 온프레미스는 Argo CD 화면에서 `Synced`, `Healthy` 확인. `kubectl` 출력 대기) |
| 2 | commit 한 번이 양쪽에 같은 버전 | `base`의 `newTag`만 바꾸는 PR 병합 후 두 Deployment의 이미지 태그 비교 | 진행중(EKS는 #12로 `2f37d39`에서 `490fac2`로 바뀌었고 온프레미스도 `490fac2`임. 온프레미스는 Application을 #12 병합 뒤에 만들어서 이전 버전에서 바뀐 장면은 없음. 양쪽이 함께 바뀌는 장면은 5번 되돌리기에서 확인) |
| 3 | 반영 시각 차이 | 두 터미널에서 태그가 바뀐 시각 기록(리드 타임 10분 이내가 목표) | 진행중(EKS 세 번 측정. #12는 병합 14:30에서 첫 응답 14:41:32이고 그 사이 동기화가 막혀 있었음. #14는 병합 15:17:49에서 첫 응답 15:22:58(5분 9초, 새로고침 전송). #15는 병합 15:25:56에서 첫 응답 15:26:36(40초). 온프레미스 시각 대기) |
| 4 | 배포 중에도 `200` 유지 | 배포하는 동안 요청을 반복해서 보냄(`maxUnavailable: 0`) | 진행중(EKS 롤링 세 번 측정. #12는 28회 중 1회, #14는 전환 구간에서 2회 연결 실패, #15는 0회. 종료되는 파드로 간 요청으로 추정함. 개선 후 다시 확인) |
| 5 | 되돌리기도 저장소에서 함 | `git revert` 후 두 클러스터가 함께 복귀 | 진행중(#14로 되돌려 EKS가 `2f37d39`로 돌아왔고 #15로 `490fac2`를 다시 적용함. 온프레미스 시각과 `kubectl` 출력 대기) |
| 6 | 응답으로 버전을 구분함 | `X-App-Version` 헤더(빌드의 `GIT_SHA`), `/actuator/info` | 진행중(EKS 완료: 헤더가 `2f37d39`에서 `490fac2`로 바뀜) |
| 7 | 하루를 마칠 때 끄는 절차 | 저녁에 노드 0개, RDS 중지, `network` 삭제를 확인 | 미착수 |

증거 수집은 LETUED이 맡고, 각 클러스터의 출력은 해당 담당(EKS는 da-goong, 온프레미스는 Han019)이 제공함. 캡처는 팀 내부 문서에 보관하며, 계정 번호와 주소, 공인 IP는 가려서 남김.

## 결정 대기

| 항목 | 현재 | 정할 곳 |
|---|---|---|
| 화면 제공 방식 | 서버가 화면도 같이 줌(앱 #78). ALB에 `/` 규칙 하나만 추가 | ADR-005 "화면 제공 위치" |
| `ECR_REGISTRY` 자리 표시 | 저장소에 적기로 함. 주소는 인증 없이는 쓸 수 없고 저장소는 비공개임. 자동화(태그 PR을 CI가 만들기)에 유리함 | 정함 |
| 비공개 저장소 접근 | 클러스터마다 Deploy key(SSH)를 만들고 공개키만 GitHub에 등록 | 3-2 병합 때 |
| DB 비밀번호 방식 | `DB_USERNAME`, `DB_PASSWORD`는 ESO가 채우고 `DB_URL`, `REDIS_HOST`는 수동 Secret. 나머지를 ESO로 옮길지 정해야 함 | da-goong |
| 파드 수 | eks 2개, onprem 1개 `[가정]` | INF-REQ-008 |
| 아침에 켜고 저녁에 끄는 담당 | RDS와 노드는 Han019, `network`는 da-goong. 12/10 아침은 Han019이 오기 전에 LETUED이 켬 | 정함 |
| 배포 중 연결 실패 1회 | 롤링 중 종료되는 파드에 요청이 가서 한 번 실패함. 서버 graceful shutdown과 Deployment `preStop`을 넣을지 정해야 함 | 점검 이후 |
| 이미지 태그 변경 자동화 | 지금은 `newTag` 변경 PR을 사람이 올림. CI가 태그 커밋을 만들려면 매니페스트 저장소에 쓰는 Deploy key가 필요하고, `main` 직접 push를 되돌리는 워크플로가 이 커밋을 허용해야 함 | 점검 이후 |
| 점검 때 온프레미스가 준비되지 않으면 | 두 클러스터 중 한쪽 증거가 빠짐. EKS 증거만으로 부분 통과를 낼지 정해야 함 | 팀 |

관련: [README](../README.md), 앱 저장소의 [서버 배포 설정](https://github.com/<github_org>/project3-team05-nivilization-app/blob/main/docs/deploy.md)과 [API 개발 순서](https://github.com/<github_org>/project3-team05-nivilization-app/blob/main/docs/api/README.md)

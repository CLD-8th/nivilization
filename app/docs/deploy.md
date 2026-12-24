# 서버 배포 설정

서버를 EKS와 온프레미스에 올릴 때 필요한 설정을 모음. 이미지는 ECR `team05/nivilization`에 올리고, 두 클러스터가 같은 이미지를 씀(환경 차이는 `APP_ENVIRONMENT` 하나).

## 환경 변수

| 변수 | EKS | 온프레미스 | 비고 |
|---|---|---|---|
| `APP_ENVIRONMENT` | `eks` | `onprem` | 온프레미스는 게임 상태 쓰기를 거부하고 판정 작업도 돌리지 않음 |
| `REDIS_HOST`, `REDIS_PORT` | ElastiCache 기본(Primary) 엔드포인트, 6379 | 같음(허브 경유) | 쓰기는 Primary로만 함 |
| `REDIS_SSL` | `true` | `true` | ElastiCache가 전송 암호화(TLS)를 요구함. 로컬은 기본 `false` |
| `DB_URL` | `jdbc:mysql://<RDS 엔드포인트>:3306/nivilization?sslMode=REQUIRED` | 같음 | RDS가 암호화 연결을 요구함 |
| `DB_USERNAME`, `DB_PASSWORD` | `admin`, Secrets Manager의 마스터 비밀번호 | 같음 | 비밀번호는 매니페스트에 적지 않고 Secret으로 넣음(주입 방식 미정) |
| `DB_INIT_MODE` | `always`(기본) | `never` | 시작할 때 스키마를 만든다. 온프레미스는 `never` |
| `APP_IDENTITY_COOKIE_SECURE` | `true`(기본) | `true` | ALB가 HTTPS라서 켬 |
| `APP_EXTEND_K` | 80(기본) | 80 | 타이머 연장 계수 기본값 |
| `APP_JUDGE_ENABLED`, `APP_JUDGE_INTERVAL_MS` | `true`, 200(기본) | - | 만료 판정 주기 작업. 여러 Pod가 돌아도 한 칸은 한 번만 판정됨 |

포트는 8080(`server.port` 기본). 온프레미스는 NodePort `30080`으로 노출함.

## 상태 확인 경로

| 경로 | 쓰는 곳 | 의존성 |
|---|---|---|
| `/actuator/health/liveness` | 쿠버네티스 liveness 프로브 | 외부 의존성 없음 |
| `/actuator/health/readiness` | 쿠버네티스 readiness 프로브, **ALB 헬스 체크** | Redis |
| `/actuator/health` | 사람이 볼 때만 | Redis, DB 모두(DB가 안 붙으면 503) |

ALB 헬스 체크 경로는 `readiness`로 둠. `/actuator/health`(전체)는 DB 연결 상태까지 반영해서, DB가 잠시 느려도 대상이 빠질 수 있음.

## 접속 대상의 조건

- **RDS** `team05-prod-db`(MySQL 8.4, DB `nivilization`): 외부에서 접속할 수 없고, 어드민 EC2와 EKS 노드, 온프레미스에서 오는 3306만 허용함. 암호화 연결이 필수임.
- **ElastiCache** `team05-prod-cache`(Valkey 8.0, 주 1 + 복제 1): 전송 암호화 필수. 현재 인증 토큰이나 사용자 ACL은 없음.

## RDS 스키마

서버가 시작할 때 `server/src/main/resources/db/schema.sql`을 자동으로 실행해 테이블(`games`, `rules`, `tiles` 등)을 만듦. 인프라를 매일 지우고 다시 만들어서 RDS가 비어 있는 채로 시작하기 때문임. 모든 문장이 `CREATE TABLE IF NOT EXISTS`라 다시 실행해도 안전함.

- `DB_INIT_MODE`: 기본 `always`. 온프레미스는 RDS에 닿지 않아도 시작해야 하므로 `never`로 둠(테이블은 EKS 서버가 만듦)
- 이미 있는 테이블의 컬럼을 바꾸는 변경은 자동으로 적용되지 않음. 그때는 `ALTER`를 직접 적용함
- 서버가 RDS에 닿지 못하면 시작에 실패하고 쿠버네티스가 다시 시작함. RDS가 먼저 준비되어야 함

자동 생성이 동작하지 않을 때만 수동으로 적용함(12/08에 이 방식으로 처음 적용함). 어드민 EC2(`team05-prod-admin`)에 Session Manager로 접속해서 함.

1. CloudShell(본인 계정)에서 접속 정보를 꺼냄. 비밀번호는 Secrets Manager에 있고, 어드민 EC2 역할에는 조회 권한이 없음
   ```
   set +H
   H=$(aws rds describe-db-instances --db-instance-identifier team05-prod-db --region ap-northeast-2 --query 'DBInstances[0].Endpoint.Address' --output text)
   S=$(aws rds describe-db-instances --db-instance-identifier team05-prod-db --region ap-northeast-2 --query 'DBInstances[0].MasterUserSecret.SecretArn' --output text)
   echo "export DB_HOST=$H"; aws secretsmanager get-secret-value --region ap-northeast-2 --secret-id "$S" --query SecretString --output text | jq -r '"export MYSQL_PWD=" + (.password|@sh)'
   ```
2. 어드민 EC2에서 위 두 줄을 붙여 넣고 `schema.sql`을 적용함
   ```
   sudo dnf install -y mariadb105
   cd ~ && curl -fsSLo global-bundle.pem https://truststore.pki.rds.amazonaws.com/global/global-bundle.pem
   mysql -h "$DB_HOST" -u admin --ssl-ca=global-bundle.pem --ssl-verify-server-cert nivilization < schema.sql
   ```
3. 끝나면 `unset MYSQL_PWD DB_HOST`로 정리함

## 아직 없는 것

- 이미지 CI는 올렸고(`.github/workflows/image.yml`), 저장소 변수 `AWS_ROLE_ARN`을 등록해야 동작함. ECR 이미지는 아직 0개임
- DB 비밀번호를 포드에 넣는 방법(Secrets Manager → 쿠버네티스 Secret). 지금은 클러스터에서 직접 만든 Secret(`nivilization-secret`)을 씀
- EKS에 AWS Load Balancer Controller(ALB 대상 그룹이 `ip` 타입이라 포드 IP 등록에 필요)와 Argo CD. 설치 여부 미확인
- 매니페스트의 `ECR_REGISTRY` 자리 표시. ECR 주소에 계정 번호가 들어가서 저장소에 적지 않고 배포 전에 채움
- 리플레이용 S3 버킷과 포드 권한(Pod Identity). 버킷이 아직 없음

## 이미지 빌드

루트의 `Dockerfile`이 서버와 화면을 한 이미지로 만듦. 두 클러스터가 같은 이미지를 쓰고 환경은 `APP_ENVIRONMENT`로만 구분함.

```
docker build --build-arg GIT_SHA=<커밋 앞 7자리> -t nivilization .
```

- 1단계 화면 빌드(`npm run build`) → 2단계 서버 빌드(화면 결과를 `static`에 넣어 jar 하나로) → 3단계 실행(비루트 사용자 10001, 포트 8080)
- `GIT_SHA`는 응답 헤더 `X-App-Version`으로 나와서 두 클러스터가 같은 버전인지 확인하는 값임
- EKS 노드와 온프레미스 VM은 x86임. 맥(arm)에서 올릴 이미지는 `--platform linux/amd64`를 붙임(CI는 x86 러너라 필요 없음)
- 화면 주소(`/game`, `/result` 등)로 직접 들어오거나 새로고침하면 서버가 첫 페이지로 보냄(`SpaFallbackController`)

## 이미지 CI

main에 병합되면 `.github/workflows/image.yml`이 서버와 화면을 한 이미지로 만들어 ECR(`team05/nivilization`)에 올림.

- 태그는 커밋 앞 7자리. 같은 값이 응답 헤더 `X-App-Version`으로 나옴
- 배포는 매니페스트 저장소의 `base/kustomization.yaml`에서 `newTag`를 이 태그로 바꾸는 PR로 함
- 문서만 바뀐 커밋(`docs/**`, `*.md`)은 이미지를 만들지 않음. `Actions`에서 `workflow_dispatch`로 직접 실행할 수도 있음
- AWS 로그인은 OIDC로 함. 역할 `team05-prod-gha-ecr-push`는 이 저장소의 **main 브랜치**에서 실행한 워크플로만 쓸 수 있고 PR에서는 쓸 수 없음

처음 한 번 할 일(저장소 관리자): 역할 주소를 저장소 변수로 등록함. 주소에 계정 번호가 들어가서 저장소 파일에는 적지 않음.

```
# CloudShell에서 역할 ARN 확인
aws iam get-role --role-name team05-prod-gha-ecr-push --query 'Role.Arn' --output text
```

GitHub의 이 저장소에서 `Settings > Secrets and variables > Actions > Variables > New repository variable`로 이름 `AWS_ROLE_ARN`, 값에 위 ARN을 넣음. 변수가 없으면 워크플로가 첫 단계에서 이유를 알려 주며 멈춤.

### CI를 쓸 수 없을 때 수동으로 올리기

GitHub Actions가 멈췄을 때(예: 조직의 결제 한도, 12/10 10:10 이후) 이미지를 직접 올리는 방법임. 태그는 CI와 같은 규칙(커밋 앞 7자리)으로 맞춤. 수동으로 올려도 배포는 같음: 매니페스트 저장소의 `base/kustomization.yaml`에서 `newTag`만 바꾸는 PR을 올림.

**방법 A. CloudShell에서 빌드(권장)**

CloudShell은 x86이라 EKS 노드와 온프레미스 VM과 같은 구조로 만들어짐. 소스는 맥에서 묶어서 올림(비공개 저장소라 CloudShell에서 직접 받지 않음).

1. 맥에서 main을 최신으로 하고 소스를 묶음
   ```
   git checkout main && git pull
   SHA=$(git rev-parse HEAD | cut -c1-7); echo $SHA
   git archive --format=tar.gz -o /tmp/nivilization-$SHA.tgz HEAD
   ```
2. CloudShell 오른쪽 위 `Actions > Upload file`로 `/tmp/nivilization-<SHA>.tgz`를 올림
3. CloudShell에서 빌드하고 푸시함
   ```
   set +H; R=ap-northeast-2
   SHA=<1번에서 나온 7자리>
   uname -m                      # x86_64가 나와야 함. 아니면 docker build에 --platform linux/amd64를 붙임
   docker --version              # 도커가 없으면 방법 B로 감
   mkdir -p ~/build && tar -xzf ~/nivilization-$SHA.tgz -C ~/build && cd ~/build
   REG=$(aws sts get-caller-identity --query Account --output text).dkr.ecr.$R.amazonaws.com
   aws ecr get-login-password --region $R | docker login --username AWS --password-stdin $REG
   docker build --build-arg GIT_SHA=$SHA -t $REG/team05/nivilization:$SHA .
   docker push $REG/team05/nivilization:$SHA
   ```
4. 올라갔는지 확인함
   ```
   aws ecr list-images --repository-name team05/nivilization --region $R --query 'imageIds[].imageTag' --output text
   ```
5. 끝나면 빌드 폴더와 이미지를 지움(CloudShell 저장 공간이 작음)
   ```
   cd ~ && rm -rf ~/build ~/nivilization-*.tgz && docker system prune -af
   ```

**방법 B. 맥에서 빌드하고 CloudShell의 토큰으로 푸시**

CloudShell에서 도커를 쓸 수 없거나 공간이 부족할 때 씀. 맥(arm)에서 x86 이미지를 만들어서 5~15분 걸림.

1. CloudShell에서 ECR 주소를 확인하고 토큰을 출력함(12시간 유효). 토큰은 복사만 하고 어디에도 저장하거나 공유하지 않음
   ```
   aws sts get-caller-identity --query Account --output text   # 계정 번호
   aws ecr get-login-password --region ap-northeast-2
   ```
2. 맥에서 로그인하고 빌드와 푸시를 함(`<ECR 주소>`는 `<계정 번호>.dkr.ecr.ap-northeast-2.amazonaws.com`)
   ```
   docker login --username AWS --password-stdin <ECR 주소>      # 토큰을 붙여 넣음
   SHA=$(git rev-parse HEAD | cut -c1-7)
   docker buildx build --platform linux/amd64 --build-arg GIT_SHA=$SHA -t <ECR 주소>/team05/nivilization:$SHA --push .
   ```

**막혔을 때**

| 증상 | 원인과 조치 |
|---|---|
| `denied`, `not authorized to perform: ecr:...` | 사용자에게 푸시 권한이 없음. da-goong님께 권한을 요청하거나 Actions가 풀릴 때까지 기다림(CI의 역할은 푸시 권한이 있음) |
| `no space left on device` | CloudShell 공간 부족. 5번으로 정리하거나 방법 B로 감 |
| `docker: command not found` | CloudShell에 도커가 없음. 방법 B로 감 |
| 빌드 중 `npm`이나 `gradle` 오류 | 같은 오류가 로컬 `docker build`에서도 나는지 확인함 |

## 매니페스트

`base`와 `overlays`(eks, onprem), Argo CD Application은 [manifests 저장소](https://github.com/<github_org>/project3-team05-nivilization-manifests)(#1)에 있음. 환경 차이는 `APP_ENVIRONMENT`, 파드 수, Service 종류뿐임.

## 12/09 AWS 상태 확인

| 항목 | 상태 |
|---|---|
| EKS `team05-prod-eks` | `ACTIVE`, 1.36, 노드그룹 1개, 애드온 6개(coredns, kube-proxy, vpc-cni, metrics-server, ebs-csi, pod-identity-agent) |
| RDS | `available`, 단일 AZ |
| ElastiCache | `available` |
| ECR | 저장소 있음, 이미지 0개 |
| S3 | tfstate 버킷만 있음(리플레이 버킷 없음) |
| ALB 대상 그룹 | 앱이 없어서 `unhealthy` |

관련: [서버 뼈대](server-skeleton.md), [docs 목차](README.md), [API 개발 순서](api/README.md)

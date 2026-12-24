# manifests

Nivilization(눈치 전쟁)의 Kubernetes 매니페스트를 담는 저장소임. 온프레미스와 EKS의 Argo CD가 이 저장소를 읽어 각자의 클러스터에 적용함.

- 공통은 `base`, 환경별 차이는 `overlays`(`onprem`, `eks`)에 둠
- 이미지 태그는 `base` 한 곳에서만 바꿈
- 변경은 PR로만 반영함
- 12/11 배포 점검까지의 할 일과 상태는 [docs/deploy-todo.md](docs/deploy-todo.md)에 있음

## 구조

```
base/                  두 환경이 같은 부분
├─ kustomization.yaml  이미지(태그), 공통 설정(ConfigMap)
├─ namespace.yaml      nivilization
├─ deployment.yaml     서버 Deployment, 상태 확인, 자원
└─ service.yaml        ClusterIP 8080
overlays/
├─ eks/                APP_ENVIRONMENT=eks, 파드 2개
└─ onprem/             APP_ENVIRONMENT=onprem, 파드 1개, Service를 NodePort 30080으로
argocd/                클러스터마다 하나씩 만드는 Argo CD Application
```

환경 차이는 `APP_ENVIRONMENT`, 파드 수, Service 종류뿐임. 같은 이미지를 쓰고, 온프레미스는 서버가 게임 상태 쓰기를 거부하고 판정 작업을 건너뜀([서버 배포 설정](https://github.com/<github_org>/project3-team05-nivilization-app/blob/main/docs/deploy.md) 참고).

## 결과 확인

```
kubectl kustomize overlays/eks
kubectl kustomize overlays/onprem
```

PR에는 두 환경의 `diff` 결과를 붙임.

## 클러스터마다 먼저 만들 것

서버가 DB와 Redis에 붙는 주소와 비밀번호를 담은 Secret(`nivilization-secret`)임. 저장소에는 적지 않고 클러스터에서 직접 만듦. 만들지 않으면 파드가 `CreateContainerConfigError`로 멈춤. EKS와 온프레미스에 각각 만들고 값은 같음.

| 키 | 값 | 출처 |
|---|---|---|
| `REDIS_HOST` | ElastiCache 기본 엔드포인트 | `aws elasticache describe-replication-groups` |
| `DB_URL` | `jdbc:mysql://<RDS 엔드포인트>:3306/nivilization?sslMode=REQUIRED` | `aws rds describe-db-instances` |
| `DB_USERNAME`, `DB_PASSWORD` | `team05/prod/db` 시크릿의 `username`, `password` | Secrets Manager |

`REDIS_PORT`와 `REDIS_SSL`은 주소와 비밀번호가 아니라서 `base`의 ConfigMap에 있음.

**1. 값을 모아서 명령을 만듦(CloudShell, RDS가 `available`인 상태에서)**

```
set +H; R=ap-northeast-2
DB_HOST=$(aws rds describe-db-instances --db-instance-identifier team05-prod-db --region $R --query 'DBInstances[0].Endpoint.Address' --output text)
REDIS_HOST=$(aws elasticache describe-replication-groups --replication-group-id team05-prod-cache --region $R --query 'ReplicationGroups[0].NodeGroups[0].PrimaryEndpoint.Address' --output text)
SEC=$(aws secretsmanager get-secret-value --secret-id team05/prod/db --region $R --query SecretString --output text)
DB_USER=$(echo "$SEC" | jq -r .username); DB_PASS=$(echo "$SEC" | jq -r .password)
umask 077
cat > ~/make-secret.sh <<EOF
kubectl create namespace nivilization --dry-run=client -o yaml | kubectl apply -f -
kubectl -n nivilization create secret generic nivilization-secret \\
  --from-literal=REDIS_HOST='$REDIS_HOST' \\
  --from-literal=DB_URL='jdbc:mysql://$DB_HOST:3306/nivilization?sslMode=REQUIRED' \\
  --from-literal=DB_USERNAME='$DB_USER' \\
  --from-literal=DB_PASSWORD='$DB_PASS' \\
  --dry-run=client -o yaml | kubectl apply -f -
EOF
echo "만들어짐: ~/make-secret.sh (비밀번호가 들어 있음)"
```

**2. 각 클러스터에서 실행함**

`cat ~/make-secret.sh`로 출력한 내용을 `kubectl`이 되는 터미널(EKS는 어드민 EC2, 온프레미스는 컨트롤 노드)에 붙여 넣어 실행함. 줄 끝의 `\\`까지 한꺼번에 붙여 넣음. 같은 명령을 다시 실행해도 값만 바뀌고 안전함(`apply`).

**CloudShell에서는 `kubectl`이 되지 않음.** EKS의 API 주소가 VPC 안에서만 풀리는 비공개 주소라서 CloudShell(VPC 밖)에서는 `no such host` 오류가 남. EKS는 어드민 EC2(Session Manager로 접속, `sudo -i`)에서 실행함.

**3. 확인함(2번을 실행한 뒤에 함. 만들기 전에 확인하면 없다고 나옴)**

```
kubectl -n nivilization get secret nivilization-secret -o json | jq '.data|keys'
```

`DB_PASSWORD`, `DB_URL`, `DB_USERNAME`, `REDIS_HOST` 네 개가 나오면 됨.

**4. 정리함**

끝나면 파일과 화면에 남은 비밀번호를 지움. 이 값은 저장소, 채팅, 문서에 올리지 않음.

```
rm -f ~/make-secret.sh; clear
```

**알아 둘 점**

- 서버는 시작할 때 DB에 접속해서 스키마를 만들기 때문에(앱 `DB_INIT_MODE`) RDS가 먼저 켜져 있어야 함. 꺼져 있으면 파드가 다시 시작을 반복함
- 온프레미스는 `DB_INIT_MODE=never`라 DB에 접속하지 못해도 시작함
- 인프라 #21 이후에는 External Secrets Operator가 `team05/prod/db`를 읽어 이 Secret을 자동으로 만들 예정임. 그때까지는 위 방식을 씀

Argo CD가 이 저장소(비공개)를 읽으려면 저장소 접근 설정이 필요함.

## Argo CD가 이 저장소를 읽게 하기 (비공개 저장소)

Application의 주소가 SSH 형식(`git@github.com:`)이라 클러스터마다 Deploy key가 필요함. 공개키만 GitHub에 등록하고 쓰기 권한은 주지 않음.

```
ssh-keygen -t ed25519 -f deploy-key -N ""
# deploy-key.pub을 이 저장소의 Settings > Deploy keys에 등록(Allow write access는 체크하지 않음)
kubectl -n argocd create secret generic repo-nivilization-manifests \
  --from-literal=type=git \
  --from-literal=url=git@github.com:<github_org>/project3-team05-nivilization-manifests.git \
  --from-file=sshPrivateKey=deploy-key
kubectl -n argocd label secret repo-nivilization-manifests argocd.argoproj.io/secret-type=repository
```

개인키(`deploy-key`)는 클러스터에만 두고 저장소와 화면에 올리지 않음. 클러스터마다 키를 따로 만듦.

## 온프레미스에서 이미지 받기

온프레미스 노드는 AWS 밖이라 IAM 역할이 없음. `overlays/onprem`은 `nivilization` 네임스페이스의 `ecr-registry-secret`을 `imagePullSecrets`로 참조함.

- `nivilization`의 `ecr-refresh` CronJob이 읽기 전용 IAM 사용자로 ECR 토큰(12시간)을 발급받아 Secret을 6시간마다 갱신함
- 토큰이 만료되면 실행 중인 Pod는 영향이 없고 새 Pod가 `ImagePullBackOff`로 멈춤. 그래서 문제가 늦게 드러남

VM을 켠 뒤 기존 토큰이 만료됐을 수 있으므로, `k8s-control`에서 Kubernetes API에 접속할 수 있게 되면 `ecr-refresh` CronJob으로 일회성 Job을 실행함.

```bash
job="ecr-refresh-boot-$(date +%s)"
kubectl -n nivilization create job "$job" --from=cronjob/ecr-refresh
kubectl -n nivilization wait --for=condition=complete "job/$job" --timeout=180s
kubectl -n nivilization logs "job/$job"
```

Job이 완료되고 로그에 `ECR token refreshed successfully`가 나오면 갱신이 끝남.

## 배포 중 응답 유지와 파드 수

- `base`의 Deployment는 새 Pod가 준비된 뒤 이전 Pod를 내림(`maxUnavailable: 0`)
- Argo CD Application은 `/spec/replicas`의 차이를 무시함(`ignoreDifferences`). 사람이 `kubectl scale`로 바꾼 값을 저장소 값으로 되돌리지 않아서, 온프레미스를 멈추는 시연이 가능함

## 배포하기

1. 앱 저장소 CI가 이미지를 ECR에 올림(`team05/nivilization`)
2. `base/kustomization.yaml`의 `newTag`를 커밋 앞 7자리로 바꾸는 PR을 올려 병합함
3. 클러스터의 Argo CD가 `overlays/<환경>`을 읽어 적용함. Application은 `argocd/`에 있고 클러스터마다 한 번만 만듦

## 정해지지 않은 것

| 항목 | 현재 |
|---|---|
| ECR 주소 | 계정 번호가 들어가지만 인증 없이는 쓸 수 없는 주소라서 `base/kustomization.yaml`에 적음(비공개 저장소). 키, 비밀번호, 웹훅 주소는 여전히 적지 않음 |
| 파드 수 | eks 2개, onprem 1개 `[가정]`. 환경별 배치는 INF-REQ-008 |
| EKS 외부 노출 | ALB 대상 그룹에 파드를 등록하는 TargetGroupBinding은 AWS Load Balancer Controller가 있어야 하고 대상 그룹 주소가 필요해서 넣지 않음 |
| 온프레미스의 Redis 권한 | 쓰기 권한이 없는 계정으로 접속해야 함(ADR-005). 서버에 Redis 사용자 설정을 넣는 방식은 정해지지 않음 |
| DB 비밀번호 주입 | 지금은 수동 Secret. Secrets Manager 연동 방식은 미정 |

# Nivilization Performance Monitoring

## 목적

게임 서비스의 부하 테스트 중 인프라 및 애플리케이션
성능을 측정하고 병목 원인을 분석한다.

## 디렉터리 구성

| 경로 | 설명 |
|---|---|
| cloudwatch/ | CloudWatch Dashboard 설정 |
| alarms/ | 성능 경보 설정 초안 5개 |
| k6/ | 홈페이지 HTTP Smoke Test |
| scripts/ | 모니터링 및 자동 분석 도구 |

## 실행 환경

- AWS Region: ap-northeast-2
- Kubernetes: team05-prod-eks
- Namespace: nivilization
- 실행 위치: 관리 EC2
- 필요 도구: Bash, kubectl, curl, Python 3

## 실행 방법

관리 EC2에 scripts 디렉터리를 배치한 후 실행한다.
SSM 터미널 출력 정체를 방지하기 위해 파일 출력을 권장한다.

    umask 077
    mkdir -p "$HOME/team05-monitoring"
    LOG="$HOME/team05-monitoring/collector-$(date -u +%Y%m%d-%H%M%S).log"
    nohup bash scripts/collect-all.sh 21 30 > "$LOG" 2>&1 < /dev/null &
    echo "$!"

- 첫 번째 인자: 측정 횟수
- 두 번째 인자: 측정 사이 대기 시간(초)
- 실제 측정 간격에는 데이터 수집 시간이 추가된다.

진행 상태 확인:

    tail -f "$LOG"

## 수집 항목

- EKS Node 및 Pod CPU, Memory
- Pod 상태, 이미지, 재시작 횟수
- JVM Heap, GC, Thread
- HikariCP Connection Pool
- HTTP API 요청 수, 상태 코드 및 평균 응답시간
- Valkey Client 명령어별 메트릭
- 애플리케이션 로그
- 테스트 이벤트 기록

## 결과 저장

    ~/team05-monitoring/run-YYYYMMDD-HHMMSS-XXXXXX/

summary.txt에 자동 분석 결과가 생성된다.
Kubernetes 메트릭은 kubernetes.log에 기록된다.

## 검증 현황 (2026-12-14)

- CloudWatch Dashboard 20개 위젯 적용
- 성능 경보 JSON 5개 CLI 검증
- Kubernetes 및 Actuator 수집 검증
- 자동 분석 및 Pod 변경 비교 검증
- HTTP Smoke Test 30/30 성공
- 최대 800명 봇 부하 테스트 모니터링 수행
- Snapshot API HTTP 503 발생 구간 특정
- Valkey 명령어별 호출량 분석 수행
- 부하 종료 후 회복 구간 수집 완료

## 제한 사항

- 성능 경보는 비용 협의 전까지 적용하지 않는다.
- k6 스크립트는 홈페이지 Smoke Test 전용이다.
- HTTP p99는 CloudWatch 및 부하 발생기에서 별도 측정한다.
- 표본 사이의 순간적인 자원 포화는 누락될 수 있다.
- ALB 액세스 로그는 현재 비활성화 상태이다.
- 원본 메트릭과 운영 로그는 Git에 포함하지 않는다.
- 상세 성능 분석 보고서는 팀 Notion에서 관리한다.
- 기존 Terraform 및 장애 전환 설정은 변경하지 않는다.
- monitor.sh 출력 방식을 개선했으며 변경 후 재검증이 필요하다.

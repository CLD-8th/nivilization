#!/bin/bash
# 감시 Pod 스크립트. 설정은 ConfigMap switch-watcher 의 env 로 받음 (kustomization.yaml)
set -u
IFS=',' read -ra TARGETS <<< "$ONPREM_TARGETS"
fails=0
last_invoke=0
last_heartbeat=0
LAT=()
LATENCY_PATH=${LATENCY_PATH:-}
LATENCY_OK_CODES=${LATENCY_OK_CODES:-200}
ALIVE_FILE=/tmp/alive
log() { echo "$(date -u +%FT%TZ) $*"; }

to_ms() { local s=${1%.*} f=${1#*.}000; echo $(( 10#${s:-0} * 1000 + 10#${f:0:3} )); }
 
# 대상 중 하나라도 HEALTH_OK_CODES 에 있는 코드면 정상
# ALB 대상 그룹 health_check matcher 와 같은 값이어야 함 (ALB HealthyHostCount >= 1 과 같은 기준)
probe() {
  local t out code
  for t in "${TARGETS[@]}"; do
    out=$(curl -s -o /dev/null -w '%{http_code} %{time_total}' --max-time "$PROBE_TIMEOUT_SEC" "http://${t}${HEALTH_PATH}")
    code=${out%% *}
    if [[ ",${HEALTH_OK_CODES}," == *",${code},"* ]]; then
      if [[ -n $LATENCY_PATH ]]; then
        out=$(curl -s -o /dev/null -w '%{http_code} %{time_total}' --max-time "$PROBE_TIMEOUT_SEC" "http://${t}${LATENCY_PATH}")
        [[ ",${LATENCY_OK_CODES}," == *",${out%% *},"* ]] || out="0 ${PROBE_TIMEOUT_SEC}.000000"
      fi
      LAT+=("$(to_ms "${out#* }")")
      return 0
    fi
  done
  return 1
}

# LAT 의 p99 (ms). 1분에 12개 정도라 사실상 최댓값
p99_ms() {
  local n=${#LAT[@]} sorted idx
  (( n == 0 )) && { echo -1; return; }
  mapfile -t sorted < <(printf '%s\n' "${LAT[@]}" | sort -n)
  idx=$(( (n * 99 + 99) / 100 - 1 ))
  echo "${sorted[$idx]}"
}

 
# Lambda 비동기 호출. $1 = payload
# 성공 = Lambda 가 이벤트를 "접수"했다는 뜻 (StatusCode 202). 전환 작업의 성공 여부는 알 수 없음.
#  -> 실행 실패는 Lambda 쪽 Errors 알람으로 감지하고, 실패가 이어지면 INVOKE_INTERVAL_SEC 마다 다시 보내 재시도됨
invoke() {
  AWS_MAX_ATTEMPTS=1 timeout -k 2 "$INVOKE_TIMEOUT_SEC" \
    aws lambda invoke --function-name "$SWITCH_FUNCTION" --invocation-type Event \
    --cli-connect-timeout 3 --cli-read-timeout 5 \
    --cli-binary-format raw-in-base64-out --payload "$1" /tmp/invoke-out.json > /dev/null
}
 
# 시작할 때 ALB 대상 그룹의 헬스 체크 경로/Matcher 와 이 스크립트 설정이 같은지 확인 (다르면 경고만, 감시는 계속)
# ALB 는 정상인데 감시 Pod 는 장애로 보는(또는 반대) 불일치를 배포 직후 로그에서 바로 보이게 함
check_alb_health_config() {
  [[ -z ${ONPREM_TG_NAME:-} ]] && { log "WARN: ONPREM_TG_NAME 미설정, ALB 헬스 체크 설정 비교 생략"; return; }
  local out alb_path alb_codes
  if ! out=$(AWS_MAX_ATTEMPTS=1 timeout -k 2 15 aws elbv2 describe-target-groups --names "$ONPREM_TG_NAME" \
      --query 'TargetGroups[0].[HealthCheckPath,Matcher.HttpCode]' --output text 2>&1); then
    log "WARN: ALB 대상 그룹 조회 실패 (${out}), 비교 생략"
    return
  fi
  read -r alb_path alb_codes <<< "$out"
  if [[ $alb_path != "$HEALTH_PATH" || $alb_codes != "$HEALTH_OK_CODES" ]]; then
    log "WARN: 헬스 체크 기준 불일치. ALB path=${alb_path} matcher=${alb_codes} / watcher path=${HEALTH_PATH} codes=${HEALTH_OK_CODES}"
  else
    log "ALB 헬스 체크 기준 일치: path=${alb_path} matcher=${alb_codes}"
  fi
}
 
log "start: targets=${ONPREM_TARGETS} path=${HEALTH_PATH} codes=${HEALTH_OK_CODES} function=${SWITCH_FUNCTION}"
check_alb_health_config
while true; do
  touch "$ALIVE_FILE" #livenessProbe가 이 파일 나이로 멈춤을 감지(deployment.yaml)
  if probe; then
    (( fails >= FAIL_THRESHOLD )) && log "onprem healthy again after ${fails} failures"
    fails=0
    # 정상 heartbeat: Lambda 가 "감시 Pod 가 살아 있고 온프레미스 정상을 보고 중"인지 판단하는 근거
    # (실패 신호가 없다는 것만으로는 감시 Pod 가 죽은 경우와 구분이 안 됨)
    now=$(date +%s)
    if (( now - last_heartbeat >= HEARTBEAT_INTERVAL_SEC )); then
      # p99_ms: 지난 heartbeat 이후 정상 응답 시간의 p99. Lambda 가 래치 복귀(RESET_P99_MS 미만 유지) 판단에 씀
      p99=$(p99_ms)
      if invoke "{\"action\":\"heartbeat\",\"p99_ms\":${p99},\"samples\":${#LAT[@]}}"; then
        last_heartbeat=$now
        LAT=()
      else
        log "heartbeat invoke failed (Lambda 미배포 또는 권한 확인)"
      fi
    fi
  else
    fails=$((fails + 1))
    LAT=()   # 실패가 끼면 그 구간의 응답 시간은 버림 (래치 유지 시간을 처음부터 다시)
    log "onprem probe failed (${fails} in a row)"
    now=$(date +%s)
    # last_invoke=0 이라 첫 장애 판정(FAIL_THRESHOLD 도달) 때는 바로 호출됨 (의도한 동작). 이후엔 INVOKE_INTERVAL_SEC 간격
    if (( fails >= FAIL_THRESHOLD && now - last_invoke >= INVOKE_INTERVAL_SEC )); then
      # Event(비동기) 호출: Lambda 가 느려도 감시 주기가 밀리지 않게
      if invoke '{"action":"failover"}'; then
        last_invoke=$now
        log "failover signal accepted by Lambda (async, 실행 결과는 Lambda 로그/알람에서 확인)"
      else
        log "lambda invoke failed (Lambda 미배포 또는 권한 확인)"
      fi
    fi
  fi
  sleep "$INTERVAL_SEC"
done
 
# ALB 리스너 규칙의 가중치를 온프레미스 100:0 ↔ EKS 0:100 으로 바꾸는 스위치
# 전환(failover) : 감시 Pod, CloudWatch
# 복귀(failback) : 자동복귀(EventBridge가 1분마다 조건 확인), 수동 복귀(즉시 100:0)
# 래치(SR latch) : 300~500ms 구간에서는 지금 상태를 유지. 이렇게 임계값을 둘로 나눠 전환과 복귀가 반복되는 flapping을 막습니다.

import json
import logging
import os
import time
import boto3
 
log = logging.getLogger()
log.setLevel(logging.INFO)
 
elbv2 = boto3.client("elbv2")
cw = boto3.client("cloudwatch")
ssm = boto3.client("ssm")
sns = boto3.client("sns")
 
RULE_ARN = os.environ["RULE_ARN"]
TG_ONPREM = os.environ["TG_ONPREM_ARN"]
TG_EKS = os.environ["TG_EKS_ARN"]
STATE_PARAM = os.environ["STATE_PARAM"]
RECOVERY_ALARMS = os.environ["RECOVERY_ALARMS"].split(",")
DOWN_ALARM = os.environ["DOWN_ALARM"]
RESET_P99_MS = int(os.environ.get("RESET_P99_MS", "300"))
RESET_HOLD_SEC = int(os.environ.get("RESET_HOLD_SEC", "180")) 
HEARTBEAT_MAX_AGE_SEC = int(os.environ.get("HEARTBEAT_MAX_AGE_SEC", "180"))
SNS_TOPIC_ARN = os.environ.get("SNS_TOPIC_ARN", "")
FUNCTION_NAME = os.environ.get("AWS_LAMBDA_FUNCTION_NAME", "team05-prod-switch")
METRIC_NAMESPACE = "team05/switch"
FLAP_WINDOW_SEC = 3600
RESET_HOLD_TEXT = f"{RESET_HOLD_SEC // 60}분" if RESET_HOLD_SEC % 60 == 0 else f"{RESET_HOLD_SEC}초"

WEIGHTS = {
    "failover": {TG_ONPREM: 0, TG_EKS: 100},
    "failback": {TG_ONPREM: 100, TG_EKS: 0},
}
 
 
# ---------- 상태 (SSM Parameter) ----------
def _load_state():
    try:
        s = json.loads(ssm.get_parameter(Name=STATE_PARAM)["Parameter"]["Value"] or "{}")
    except (ssm.exceptions.ParameterNotFound, ValueError):
        s = {}
    s.pop("date", None)       # 배포 후 삭제
    s.pop("failbacks", None) # 배포 후 삭제
    now = time.time()
    s["auto_failbacks"] = [t for t in s.get("auto_failbacks", []) if now - t < FLAP_WINDOW_SEC]
    return s

def _save_state(s):
    ssm.put_parameter(Name=STATE_PARAM, Value=json.dumps(s), Type="String", Overwrite=True) 
 
# ---------- ALB ----------
def _describe_rule():
    return elbv2.describe_rules(RuleArns=[RULE_ARN])["Rules"][0]
 
 
def _forward_action(rule):
    fwd = [a for a in rule["Actions"] if a["Type"] == "forward"]
    if len(fwd) != 1 or "ForwardConfig" not in fwd[0]:
        raise RuntimeError(f"weighted rule must have exactly one forward action with ForwardConfig: {rule['Actions']}")
    return fwd[0]
 
 
def _weights_of(rule):
    tgs = _forward_action(rule)["ForwardConfig"]["TargetGroups"]
    return {t["TargetGroupArn"]: t.get("Weight", 1) for t in tgs if t["TargetGroupArn"] in (TG_ONPREM, TG_EKS)}
 
 
def _current_weights():
    return _weights_of(_describe_rule())
 
 
def _clean_action(a):
    a = json.loads(json.dumps(a))
    if a["Type"] == "forward" and "ForwardConfig" in a:
        a.pop("TargetGroupArn", None)
    return a
 
 
def _apply(mode):
    want = WEIGHTS[mode]
    rule = _describe_rule()
    now = _weights_of(rule)
    if now == want:
        log.info("already %s: %s", mode, now)
        return False
    if set(now) != set(want):
        raise RuntimeError(f"weighted rule target groups mismatch: have {now}, want {want}")
 
    actions = []
    for a in rule["Actions"]:
        a = _clean_action(a)
        if a["Type"] == "forward":
            for t in a["ForwardConfig"]["TargetGroups"]:
                if t["TargetGroupArn"] in want:
                    t["Weight"] = want[t["TargetGroupArn"]]
        actions.append(a)
 
    elbv2.modify_rule(RuleArn=RULE_ARN, Actions=actions)
    log.info("SWITCH %s: %s -> %s", mode, now, want)
    return True
 
 
def _alarm_states(names):
    res = cw.describe_alarms(AlarmNames=names, AlarmTypes=["MetricAlarm"])
    return {a["AlarmName"]: a["StateValue"] for a in res["MetricAlarms"]}


# ---------- 알림 / 지표 ----------
def _notify(title, description, next_steps=None):
    if not SNS_TOPIC_ARN:
        return
    msg = {
        "source": "custom",
        "content": {
            "title": title[:250],
            "description": description[:8000],
            "nextSteps": next_steps or [],
        },
    }
    try:
        sns.publish(TopicArn=SNS_TOPIC_ARN, Message=json.dumps(msg, ensure_ascii=False))
    except Exception:  # noqa: BLE001
        log.exception("SNS notify failed: %s", title)


def _mode_of(weights): # 1 = 누가 콘솔에서 비율을 손으로 바꾼 경우
    if weights == WEIGHTS["failback"]:
        return 0
    if weights == WEIGHTS["failover"]:
        return 2
    return 1


def _emit_metrics(s, weights, now):
    doc = {
        "_aws": {
            "Timestamp": int(now * 1000),
            "CloudWatchMetrics": [{
                "Namespace": METRIC_NAMESPACE,
                "Dimensions": [["FunctionName"]],
                "Metrics": [
                    {"Name": "WatcherSilenceSec", "Unit": "Seconds"},
                    {"Name": "AutoFailbacksHour", "Unit": "Count"},
                    {"Name": "Mode", "Unit": "None"},
                ],
            }],
        },
        "FunctionName": FUNCTION_NAME,
        "WatcherSilenceSec": int(now - s.get("last_watcher_signal", 0)),
        "AutoFailbacksHour": len(s["auto_failbacks"]),
        "Mode": _mode_of(weights),
    }
    if s.get("last_p99_ms") is not None and now - s.get("last_heartbeat", 0) <= HEARTBEAT_MAX_AGE_SEC:
        doc["_aws"]["CloudWatchMetrics"][0]["Metrics"].append({"Name": "OnpremProbeP99Ms", "Unit": "Milliseconds"})
        doc["OnpremProbeP99Ms"] = s["last_p99_ms"]
    print(json.dumps(doc))


# ---------- 동작 ----------
def _heartbeat(event):
    s = _load_state()
    now = int(time.time())
    prev_hb = s.get("last_heartbeat", 0)
    s["last_heartbeat"] = s["last_watcher_signal"] = now
    p99 = event.get("p99_ms")
    if not isinstance(p99, (int, float)) or p99 < 0:  # 예전 감시 Pod 이거나 표본 없음
        s["last_p99_ms"] = None
        s["latch_ok_since"] = None
    else:
        s["last_p99_ms"] = int(p99)
        if p99 >= RESET_P99_MS:
            s["latch_ok_since"] = None
        elif s.get("latch_ok_since") is None or now - prev_hb > HEARTBEAT_MAX_AGE_SEC:
            # p99 는 직전 heartbeat 이후 구간의 값 -> 그 구간 시작부터 정상으로 봄 (heartbeat 가 끊겼으면 지금부터)
            start = prev_hb if now - prev_hb <= HEARTBEAT_MAX_AGE_SEC else now
            s["latch_ok_since"] = max(start, s.get("last_fail_signal", 0))
    _save_state(s)
    return {"action": "heartbeat", "p99_ms": s["last_p99_ms"], "latch_ok_since": s.get("latch_ok_since")}


def _failover(source):
    s = _load_state()
    s["last_fail_signal"] = int(time.time())
    s["latch_ok_since"] = None
    if source == "watcher":
        s["last_watcher_signal"] = s["last_fail_signal"]
    changed = _apply("failover")
    if changed:
        s["mode"] = "eks"
        s["last_failover"] = s["last_fail_signal"]
        s["last_failover_source"] = source
    _save_state(s)
    if changed:
        _notify(f":rotating_light: 온프레미스 -> EKS 전환 ({source})",
                "일반 API 가중치 *onprem 0 : eks 100*",
                ["온프레미스 p99 %sms 미만이 %s 이어지면 자동 복귀 (최근 1시간 자동 복귀 %d회)"
                 % (RESET_P99_MS, RESET_HOLD_TEXT, len(s["auto_failbacks"])),
                 "온프레미스 상태: `kubectl -n nivilization logs deploy/switch-watcher`"])
    return {"action": "failover", "changed": changed}
 
 
def _evaluate_failback():
    s = _load_state()
    now = time.time()
    weights = _current_weights()
    _emit_metrics(s, weights, now)  # 1분마다, 전환 여부와 무관하게 기록
    if weights != WEIGHTS["failover"]:
        return {"action": "evaluate_failback", "skip": "not failed over"}

    # 실패 신호가 없는 이유가 "감시 Pod 가 죽어서"일 수 있음 -> 최근 정상 heartbeat 가 있어야 복귀
    hb_age = now - s.get("last_heartbeat", 0)
    if hb_age > HEARTBEAT_MAX_AGE_SEC:
        log.warning("no watcher heartbeat for %ss. auto failback held", int(hb_age))
        return {"action": "evaluate_failback", "skip": f"no watcher heartbeat for {int(hb_age)}s"}

    quiet = now - s.get("last_fail_signal", 0)
    if quiet < RESET_HOLD_SEC:
        return {"action": "evaluate_failback", "skip": f"fail signal {int(quiet)}s ago"}

    # 래치 Reset: 감시 Pod p99 < RESET_P99_MS 가 RESET_HOLD_SEC 동안 이어짐
    since = s.get("latch_ok_since")
    if since is None:
        p99 = s.get("last_p99_ms")
        why = "p99 not reported (update switch-watcher)" if p99 is None else f"p99 {p99}ms >= {RESET_P99_MS}ms"
        return {"action": "evaluate_failback", "skip": f"latch hold: {why}"}
    if now - since < RESET_HOLD_SEC:
        return {"action": "evaluate_failback", "skip": f"latch hold: p99 < {RESET_P99_MS}ms for {int(now - since)}s"}

    states = _alarm_states(RECOVERY_ALARMS + [DOWN_ALARM])
    not_ready = [n for n in RECOVERY_ALARMS if states.get(n) != "ALARM"]
    if states.get(DOWN_ALARM) != "OK":
        not_ready.append(DOWN_ALARM)
    if not_ready:
        return {"action": "evaluate_failback", "skip": f"not ready: {not_ready}"}

    changed = _apply("failback")
    if changed:
        s["auto_failbacks"].append(int(now))
        s["mode"] = "onprem"
        s["last_failback"] = int(now)
        s["last_failback_source"] = "auto"
        _save_state(s)
        _notify(":white_check_mark: EKS -> 온프레미스 자동 복귀",
                "일반 API 가중치 *onprem 100 : eks 0*. 온프레미스 p99 %sms (기준 %dms 미만 %s). 최근 1시간 자동 복귀 %d회"
                % (s.get("last_p99_ms"), RESET_P99_MS, RESET_HOLD_TEXT, len(s["auto_failbacks"])))
    return {"action": "failback", "changed": changed, "auto_failbacks_last_hour": len(s["auto_failbacks"])}


def _manual_failback():
    s = _load_state()
    changed = _apply("failback")
    s["mode"] = "onprem"
    if changed:
        s["last_failback"] = int(time.time())
        s["last_failback_source"] = "manual"
        s["manual_failbacks"] = s.get("manual_failbacks", 0) + 1
    _save_state(s)
    if changed:
        _notify(":white_check_mark: EKS -> 온프레미스 수동 복귀", "일반 API 가중치 *onprem 100 : eks 0*")
    return {"action": "failback", "manual": True, "changed": changed}


def handler(event, context):
    log.info("event: %s", json.dumps(event))

    if event.get("source") == "aws.cloudwatch":  # Alarm 직접 호출
        name = event["alarmData"]["alarmName"]
        state = event["alarmData"]["state"]["value"]
        log.info("alarm %s -> %s", name, state)
        if state == "ALARM":
            return _failover(f"alarm:{name}")
        return {"action": None, "reason": f"{name} {state}: hold"}
 
    action = event.get("action")
    if action == "heartbeat":
        return _heartbeat(event)
    if action == "failover":
        return _failover("watcher")
    if action == "evaluate_failback":
        return _evaluate_failback()
    if action == "failback":  # 수동 (예전 reset_count 인자는 무시)
        return _manual_failback()
    raise ValueError(f"unknown action: {action!r}")
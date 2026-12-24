"""
team05-prod-switch-notify: SNS(team05-prod-switch-events) -> Slack Incoming Webhook.
 
SNS 메시지 두 종류를 Slack 메시지로 바꿔 보낸다.
1) 전환 Lambda 알림: {"version": "1.0", "source": "custom", "content": {title, description, nextSteps}}
2) CloudWatch 알람 알림: {"AlarmName", "NewStateValue", "NewStateReason", "AlarmDescription", ...}
Slack 전송이 실패하면 예외를 올려 Lambda 비동기 재시도(2회)에 맡긴다.
"""
import json
import logging
import os
import urllib.request
 
import boto3
 
log = logging.getLogger()
log.setLevel(logging.INFO)
 
secrets = boto3.client("secretsmanager")
SECRET_ID = os.environ["WEBHOOK_SECRET_ID"]
STATE_EMOJI = {"ALARM": ":rotating_light:", "OK": ":white_check_mark:", "INSUFFICIENT_DATA": ":grey_question:"}
_webhook = None
 
 
def _webhook_url():
    global _webhook
    if _webhook is None:
        _webhook = secrets.get_secret_value(SecretId=SECRET_ID)["SecretString"].strip()
    return _webhook
 
 
def _from_custom(m):
    c = m.get("content", {})
    lines = [f"*{c.get('title', '알림')}*", c.get("description", "")]
    lines += [f"• {step}" for step in c.get("nextSteps", [])]
    return "\n".join(x for x in lines if x)
 
 
def _from_alarm(m):
    state = m.get("NewStateValue", "")
    return "\n".join(x for x in [
        f"{STATE_EMOJI.get(state, '')} *{m.get('AlarmName')}* -> {state}",
        m.get("AlarmDescription") or "",
        f"_{m.get('NewStateReason', '')}_",
    ] if x)
 
 
def _to_text(raw):
    try:
        m = json.loads(raw)
    except ValueError:
        return raw  # JSON 이 아니면 그대로
    if m.get("source") == "custom":
        return _from_custom(m)
    if "AlarmName" in m:
        return _from_alarm(m)
    return f"```{json.dumps(m, ensure_ascii=False, indent=2)[:3500]}```"
 
 
def _post(text):
    url = _webhook_url()
    if not url.startswith("https://hooks.slack.com/"):
        log.warning("webhook URL not set (secret %s). skip", SECRET_ID)
        return
    req = urllib.request.Request(url, data=json.dumps({"text": text}).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=5) as r:  # noqa: S310 (https 고정)
        if r.status != 200:
            raise RuntimeError(f"slack webhook status {r.status}")
 
 
def handler(event, context):
    for rec in event.get("Records", []):
        text = _to_text(rec["Sns"]["Message"])
        log.info("notify: %s", text.splitlines()[0] if text else "")
        _post(text)
 
#!/bin/bash
set -uo pipefail
umask 077

BASE="$HOME/team05-monitoring"
SCRIPTS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NS=nivilization
SAMPLES=${1:-11}
INTERVAL=${2:-30}
mkdir -p "$BASE"
DIR=$(mktemp -d "$BASE/run-$(date -u +%Y%m%d-%H%M%S)-XXXXXX") || exit 1
mkdir -p "$DIR"

START=$(date -u +%Y-%m-%dT%H:%M:%SZ)
STATUS=0

snapshot_pods() {
    kubectl get pods -n "$NS" -l app.kubernetes.io/name=nivilization-server --no-headers -o 'custom-columns=NAME:.metadata.name,UID:.metadata.uid,IMAGE:.status.containerStatuses[*].imageID,RESTARTS:.status.containerStatuses[*].restartCount' | sort
}


echo "===== Monitoring Start ====="
echo "Run Directory: $DIR"
echo "$START" | tee "$DIR/start-time.txt"

echo "===== Deployment Info ====="
kubectl get deployments -n "$NS" -o wide \
    | tee "$DIR/deployments-before.log" || STATUS=1

snapshot_pods > "$DIR/pods-before.log" || STATUS=1
[ -s "$DIR/pods-before.log" ] || STATUS=1

echo "===== Actuator Before ====="
bash "$SCRIPTS/collect-actuator.sh" "$DIR/actuator-before" \
    | tee "$DIR/actuator-before.log" || STATUS=1

echo "===== Kubernetes Metrics ====="
bash "$SCRIPTS/monitor.sh" "$SAMPLES" "$INTERVAL" "$DIR/kubernetes.log" "$DIR/actuator-during" || STATUS=1

echo "===== Actuator After ====="
bash "$SCRIPTS/collect-actuator.sh" "$DIR/actuator-after" \
    | tee "$DIR/actuator-after.log" || STATUS=1

echo "===== Application Logs ====="
kubectl logs -n "$NS" deployment/nivilization-server \
    --all-pods=true --since-time="$START" \
    --timestamps=true --tail=1000 \
    > "$DIR/application.log" 2>&1 || STATUS=1

kubectl get deployments -n "$NS" -o wide \
    > "$DIR/deployments-after.log" || STATUS=1

date -u +%Y-%m-%dT%H:%M:%SZ > "$DIR/end-time.txt"

snapshot_pods > "$DIR/pods-after.log" || STATUS=1
[ -s "$DIR/pods-after.log" ] || STATUS=1

if ! diff -u "$DIR/pods-before.log" "$DIR/pods-after.log" > "$DIR/pod-changes.log"; then
    echo "WARNING: Pod state changed or comparison failed."
    STATUS=1
fi

echo "===== Performance Analysis ====="
python3 "$SCRIPTS/analyze.py" "$DIR" || STATUS=1

echo "===== Monitoring Finished ====="
echo "Status: $STATUS"
echo "Results: $DIR"
ls -lh "$DIR"
exit "$STATUS"

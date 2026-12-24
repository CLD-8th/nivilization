#!/bin/bash
set -uo pipefail
umask 077

SCRIPTS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ACTUATOR_DIR=${4:-}
SAMPLES=${1:-11}
INTERVAL=${2:-30}
DIR="$HOME/team05-monitoring"
LOG=${3:-"$DIR/monitor-$(date +%Y%m%d-%H%M%S).log"}
mkdir -p "$(dirname "$LOG")"

{
STATUS=0
for ((i=1; i<=SAMPLES; i++)); do
    echo "===== Sample $i/$SAMPLES ====="
    date -Is

    echo "[Node Metrics]"
    kubectl top nodes || STATUS=1

    echo "[Pod Metrics]"
    kubectl top pods -n nivilization || STATUS=1

    echo "[Pod Status]"
    kubectl get pods -n nivilization -o wide || STATUS=1

    echo "[Deployment Status]"
    kubectl get deployments -n nivilization || STATUS=1

    if [ -n "$ACTUATOR_DIR" ]; then
        SAMPLE_DIR="$ACTUATOR_DIR/sample-$(printf '%04d' "$i")-$(date -u +%Y%m%d-%H%M%S)"
        mkdir -p "$SAMPLE_DIR" || exit 1

        echo "[Actuator Sample]"
        echo "$SAMPLE_DIR"

        bash "$SCRIPTS/collect-actuator.sh" "$SAMPLE_DIR" > "$SAMPLE_DIR/collection.log" 2>&1 || STATUS=1
    fi

    if [ "$i" -lt "$SAMPLES" ]; then
        sleep "$INTERVAL"
    fi
done
exit "$STATUS"
} > "$LOG" 2>&1

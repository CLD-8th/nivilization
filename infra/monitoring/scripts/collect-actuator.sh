#!/bin/bash
set -euo pipefail
umask 077

NS=nivilization
DIR=${1:-"$HOME/team05-monitoring/actuator-$(date +%Y%m%d-%H%M%S)"}
mkdir -p "$DIR"

PF_PID=""
cleanup() {
    if [ -n "$PF_PID" ]; then
        kill "$PF_PID" 2>/dev/null || true
        wait "$PF_PID" 2>/dev/null || true
        PF_PID=""
    fi
}
trap cleanup EXIT

PODS=$(kubectl get pods -n "$NS" \
    --field-selector=status.phase=Running \
    -o name | grep '^pod/nivilization-server-')

for POD in $PODS; do
    NAME=${POD#pod/}
    echo "Collecting: $NAME"

    kubectl port-forward -n "$NS" "$POD" :8080 \
        --address 127.0.0.1 > "$DIR/$NAME-forward.log" 2>&1 &
    PF_PID=$!

    PORT=""
    for i in $(seq 1 20); do
        PORT=$(sed -n 's/^Forwarding from 127\.0\.0\.1:\([0-9]*\) -> 8080.*/\1/p' "$DIR/$NAME-forward.log" | head -1)
        [ -n "$PORT" ] && break
        sleep 0.5
    done

    if [ -z "$PORT" ]; then
        cat "$DIR/$NAME-forward.log"
        exit 1
    fi

    date -u +%Y-%m-%dT%H:%M:%SZ > "$DIR/$NAME.timestamp"

    curl -fsS --max-time 10 \
        -D "$DIR/$NAME.headers" \
        "http://127.0.0.1:$PORT/actuator/prometheus" \
        -o "$DIR/$NAME.prom"

    cleanup
    echo "Saved: $NAME.prom"
done

ls -lh "$DIR"

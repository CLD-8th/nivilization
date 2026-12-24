#!/usr/bin/env python3

import sys
import re
import math
from pathlib import Path
from statistics import mean
from collections import defaultdict

if len(sys.argv) != 2:
    sys.exit("Usage: analyze.py RUN_DIRECTORY")

run = Path(sys.argv[1])
pods = defaultdict(list)
report = []
warnings = []

def emit(text=""):
    report.append(str(text))
    print(text)

def parse(path):
    metrics = {}
    for line in path.read_text().splitlines():
        if not line or line.startswith("#"):
            continue

        m = re.match(
            r'^([\w:]+)(?:\{(.*)\})?\s+(\S+)', line
        )
        if not m:
            continue

        name, labels, value = m.groups()
        try:
            value = float(value)
        except ValueError:
            continue

        if not math.isfinite(value):
            continue

        tags = tuple(sorted(re.findall(
            r'(\w+)="((?:\\.|[^"\\])*)"', labels or ""
        )))
        metrics[(name, tags)] = value

    return metrics

def select(data, name, **filters):
    return {
        key: value for key, value in data.items()
        if key[0] == name
        and all(dict(key[1]).get(k) == v
                for k, v in filters.items())
    }

def total(data, name, **filters):
    values = select(data, name, **filters)
    return sum(values.values()) if values else None

def fmt(value, digits=2):
    return "N/A" if value is None else f"{value:.{digits}f}"

def gauge(name, values, scale=1, unit=""):
    values = [v * scale for v in values if v is not None]
    if not values:
        emit(f"{name}: N/A")
        return

    emit(
        f"{name}: avg={mean(values):.2f}{unit}, "
        f"peak={max(values):.2f}{unit}"
    )

def delta(first, last, name, predicate=lambda x: True):
    a = {
        k: v for k, v in select(first, name).items()
        if predicate(dict(k[1]))
    }
    b = {
        k: v for k, v in select(last, name).items()
        if predicate(dict(k[1]))
    }

    if not b:
        return None

    if a.keys() - b.keys():
        warnings.append(f"Missing final series: {name}")
        return None

    result = 0
    for key, value in b.items():
        if key not in a:
            warnings.append(
                f"New series assumed zero initially: {name}"
            )

        change = value - a.get(key, 0)

        if change < 0:
            warnings.append(f"Counter reset: {name}")
            return None

        result += change

    return result

def latency(name, first, last, metric, predicate):
    count = delta(first, last, metric + "_count", predicate)
    seconds = delta(first, last, metric + "_sum", predicate)

    avg = (
        seconds / count * 1000
        if count and seconds is not None else None
    )

    emit(f"{name} count: {fmt(count, 0)}")
    emit(f"{name} mean latency: {fmt(avg)} ms")

files = sorted(run.glob("actuator-*/**/*.prom"))

for path in files:
    ts = path.with_suffix(".timestamp")
    if not ts.exists():
        warnings.append(f"Missing timestamp: {path.name}")
        continue

    pods[path.stem].append(
        (ts.read_text().strip(), parse(path), path)
    )

if not pods:
    sys.exit("No valid Actuator samples found.")

emit("===== PERFORMANCE SUMMARY =====")
emit(f"Run: {run.name}")
emit(f"Pods: {len(pods)}")
emit(f"Actuator files: {len(files)}")

for name, samples in sorted(pods.items()):
    samples.sort(key=lambda x: x[0])
    data = [sample[1] for sample in samples]

    emit()
    emit(f"===== {name} =====")
    emit(f"Samples: {len(samples)}")
    emit(f"Start UTC: {samples[0][0]}")
    emit(f"End UTC: {samples[-1][0]}")

    gauge("Process CPU",
          [total(d, "process_cpu_usage") for d in data],
          100, "%")

    gauge("Heap memory",
          [total(d, "jvm_memory_used_bytes", area="heap")
           for d in data], 1 / 1048576, " MiB")

    gauge("Live threads",
          [total(d, "jvm_threads_live_threads") for d in data])

    gauge("DB active connections",
          [total(d, "hikaricp_connections_active") for d in data])

    gauge("DB pending connections",
          [total(d, "hikaricp_connections_pending") for d in data])

    ratios = []
    for d in data:
        active = total(d, "hikaricp_connections_active")
        maximum = total(d, "hikaricp_connections_max")
        if active is not None and maximum:
            ratios.append(active / maximum)

    gauge("DB pool utilization", ratios, 100, "%")

    gauge("Executor queued tasks",
          [total(d, "executor_queued_tasks") for d in data])

    starts = [total(d, "process_start_time_seconds") for d in data]

    if (
        len(samples) < 2
        or None in starts
        or len(set(starts)) != 1
        or samples[0][2].parent.name != "actuator-before"
        or samples[-1][2].parent.name != "actuator-after"
    ):
        warnings.append(f"Incomplete or restarted process: {name}")
        emit("Counter analysis skipped.")
        continue

    first, last = data[0], data[-1]

    gc_count = delta(first, last, "jvm_gc_pause_seconds_count")
    gc_seconds = delta(first, last, "jvm_gc_pause_seconds_sum")

    emit(f"GC pauses: {fmt(gc_count, 0)}")
    emit(f"GC total seconds: {fmt(gc_seconds, 4)}")

    timeouts = delta(
        first, last, "hikaricp_connections_timeout_total"
    )
    emit(f"DB timeouts: {fmt(timeouts, 0)}")

    api = lambda t: t.get("uri", "").startswith("/api/")

    latency("HTTP API", first, last,
            "http_server_requests_seconds", api)

    for code in ("4", "5"):
        errors = delta(
            first, last, "http_server_requests_seconds_count",
            lambda t: api(t) and t.get("status", "").startswith(code)
        )
        emit(f"HTTP API {code}XX: {fmt(errors, 0)}")

    latency("Valkey", first, last,
            "lettuce_seconds", lambda t: True)

    latency("DB connection acquire", first, last,
            "hikaricp_connections_acquire_seconds",
            lambda t: True)

    for level in ("error", "warn"):
        count = delta(
            first, last, "logback_events_total",
            lambda t: t.get("level", "").lower() == level
        )
        emit(f"Log {level.upper()}: {fmt(count, 0)}")

changes = run / "pod-changes.log"
if changes.exists() and changes.stat().st_size:
    warnings.append("Pod changes detected during collection.")

emit()
emit("===== ANALYSIS WARNINGS =====")

if warnings:
    for warning in sorted(set(warnings)):
        emit(warning)
else:
    emit("None")

emit()
emit("Gauge averages are sample averages.")
emit("Counter results are per-pod interval differences.")
emit("HTTP p99 must be measured separately.")

output = run / "summary.txt"
output.write_text("\n".join(report) + "\n")
print(f"\nSaved: {output}")

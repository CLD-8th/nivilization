#!/usr/bin/env python3

import argparse
import csv
import fcntl
import os
from pathlib import Path
from datetime import datetime, timezone

os.umask(0o077)

parser = argparse.ArgumentParser()
parser.add_argument("run")
parser.add_argument("event", choices=[
    "BASELINE",
    "GAME_START",
    "BOT_START",
    "LOAD_CHANGE",
    "BOT_STOP",
    "GAME_END",
    "ABORT",
    "NOTE"
])
parser.add_argument("--bots", type=int)
parser.add_argument("--note", default="")
args = parser.parse_args()

run = Path(args.run).expanduser().resolve()

if not run.is_dir() or not (run / "start-time.txt").is_file():
    parser.error("Invalid monitoring run directory")

if args.bots is not None and args.bots < 0:
    parser.error("Bot count must be non-negative")

path = run / "events.csv"

with path.open("a+", newline="") as f:
    fcntl.flock(f, fcntl.LOCK_EX)
    f.seek(0, 2)

    writer = csv.writer(f)

    if f.tell() == 0:
        writer.writerow(["timestamp_utc", "event", "bots", "note"])

    now = datetime.now(timezone.utc).isoformat(timespec="seconds")

    writer.writerow([
        now,
        args.event,
        args.bots if args.bots is not None else "",
        args.note
    ])
    f.flush()

print("Event:", args.event)
print("UTC:", now)
print("Bots:", args.bots)
print("Saved:", path)

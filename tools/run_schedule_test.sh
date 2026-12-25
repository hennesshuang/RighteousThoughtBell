#!/usr/bin/env bash
# Compile the real Schedule.java + desktop test and run it.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/android-toolchain/jdk}"
export PATH="$JAVA_HOME/bin:$PATH"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 -d "$OUT" \
    "$PROJECT_DIR/src/com/henry/righteousthoughtbell/Schedule.java" \
    "$PROJECT_DIR/tools/ScheduleTest.java"
java -cp "$OUT" ScheduleTest

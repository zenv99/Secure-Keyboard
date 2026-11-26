#!/usr/bin/env bash
# Host binary that calls the same whisper pass as the phone. Built once per machine.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
BUILD="$ROOT/asr/build/host"
cmake -S "$ROOT/asr/src/host" -B "$BUILD" -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build "$BUILD" --target sk-whisper-decode -j"$(nproc)" >/dev/null
test -x "$BUILD/sk-whisper-decode"
echo "$BUILD/sk-whisper-decode"

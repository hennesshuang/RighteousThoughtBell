#!/usr/bin/env bash
# Generate the placeholder 15-minute gong sequence (compressed m4a):
# the synthesized 10s gong (tools/make_gong.py) placed at
# 0 / 5 / 10 / 15 minutes, total 15:10, AAC 32 kbps mono.
# Silence compresses well, so the APK stays small and timing behavior
# is testable end-to-end until Henry's own audio file arrives.
# Output: res/raw/gong.m4a (the single swap-in resource).
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP_WAV="$(mktemp --suffix=.wav)"
trap 'rm -f "$TMP_WAV"' EXIT

if [ -f "$PROJECT_DIR/res/raw/gong.wav" ]; then
    cp "$PROJECT_DIR/res/raw/gong.wav" "$TMP_WAV"
else
    python3 "$PROJECT_DIR/tools/make_gong.py"
    cp "$PROJECT_DIR/res/raw/gong.wav" "$TMP_WAV"
fi

ffmpeg -y -v error -i "$TMP_WAV" -filter_complex \
  "[0]adelay=0|0[a];[0]adelay=300000|300000[b];[0]adelay=600000|600000[c];[0]adelay=900000|900000[d];[a][b][c][d]amix=inputs=4:normalize=0,apad=whole_dur=910s[out]" \
  -map "[out]" -c:a aac -b:a 32k -ac 1 -ar 22050 \
  "$PROJECT_DIR/res/raw/gong.m4a"

# Single resource only: remove the wav so R.raw.gong is the m4a.
rm -f "$PROJECT_DIR/res/raw/gong.wav"
ls -l "$PROJECT_DIR/res/raw/gong.m4a"
ffprobe -v error -show_entries format=duration -of csv=p=0 \
    "$PROJECT_DIR/res/raw/gong.m4a"

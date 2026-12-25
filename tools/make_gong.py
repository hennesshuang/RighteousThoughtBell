#!/usr/bin/env python3
"""Synthesize a temple-gong WAV (PLACEHOLDER sound).

Henry has his own gong audio file; when it arrives it replaces
res/raw/gong.* as a one-file swap + rebuild. This synthesized gong is
only so v1 can be tested end to end.

Method: sum of inharmonic partials with per-partial exponential decay
(higher partials decay faster, like a real gong), a short strike-noise
burst at the attack, 44.1 kHz 16-bit mono, peak-normalized to 0.89.
"""
import math
import os
import random
import struct
import wave

FUNDAMENTAL_HZ = 98.0          # G2, deep temple-gong fundamental
DURATION_S = 10.0
SAMPLE_RATE = 44100
PEAK = 0.89

# (ratio to fundamental, relative amplitude, decay time constant seconds)
PARTIALS = [
    (1.00, 1.00, 4.5),
    (2.02, 0.55, 3.2),
    (2.74, 0.42, 2.4),
    (3.76, 0.30, 1.8),
    (4.07, 0.22, 1.5),
    (5.43, 0.16, 1.1),
    (6.79, 0.10, 0.8),
    (8.21, 0.07, 0.55),
    (10.37, 0.045, 0.38),
    (13.10, 0.028, 0.25),
]


def main():
    out = os.path.join(os.path.dirname(__file__), "..", "res", "raw", "gong.wav")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    n = int(DURATION_S * SAMPLE_RATE)
    random.seed(20261224)
    samples = [0.0] * n
    for ratio, amp, tau in PARTIALS:
        freq = FUNDAMENTAL_HZ * ratio
        phase = random.uniform(0.0, 2.0 * math.pi)
        w = 2.0 * math.pi * freq / SAMPLE_RATE
        for i in range(n):
            t = i / SAMPLE_RATE
            samples[i] += amp * math.exp(-t / tau) * math.sin(w * i + phase)
    # Strike noise: 60 ms burst, fast decay, low amplitude.
    noise_n = int(0.06 * SAMPLE_RATE)
    prev = 0.0
    for i in range(noise_n):
        white = random.uniform(-1.0, 1.0)
        prev = 0.7 * prev + 0.3 * white  # crude low-pass
        samples[i] += 0.35 * math.exp(-i / (0.012 * SAMPLE_RATE)) * prev
    # 5 ms fade-in to avoid a click; overall peak normalize.
    fade = int(0.005 * SAMPLE_RATE)
    for i in range(fade):
        samples[i] *= i / fade
    peak = max(abs(s) for s in samples)
    scale = PEAK / peak
    frames = b"".join(
        struct.pack("<h", int(max(-1.0, min(1.0, s * scale)) * 32767))
        for s in samples
    )
    with wave.open(out, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SAMPLE_RATE)
        wf.writeframes(frames)
    print(f"wrote {out}: fundamental={FUNDAMENTAL_HZ}Hz duration={DURATION_S}s "
          f"rate={SAMPLE_RATE} size={os.path.getsize(out)} bytes")


if __name__ == "__main__":
    main()

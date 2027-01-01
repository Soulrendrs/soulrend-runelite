#!/usr/bin/env python3
"""Compose the bundled 8-bit event sounds. Original work: no recordings or samples are used.

Usage (needs numpy):
    python3 scripts/make_bingo_sounds.py [output directory]

Notes are (voice, start, MIDI note, length, loudness, pan); "lead" is a pulse wave, "bass" a triangle.
"""
from pathlib import Path
import sys
import wave

import numpy as np

RATE = 44100
MAX_SECONDS = 2.95
SOUNDS = Path(__file__).resolve().parents[1] / "src/main/resources/com/soulrend/sounds"


def lead(frequency, length):
    t = np.arange(int((length + .09) * RATE)) / RATE
    vibrato = 1 + .004 * np.clip((t - .2) / .1, 0, 1) * np.sin(2 * np.pi * 6 * t)
    phase = 2 * np.pi * frequency * np.cumsum(vibrato) / RATE
    x = np.zeros_like(t)
    for n in range(1, 60):
        if n * frequency > 11000:
            break
        x += np.sin(np.pi * n * .25) / n * np.cos(n * phase) * np.exp(-(n * frequency / 9000) ** 2)
    x *= np.exp(-t / (.28 + length * .5)) * np.where(t < length, 1, np.exp(-(t - length) / .02))
    return soften(x, .002, .01)


def bass(frequency, length):
    t = np.arange(int((length + .06) * RATE)) / RATE
    x = sum((-1) ** ((n - 1) // 2) / n ** 2 * np.sin(2 * np.pi * n * frequency * t) for n in range(1, 14, 2))
    return soften(x * np.where(t < length, 1, np.exp(-(t - length) / .02)), .003, .01)


def soften(x, attack, release):
    a, r = int(attack * RATE), min(int(release * RATE), len(x) // 2)
    x[:a] *= np.sin(np.linspace(0, np.pi / 2, a)) ** 2
    x[-r:] *= np.cos(np.linspace(0, np.pi / 2, r)) ** 2
    return x


def run(start, step, notes, length, loudness=.65):
    return [("lead", start + i * step, note, length, loudness) for i, note in enumerate(notes)]


def shimmer(start, notes, count):
    return [("lead", start + i * .06, notes[i % len(notes)], .05, .2) for i in range(count)]


SCORES = {
    "teammate-progress": [("lead", 0, 76, .06, .7), ("lead", .07, 83, .16, .7)],
    "personal-progress": run(0, .055, [69, 73, 76, 81], .05, .7) + [("lead", .22, 88, .22, .7)],
    "bingo-complete": run(0, .075, [69, 71, 73, 76, 78, 80], .065) + [
        ("lead", .45, 81, .6, .6), ("lead", .45, 76, .6, .4),
        ("bass", 0, 57, .4, .32), ("bass", .45, 57, .6, .36)],
    "team-bingo-complete": [("lead", t, n, d, .6) for t, n, d in (
        (0, 74, .09), (.12, 74, .09), (.24, 78, .09), (.36, 81, .2),
        (.6, 76, .09), (.72, 80, .09), (.84, 83, .2), (1.08, 85, 1.1))] + [
        ("lead", .36, 78, .2, .35), ("lead", .84, 80, .2, .35), ("lead", 1.08, 81, 1.1, .35),
        ("bass", 0, 50, .5, .36), ("bass", .6, 52, .42, .36), ("bass", 1.08, 57, 1.1, .36)]
        + shimmer(1.08, [81, 85, 88, 93], 16),
    # Three countdown beeps, then go.
    "bingo-start": run(0, .3, [76, 76, 76], .09, .6) + [
        ("lead", .9, 81, .1, .65), ("lead", 1.02, 85, .1, .65), ("lead", 1.14, 88, .95, .65),
        ("lead", 1.14, 85, .95, .35), ("bass", .9, 45, .2, .4), ("bass", 1.14, 57, .95, .38)]
        + shimmer(1.14, [81, 85, 88, 93], 14),
    # Falls and slows down to a rest: the closing bell.
    "bingo-end": [("lead", t, n, d, v) for t, n, d, v in (
        (0, 88, .15, .65), (.18, 85, .15, .62), (.36, 81, .15, .6), (.56, 83, .3, .6), (.56, 80, .3, .35),
        (.94, 76, .16, .55), (1.16, 81, 1.1, .6), (1.16, 76, 1.1, .35), (1.16, 73, 1.1, .3))] + [
        ("bass", 0, 50, .5, .36), ("bass", .56, 52, .5, .36), ("bass", 1.16, 57, .5, .38), ("bass", 1.7, 45, .56, .38)],
    # A call to attention.
    "mission-unlocked": [("lead", t, n, d, .65) for t, n, d in (
        (0, 81, .07), (.11, 81, .07), (.22, 88, .13), (.42, 86, .07), (.51, 90, .5))] + [
        ("lead", .51, 86, .5, .35), ("bass", 0, 57, .32, .34), ("bass", .42, 50, .58, .36)],
    # An uneasy climb that opens up into a bright chord.
    "secret-unlocked": run(0, .09, [68, 71, 74, 77, 80, 83], .08, .55) + [
        ("lead", .62, 81, .65, .55), ("lead", .62, 85, .65, .4), ("bass", 0, 44, .5, .34), ("bass", .62, 57, .6, .36)]
        + shimmer(.68, [88, 93, 97], 9),
    # Low minor pulses build up before the big chord.
    "final-unlocked": [("bass", t, 45, .13, .45) for t in (0, .18, .36, .54)] + [
        ("lead", 0, 57, .13, .4), ("lead", .18, 57, .13, .45), ("lead", .36, 60, .13, .5), ("lead", .54, 60, .13, .55)]
        + run(.72, .07, [69, 72, 76, 81], .06, .6) + [
        ("lead", 1.02, 85, 1.05, .6), ("lead", 1.02, 81, 1.05, .4), ("lead", 1.02, 76, 1.05, .3),
        ("bass", 1.02, 45, 1.05, .4)] + shimmer(1.1, [88, 93, 97, 93], 14),

    # Lower the Better. Start and stop mirror each other: two knocks, then up or down.
    "attempt-start": [("lead", 0, 69, .07, .55), ("lead", .12, 69, .07, .6), ("lead", .24, 76, .28, .65),
        ("bass", 0, 57, .2, .2), ("bass", .24, 57, .28, .22)],
    "attempt-stopped": [("lead", 0, 76, .07, .6), ("lead", .12, 76, .07, .6), ("lead", .24, 69, .34, .62),
        ("bass", 0, 57, .2, .2), ("bass", .24, 45, .34, .2)],
    "personal-best": run(0, .06, [74, 78, 81, 86], .055, .6) + [
        ("lead", .3, 83, .08, .6), ("lead", .4, 85, .08, .6), ("lead", .52, 86, .6, .6), ("lead", .52, 81, .6, .4),
        ("bass", 0, 50, .26, .34), ("bass", .3, 57, .18, .34), ("bass", .52, 50, .6, .36)]
        + shimmer(.58, [86, 90, 93], 8),
    # Three steps up, each higher than the last, then the crown.
    "event-record": [("lead", t, n, d, .6) for t, n, d in (
        (0, 69, .09), (.11, 74, .09), (.22, 78, .16), (.42, 71, .09), (.53, 76, .09), (.64, 79, .16),
        (.84, 76, .09), (.95, 81, .09), (1.06, 85, .16), (1.28, 86, .95))] + [
        ("lead", 1.28, 81, .95, .4), ("lead", 1.28, 78, .95, .3), ("bass", 0, 50, .36, .36),
        ("bass", .42, 52, .36, .36), ("bass", .84, 45, .38, .38), ("bass", 1.28, 50, .95, .38)]
        + shimmer(1.36, [86, 90, 93, 98], 13),
    "time-nearly-up": [("lead", i * .19, 86 if i % 2 == 0 else 81, .05, .55) for i in range(4)] + [
        ("lead", .76, 86, .3, .6), ("lead", .76, 82, .3, .35), ("bass", .76, 55, .3, .34)],

    # Hide & Seek and Prop Hunt. The tick and the start are the two halves of the event start.
    "countdown-tick": [("lead", 0, 76, .09, .6)],
    "round-start": [("lead", 0, 81, .1, .65), ("lead", .12, 85, .1, .65), ("lead", .24, 88, .6, .65),
        ("lead", .24, 85, .6, .35), ("bass", 0, 45, .2, .4), ("bass", .24, 57, .6, .38)]
        + shimmer(.28, [81, 85, 88, 93], 8),
    # A drum roll, then a call: everyone hears which side they are on.
    "new-round": [("bass", t, 45, .08, .4) for t in (0, .1, .2, .3)] + [
        ("lead", .42, 73, .12, .6), ("lead", .56, 78, .12, .6), ("lead", .7, 81, .45, .65),
        ("lead", .7, 78, .45, .35), ("bass", .7, 50, .45, .38)] + shimmer(.76, [85, 90, 93], 6),
    # Quick footsteps running away.
    "hiding-start": run(0, .09, [81, 76, 83, 78, 85, 80], .05, .6) + [
        ("lead", .58, 88, .35, .55), ("lead", .58, 80, .35, .35), ("bass", 0, 52, .45, .3), ("bass", .58, 45, .35, .36)],
    # Two questions and a little light.
    "hint": [("lead", 0, 78, .1, .55), ("lead", .13, 85, .16, .6), ("lead", .36, 83, .1, .55), ("lead", .49, 90, .4, .6),
        ("bass", 0, 54, .28, .28), ("bass", .36, 57, .5, .28)] + shimmer(.54, [90, 93, 97], 6),
    "found": [("lead", 0, 85, .06, .6), ("lead", .08, 81, .06, .6), ("lead", .18, 90, .32, .65),
        ("lead", .18, 85, .32, .4), ("bass", .18, 54, .32, .34)],
    # A small tumble down, more cheeky than sad.
    "you-were-found": run(0, .1, [76, 75, 74, 73], .085, .6) + [
        ("lead", .42, 69, .1, .55), ("lead", .56, 64, .4, .55), ("bass", 0, 57, .36, .34), ("bass", .56, 45, .4, .4)],
    "wrong-guess": [("lead", 0, 70, .09, .6), ("lead", .13, 64, .2, .6), ("bass", 0, 58, .09, .16), ("bass", .13, 52, .2, .16)],
    # A heartbeat under a rising question.
    "last-hider": [("bass", t, 45, .1, .38) for t in (0, .15, .5, .65)] + [
        ("lead", 0, 69, .09, .5), ("lead", .15, 72, .09, .5), ("lead", .5, 75, .09, .55), ("lead", .65, 81, .5, .65)],
    "round-over": run(0, .13, [85, 83, 81, 76], .11, .6) + [
        ("lead", .54, 81, .65, .6), ("lead", .54, 73, .65, .35), ("bass", 0, 50, .48, .36), ("bass", .54, 57, .65, .38)],

    # Small extras.
    "welcome-back": run(0, .17, [69, 76, 73], .15, .5) + [
        ("lead", .51, 81, .55, .55), ("lead", .51, 76, .55, .35), ("bass", 0, 57, .46, .34), ("bass", .51, 50, .3, .34),
        ("bass", .82, 57, .3, .34)],
    "cheer": run(0, .055, [81, 85, 88], .05, .6) + run(.2, .055, [85, 88], .05, .6) + [
        ("lead", .31, 93, .24, .6), ("lead", .31, 88, .24, .4)],
    "needed-item": run(0, .05, [81, 85, 88], .045, .5) + [("lead", .15, 93, .12, .5), ("lead", .29, 90, .32, .5),
        ("lead", .29, 81, .32, .4)],
}


def echo():
    """A very short room, so the notes do not sound cut off."""
    n = int(.8 * RATE)
    x = np.random.default_rng(7).standard_normal(n) * np.exp(-np.arange(n) / RATE * 13.8)
    spectrum = np.fft.rfft(x)
    f = np.fft.rfftfreq(n, 1 / RATE)
    x = np.fft.irfft(spectrum / (1 + (200 / np.maximum(f, 1)) ** 4) / (1 + (f / 6000) ** 4), n)
    x[:int(.012 * RATE)] = 0
    return x / np.sqrt((x ** 2).sum())


def render(score):
    dry = np.zeros(5 * RATE)
    for voice, start, note, length, loudness in score:
        x = {"lead": lead, "bass": bass}[voice](440 * 2 ** ((note - 69) / 12), length) * loudness
        at = int(start * RATE)
        dry[at:at + len(x)] += x
    size = 2 ** 19
    x = dry + .06 * np.fft.irfft(np.fft.rfft(dry, size) * np.fft.rfft(echo(), size), size)[:len(dry)]
    loud = np.nonzero(abs(x) > abs(x).max() * .004)[0]
    x = x[:min(loud[-1] + 1, int(MAX_SECONDS * RATE))]
    fade = int(min(.45, len(x) / RATE * .3) * RATE)
    x[-fade:] *= np.cos(np.linspace(0, np.pi / 2, fade)) ** 2
    # Same loudness for every sound, measured over its loudest 0.3 seconds.
    window = min(len(x), int(.3 * RATE))
    x *= 10 ** (-17 / 20) / np.sqrt(np.convolve(x ** 2, np.ones(window) / window, "valid").max())
    assert abs(x).max() < .9
    return x


# Heard often, so at half the loudness of the rest.
QUIETER = {"wrong-guess": .5}


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else SOUNDS
    out.mkdir(parents=True, exist_ok=True)
    for name, score in SCORES.items():
        x = render(score) * QUIETER.get(name, 1)
        with wave.open(str(out / f"soulrend-{name}.wav"), "wb") as f:
            f.setnchannels(1)
            f.setsampwidth(2)
            f.setframerate(RATE)
            f.writeframes((x * 32767).round().astype("<i2").tobytes())
        print(f"{name}: {len(x) / RATE:.2f} s, peak {abs(x).max():.2f}")


if __name__ == "__main__":
    main()

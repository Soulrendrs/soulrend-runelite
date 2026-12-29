# Soulrend bingo notification sounds

Original 8-bit sounds composed for this plugin. `scripts/make_bingo_sounds.py` holds the notes and
writes these files; no recordings or samples are used. Each is at most 3 seconds, mono, 44.1 kHz.

| Moment | File |
| --- | --- |
| A teammate adds progress | `soulrend-teammate-progress.wav` |
| You add progress | `soulrend-personal-progress.wav` |
| A tile is completed (BINGOOOOO!) | `soulrend-bingo-complete.wav` |
| A line is completed | `soulrend-line-complete.wav` |
| A mission opens | `soulrend-mission-unlocked.wav` |
| A secret tile opens | `soulrend-secret-unlocked.wav` |
| The final tile opens | `soulrend-final-unlocked.wav` |
| The team completes the whole board | `soulrend-team-bingo-complete.wav` |
| The bingo starts | `soulrend-bingo-start.wav` |
| The bingo ends | `soulrend-bingo-end.wav` |

Files keep these names; `BannerSoundService` and the JAR check refer to them.

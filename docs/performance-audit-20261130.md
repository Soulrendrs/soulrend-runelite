# Performance audit — 30 November 2026

Base: `83e2ab94614347673a59127c7bb778c1563eccaa`. No open PRs at inspection;
main CI run 46429792343 succeeded. This is a partial source and regression
audit, not real-gameplay or production performance certification.

## Confirmed duplicate work and fix

`TileTracker.poll` fetched the full native board separately for each pinned
tile. Three pins on one event therefore downloaded and parsed the same board
three times, on both periodic and live-triggered refreshes. Group pins by
event and project their progress from one fresh HTTP response. No persistent
response cache, freshness interval, scoring or evidence protocol changes.

`PinnedBoardPollingTest` uses the real API client and a canned HTTP interceptor:
three individual reads versus one grouped read; two events require two reads;
the next poll fetches again. It covers denied and failed reads, identity changes
during a response, and replacement of a pin while an old read is in flight.
These are deterministic request-count checks, not network latency measurements.

## Coverage and outstanding measurements

| Area | Inspected path / existing controls | Measurement status |
| --- | --- | --- |
| Startup, shutdown, identities | SoulrendPlugin startup/shutdown, pending task cancellation, account-scoped pins | Real repeated enable/disable and heap profile outstanding |
| Discovery / multiple events | AutomaticEvidence.sync visits every eligible event, atomic sync guard, bounded upload batch | Per-event traffic under gameplay outstanding |
| Item/pet, NPC, combat, skilling/activity | AutomaticEvidence detection/capture entry points; existing detector regression suites | Real client tick CPU/allocation profiling outstanding |
| Advanced objectives / eligibility | Existing rule snapshots, expiry, consent/generation checks retained | Many-objective gameplay outstanding |
| Evidence capture / upload | Frame callback, per-proof annotation, pending storage, same-consent checks, retry pacing | Burst screenshot encoding / disk / upload profiling outstanding |
| Sidebar / overlays / session / optimistic progress | Swing refresh timer coalescing, panel deactivation, pin projection, session reset | Pin requests optimized; EDT/frame allocation profiling outstanding |
| Notifications / all four sounds | BannerSoundService queues packaged cues off-thread and shuts down executor | Long-burst queue pressure and audio playback outstanding |
| Socket and polling | PushSocket scoped callbacks and retry backoff; 250ms invalidation coalescing | Reconnect storms / periodic overlap outstanding |
| Icons and persistence | Cached objective icons; PendingSubmissionStore lifecycle | Retained-image and disk-I/O profiling outstanding |

The single plugin scheduled executor still handles HTTP-driven pin polling and
evidence retries. Slow server reads can delay later work. The fixed-rate loop
and separate sidebar/live refresh sources warrant measured scheduling tests;
no speculative executor/concurrency rewrite is included.

## Manual verification

Build with `./gradlew clean test build`, then use the normal development client.
With three incomplete pins on one event, observe one `/board` request per pin
poll (other sidebar/completion traffic remains separate). Repeat with pins on
two events, revoked eligibility, character switch during a slow read and plugin
disable/re-enable. Confirm no stale private overlay and unchanged completion
linger/unpin behavior. Exercise idle gameplay, many objectives, simultaneous
evidence, offline/reconnect and all four cues. Record client-thread/EDT CPU,
allocation/heap, request/payload counts, queue depth and capture-to-notification
latency; compare identical workloads against the base commit.

No production deployment, real client execution or sound replacement is part
of this change. Update the tested plugin JAR only after CI passes.


## Continuation: immediate post-upload refresh

PR #86 passed both configuration/source/license checks and Java compile/unit
tests in [hosted CI](https://github.com/Soulrendrs/soulrend-runelite/actions/runs/46440955305);
merged as `2502499`. That fix grouped scheduled/live pin polling, but
`AutomaticEvidence.refreshAndRetry` still refreshed each changed pin after
a proof upload batch. Reuse the same event grouping for a selected subset:
three changed pins on one event previously required three board requests;
now one. No refresh of unrelated pins, no persistent response cache, no
change to the proof upload order, scope/consent checks or notification path.
A deterministic interceptor regression covers the old request count,
selected/duplicate/unknown tile IDs, empty batches and two events. New-head
CI and real gameplay latency/CPU profiling remain required.

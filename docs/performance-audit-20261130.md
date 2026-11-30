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


## Queue disk I/O follow-up

PR #87 passed [plugin CI](https://github.com/Soulrendrs/soulrend-runelite/actions/runs/46444620356)
and merged as `61a7893`. A further inspection found that the upload sync
called discardUnauthorized (which loads and parses the complete pending
queue) then loadAll again. Combine these two scans under the existing
store monitor, keeping expiration, filename/size validation and session
consent removal, returning the surviving snapshot in the same list order.
Uploads still independently verify identity, scope, consent/generation and
reachability before reading/uploading screenshots. The separate pre-network
expiry and consent cleanup in retryPendingSubmissions is deliberately
unchanged; it protects cleanup even when provider/network refresh fails.
A capture saved after the snapshot remains eligible for the existing
flushSoon/flushAgain scheduling and is never deleted to save time.
Disk regression asserts one scan and preserved authorized and other-device
files, revoked/expired removal and null-marker revocation. Real queue I/O
latency remains unmeasured.

Further network audit: BingoApiClient uses the canonical first-party site,
a bounded 16 MiB JSON response reader and separate read/write timeout
configuration. Completion and evidence-rule feeds have different contracts;
do not replace them with a board cache without profiling and proving scope
and notification equivalence. The single scheduled executor runs pin reads
and evidence retries; 20s read and longer upload timeouts can delay other
tasks. Fixed-rate catch-up and repeated pre-network directory cleanup need
measured offline/slow-server scenarios before scheduler changes. No
timeout, polling cadence, network target or privacy policy was changed.


## Periodic maintenance follow-up

PR #89 passed CI after integration with the screenshot privacy changes and
merged as 523a6bf. Periodic pre-network maintenance still loaded the full
queue before doing another consent scan. Reuse the existing combined scan
for a valid session, and retain an expiry-only scan for missing or changed
credentials. Configuration-triggered cleanup retains its scoped behavior.
The later upload scan remains separate because network refresh can race with
new captures and consent changes. No change to scheduling cadence, evidence
retention, screenshot privacy or retry behavior. Regression covers signed-out,
stale-session, authorized and revoked consent states and one scan per pass.


## Sidebar refresh latency

The visible sidebar had a 15-second timer but a successful read delayed the
next read by 30 seconds from completion (potentially 45 seconds between
starts). Live socket invalidations also waited behind automatic evidence
sync and pin polling on the single scheduled executor. Dispatch sidebar
invalidations independently to its existing interactive HTTP executor,
coalesce push/accepted-upload signals in a scoped 250ms EDT timer, and
retain the existing one-in-flight read and trailing invalidation handling.
Successful upload receipts now request a refresh even without live transport
or notification banners. The HTTP response, not the receipt, determines
confirmed progress. Use 15s healthy fallback and 30s live polling from
request start; preserve exponential failure cooldown and scope checks.
No background sidebar reads while closed, no new thread pool, no changes
to scoring, evidence capture, or server endpoints. Tests exercise scope,
coalescing, closing and cadence; real gameplay latency is unmeasured.


## Maintenance and JPEG I/O follow-up

Fixed-rate periodic maintenance could replay overdue 30-second ticks after
a stalled read or upload, keeping the single plugin scheduler busy. Use a
30-second fixed delay after completion instead, with unchanged initial,
capture-flush and live invalidation paths. Healthy fallback maintenance is
therefore 30 seconds plus runtime rather than 30 seconds start-to-start;
this deliberate tradeoff avoids a catch-up storm. It does not eliminate
blocking HTTP or prove real gameplay responsiveness.

The evidence JPEG encoder previously used ImageIO.createImageOutputStream,
which may allocate a disk-backed temporary stream depending on global
ImageIO settings. Use a local MemoryCacheImageOutputStream since the bytes
are already headed to a byte array. Keep compression 0.8, dimensions,
redaction, annotation, capture identity and atomic persistence unchanged.
Regression compares exact bytes against the previous encoder; no shared
ImageIO settings or screenshot quality changes. JPEG CPU/memory tradeoff,
queue wait and capture-to-ack latency still require real-client profiling.

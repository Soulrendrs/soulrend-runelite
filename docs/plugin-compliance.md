# Plugin Hub preparation — phases A–D

This change is a conservative first hardening pass, not approval. Official guidance:
- https://github.com/runelite/runelite/wiki/Plugin-Hub-Review
- https://github.com/runelite/runelite/wiki/Rejected-or-Rolled-Back-Features
- https://github.com/runelite/plugin-hub-tooling/blob/master/templateplugin/AGENTS.md

## Multi-target objective evidence (draft)
The optional npc_targets rule descriptors refine matching and labeling of the existing NPC kill observation. They do not add a detector, endpoint, data category or consent change. The existing authorized evidence path sends the actual observed NPC ID, and the website determines completion. Activity, CA and combat pool selectors require valid All/Any and Team/Solo descriptors; automatic combat children must be supported and require no unverified deathless or raid-level facts. A mixed manual/automatic combat pool may expose a single automatic child. The client never awards credit. Optional per-target progress is server-owned. Legacy single-target rules remain supported. Cross-repository CI and actual gameplay verification are pending.

## Network inventory (production)
All plugin HTTP clients derive from the injected OkHttp client. Only HTTPS soulrend.events:443 and explicitly enumerated /api/runelite/v1/ endpoints/methods plus exact public objective artwork paths are accepted; redirects are disabled. The release build has no site setting or override; the separate staging build is locked to the staging origin. No image request for public artwork includes account headers.
- Device start: random installation identifier, platform, display label, plugin version; device polling: device code; browser approval is user initiated.
- Identity, event/board/rules, completion and inbox reads: Soulrend bearer token and, where needed, selected character/event identifier; notification mutations: token and notification identifier.
- Evidence writes: bearer token, event/character, tile ID, capture UUID/time, observed objective ID, kind, source/count or CA repeat flag, JPEG game frame. Requires the automatic evidence preference.
- Rename check: bearer token and observed character.
- Public objective artwork: path and plugin version, no bearer. The consolidated website artwork branch adds bounded PNG compositions of up to four public item IDs and category fallbacks; no tile, event, team or player identifiers are included. The route remains GET-only on the exact Soulrend origin, without query strings.
- Revocation: bearer token.
- Network metadata (IP, user agent) necessarily reaches the service. No Jagex password is collected by this flow.

Inherited /api/plugin and old clan-scoped routes remain blocked in production. Roster export is retired at the caller and transport method; raw recent chat is no longer added to legacy proof metadata; observed teammate names are no longer exported in cooperative fingerprints. Local profile lookup suggestions are not an automatic roster upload.

## Consent
_Replaced on 2026-12-30, see the last section._ Connection offers explicit choices to connect with or without automatic evidence, plus cancel. The default-focused action does not enable evidence; successful authentication is required before saving a decision. Existing connected sessions without a versioned consent marker receive a sidebar review action; automatic evidence (capture and retry) is blocked until they decide, even if the old preference is true. The marker is tied to the session token fingerprint, not the token itself. Disabling the RuneLite setting stops new automatic evidence; queued images can retry on re-enable, and an already-started upload may finish. Optional legacy sharing/import toggles default off; alternative legacy capture/queue paths and backend retention still require review. PR #43 independently changes evidence display and must be reconciled.

## Second audit
Production does not load legacy cached config, poll old config, capture legacy facts/notifications/start shots, replay legacy proof queues, render legacy supporter cosmetics in game, or report vestige roll predictions. This quarantines unsupported inherited functionality; physical removal is still required before Hub submission. Automatic bingo screenshots redact chat/input/prompt and split-PM regions in a copied frame instead of hiding live game widgets. This conservative redaction also removes visible game-message text in the scroll area; verify that the remaining objective evidence is sufficient and verify widget bounds in both fixed/resizable and stretched layouts manually. The source and tests are not official approval.

## Targeted screenshot privacy follow-up
The draft screenshot change uses native chat row metadata and dynamic child bounds rather than masking the whole split-PM container. Normal game messages are preserved where the row layout is recognized; private rows, typed input and prompts are still redacted. A separate social-chat privacy setting and renewed consent cover the more permissive default. Unknown normal-chat row layouts fall back to whole-scroll-area redaction; unknown split-PM layouts, invalid bounds or unavailable client-thread state block capture rather than blacking out the viewport. Widget coordinates are clipped and scaled from RuneLite's unstretched render dimensions. Verify real frames with split PM on/off, multiline messages, fixed/resizable, stretched, GPU/117 HD, and chat overlays before releasing. The earlier audit above describes the previous implementation.

## Remaining review
Inspect every production route and backend retention/access, screenshot redaction, PvP/other-player information, dynamic objective rules, game-widget modifications, and all remaining inherited paths. Verify official bytecode checks and live manual client behavior; this source scanner is deliberately incomplete. Do not claim compliance certification or submit until these and asset licensing are resolved.

## Phases E–G: 2026-11-26 follow-up

Baseline main: `252e1fbcfc6582c92b7b4ebb2c81b92f14aadb51`. Its post-merge CI passed (run 45794364961).
Current RuneLite rejected-feature list was updated 2026-11-23. See the references above and
https://github.com/runelite/plugin-hub/blob/master/README.md.

### E: inherited paths and dynamic rules
Production now skips legacy player spawn, hitsplat, death, interaction and player-loot
handlers, nearby/clan/friends lookup suggestions, in-game profile menu additions, and
starting-shot routing. Instance membership names are no longer collected by the tick path
on the canonical site. This is further quarantine, not physical removal of the imported
code. Generic own loot observations remain passive. Wave 1 subsequently retired PvP loot,
including explicitly selected historical rules, and removed named opponent tracking.
The ordinary combined drop rule matches NPC/reward-window drops only. Fixed loot/skill source sets, positive item IDs and nonnegative CA IDs
are checked in the client. A server rule is a selector over locally observed events, not
executable code; no attack, movement, prayer or menu automation is intended.
RuneLite's prohibition on unrestricted ID-based plugins warrants explicit reviewer
confirmation of the catalog-selected bingo objective model. No claim of preapproval.

### F: packaging and assets
The standard Hub build replaces this project's Gradle scripts. Put the original BSD notice
in the resources tree itself and keep the development JAR equality check. The new CI
bytecode/resource check examines every packaged class, including dormant code, for a
conservative list of forbidden references; it is not RuneLite's official checker.
No additional production runtime dependencies are declared in the repository Gradle file;
Lombok is compile-time, JUnit and jshell are tests. The actual Hub build remains unverified.

**Sounds (2026-12-29):** the earlier recordings were replaced. All 27 bundled sounds (most of them added 2026-12-30, three 2026-12-31) are original
work, composed by `scripts/make_bingo_sounds.py` without samples or recordings.

### G: backend and real client verification
Reviewed website `bingo/runelite_auth.py`, `bingo/runelite_evidence.py` and objective
matrix on main. Device bearer tokens are hashed in storage with expiry and revocation;
the evidence endpoint authenticates the session, limits requests and validates allowed
sources. This is not a full backend privacy/authorization audit.
Still required: trace screenshot storage/serving, retention/deletion and backups; verify
all guest/member/team/staff access boundaries; verify account unlink/revoke and queued
evidence behavior in a real client; test fixed/resizable/stretched screenshot redaction,
no-chat leakage, offline retries, own/team-only sidebar and Wilderness/PvP loot.
Verify actual Hub packager output (including BSD notice), native consent prompt and
official reviewer feedback. Do not equate passing repository CI with Hub approval.

## Wave 1 transport follow-up
All nine v1 HTTP path patterns match Django's URL configuration; redirects are disabled. The inherited push ticket fetch and WebSocket handshake are explicitly disabled on the canonical site, and production never schedules a legacy push scope. The active v1 board/evidence/notification polling is unchanged. Legacy development-only transport remains quarantined. Official Hub packaging and manual client/privacy verification remain outstanding.


## Offline release audit — 2026-11-28

Rechecked the official rejected-feature list (revision dated 2026-11-23),
Plugin Hub review guidance, Jagex macro/client rules and the Hub template
guidance. The source audit found unused HeaderButton (in-game collection-log/
clan header controls) and ChatFlairTooltip (supporter chat hover) classes;
remove these rather than ship dormant interface modifications. Ordinary
sidebar controls and post-completion overlays are retained. The packaged
constant-pool guard also rejects restricted script/world-hop APIs, direct
client variable writes, widget construction/listeners, unchecked Filepath,
direct socket/HTTP server classes, and development scenario packages.
This is a conservative project guard, not the Hub's verifier. Existing
development-only scenario code is not part of the production plugin; never
run simulated game content or synthetic game inputs on live accounts.
Pure parser and transport tests use synthetic messages without live play.

The canonical network boundary and consent flow remain unchanged. Combat
facts represent completed personal runs, not attack predictions, party
tracking or inferred deathless/raid-level facts. Activity upload readiness
remains hard-off. ID-based selectors, screenshot uploads and external
network access still require explicit Hub reviewer consideration. No
official packaging or review acceptance is implied. Owner reports audio
rights are covered; source/permission records remain an owner-controlled
publication prerequisite rather than a code change.

### Real-client acceptance (after the game returns)

Use a disposable test event and explicitly authorized pilot configuration,
not a live competition. Do not flip the global gates simply to exercise
the test; use an isolated instance and development build of the exact
reviewed revisions. Do not paste credentials, tokens or unredacted chat
into reports. For each check record objective, character/account type,
client revision, fixed/resizable/stretched mode, expected and actual
delta, and a redacted screenshot if appropriate.

- Login, accidental browser closure/reopen, deny/accept screenshot consent,
  disable/re-enable, account switch and sign-out/revocation; verify no
  evidence before consent and no cross-session retry.
- Confirm NPC and reward-window drops, multi-item set/quantity/GP rules,
  noted and unnoted normalization and frozen server prices; reject an
  already counted contribution and verify the exact correction.
- Vorkath, Zulrah, normal/corrupted Gauntlet, CoX normal/challenge,
  ToB normal/hard, ToA normal/expert: only genuine post-clear signals;
  repeated messages, stale counter, missing timing and aborted runs do not
  credit. Deathless and raid-level requirements remain manual unless a
  separately reviewed reliable detector exists.
- Hallowed Sepulchre floors 1–5 and Grand Hallowed Coffin, hunter rumours,
  Guardians of the Rift, advanced Colossal Wyrm and bird egg offerings:
  establish a baseline; verify an actual new completion, then duplicate,
  reconnect, counter query and historical message negatives. Do not
  credit an ambiguous counter query. Leave unsupported activities disabled.
  Foundry and Tithe quantities are manual unless independently verified.
- Two teammates and a second team: contributor minima, solo versus team,
  secret/final unlock, hidden objectives, correction, offline retry and
  no other-team sidebar or private contribution leaks.
- Inspect screenshots in fixed/resizable/stretched layouts for chat,
  private messages, input and prompts, and verify objective evidence
  remains legible. Check notifications, progress/bingo sound and ordering.
- Record failures by detector; keep unverified detectors unavailable.
  Only the owner can authorize rollout after these checks, and only
  RuneLite reviewers can approve a Hub submission.

## Wave 5 — initial physical cleanup (2026-11-29)

Wave 4A and 4B were merged in website PRs #430/#429/#431 and plugin PRs #83/#82. The native authenticated WebSocket invalidation path is distinct from retired Anvil transport. Starting-location map markers, hint arrows and Shortest Path messaging have been removed; the existing baseline/session logic is retained pending the full dependency review. Legacy supporter synchronization and its specific tests are removed. Remaining inherited formatter helpers still need dependency cleanup. Remaining legacy frame callers use copied-frame masking rather than live chat-widget writes. This is not a guarantee of complete masking: fixed, resizable, stretched, private messages, prompt changes and frame/layout races require live acceptance.

Current references: https://secure.runescape.com/m=news/third-party-client-guidelines?oldschool=1 ; https://legal.jagex.com/docs/rules/macro-and-client-features-not-permitted ; https://github.com/runelite/runelite/wiki/Rejected-or-Rolled-Back-Features ; https://github.com/runelite/runelite/wiki/Plugin-Hub-Review ; https://github.com/runelite/plugin-hub/blob/master/README.md . Passive completed-event observations must not predict attacks, automate input, collect other-player data or modify core game UI. Network access, configurable objective selectors and evidence handling require reviewer assessment. The owner confirms redistribution rights for all four existing WAV files; preserve them unchanged. Retain authorization records for any reviewer request. This supersedes the earlier unresolved owner-confirmation status, not official reviewer approval.

Outstanding: physical cleanup of remaining dormant endpoints, settings, fixtures and assets; account/queue revocation and retention review; live WebSocket and detector acceptance; official Hub packager/verifier. No submission without owner authorization.

### Wave 5 — bundled audio and seasonal cleanup

Removed the custom WAV picker, disk scanning, migration, selection and playback, plus the separate seasonal announcement screenshot sender, its endpoint client and dedicated settings/UI. Existing imported user files are not automatically deleted. Only the four packaged cues are used, with the same category switches, master volume and victory attenuation. Separate-save world isolation is retained; removing seasonal sharing does not authorize seasonal data to count towards main-game objectives.

### Wave 5 — gameplay and dynamic-rule retirement

Removed LMS placement inference, diary completion tracking and bulk profile progress synchronization (including server-selected combat-task varps), Grand Exchange offer monitoring, cross-plugin announcements, and server-provided chat regex overrides/cache. Bundled patterns and samples remain for supported evidence. Account linking, observed character identity, fixed combat-task detection and server-authoritative scoring are independent of the removed profile endpoint. Separate-save and unsupported player-loot exclusion remain. Collection-log-derived item-name fallback still needs focused review before removing non-objective announcements; do not delete item/pet parsers merely because their source line mentions a collection log.

### Wave 5 — arbitrary counter and collection-log announcement removal

Deleted the unused Anvil server-configured varbit/varp reader and its config field. The first-party activity parser, fixed activity IDs, baseline and epoch protections remain unchanged; unverified activities remain manual until gameplay verification. Removed collection-log totals, general slot announcements, standalone collection-log scoring/feed events, and the old notification-setting nudge. A local unlock message can still identify an already-observed pet or a tracked item acquisition, with existing loot deduplication. No full collection-log sync or raw message upload is introduced.

### Wave 5 — native live transport only

Removed the legacy ticket endpoint, externally supplied WebSocket URL, board/team/feed payload handling and pushed configuration merge. The sole socket uses the canonical first-party `/api/runelite/v1/live` endpoint with existing bearer and character authorization. Only exact hello and invalidate messages are accepted after validating the current connection. HTTP reads remain authoritative. Retry backoff, stale-socket rejection and scope-change closure remain. Legacy HTTP client code is a separate cleanup target.

### Wave 5A — starting-location proof retirement

Removed the inherited starting-location screenshot capture, automatic capture trigger, position/session checklist, server configuration, UI card and overlay, upload endpoint and special retry exception. Native evidence capture and retry handling remain independent. The existing login-transition refresh for pinned objectives remains; no change to native pre-event WOM baseline verification. General HTTP submission-error tests are retained separately. The source guard rejects reintroduction of the retired starting-location implementation.

### Wave 5A — supporter cosmetics retirement

Removed inherited supporter name styles, tier and tenure art, chat-widget formatting code, feed name gradients, wire boost fields and the stale supporter cache key. The account label is plain; team labels remain. The client window focus gate for ordinary animated artwork is retained separately from cosmetic name animation. Local objective chat parsing and first-party notification rendering are unaffected. Source guards prevent reintroduction.

### Wave 5A — clan metadata and guest presence retirement

Removed periodic reads and uploads of in-game clan rank/title/join-date and guest channel presence, their configuration-change hooks, retired roster API types, and network methods. This does not remove Soulrend account identity, event/team membership, or native evidence. The retained local notification palette has no supporter gradient renderer.

### Wave 5A — chat relay and feed retirement

Deleted the inherited chat-feed list renderer, its remote row/lock/reaction handlers, feed tab, chatbox relay and rate limiter, and feed configuration. Native event highlights and the Soulrend notification inbox are distinct and retained. Local game-message parsing and local status notifications remain.

### Wave 5A — server-driven panel retirement

Removed the old JSON view renderer, lookup and name-list collection, server-defined UI action endpoints, clan selector and their fixtures/tests. The sidebar now uses its native bingo event/board read path, retains the item and skill managers directly, retains its notification inbox and bundled sound controls, and refreshes on the native invalidation path with periodic HTTP fallback.

Native boss-name normalization retains the exact punctuation-folding behavior without the obsolete alias-search class. Public objective artwork now uses a dedicated allowlisted still-image loader with the existing size limits and cache; no legacy media endpoint, auth headers, motion handling or client window listener is retained.

### Wave 5A — legacy identity auxiliaries and pinned progress

Removed inherited guest registration, remote admin checks, login brief/chat appearance and notification preference migration. A local identity-stamped latch replaces the guest-registration latch; character stamping, native verification and evidence synchronization remain. Pinned objectives read only the native authenticated team board, with no legacy rival-team endpoint or separate ETag cache.

### Wave 5A — legacy config polling and disk cache retirement

Deleted the old config/rules/capability HTTP reads, legacy conditional GET cache and persisted response cache. The native evidence synchronizer, pinned-board reads and sidebar HTTP fallback retain their existing independent polling paths; native token and character transitions are not driven by legacy config. Removed obsolete HTTP/cache tests, retaining the native request tests and unrelated disk persistence tests. Existing on-disk cache files are no longer read; cleanup of historical data is a separate retention task.

### Wave 5A — inherited facts/proof transport retirement

Removed inherited facts submission, split credit/proof uploads, dual-frame capture, fact batch queues and retry loop, cooperation wire payload, and fact replay from the legacy stash. Native AutomaticEvidence retains its capture, persistent queue, stable capture IDs, upload retries and server-side eligibility checks. Manual proof remains on the website. Local acquisition parsers and native evidence frame redaction remain independent. Legacy pending-file compatibility is still present and must not be confused with native replay.

The generic legacy screenshot upload endpoint has also been deleted; native evidence uploads use only the scoped v1 event evidence route. The retired announcement-versus-proof regression referenced the deleted transport; native consent and evidence transport tests remain.

### Wave 5A — local account controls and Discord announcement retirement

Removed the unsupported release/resume/dispute endpoint, Discord announcement transport and its persisted retry queue, announcement screenshots, rare-drop/level/CA/quest/trade announcements and settings. Pause/resume now accurately describe a device-local choice; website ownership changes remain website-side. Explicit canonical device revocation remains available while tracking is paused. Native event evidence, board notifications, character verification, local acquisition parsing and session observations are not replaced by these retired announcement paths. Historical announcement files are no longer loaded; retention cleanup remains separate.

### Wave 5A — legacy stats, counters and moments retirement

Deleted inherited absolute stats pushes, cosmetic recap counters and highlight-feed pushes, their queues, persisted stash and obsolete announcement scenarios. Native session observations remain in SessionGains; automatic evidence and native board highlights remain separate. The locally observed pet naming and acquisition parsers remain, without the old highlight queue. No inherited HTTP endpoint remains in BingoApiClient. Legacy local rule/config projections and pending-file compatibility still require a final reachability audit before integration.

### Wave 5A — native pending-file isolation and retired importer

The pending queue no longer converts historical facts or manual proof records into upload objects. Native metadata is accepted only with a canonical capture UUID, character, session fingerprint, event/tile and matching image/metadata basename. Queue limits and retry selection are scoped to the current character as well as its device session. Recognizable expired native/legacy pairs are pruned by their own filename (never another filename taken from JSON); recent legacy images are left for manual recovery. Unknown/malformed files and orphan-only images are not deleted by this change. The retired one-shot Anvil importer is removed and guarded against reintroduction; upstream BSD notices remain. No new acquisition evidence types are introduced.

Removed the unused bundled announcement allowlist and quest-tier text, its startup loader, and obsolete announcement-only dedup state. The native banner artwork and four audio cues remain. Removed the old facts-conversion test; native queue isolation tests replace that behavior.

## Wave 5A — single-clan cleanup (2026-11-30)

The inherited clan selector, stored clan choice, server-resolved clan projection and `/c/<slug>` URL builders have been physically removed. The native event selector and character identity remain distinct and unchanged. The source guard rejects reintroduction of the retired routing identifiers. The raw-chat proof buffer declaration was unused and has been removed; local gameplay-message parsers remain where needed for detection. This is not a claim that all historical data on disk has been deleted.

Remaining dependency blocker: the retired `RuleEngine`/config projection has no production table refresh; chat-attributed drops, guaranteed completion awards, pet naming and duplicate inference still reference it. The native `AutomaticEvidence.drop` consumes reviewed NPC, reward-window and pickpocket signals and must not accept a synthetic NPC classification for unsupported or inferred acquisitions. Preserve the helpers until native coverage and cross-signal deduplication are reviewed, with manual proof for ambiguous acquisitions. Also verify the native NPC item fallback: its session-wide server-loot flag may suppress a later client-only drop; NPC kill evidence has a separate correlation mechanism. Do not conflate these two paths. Remaining legacy projection, local data retention and real-client validation require follow-up before final integration.

All bundled WAVs are original work (see `scripts/make_bingo_sounds.py`). Passing project CI does not constitute Plugin Hub approval.

## Wave 5A — native NPC items and retired raid roster (2026-11-30)

Removed the dormant player-spawn/scene roster and inferred party-death bookkeeping. Aggregate raid party-size reads remain local; automatic deathless completion is not authorized by the native contract. The native supported completion parser remains unchanged.

Native NPC item observations now pair server and client signals one-for-one by NPC ID within two ticks instead of using the session-wide flag. Server observations win; independent same-tick server kills remain independent. Delayed client-only observations retain the original timestamp and rule snapshot and are dropped if the authorization snapshot changes. Queue resets cover character/logout/hop, token and evidence consent changes, and pause. Pairing by NPC ID is conservative: ambiguous same-NPC events can be suppressed, and delayed proof framing requires live acceptance. No new loot-source classification is introduced. Unsupported pet, guaranteed award and chat-only acquisitions still require a separately reviewed native contract or manual proof. No release approval implied.


## Wave 5C — native evidence privacy (2026-11-30)

Wave 5A #84 merged at 3d2168d; website Wave 5B #432/#435 merged at fa0db21.
The [website handoff](https://github.com/Soulrendrs/soulrend-bingos/blob/main/docs/wave5b-security-privacy.md)
remains the authority for backend and proxy verification. The official rejected-feature list
was updated 2026-11-29; refer to its current revision and Plugin Hub review guidance.

- Native automatic queue metadata and image reads/writes are individually bounded
  (256 KiB and 16 MiB). Exact native capture filenames, including incomplete
  temporary writes, expire after seven days by modification time, even when
  automatic evidence is disabled. Recent partial writes are not deleted on
  sight; recognizable expired historical pairs are still pruned. Unknown
  historical/manual files are not deleted.
- Consent now includes a random generation scoped to a device token fingerprint.
  Explicit privacy choices and disabling evidence rotate this generation.
  Old queue records cannot be retried after rotation, including after restart;
  matching stale queue records are removed on the worker. Token changes schedule
  scoped removal of the old session. An already-transmitted HTTP request may
  complete; local deletion is best effort, not secure erasure, and server proofs
  remain governed by the website.
- Capture and retry check the current generation and character. A capture
  finishing storage after consent changes is discarded. Upload responses
  401/403/429 and server failures stop the batch and impose a one-minute upload
  cooldown; I/O failures impose thirty seconds. Permanent 400/404/413 responses
  retain the existing removal semantics.
- All four owner-authorized WAV resources remain unchanged. No production
  deployment or Hub submission is authorized by this work.

Remaining before submission: actual Hub packager/checker output; live redaction,
consent and device-switch tests; OS protection and aggregate disk quota; pending
network cancellation/authorization race tests; remaining legacy rule/config
projection and pet/guaranteed-award/chat-only acquisition coverage; proxy/cache
verification and owner retention decisions. Unverified detectors remain manual.

### Wave 5C — transport and diagnostic bounds

Bound decompressed HTTP JSON responses to 16 MiB and reject WebSocket messages above 256 characters before JSON parsing (the transport itself may already have buffered a message). Ignore replaced sockets before parsing. Publish token and API URL changes across threads. Remove character names and exception message/stack detail from routine plugin diagnostics. These limits are defensive local guards, not server rate limits or proof of instantaneous cancellation.

The global native pending queue is now bounded to 200 native files and 256 MiB; existing files are not evicted to admit new evidence. Owner decisions about server retention and OS-level storage protections remain separate.

### Wave 5C — remove unused legacy presentation and capture paths

Removed the inherited config-driven date/team verification overlay and its setting, dormant mission/ladder alerts and the unused legacy frame callback and overlay-hiding flag. Native movable objective overlays, queued evidence indicators, copy-only screenshot redaction, completion notifications and all four audio resources remain. No supported native evidence path used the removed callback.

### Wave 5C — character boundaries and conservative screenshot failure

Evidence snapshots and in-flight callbacks now also carry an in-memory invalidation generation, independent of durable consent. Logout, hopping, connection loss and explicit account pause invalidate old callbacks. Retry authorization requires a logged-in character. Local character opt-out prunes only native queue entries matching its device fingerprint and character, including when a previously opted-out character is recognized again. Already transmitted requests cannot be recalled, and local removal is best effort. Missing primary chat widget information and fully off-canvas redaction bounds now suppress automatic capture instead of treating an unrecognized layout as safe. Live client layout testing remains required; manual website proof remains available.

### Wave 5C — retire the local Anvil scoring engine

Removed the unreachable RuleEngine, its synthetic acquisition credits, parallel kill/value/gain/CA/timed projections, legacy completion notification path, and the unused chest/bag reconciliation path. The native AutomaticEvidence rules and per-NPC correlation are unchanged; local session XP/KC/activity observations and native completion/pin notifications remain. Passive pet name observation and acquisition parser fixtures remain; chat-only drops, guaranteed award items, inferred duplicates and unverified chest gains are manual-proof cases, not synthetic NPC loot. Deleted tests specific to the retired wire facts and rule engine; native objective, multi-event, evidence, completion and transport tests remain. This is not a new detector or automatic-coverage claim.


### Wave 5C — remove legacy configuration and finalize native boundaries

The old config projection, legacy sidebar and tracker adapters, inferred drop-source and duplicate classifiers, local level rules and unused activity/chat/PB/raid/clipboard helpers have been removed. Passive local pet acquisition observation remains scoped to the logged-in character with a six-second expiry; it does not submit evidence. No historical synthetic acquisition credit is restored. The native evidence and authenticated board contracts remain authoritative. Both delayed NPC item and kill observations retain their original authorized snapshot and capture time; a changed snapshot drops the fallback. The per-signal correlation lists are bounded. Source and packaged class guards reject the retired classes.

### Release acceptance checklist (supersedes earlier outstanding cleanup notes)

- Project CI: verify the exact final commit's Java 11 compile, unit tests, source isolation, license, packaged bytecode and exact resource checks. Keep all four owner-authorized WAVs and upstream license.
- Supported native observations: NPC loot and kills, supported reward-window items, capability-gated gathering/CA/combat, with website XP/KC verification. Unsupported or ambiguous acquisitions, deathless and unverified activity uploads remain manual. No additional detector is enabled by this cleanup.
- Real RuneLite: verify device pairing, opt-in and disabled evidence, logout/hop, character and token changes, pause, consent withdrawal, normal/resizable/scaled chat and private-message redaction, server/client NPC correlation, completion sound settings, multiple event boards and reconnection/polling fallback. Inspect actual stored and received screenshots and timestamps.
- Website/proxy: complete the linked Wave 5B acceptance checklist, including authenticated WebSocket, cache isolation, TLS and request/log configuration. Confirm server proof and historical local-file retention policy; do not infer secure erasure from local deletion.
- Official review: consult the current [Plugin Hub instructions](https://github.com/runelite/plugin-hub) and [rejected feature list](https://github.com/runelite/runelite/wiki/Rejected-or-Rolled-Back-Features). Run the official packager/verifier, address any findings and submit the exact reviewed immutable revision only with owner authorization. Project guard results are not official RuneLite or Jagex approval.

No production deployment or Hub submission is part of this integration.

## Rules audit follow-up (2026-12-27)

Read in full: Jagex's third-party client guidelines, Jagex's macro and client features page, and RuneLite's rejected-feature list. No Jagex rule was found broken.

- Removed `System.getenv`, which RuneLite forbids, and the site picker. Both project guards now reject `System.getenv`.
- Owner decision: the chatbox stays visible in screenshots, and private messages shown with split private chat are always hidden: like the Hub plugin Dink, the plugin hides that widget for the captured frame and then restores it, after at most about a second if no frame arrives. Blacking out remains only as a fallback if the game shows them again before the frame is drawn. There is no setting to hide the chatbox. This replaces the always-on masking of chatbox private rows, input and prompts described above. A saved value of the removed hiding option is cleared, and screenshot consent is asked again because more of the chatbox is visible.
- The four settings that send evidence or live totals start their warning with RuneLite's required sentence.
- Removed unused raid party size and raid level reads, the launcher name and world headers, and the account hash header. The account hash stays local.

Open: a real-client check of split private message masking, the official Hub packager, and reviewer questions on website-selected item/NPC IDs and the live XP/KC preview.

### Independent pool collaboration (website #483 / plugin #101)

The sidebar and pinned objective overlay consume optional server-owned `collaboration.mode=independent_units`, `contribution_unit` and viewer-only `personal_useful_units`. The contribution unit is restricted to the existing unit allowlist (including tasks). Credited units are not a binary requirement count. The client never computes the authoritative allocation, submits a score, changes detection rules or shows hidden/locked contribution information. Older website payloads retain the existing rendering. Compile, Swing regression, website contract and real-game verification remain required before merging the draft.

## Submission audit fixes (2026-12-28)

- The multi-target branch is merged: combat achievement, combat clear and activity pools are matched against the website's lists, with one capture ID per completed task.
- Picture paths may carry the website's 12-digit file hash.
- The warnings for the second screenshot and for likely duplicates say that the chatbox is visible.
- Unused methods, fields and legacy chat counters were removed, including connection warnings that nothing called.
- The README links to the public privacy page. That page must be live before the plugin is submitted.

## All four events in the first release (2026-12-28)

Owner decision: the first Plugin Hub version holds bingo, Lower the Better, Hide & Seek and Prop Hunt.

- The release build now has the same sidebar and events as the staging build. Only the website address and the storage names differ. The website decides which events are open.
- Prop Hunt no longer moves a disguised player's menu options down. Jagex lists "reorders or removes player-based options" as not allowed. The menu is only read: the game already keeps "Walk here" as the left click on another player outside PvP.
- The Hide & Seek picture (2027-01-01) is the player's own screen, taken on a button press and sent after a preview and a second press. Chat, minimap and side panel are cut off and other players are not drawn in that frame. The online check sends yes or no about the player themselves, never a position.
- Reviewer questions to expect: Prop Hunt hides players and their minimap dots and draws objects (RuneLite refuses plugins that "significantly alter in-game content"; the Hub plugin Prop Hunt does the same), Lower the Better sends the player's own items per tick during an attempt and, when the player picks **Start with killcam**, a 3D film of their own fight after the kill (never other players, `KillcamRecorder`; the setting **Killcam with bingo proofs** does the same for a kill or drop that counts, off by default), and finds name other players who signed up for the round.

Still open: a real-client check of all four events.

## No popup when connecting (2026-12-30)

Owner decision: connecting asks nothing, and **Send bingo screenshots** (`automaticEvidence`) is on by default.

- RuneLite's wiki page "Information about the Plugin Hub" asks for a warning "either on the plugin, or on the configuration option". Ours is on both: the `warning=` line of the Hub file, shown before installing, and the setting itself. The Hub file must name the screenshots and the visible chatbox.
- RuneLite's plugin template says that a setting that sends data to a third party is off by default. Plugins on the Hub with screenshots on by default and an install warning exist (ForgeBingo, Sixth Degree), but a reviewer can still ask for off by default. Then change the default in `SoulrendConfig` only.
- Everything on top of it (second screenshot, live XP and KC, duplicate pets, killcam) stays off by default with its own warning. (Killcams changed later, see below.)
- `EvidenceConsent` no longer holds an answer. Its marker ties queued screenshots to the connection and to the last time the setting was switched off.
- Someone who chose **Disable screenshots** on their current connection stays off. Any other saved "off" came from never answering or from signing out, and is switched on once (`migrateSettings`).

## Lower the Better records by itself (2026-12-30)

Owner decision: no start button, no questions before an attempt, and its killcam is on by default.

- During an event the player signed up for, an attempt starts with their own first hit on the event's boss. Without such an event nothing is read or sent; the plugin only asks the website now and then whether there is one.
- Both settings (`recordAttempts`, `killcams`) carry the third-party warning, and the `warning=` line of the Hub file must name automatic attempts and their killcams. If a reviewer wants them off by default, change the defaults in `SoulrendConfig` only.
- The bingo killcam is on by default too, by the owner's decision of 2026-12-31. Since the same day one setting, **Killcams** (`killcams`), covers both kinds, with its own warning. The bingo one does nothing without **Send bingo screenshots**, and the `warning=` line must name it.
- Since 2026-12-31 a film also holds the camera, the open tab of the side panel and, with **Mouse in killcams** (`killcamMouse`, on by default by the owner's decision of 2026-12-31, own warning and off switch), the mouse and clicks (`KillcamScreen`). Only during the fight and inside the game window; not over the chatbox, minimap or bank PIN, and never the keyboard. Only read, never moved or clicked, and nothing of it is shown in game. No Jagex or RuneLite rule against it was found; the Hub plugin HC Kill Cam 2.0 records the cursor, clicks and tabs too. The `warning=` line must name it.
- A film also holds effects that the game draws on the ground within 14 tiles (falling rocks, pools). They belong to nobody and no player is named or drawn, but in a group fight one can land where another player stands.
- Help from others: the plugin sends only how much damage other players did to the boss. Never a name, gear or place: RuneLite rejects plugins that "crowdsource" data about other players.
- Prepot: "Eat" and "Drink" clicks on the player's own items are only read, never changed. They stay in memory for at most 20 minutes and are sent only when an attempt starts.

## Ten ideas for the best plugin (2026-12-30)

Checked against Jagex's third-party client guidelines and RuneLite's rejected features, Plugin Hub review page and template rules. This is our own reading; only the Hub review gives RuneLite's answer.

- **Board on screen, welcome back, Calm / Normal / Party, 3-2-1 and "Found!"**: show the player's own event. Nothing about a fight or an opponent.
- **Glow on needed items**: like RuneLite's Ground Items and inventory tags. The item ids come from the website's own boards, never typed in by a player. Nothing is marked on the ground while **Send bingo screenshots** is on, and the chat line only follows loot from the player's own kills. Off in the Wilderness and on PvP worlds, and never on another player's drop.
- **Kill receipt** (part of **Lower the Better kill cost**): shown after the website accepted a first or cheaper kill, with only the player's own costs.
- **Fireworks**: drawn on top, around the player's own character only, never during a fight (within ten seconds of a hit on or by the player, so it says nothing about a boss's phases). No game models or animations change.
- **Cheers**: sent only by a click, always the word "gz", only to a teammate who finished a tile. The website picks the receiver. Nothing is typed into the game's chat. The click sends the tile id (`POST events/<id>/cheer`); the receiver sees the sender's character name.
- **Not built: team colours next to names in chat.** Jagex allows it, but every plugin would need a list of other players' names and teams from our website. RuneLite's template says not to expose player information over HTTP and not to collect data about other players' names. `ChatFlairNoMessageEditTest` also keeps this plugin from editing chat messages. Ask RuneLite before building it.

## One connection for every RuneLite profile (2027-01-01)

RuneLite keeps plugin settings per profile and can pick another profile for another character, so a player with several profiles had to connect once per profile.

- The connection is also saved in the plugin's own directory (`connection/token`, `SavedConnection`). A profile without a connection takes that one; a profile with its own keeps it.
- Signing out, or a connection the website ended, also removes the saved copy. Connecting again replaces it.
- The file is plain text, like the copy in RuneLite's own profile files, and is only read and written by this plugin. Unlike a synced profile it never leaves the computer. It is sent to our website only, as before.

## Border of a hunt's area (1 January 2027)

`HuntAreaOverlay` draws the edge of the area of a Hide & Seek or Prop Hunt round in the world and on the minimap. Checked against Jagex's
third-party client guidelines and RuneLite's list of rejected features:

- It shows a rule of our own event in a town. Jagex's ban on showing where to stand is about boss fights; the ready-made areas hold none.
- It draws on top, like RuneLite's ground markers. No game object, menu, click or interface changes, and nothing stops a player from walking out.
- It reads only the player's own position, on their own computer. Nothing about it, or about other players, is sent or drawn.
- The website's ready-made areas lie outside the Wilderness (a website test checks that). Inside an instance, such as a house, nothing is drawn.

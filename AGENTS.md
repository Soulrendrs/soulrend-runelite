# Repository instructions for AI assistants

These instructions apply to all work in this repository.

## Current owner directive — One system for every event type (2026-12-28)

- Bingo, Lower the Better, Hide & Seek, Prop Hunt and later types share one system wherever that is sensible. Read [docs/EVENT_TYPES.md](docs/EVENT_TYPES.md) before adding or changing an event type: it lists the shared parts, the steps for a new type, and what stays separate and why.
- Do not build a second version of a shared part. Extend it, and keep that guide up to date in the same PR.

## Current owner directive — Unified event platform (2026-12-15)

- The companion serves Classic Bingo, Lower the Better, and all future Soulrend event types through one platform. Read the [canonical website architecture directive](https://github.com/Soulrendrs/soulrend-bingos/blob/overhaul/unified-event-platform/docs/UNIFIED_EVENT_PLATFORM.md) (website draft PR #1023) before altering event discovery, registration, eligibility, navigation, notifications or event contracts.
- Use typed event identity, the negotiated shared API and capability descriptors; do not build a parallel generic registration, navigation, notification or lifecycle system for each event type. Event-specific code owns only its mechanics and presentation/evidence adapters.
- Preserve legacy Bingo contracts, consent and privacy, server-authoritative verification, and Lower the Better capture/ranking gates. The production Bingo on 18 December still needs no plugin. No production QA or production deployment; coordinate with the website integration branch and do not add a third event type until the shared foundation is verified.
- One website identity and its linked characters serve all event types. Canonical event keys are namespace-scoped, not separate accounts. V1 accepts legacy type/id-only payloads; when event_key is supplied it must agree exactly with the known namespace mapping and ID. Unknown types remain generic and read-only; never infer registration, board or capture authorization from a canonical key. Future v1 types must use the same namespace and wire alias, unless a subsequent negotiated contract explicitly defines another mapping.
- Keep this pointer aligned with the canonical document when the staging PR is integrated. Verify the actual branch heads and test results, not just handoff claims.
## Current owner directive — No production deploys without asking (2026-12-14)

- Do not deploy to production, or run `deploy-production`, unless the owner explicitly asks for it in that moment. Earlier approvals, merges or green CI are not a request to deploy. Staging deploys (`deploy-staging`) are fine.

## Current owner directive — RuneLite work resumed, staging-first (2026-12-12)

- The owner has resumed RuneLite plugin development. This supersedes the "RuneLite will not be used" pause in the 2026-12-03 directive below; the website-first priority for the 2026-12-18 event still applies to website work.
- All authenticated plugin testing (sign-in, boards, evidence, gameplay) happens against staging: https://staging.soulrend.events with seeded test accounts. Use the isolated staging build (`./gradlew -PstagingBuild runClient`); the release build has no site picker and only talks to production. Production stays off-limits per the production access boundary below.
- Do not build certificate workarounds into the plugin; staging must serve a publicly trusted certificate.
- CI: GitHub-hosted minutes are nearly used up. Build and test locally (`./gradlew test`) before pushing, keep PRs draft while iterating and batch small changes.

## Current owner directive — Production access boundary (2026-12-04)

- Production (soulrend.events) is for real users, not QA. ChatGPT, Codex, other agents and automated QA must not log in, reuse authenticated sessions, access production account or proof data, create test events, submit evidence, perform gameplay, or otherwise mutate production through the website or plugin API.
- Do not restore or bypass the retired production QA workflow. Use isolated local/CI environments and synthetic fixtures for testing. When a separate staging server is available, all authenticated integration/browser/gameplay testing belongs there, with separate credentials and data.
- Only unauthenticated, non-mutating availability/health checks are allowed against the public production site. Existing owner-authorized deployment safeguards and the current RuneLite development pause remain in force. Do not repair or reuse retired production QA accounts or fixtures.
- This directive overrides conflicting older handoffs, automation prompts and acceptance checklists.

## Current owner directive — Website-first production test (2026-12-03)

- The immediate goal is a production-ready Classic Bingo **website** for the planned production bingo test before the confirmed event start: **Friday, 2026-12-18 at 12:00 Europe/Amsterdam (11:00 UTC)**. Website functionality, stability, usability and release readiness take precedence over RuneLite work.
- RuneLite will not be used for the foreseeable future. Defer plugin feature development, real-client/gameplay verification, Plugin Hub submission and companion PR completion until the owner explicitly resumes that work. Preserve existing plugin code and branches; do not delete functionality.
- Website PRs must not be blocked by pending RuneLite gameplay tests, companion PRs or plugin-only acceptance. Preserve backward-compatible server contracts and existing security/privacy boundaries; isolate or gate incomplete plugin-dependent features rather than falsely claiming they work. Do not waive applicable website CI, tests, reviews or deployment safeguards.
- Make the production test usable without the plugin: prioritize manual screenshot proofs and review, accurate quantities and scoring/reversal, Team/Solo and contribution rules, board progression and visibility, mission release and claims, event/team administration, standings, permissions, browser UX, performance, and production readiness. Use existing supported server-side WOM tracking where appropriate; do not invent manual substitutes for unsupported evidence types.
- Target feature completion by 2026-12-14 and website regression, release-candidate CI, backup/rollback readiness and owner-authorized deployment verification by 2026-12-17. These are internal planning milestones, not authorization to deploy. Prioritize finishing existing Classic website PRs and resolving release-blocking bugs over expanding scope. Reserve time for integrated website regression, desktop/mobile browser verification, realistic roster/load testing and deployment/rollback readiness. Record plugin-specific unfinished work separately; do not close broader issues as fully complete if work remains.
- The owner authorizes closing or cancelling PRs unnecessary for Classic Bingo and deleting obsolete branches when safe and warranted. Check for active ownership, dependencies and unique useful work first; preserve recoverable deferred work and record the reason, head SHA and replacement or reopening path. Never delete active or unique unmerged work, close unresolved issues as fixed, cancel valid required CI, or remove supported production functionality. Prefer closing or deferring over destructive deletion; cancel only obsolete/unneeded workflows when safe.
- This newer directive overrides conflicting older handoffs, PR checklists, automation prompts and the RuneLite-related release gates below. Classic-only scope and owner-only production deployment authorization remain in force. Do not automatically resume RuneLite or other bingo modes when the three-week target passes.

## Current owner directive — Classic Bingo only (2026-12-02)

- Until the owner explicitly expands scope, implement, fix, audit and verify only Classic Bingo (square, hexagon and reverse pyramid), including website/RuneLite compatibility and shared infrastructure necessary for Classic.
- Prioritize Classic objectives (AND/OR, Team/Solo, contribution limits), missions, proofs, scoring, moderation, progression, visibility, UI and release verification.
- Defer development and mode-specific fixes for Territory War, Conquest, Battleship, Roulette, Draft Your Board, Dungeon Crawl, Skill Tree, Boss Rush, Fog of War and Connect the Paths. Do not treat these modes as Classic release blockers.
- Preserve existing supported behavior and unfinished non-Classic changes on recoverable branches. Isolate or gate unverified non-Classic changes if needed; do not delete modes, weaken required CI or ignore regressions caused by Classic changes.
- This directive overrides conflicting older handoffs, PR acceptance lists and general backlog prompts. Track deferred work separately; do not close broader issues as fully resolved merely because Classic is complete. Production deployment requires owner authorization.

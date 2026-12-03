# Repository instructions for AI assistants

These instructions apply to all work in this repository.

## Current owner directive — Website-first production test (2026-12-03)

- The immediate goal is a production-ready Classic Bingo **website** for the planned production bingo test within three weeks (planning target: 2026-12-24; confirm the actual event date with the owner). Website functionality, stability, usability and release readiness take precedence over RuneLite work.
- RuneLite will not be used for the foreseeable future. Defer plugin feature development, real-client/gameplay verification, Plugin Hub submission and companion PR completion until the owner explicitly resumes that work. Preserve existing plugin code and branches; do not delete functionality.
- Website PRs must not be blocked by pending RuneLite gameplay tests, companion PRs or plugin-only acceptance. Preserve backward-compatible server contracts and existing security/privacy boundaries; isolate or gate incomplete plugin-dependent features rather than falsely claiming they work. Do not waive applicable website CI, tests, reviews or deployment safeguards.
- Make the production test usable without the plugin: prioritize manual screenshot proofs and review, accurate quantities and scoring/reversal, Team/Solo and contribution rules, board progression and visibility, mission release and claims, event/team administration, standings, permissions, browser UX, performance, and production readiness. Use existing supported server-side WOM tracking where appropriate; do not invent manual substitutes for unsupported evidence types.
- Prioritize finishing existing Classic website PRs and resolving release-blocking bugs over expanding scope. Reserve time for integrated website regression, desktop/mobile browser verification, realistic roster/load testing and deployment/rollback readiness. Record plugin-specific unfinished work separately; do not close broader issues as fully complete if work remains.
- This newer directive overrides conflicting older handoffs, PR checklists, automation prompts and the RuneLite-related release gates below. Classic-only scope and owner-only production deployment authorization remain in force. Do not automatically resume RuneLite or other bingo modes when the three-week target passes.

## Current owner directive — Classic Bingo only (2026-12-02)

- Until the owner explicitly expands scope, implement, fix, audit and verify only Classic Bingo (square, hexagon and reverse pyramid), including website/RuneLite compatibility and shared infrastructure necessary for Classic.
- Prioritize Classic objectives (AND/OR, Team/Solo, contribution limits), missions, proofs, scoring, moderation, progression, visibility, UI and release verification.
- Defer development and mode-specific fixes for Territory War, Conquest, Battleship, Roulette, Draft Your Board, Dungeon Crawl, Skill Tree, Boss Rush, Fog of War and Connect the Paths. Do not treat these modes as Classic release blockers.
- Preserve existing supported behavior and unfinished non-Classic changes on recoverable branches. Isolate or gate unverified non-Classic changes if needed; do not delete modes, weaken required CI or ignore regressions caused by Classic changes.
- This directive overrides conflicting older handoffs, PR acceptance lists and general backlog prompts. Track deferred work separately; do not close broader issues as fully resolved merely because Classic is complete. Production deployment requires owner authorization.

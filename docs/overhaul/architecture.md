# Companion overhaul — architecture v1 (2026-12-14)

Status: coordinator contract, not release approval. Runtime migration is incremental. Integration branch `overhaul/integration`; contracts on `overhaul/coordinator-foundation`. Feature branches must start at the pinned baseline (below), read these documents, and target integration in draft. Do not edit the existing development branches.

RuneLite baseline: `d081b7ed83e45a9a4e7ca692dac720114385fbf7` (draft/lower-the-better, PR 110).
Website development baseline: `3a38a8de19fcd391a39306965b828502d90e913b` (claude/staging-combo-ltb). Deployment SHA not independently verified. Do not deploy.

## Composition
One existing plugin and one sidebar. Existing account connection, notification inbox and transport remain shared. Event catalog -> selection by typed EventKey -> renderer registry -> event-specific details. Capture dispatch is separate from view selection: existing Bingo capture and explicitly initiated budget capture retain independent lifecycle, authorization and consent; viewing an event never enables recording. Do not replace existing boards, evidence queue, tile pins, planning, notifications, socket fallback or login flow in a single rewrite.

Java 11 (no records/sealed types); package com.soulrend.overhaul for pure contracts; keep existing com.soulrend package adapters where package-private legacy access is needed. Event identity is (type, positive numeric ID), never a bare int across types. Unknown type remains readable with safe generic title/status and no actions. Known type keys classic_bingo and lower_the_better; no inference from display name. Legacy event statuses map explicitly, not by guessing. Server authority over availability, registration, character, hidden data and capabilities. Distinguish upcoming, active, completed, cancelled, unknown; draft never exposed to members. Registration is independent from lifecycle.

Shared immutable event descriptor, registry and identity context; source adapters map existing Classic DTOs and budget pilot choices (pilot ID is not a competition ID). A legacy pilot choice is capture-specific, not sufficient to infer a full event entry. No cross-type ID fallback. Keep legacy panel available during migration and route Classic via transitional adapter. No new public network route until Session 2 contract reviewed; no direct access from renderer to transport.

Concurrency: snapshot RuneLite data on client thread; submit bounded work to existing off-thread executor; publish immutable snapshots on EDT; stale responses discarded by generation tied to site, bearer session, character and selected event. Never expose token to renderer. No I/O in painting, no Swing mutation off EDT. Existing capture abort rules, site allowlists, consent and response validation remain intact. Hide/dispose stops decorative timers; shutdown cancels owned tasks. Cache only scoped data; clear on logout, identity/server change or revoked session.

See ownership.md, api-contract.md, design-system.md and integration.md.

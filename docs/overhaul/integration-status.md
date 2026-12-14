# Integration status: 15 December 2026

This file supersedes the "current state" claims in `status.md` and the session handoffs where they
disagree. Read it together with `qa/independent-release-audit.md`. It records verified states only:
an item is "Tested" only when a test that exercises it ran and passed. A class that exists, a fixture,
or a showcase is not runtime functionality.

## Heads at the time of writing

| Repository | Branch | Head | Exact-head CI |
|---|---|---|---|
| soulrend-runelite | overhaul/integration | 77f75cb | push run 49413931199 passed |
| soulrend-runelite | overhaul/staging-isolation-ci (draft #124 into integration) | see PR | run 49415801152 passed on the first push; later pushes are listed in the PR |
| soulrend-bingos | overhaul/integration | d67813a (#1016) | push run 49412051446 passed |
| soulrend-bingos | overhaul/coordinator-website (draft #1019 into integration) | see PR | b897a9e failed Core Django (a test defect, fixed in the next commit) |

Staging (10.51.0.10, `soulrend-staging` VM) currently runs website `956e424`
(`claude/staging-combo-ltb`, owned by the Lower the Better thread). Its migrations end at
`bingo.0120_push_preferences`.

## RuneLite: merged into overhaul/integration

#114 contracts, #115 Lower the Better fail-closed presentation, #116 notifications/activity
foundation, #117 sidebar/navigation, #118 profile/settings/privacy/diagnostics, #119 independent
QA gates, #120 native visual framework, #121 staging-only build, #122 companion runtime
(default-off preview), #123 freeze candidate (budget detail, native appearance, isolated build).

## State by area

| Area | State | Evidence or gap |
|---|---|---|
| Staging-only build (`-PstagingBuild`) | Implemented, integrated, tested offline | Compile-time origin `https://staging.soulrend.events`, config group `soulrendbingo-staging`, internal name `soulrend-bingo-staging` (so token, consent, pins, installation identity and proof queue live in a separate plugin directory), output in `build-staging/libs`. Every HTTP request passes an origin and route gate before transport. Redirects are disabled. The live socket request is built from the fixed staging origin. The full suite now runs under `-PstagingBuild` (#124). |
| Staging build with a real client | Not tested | Needs the user on ODIN: `./gradlew -PstagingBuild runClient`. |
| Staging infrastructure isolation | Partly verified | On a separate VM (10.51.0.10), web, workers, Postgres, Redis and media all use `soulrend-staging_*` volumes, and DB/Redis are compose-local hosts (`db`, `redis`). The deploy runs on its own `staging-deploy` runner, and the production runner is in a separate runner group that only soulrend-bingos can use. Not verified: network-level segmentation between 10.51.0.0/24 and the production VM (I deliberately did not probe production). |
| Deploy workflow exact-head CI gate | Not implemented | `deploy-staging.yml` resolves a ref and deploys it. It does not check CI. The operator must confirm a completed, successful run on the exact SHA before dispatching. |
| Unified companion (event list, typed identity, renderer registry, profile/activity mount) | Integrated behind the default-off `companionPreview` flag | Contract and catalog tests pass. No real-client verification. Classic remains the default view. |
| Client/server catalog contract | Field names agree | Every snake_case field the client parses exists in `bingo/runelite_companion_catalog.py` on #1019. |
| Visual framework (#120) | Partly applied | Theme, motion and components are used by the companion panels. `ArtworkCache`, `EffectPanel`, `AnimatedValues` and the notification `FeedbackCard`/`FeedbackSounds` have no runtime caller yet. |
| Lower the Better runtime capture | Integrated in the existing controller, fail-closed | QA-03/04/05 fixes are in `BudgetKillTracker` and `acknowledges` with regression tests. A lost response is now replayed exactly once with the identical payload (QA-12, #124). Server capture stays off unless `SOULREND_LTB_CAPTURE_ENABLED` is true. |
| `BudgetBatchLedger`, `BudgetAttemptView` | Implemented, not integrated | These are standalone models with no runtime caller. The live controller keeps its own queue. |
| Rankings | Default-deny, website gate | `SOULREND_LTB_RANKINGS_ENABLED` must be exactly `True` and the environment must be staging. Tests cover the member, staff and publish paths. Keep it off. |
| Notifications runtime (overlays, sounds, dedupe) | Foundation only | The existing inbox and sounds are unchanged. New feedback cards are not wired. |
| Performance (client thread, EDT, FPS) | Not measured | Needs the real client. No figures recorded. |

## Blockers that need a person

1. Real-client checks on ODIN with the staging JAR: sign-in, character link, Classic board, pins,
   proofs, the companion preview, and the Lower the Better cow target.
2. Compliance approval before any capture, adapter or ranking is enabled outside synthetic tests.
3. Network segmentation between staging and production, confirmed from the router or firewall
   configuration (not by sending traffic to production).

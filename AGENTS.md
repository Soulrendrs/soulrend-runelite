# Repository instructions for AI assistants

These instructions apply to all work in this repository.

## Current owner directive — Classic Bingo only (2026-12-02)

- Until the owner explicitly expands scope, implement, fix, audit and verify only Classic Bingo (square, hexagon and reverse pyramid), including website/RuneLite compatibility and shared infrastructure necessary for Classic.
- Prioritize Classic objectives (AND/OR, Team/Solo, contribution limits), missions, proofs, scoring, moderation, progression, visibility, UI and release verification.
- Defer development and mode-specific fixes for Territory War, Conquest, Battleship, Roulette, Draft Your Board, Dungeon Crawl, Skill Tree, Boss Rush, Fog of War and Connect the Paths. Do not treat these modes as Classic release blockers.
- Preserve existing supported behavior and unfinished non-Classic changes on recoverable branches. Isolate or gate unverified non-Classic changes if needed; do not delete modes, weaken required CI or ignore regressions caused by Classic changes.
- This directive overrides conflicting older handoffs, PR acceptance lists and general backlog prompts. Track deferred work separately; do not close broader issues as fully resolved merely because Classic is complete. Production deployment requires owner authorization.

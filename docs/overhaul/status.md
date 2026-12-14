# Overhaul status — 2026-12-14

Coordinator owns overhaul/integration in both repositories. Raw baselines:
- RuneLite d081b7ed83e45a9a4e7ca692dac720114385fbf7 (draft/lower-the-better #110).
- Website 3a38a8de19fcd391a39306965b828502d90e913b (claude/staging-combo-ltb). Compared with #1007 head d97682c0b9fb3a250ff79ec04ae583245467a9ac: diverged 25 ahead/1 behind; missing change is one wording fix in templates/lower_the_better/manage.html. Do not merge the entire draft again. This is source baseline, not verified deployed SHA.
- Website #1010 is related; #997, #998, #1000 remain independently owned. Do not retarget/close them. Existing staging-combo includes unrelated pre-existing changes; do not extend their scope.

## Development isolation
Existing plugin defaults to production, supports a selectable server and development override. Therefore the baseline is NOT a staging-locked build. Do not launch or distribute a test JAR until coordinator has implemented and tested mandatory staging origin, storage/credential namespace separation, no fallback, and queue upload binding. Normal production-compatible UI must remain environment-neutral; diagnostics may indicate environment. No weakening existing origin/method allowlists or redirect protections. No new capture or ranking activation. Session 5 works on fixtures until gating is verified.

## Staging procedure (coordinator only)
Verified source: .github/workflows/deploy-staging.yml is workflow_dispatch only, dedicated self-hosted linux x64 staging-deploy runner; scripts/deploy_staging.sh checks environment, staging domain, host and WOM key, checks out target SHA, copies staging overlay from workflow tooling SHA, runs compose up --wait and records .staging-release. It can seed synthetic data; do not select reset or seed by default. It does NOT itself enforce CI gate or independently prove data separation.
Before dispatch: verify actual runner host/network, separate DB/Redis/media/credentials and no production volumes, exact tooling SHA and target SHA, successful applicable CI, staging backup/migration plan, prior .staging-release and rollback compatibility. Use exact reviewed integration SHA as ref and reviewed integration workflow ref as tooling. Do not use production runner. After deployment verify exact release SHA, health, migration state, synthetic auth and representative Classic and event flows; record evidence. Redeploy prior compatible SHA only after checking migration rollback implications. No production testing or deployment.
Current staging deployed SHA and VM isolation not verified; no deployment authorized by this checklist alone.

## Verification
Source inspected: plugin API allowlist, current config, sidebar and lifecycle, existing capture transport/controller, website routes, budget capture API, staging workflow/script and repository instructions. Plugin CI currently uses ubuntu-latest; website repository policy requires self-hosted general-ci. No runner changes. Local clone unavailable in this environment (DNS); full Gradle/Django suites and real client not executed. Official references checked: RuneLite Plugin Hub Review, Rejected or Rolled Back Features, Plugin Hub information and Jagex Macro and client features not permitted. No compliance approval inferred.

## Handoff
Sessions 2–8 may use ownership assignments and fixtures now; runtime integrations require coordinator-published tested contract baseline. No session should invent a replacement API or assume production is permitted. All feature PRs draft to overhaul/integration. Coordinator will record accepted exact heads in this file. No other session merges/deploys.

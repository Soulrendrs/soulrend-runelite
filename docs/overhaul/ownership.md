# Ownership and work isolation

All paths below are relative to each repository. Existing files are read-only to everyone except the named owner. If scope overlaps, submit a shared-file change request in your draft PR, with path, method, proposed signature and test. No global formatting. Do not push another session's branch.

| Session | Branch suffix | Owns |
|---|---|---|
| 1 Coordinator | coordinator-foundation | SoulrendPlugin.java, SoulrendSidebarPanel.java, BingoApiClient.java, SoulrendConfig.java, SoulrendSidebarDataSource.java; shared lifecycle, DI, navigation shell, shared event contracts, docs/overhaul; integration refs only |
| 2 Website API | server-api | Website event catalog, adapters, authorization and unified listings; website URL/settings changes within own PR; coordinate existing evidence changes |
| 3 Visual framework | visual-framework | New com/soulrend/overhaul/visual/**, visual tests and own new resources; no changes to legacy Ui.java/global look and feel |
| 4 Sidebar/navigation | event-navigation | New com/soulrend/overhaul/navigation/**, event list/detail shell components and tests; no edits to main panel |
| 5 Budget capture/UI | budget-event | Existing Budget*.java and matching tests; new com/soulrend/overhaul/budget/**; no edits to coordinator files or server API |
| 6 Notifications/effects | notification-effects | New com/soulrend/overhaul/notifications/** and tests; requests for existing notification panel, banner/sound/overlay edits before claiming them |
| 7 Profile/settings/diagnostics | profile-diagnostics | New com/soulrend/overhaul/profile/** and tests; requests for config, identity or shared panel changes |
| 8 QA/compliance | qa-compliance | New docs/overhaul/qa/** and uniquely named independent tests; no feature source edits without ownership transfer |

Java sources under src/main/java, matching tests under src/test/java. Branch names overhaul/<suffix>; isolate checkouts. Session 2 only writes website feature branch. Others only plugin unless explicitly agreed. All sessions read coordinator contracts from overhaul/coordinator-foundation and branch from the recorded SHA, not moving branch heads. No PRs against main; target overhaul/integration. Draft stays draft. If a contract type is not present at baseline, use isolated fixtures or wait for coordinator to publish a tested foundation SHA; do not duplicate shared classes. Session 8 records defects; owner fixes them.

Existing work: plugin PR 110 owns Budget implementation and three shared files; website PRs 1007/1010 and unrelated 997/998/1000 remain untouched. Existing implementation is the starting point, not permission to change other branches.

## Baseline update
For plugin sessions requiring the Java contracts use exact commit `b9f097ebbb777902f9d2f9f6ff8f74d355586e62`, superseding the earlier instruction to start from the raw baseline. No editing shared contract sources. Website Session 2 uses original website baseline. See status.md for details.

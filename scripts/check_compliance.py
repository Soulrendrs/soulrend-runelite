#!/usr/bin/env python3
"""Conservative source guard; not a substitute for Plugin Hub review."""
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[1]
patterns = {
    "retired configuration and unused legacy helpers": r"\b(?:PluginConfigResponse|LevelRules|TileNotes|DropSource|DuplicateInference|ActivityStats|ChatCredits|Clipboards|PersonalBestParser|PersonalBests|RaidGates)\b",
    "retired local Anvil scoring engine": r"\b(?:RuleEngine|creditClogUnlock|creditGuaranteedAward|creditDropFromChat|creditInferredByName|creditInferredById|flushHeldGains|submitTimedForMessage|checkTileCompletions|showBingoToast)\b",
    "retired date verification overlay, mission alerts and legacy screenshot callback": r"\b(?:SoulrendOverlay|showOverlay|checkMissionAlerts|playMissionSound|notifiedMissionTiles|notifiedClaimTiles|ladderBaselineEventId|onNextFrame|capturing)\b",
    "retired raid player roster and inferred party deaths": r"\b(?:instancePlayersSeen|instancePlayerDeaths|noteInstancePlayer|onPlayerSpawned|submitDeathlessForMessage)\b",
    "retired raw chat proof buffer": r"\brecentChat\b",
    "retired multi-clan routing and selector": r"\b(?:ClanRef|ClanBoard|CLAN_SLUG|CFG_ACTIVE_CLAN|chosenClan|resolvedClan|activeClanSlug|switchableClans|setChosenClan|setResolvedClan|getChosenClan|getActiveClan|chooseClan|adoptResolvedClan|forgetAClanTheyAreNoLongerIn|clanUrl|configUrl|activeIsSpace)\b",
    "retired pending facts conversion and announcement state": r"\b(?:legacyFacts|ShippedText|lastRareNotifyAt|lastAggregateNotifyAt|lastAllowlistNotifyAt|alwaysNotifyLower|notableItemIds)\b",
    "retired death attribution": r"\b(?:DeathAttribution|resolveDeathSource|AttributedDeath)\b",
    "retired legacy statistics and recap transport": r"\b(?:PushStash|CoalescedPush|SoulrendMoments|submitStats|submitStatKc|submitStatXp|submitStatActivities|submitEventCounters|submitMoments|postJson|statPushAllowed|maybeQueueKcPush|maybeQueueSkillXpPush|maybeQueueActivityPush|recordEventLoot|recordEventHit|recordEventTick|recordEventDeath|recordLevelMoment|recordPetMoment|namePetMoment|recordFeedMoment|recordDeathMoment|noteCombatTaskMoment|stashPushes|restorePushes|shareMoments)\b",
    "retired account and Discord announcement transport": r"\b(?:postAccountAction|AccountActionResult|NotifyOutbox|NotifyFacts|postNotification|sendQueuedNotification|notifyBody|captureFrameAsync|postWithScreenshot|postAchievement|shareActivity|maybeNotifyRareDrop|postDrop|postNotable|watchLine|announceBudget|movesOpened|movesSettled|flushPetNotification)\b",
    "retired facts and dual-frame proof transport": r"\b(?:postFacts|postProof|uploadImage|queueFact|flushFactQueue|creditBurst|flushFactBurst|factsSending|factQueue|factBurst|CoopFingerprint|coopFingerprint|pendingCoop|processPendingSubmission|composeDualProof|proofLost|proofBackoff|onCleanFrame)\b",
    "retired config polling and disk cache": r"\b(?:ResponseDiskCache|loadSavedResponses|forgetSavedResponses|savedConfig|liveConfigAnswered|fetchConfig|fetchRules|refreshConfigLocked|refreshConfigForSidebar|fetchConfigAndUnlock|seedFromDisk|etagGet|etagGetOrNull|signedInWithoutClan|refreshVersionCaps|siteAdvertises)\b",
    "retired guest, admin and remote appearance": r"\b(?:sendHello|helloSent|HelloResponse|fetchIsAdmin|probeAdmin|reprobeAdminNow|maybeReprobeAdmin|forgetAdminAnswerOnClanChange|fetchBrief|sendBrief|refreshLook|adoptLook|postNotifyPrefs|moveNotifyPrefs|notifyPrefsMoved)\b",
    "retired server-driven panel": r"\b(?:UiView|GifIcon|ClientWindowActivity|LookupSuggestions|SearchAliases|ClanChoiceRenderer|fetchUi|postUi|uiRequest|uiHost|lookupNames|supportsPluginUi)\b",
    "retired chat feed": r"\b(?:FeedList|feedPush|feedLine|feedHeldFlush|flushFeedHeld|feedView|feedRead|renderFeed|feedArgs|chatFeed)\b",
    "retired supporter cosmetics": r"\b(?:ChatFlair|GradientLabel|tenureSprite|tenureArt|tenureInk|tenureStep|TENURE_\w+|flairOf|flairChanged|boostNameStops|boostNameDarkStops|boostLevel|CHAT_FLAIR)\b",
    "retired starting-location proof": r"\b(?:StartProof\w*|startProof\w*|captureStartProof\w*|needsStartProof|autoStartShot\w*|startSpotGuide|submitStartProof|START_PROOF_REQUIRED|sessionLoginAtMs|maybeAutoStartProof|maybeNudgeStartProof|warnStartProofBeforeCredit)\b",
    "retired legacy socket and pushed configuration": r"\b(?:PushTicket|fetchPushTicket|openPush|withTicket|PushMerge|applyPush|adoptPushed|feedOnScreen)\b",
    "retired generic game-value reads and collection-log announcements": r"\b(?:GameValueCounters|gameValueCounters|tickGameCounters|maybeNotifyClogSlot|maybeNotifyCollectionUnlock|recordClogUnlockMoment|clogSlots|clogSlotsMax|maybeNudgeClogNotifications)\b",
    "retired LMS, diary, profile sync and dynamic chat rules": r"\b(?:trackLmsTick|recordLmsPlacement|lmsInGame|creditDiaryTiles|maybeNotifyDiaryCompletion|AccountProgress|pushAccountProgress|submitProgress|fetchChatPatterns|applyOverrides|SiteOverride|OverridesResponse|onGrandExchangeOfferChanged|geSlots|onPluginMessage)\b",
    "retired custom audio and seasonal sharing": r"\b(?:ModeLines|submitModeLines|shareSeasonal|bannerSoundClip|importSounds|copyBannerSoundsPath|playBannerSound)\b",
    "retired starting location routing and live chat widget hiding": r"\b(?:StartSpotMarker|routeToStartSpot|hideChatForShot|hideShotRows|ChatFlairSync)\b",
    "retired PvP opponent tracking": r"\b(?:lastDamagedPlayerAt|pendingMinLootKillAt|creditPvpKillTiles|creditPvpMinLootKillTiles|onPlayerLootReceived|notifyPvpKill|pvpCounterActive|recordEventPvpKill|pvpRoster|eventPvpKills)\b",
    "retired live game-name painting": r"\b(?:flairChatbox|flairSplitPm|flairNameLists|flairMenuTargets|flairChatInput|fetchChatFlairList|fetchChatFlairSince|refreshChatFlairNow)\b",
    "retired personal-best synchronization": r"\b(?:submitPersonalBests|importRuneLitePersonalBests|retryPersonalBestImport|flushPersonalBests|syncPersonalBests|importRuneLitePbs|probeRuneLitePb)\b",
    "retired clan roster sync": r"\b(?:syncClan|ClanSyncResponse|ClanMismatchException|AdminUnauthorizedException|pushGameClan|submitGameClan|pushGuestChannel|submitGuestChannel|sendGuestChannel|syncClanRoster|syncClanRosterFromPanel|autoSyncClanRoster|updateClanRosterReadable|isClanScrapeAvailable|clanSyncButton)\b",
    "retired clan coffer integration": r"\b(?:ClanCofferTracker|submitClanCoffer|submitCofferLine|syncClanCoffer)\b",
    "retired player menu lookup or vestige prediction": r"\b(?:ProfileLookup|VestigeRolls|trackVestigeRolls|profileLookupMenu)\b",
    "environment variables": r"\bSystem\s*\.\s*getenv\b",
    "blocking sleep": r"\b(?:Thread\s*\.\s*sleep|TimeUnit\s*\.\s*\w+\s*\.\s*sleep)\s*\(",
    "thread interrupt": r"\bThread\s*\.\s*currentThread\s*\(\s*\)\s*\.\s*interrupt\s*\(",
    "reflection": r"\b(?:java\.lang\.reflect|Class\s*\.\s*forName|getDeclaredMethod|getDeclaredField|setAccessible)\b",
    "external process": r"\b(?:new\s+ProcessBuilder|Runtime\s*\.\s*getRuntime)\s*\(",
    "synthetic input": r"\b(?:new\s+(?:Robot|MouseEvent|KeyEvent)|invokeMenuAction|menuAction|dispatchEvent)\s*\(",
    "unapproved network clients": r"\b(?:new\s+(?:OkHttpClient|Gson)\s*\(|HttpURLConnection|java\.net\.http\.HttpClient)",
}
errors = []
for path in (root / "src/main/java").rglob("*.java"):
    source = path.read_text(encoding="utf-8")
    # Preserve line numbers and ignore comments and quoted literals.
    source = re.sub(r'//[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'',
                    lambda m: "\n" * m.group().count("\n") + " ", source)
    for label, pattern in patterns.items():
        for match in re.finditer(pattern, source):
            errors.append(f"{path.relative_to(root)}:{source.count(chr(10), 0, match.start()) + 1}: {label}")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print("PASS: targeted compliance source checks")

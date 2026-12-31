package com.soulrend;

import net.runelite.client.config.*;

@ConfigGroup(SoulrendBuild.CONFIG_GROUP)
public interface SoulrendConfig extends Config {
	@ConfigItem(keyName = "automaticEvidence", name = "Send bingo screenshots", section = bingoSection,
		description = "Sends a screenshot when a drop or kill counts for your bingo. Off: you upload your proofs on the website yourself.",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends bingo screenshots and activity to " + SoulrendBuild.SITE_HOST + ". Your chatbox is visible, including private messages in it. Split private messages are hidden.")
	default boolean automaticEvidence() { return true; }

	// ---- Sections (collapsible groups, top to bottom) ----

	@ConfigSection(
		name = "Bingo",
		description = "In-event behaviour — only matters while you're in a bingo.",
		position = 2
	)
	String bingoSection = "bingoSection";

	@ConfigSection(
		name = "Lower the Better",
		description = "Killing the boss with the cheapest setup.",
		position = 3
	)
	String budgetSection = "budgetSection";

	@ConfigItem(keyName = "recordAttempts", name = "Record my attempts", section = budgetSection, position = 1,
		description = "Records an attempt from your first hit on the event's boss until it dies. Off: you don't take part and nothing is sent.",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. During an event you joined it sends the gear and inventory of each attempt, what you ate or drank before it and your kill count to " + SoulrendBuild.SITE_HOST + ".")
	default boolean recordAttempts() { return true; }

	@ConfigItem(keyName = "attemptKillcams", name = "Killcam", section = budgetSection, position = 2,
		description = "Adds a 3D replay of your cheapest kill to the event page. You can watch it right away, others when the event is over.",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends a 3D film of your own fight to " + SoulrendBuild.SITE_HOST + ": your character's look and steps around the monster, hits, health, prayers, gear and inventory, your camera, the open tab of the side panel and, unless you turn off Mouse in killcams, your mouse and clicks. Never other players, chat or your keyboard.")
	default boolean attemptKillcams() { return true; }

	@ConfigItem(keyName = "killcamMouse", name = "Mouse in killcams", section = budgetSection, position = 3,
		description = "Shows your mouse and clicks in your killcams, also those of bingo proofs. Only during the fight, over the fight and the side panel. Off: the replay has no mouse.",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends where your mouse was and clicked during the fight, inside the game window, to " + SoulrendBuild.SITE_HOST + " as part of the killcam. Never your keyboard.")
	default boolean killcamMouse() { return true; }

	@ConfigItem(keyName = "killReceipt", name = "Kill receipt", section = budgetSection, position = 4,
		description = "After your first kill and each cheaper one: what it cost, what cost most and the difference with your best.")
	default boolean killReceipt() { return true; }

	@ConfigItem(keyName = "attemptCostOverlay", name = "Show the cost in game", section = budgetSection, position = 3,
		description = "Shows what your setup costs when you're near the boss and during an attempt.")
	default boolean attemptCostOverlay() { return true; }

	// ---- Setup ----

	@ConfigItem(
		keyName = "playerToken",
		name = "Account Token",
		description = "Set by Sign in in the Soulrend side panel.",
		position = 2,
		secret = true,
		// Not shown in settings. RuneLite only draws a plugin's settings page when it's opened, so a page
		// left open across a sign-in kept showing an empty box — and its focus-out save could write that
		// empty value back and sign the member out. The side panel owns signing in and out instead.
		hidden = true
	)
	default String playerToken() {
		return "";
	}

    @ConfigItem(keyName = "companionTheme", name = "Companion theme", position = 4,
        description = "Colour palette for the event companion.")
    default com.soulrend.overhaul.visual.VisualTheme companionTheme() {
        return com.soulrend.overhaul.visual.VisualTheme.OBSIDIAN;
    }

    @ConfigItem(keyName = "companionMotion", name = "Companion animations", position = 5,
        description = "Finite native sidebar animation profile.")
    default com.soulrend.overhaul.visual.VisualMotion.Profile companionMotion() {
        return com.soulrend.overhaul.visual.VisualMotion.Profile.BALANCED;
    }

    @ConfigItem(keyName = "companionReducedMotion", name = "Reduce companion motion", position = 6,
        description = "Disable optional companion transitions.")
    default boolean companionReducedMotion() { return true; }

	// ---- Bingo ----

	@ConfigItem(
		keyName = "teamCompletionBanner",
		name = "Team completion popups",
		description = "Show a popup when a teammate progresses or completes a tile.",
		position = 3,
		section = "bingoSection"
	)
	default boolean teamCompletionBanner() {
		return true;
	}

	@ConfigItem(keyName = "popupMood", name = "Popups and sounds", position = 1, section = "bingoSection",
		description = "Calm: only the big moments, no sound and no movement. Normal: as set below. Party: more fireworks, for your teammates' tiles too.")
	default PopupMood popupMood() { return PopupMood.NORMAL; }

	@ConfigItem(keyName = "boardOnScreen", name = "Board on screen", position = 2, section = "bingoSection",
		description = "Show your team's board small on your screen. Hold Alt to move it or change its size; point at a tile to read it.")
	default boolean boardOnScreen() { return true; }

	@ConfigItem(keyName = "highlightNeededItems", name = "Glow on needed items", position = 2, section = "bingoSection",
		description = "Items your team still needs glow in your inventory, and on the ground while Send bingo screenshots is off. Never in the Wilderness or on PvP worlds.")
	default boolean highlightNeededItems() { return true; }

	@ConfigItem(keyName = "quietFights", name = "Quiet during fights", position = 2, section = "bingoSection",
		description = "Popups wait until you've been out of combat for 10 seconds (5 minutes at most), then come together in one card.")
	default boolean quietFights() { return true; }

	@ConfigItem(keyName = "welcomeBack", name = "Welcome back card", position = 2, section = "bingoSection",
		description = "When you log in, show what your team finished while you were away.")
	default boolean welcomeBack() { return true; }

	@ConfigItem(keyName = "fireworks", name = "Fireworks", position = 2, section = "bingoSection",
		description = "Fireworks around your character for a finished tile, line or board. Only you see them.")
	default boolean fireworks() { return true; }

	@ConfigItem(keyName = "showCheers", name = "Show cheers", position = 2, section = "bingoSection",
		description = "Show \"gz\" above your character when a teammate congratulates you.")
	default boolean showCheers() { return true; }

	@ConfigItem(keyName = "evidenceCaptureBanner", name = "Evidence capture popup",
		description = "Show an unconfirmed capture popup. Off still captures and uploads when automatic evidence is enabled.",
		position = 18, section = "bingoSection")
	default boolean evidenceCaptureBanner() { return false; }

	@ConfigItem(keyName = "twoFrameEvidence", name = "Two-frame drop evidence",
        description = "Capture the initial drop and a second settled-loot frame in one proof when available.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends a second game screenshot to " + SoulrendBuild.SITE_HOST + " for matching drops, with your chatbox visible in it.",
        position = 20, section = "bingoSection")
    default boolean twoFrameEvidence() { return false; }

	@ConfigItem(keyName = "saveUncertainEvidence", name = "Save uncertain evidence locally",
        description = "Keep ambiguous own pet and Champion's scroll messages as manual-only screenshots during matching bingo events. Never upload them automatically.",
        position = 21, section = "bingoSection")
    default boolean saveUncertainEvidence() { return false; }

    @ConfigItem(keyName = "liveStatPreview", name = "Live XP/KC preview",
        description = "Show temporary estimated XP and boss KC objective progress to your team before Wise Old Man confirms it. Needs Send bingo screenshots.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends relevant character XP and boss KC totals to " + SoulrendBuild.SITE_HOST + ". Estimates expire after five minutes and do not award points.",
        position = 22, section = "bingoSection")
    default boolean liveStatPreview() { return false; }

    @ConfigItem(keyName = "proofKillcams", name = "Killcam with bingo proofs",
        description = "Film the fight behind a kill or drop that counts, to watch in 3D next to its screenshot. Needs Send bingo screenshots.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends a 3D film of your own fight to " + SoulrendBuild.SITE_HOST + ": your character's look and steps around the monster, hits, health, prayers, gear and inventory, your camera, the open tab of the side panel and, unless you turn off Mouse in killcams, your mouse and clicks. Never other players, chat or your keyboard. Whoever may open the screenshot can watch it.",
        position = 24, section = "bingoSection")
    default boolean proofKillcams() { return false; }

    @ConfigItem(keyName = "submitInferredDuplicates", name = "Submit likely duplicate drops for review",
        description = "For a uniquely matched pet or Champion's scroll, send a screenshot as pending staff review. Never grants automatic credit.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends inferred duplicate-item activity and a screenshot to " + SoulrendBuild.SITE_HOST + ", with your chatbox visible in it. Staff must verify the result.",
        position = 23, section = "bingoSection")
    default boolean submitInferredDuplicates() { return false; }

	@ConfigItem(
		keyName = "selfTileBanner",
		name = "My tile popups",
		description = "Show a popup when your own drop progresses or completes a tile; off still tracks quietly.",
		position = 4,
		section = "bingoSection"
	)
	default boolean selfTileBanner() {
		return true;
	}

	@ConfigItem(
		keyName = "bannerSound",
		name = "Banner sound",
		// No longer names a folder to drop files into. The clips live in the plugin's own directory
		// now, which is not somewhere to send people rummaging — "Add sounds" copies them in, and
		// "Copy folder path" in the same panel hands over the location for anyone who wants it.
		description = "Enable Soulrend notification sounds.",
		position = 5,
		section = "bingoSection"
	)
	default boolean bannerSound() {
		return true;
	}

	@Range(min = 0, max = 100)
	@ConfigItem(
		keyName = "bannerSoundVolume",
		name = "Banner volume",
		description = "Volume of Soulrend notification sounds (0–100). Default 25%.",
		position = 6,
		section = "bingoSection"
	)
	default int bannerSoundVolume() {
		return 25;
	}


	@ConfigItem(
		keyName = "trackerOnePanel",
		name = "Pinned tiles in one panel",
		description = "Show every tile pinned with \"Track on screen\" in one compact movable panel: each tile's name and your team's progress. Off: a separate, detailed widget per tile (your own progress).",
		position = 10,
		section = "bingoSection"
	)
	default boolean trackerOnePanel() {
		return true;
	}

	@ConfigItem(
		keyName = "ownProgressSound",
		name = "My objective progress sound",
		description = "Play a sound and say it in the chatbox when my objective progress is confirmed.",
		position = 11,
		section = "bingoSection"
	)
	default boolean ownProgressSound() { return true; }

	@ConfigItem(
		keyName = "teammateProgressSound",
		name = "Teammate progress sound",
		description = "Play a sound and say it in the chatbox when a teammate contributes to a shared objective.",
		position = 12,
		section = "bingoSection"
	)
	default boolean teammateProgressSound() { return true; }

	@ConfigItem(
		keyName = "bingoCompletionSound",
		name = "Bingo completion sound",
		description = "Play a sound when an objective is completed.",
		position = 13,
		section = "bingoSection"
	)
	default boolean bingoCompletionSound() { return true; }

	@ConfigItem(keyName = "teamBingoCompleteSound", name = "Team bingo completion sound",
		description = "Play a sound when your team completes the entire bingo.",
		position = 15, section = "bingoSection")
	default boolean teamBingoCompleteSound() { return true; }

	@ConfigItem(keyName = "lineCompleteSound", name = "Line completion sound",
		description = "Play a sound when your team completes a line on the board.",
		position = 15, section = "bingoSection")
	default boolean lineCompleteSound() { return true; }

	@ConfigItem(keyName = "bonusUnlockSound", name = "Mission and secret tile sounds",
		description = "Play a sound when a mission, secret tile or final tile opens for your team.",
		position = 15, section = "bingoSection")
	default boolean bonusUnlockSound() { return true; }

	@ConfigItem(keyName = "eventStartPopup", name = "Event start popups",
		description = "Show a popup when an event you're signed up for starts. Works for every kind of event.", position = 1)
	default boolean eventStartPopup() { return true; }

	@ConfigItem(keyName = "bingoStartEndSound", name = "Event start and end sounds",
		description = "Play a sound with the popup when your event starts, and when your bingo ends.",
		position = 15, section = "bingoSection")
	default boolean bingoStartEndSound() { return true; }

	@ConfigItem(keyName = "lowerTheBetterSounds", name = "Lower the Better sounds",
		description = "Play a sound and say it in the chatbox when an attempt starts or stops, a kill counts, you set a new best or record, and time is nearly up.",
		position = 15, section = "bingoSection")
	default boolean lowerTheBetterSounds() { return true; }

	@ConfigItem(keyName = "huntSounds", name = "Hide & Seek and Prop Hunt sounds",
		description = "Play a sound and say it in the chatbox for the countdown, the start and end of a round, finds, wrong guesses and the last hider.",
		position = 15, section = "bingoSection")
	default boolean huntSounds() { return true; }

	@ConfigItem(keyName = "extraSounds", name = "Welcome back, cheer and needed drop sounds",
		description = "Play a sound and say it in the chatbox for the welcome back popup, a cheer from a teammate and a drop your team still needs.",
		position = 15, section = "bingoSection")
	default boolean extraSounds() { return true; }

	@ConfigItem(keyName = "bingoPopupAnimations", name = "Bingo popup animations",
		description = "Animate popup entrances, progress bars and completion sparkles.", position = 14, section = "bingoSection")
	default boolean bingoPopupAnimations() { return true; }

	@Range(min = 75, max = 150)
	@ConfigItem(keyName = "bingoPopupScale", name = "Bingo popup size",
		description = "Scale bingo notifications from 75% to 150%.", position = 15, section = "bingoSection")
	default int bingoPopupScale() { return 100; }

	@ConfigItem(keyName = "bingoUnlockPopups", name = "Objective unlock popups",
		description = "Show newly available objectives from the confirmed team board.", position = 17, section = "bingoSection")
	default boolean bingoUnlockPopups() { return true; }

}

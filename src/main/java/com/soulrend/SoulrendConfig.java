package com.soulrend;

import net.runelite.client.config.*;

/** Grouped by what a setting does, not by event type: a new event type uses the settings that are here. */
@ConfigGroup(SoulrendBuild.CONFIG_GROUP)
public interface SoulrendConfig extends Config {
	String THIRD_PARTY = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. ";

	@ConfigSection(name = "Screenshots and recording", position = 1,
		description = "What is sent to " + SoulrendBuild.SITE_HOST + " for your events.")
	String recordingSection = "recordingSection";

	@ConfigSection(name = "Popups", position = 2, description = "Which news you see in the game, and how.")
	String popupSection = "popupSection";

	@ConfigSection(name = "Sounds", position = 3, description = "Which news you hear, and how loud.")
	String soundSection = "soundSection";

	@ConfigSection(name = "On your screen", position = 4, description = "What stays on your screen while you play.")
	String screenSection = "screenSection";

	@ConfigSection(name = "Side panel", position = 5, description = "How the Soulrend side panel looks.")
	String sidePanelSection = "sidePanelSection";

	// ---- Screenshots and recording ----

	@ConfigItem(keyName = "automaticEvidence", name = "Send bingo screenshots", section = recordingSection, position = 1,
		description = "Sends a screenshot when a drop or kill counts for your bingo. Off: you upload your proofs on the website yourself.",
		warning = THIRD_PARTY + "Sends bingo screenshots and activity to " + SoulrendBuild.SITE_HOST + ". Your chatbox is visible, including private messages in it. Split private messages are hidden.")
	default boolean automaticEvidence() { return true; }

	@ConfigItem(keyName = "recordAttempts", name = "Record my attempts", section = recordingSection, position = 2,
		description = "Lower the Better: records an attempt from your first hit on the event's boss until it dies. Off: you don't take part and nothing is sent.",
		warning = THIRD_PARTY + "During an event you joined it sends the gear and inventory of each attempt, what you ate or drank before it and your kill count to " + SoulrendBuild.SITE_HOST + ".")
	default boolean recordAttempts() { return true; }

	@ConfigItem(keyName = "killcams", name = "Killcams", section = recordingSection, position = 3,
		description = "Adds a 3D replay of the fight to a bingo screenshot and to your cheapest Lower the Better kill. Needs Send bingo screenshots or Record my attempts.",
		warning = THIRD_PARTY + "Sends a 3D film of your own fight to " + SoulrendBuild.SITE_HOST + ": your character's look and steps around the monster, hits, health, prayers, gear and inventory, your camera, the open tab of the side panel and, unless you turn off Mouse in killcams, your mouse and clicks. Never other players, chat or your keyboard. Whoever may open a bingo screenshot can watch its film; a Lower the Better film is yours alone until the event is over.")
	default boolean killcams() { return true; }

	@ConfigItem(keyName = "killcamMouse", name = "Mouse in killcams", section = recordingSection, position = 4,
		description = "Shows your mouse and clicks in your killcams. Only during the fight, over the fight and the side panel. Off: the replay has no mouse.",
		warning = THIRD_PARTY + "Sends where your mouse was and clicked during the fight, inside the game window, to " + SoulrendBuild.SITE_HOST + " as part of the killcam. Never your keyboard.")
	default boolean killcamMouse() { return true; }

	@ConfigItem(keyName = "twoFrameEvidence", name = "Second drop screenshot", section = recordingSection, position = 5,
		description = "Also takes a screenshot once the loot is on the ground, in the same proof.",
		warning = THIRD_PARTY + "Sends a second game screenshot to " + SoulrendBuild.SITE_HOST + " for matching drops, with your chatbox visible in it.")
	default boolean twoFrameEvidence() { return false; }

	@ConfigItem(keyName = "unclearDrops", name = "Unclear drops", section = recordingSection, position = 6,
		description = "What to do when the game doesn't say which pet or Champion's scroll you got. Keep: a screenshot stays on this PC for you to upload. Send: staff get it to check, and what can't be matched stays on this PC.",
		warning = THIRD_PARTY + "With Send to staff it sends likely duplicate pets and scrolls with a screenshot to " + SoulrendBuild.SITE_HOST + ", with your chatbox visible in it. Staff must verify the result. Ignore and Keep on this PC send nothing.")
	default UnclearDrops unclearDrops() { return UnclearDrops.IGNORE; }

	@ConfigItem(keyName = "liveStatPreview", name = "Live XP and KC", section = recordingSection, position = 7,
		description = "Shows your team an estimate of your XP and boss KC before Wise Old Man confirms it. Needs Send bingo screenshots.",
		warning = THIRD_PARTY + "Sends relevant character XP and boss KC totals to " + SoulrendBuild.SITE_HOST + ". Estimates expire after five minutes and do not award points.")
	default boolean liveStatPreview() { return false; }

	// ---- Popups ----

	@ConfigItem(keyName = "popupMood", name = "Style", section = popupSection, position = 1,
		description = "Calm: only the big moments, no sound and no movement. Normal: as set below. Party: more fireworks, for your teammates' tiles too.")
	default PopupMood popupMood() { return PopupMood.NORMAL; }

	@ConfigItem(keyName = "tilePopups", name = "Tile popups", section = popupSection, position = 2,
		description = "Whose progress and finished tiles you see. News about the whole board, like new missions and the end, comes with your team's.")
	default TilePopups tilePopups() { return TilePopups.EVERYONE; }

	@ConfigItem(keyName = "eventStartPopup", name = "Event start", section = popupSection, position = 3,
		description = "Shows a popup when an event you're signed up for starts.")
	default boolean eventStartPopup() { return true; }

	@ConfigItem(keyName = "welcomeBack", name = "Welcome back and cheers", section = popupSection, position = 4,
		description = "Shows what your team finished while you were away, and \"gz\" above your character when a teammate congratulates you.")
	default boolean welcomeBack() { return true; }

	@ConfigItem(keyName = "evidenceCaptureBanner", name = "Screenshot taken", section = popupSection, position = 5,
		description = "Shows a popup when a bingo screenshot is taken. It says nothing about approval.")
	default boolean evidenceCaptureBanner() { return false; }

	@ConfigItem(keyName = "quietFights", name = "Quiet during fights", section = popupSection, position = 6,
		description = "Popups wait until you've been out of combat for 10 seconds (5 minutes at most), then come together in one card.")
	default boolean quietFights() { return true; }

	@ConfigItem(keyName = "popupEffects", name = "Effects", section = popupSection, position = 7,
		description = "Moving popups, and fireworks around your character for a finished tile, line or board. Only you see them.")
	default PopupEffects popupEffects() { return PopupEffects.FIREWORKS; }

	@Range(min = 75, max = 150)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "bingoPopupScale", name = "Size", section = popupSection, position = 8,
		description = "Size of the popups, from 75% to 150%.")
	default int bingoPopupScale() { return 100; }

	// ---- Sounds ----

	@ConfigItem(keyName = "sounds", name = "Play sounds", section = soundSection, position = 1,
		description = "Big moments: finished tiles and lines, new missions, event starts and ends, attempts and rounds. Everything: also progress, welcome back, cheers and drops your team needs.")
	default SoundLevel sounds() { return SoundLevel.EVERYTHING; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "bannerSoundVolume", name = "Volume", section = soundSection, position = 2,
		description = "How loud the sounds are.")
	default int bannerSoundVolume() { return 25; }

	// ---- On your screen ----

	@ConfigItem(keyName = "boardOnScreen", name = "Board on screen", section = screenSection, position = 1,
		description = "Show your team's board small on your screen. Hold Alt to move it or change its size; point at a tile to read it.")
	default boolean boardOnScreen() { return true; }

	@ConfigItem(keyName = "highlightNeededItems", name = "Glow on needed items", section = screenSection, position = 2,
		description = "Items your team still needs glow on the ground and in your inventory. Never in the Wilderness or on PvP worlds.")
	default boolean highlightNeededItems() { return true; }

	@ConfigItem(keyName = "trackerOnePanel", name = "Pinned tiles together", section = screenSection, position = 3,
		description = "Shows every tile pinned with \"Track on screen\" in one small panel with your team's progress. Off: a detailed panel per tile with your own progress.")
	default boolean trackerOnePanel() { return true; }

	@ConfigItem(keyName = "attemptCostOverlay", name = "Cost of a kill", section = screenSection, position = 4,
		description = "Lower the Better: shows what your setup costs near the boss and during an attempt, and a receipt after your first kill and each cheaper one.")
	default boolean attemptCostOverlay() { return true; }

	// ---- Side panel ----

	@ConfigItem(keyName = "companionTheme", name = "Theme", section = sidePanelSection, position = 1,
		description = "Colours of the Soulrend side panel.")
	default com.soulrend.overhaul.visual.VisualTheme companionTheme() {
		return com.soulrend.overhaul.visual.VisualTheme.OBSIDIAN;
	}

	@ConfigItem(keyName = "companionMotion", name = "Animations", section = sidePanelSection, position = 2,
		description = "How much moves in the side panel. Off also stops the counting numbers in Cost of a kill.")
	default com.soulrend.overhaul.visual.VisualMotion.Profile companionMotion() {
		return com.soulrend.overhaul.visual.VisualMotion.Profile.PERFORMANCE;
	}

	// ---- Not shown ----

	@ConfigItem(
		keyName = "playerToken",
		name = "Account Token",
		description = "Set by Sign in in the Soulrend side panel.",
		position = 9,
		secret = true,
		// Not shown in settings. RuneLite only draws a plugin's settings page when it's opened, so a page
		// left open across a sign-in kept showing an empty box — and its focus-out save could write that
		// empty value back and sign the member out. The side panel owns signing in and out instead.
		hidden = true
	)
	default String playerToken() {
		return "";
	}
}

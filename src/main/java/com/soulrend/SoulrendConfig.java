package com.soulrend;

import net.runelite.client.config.*;

@ConfigGroup(SoulrendBuild.CONFIG_GROUP)
public interface SoulrendConfig extends Config {
    @ConfigItem(keyName = "budgetOverlay", name = "Lower the Better GP overlay", position = 88,
        description = "Show frozen-price estimates during explicit preparation and attempts", hidden = !SoulrendBuild.STAGING_ONLY)
    default boolean budgetOverlay() { return false; }

	@ConfigItem(keyName = "automaticEvidence", name = "Automatic bingo evidence", section = bingoSection,
		description = "Automatically submit bingo proof.",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends bingo screenshots and activity to " + SoulrendBuild.SITE_HOST + ". Public and clan chat is hidden unless you turn off \"Hide public and clan chat in proofs\".")
	default boolean automaticEvidence() { return false; }

	// ---- Sections (collapsible groups, top to bottom) ----

	@ConfigSection(
		name = "Bingo",
		description = "In-event behaviour — only matters while you're in a bingo.",
		position = 2
	)
	String bingoSection = "bingoSection";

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

	@ConfigItem(keyName = "companionPreview", name = "Event companion preview", position = 3,
        hidden = !SoulrendBuild.STAGING_ONLY,
        description = "Show the unified read-only event catalog in the isolated development build. Turn off to use legacy bingo controls.")
    default boolean companionPreview() { return SoulrendBuild.STAGING_ONLY; }

    @ConfigItem(keyName = "companionTheme", name = "Companion theme", position = 4,
        hidden = !SoulrendBuild.STAGING_ONLY, description = "Colour palette for the event companion.")
    default com.soulrend.overhaul.visual.VisualTheme companionTheme() {
        return com.soulrend.overhaul.visual.VisualTheme.OBSIDIAN;
    }

    @ConfigItem(keyName = "companionMotion", name = "Companion animations", position = 5,
        hidden = !SoulrendBuild.STAGING_ONLY, description = "Finite native sidebar animation profile.")
    default com.soulrend.overhaul.visual.VisualMotion.Profile companionMotion() {
        return com.soulrend.overhaul.visual.VisualMotion.Profile.BALANCED;
    }

    @ConfigItem(keyName = "companionReducedMotion", name = "Reduce companion motion", position = 6,
        hidden = !SoulrendBuild.STAGING_ONLY, description = "Disable optional companion transitions.")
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

	@ConfigItem(keyName = "evidenceCaptureBanner", name = "Evidence capture popup",
		description = "Show an unconfirmed capture popup. Off still captures and uploads when automatic evidence is enabled.",
		position = 18, section = "bingoSection")
	default boolean evidenceCaptureBanner() { return false; }

	@ConfigItem(keyName = "twoFrameEvidence", name = "Two-frame drop evidence",
        description = "Capture the initial drop and a second settled-loot frame in one proof when available.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends an additional redacted game frame to " + SoulrendBuild.SITE_HOST + " for matching drops.",
        position = 20, section = "bingoSection")
    default boolean twoFrameEvidence() { return false; }

	@ConfigItem(keyName = "saveUncertainEvidence", name = "Save uncertain evidence locally",
        description = "Keep ambiguous own pet and Champion's scroll messages as manual-only screenshots during matching bingo events. Never upload them automatically.",
        position = 21, section = "bingoSection")
    default boolean saveUncertainEvidence() { return false; }

    @ConfigItem(keyName = "liveStatPreview", name = "Live XP/KC preview",
        description = "Show temporary estimated XP and boss KC objective progress to your team before Wise Old Man confirms it. Requires automatic evidence consent.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends relevant character XP and boss KC totals to " + SoulrendBuild.SITE_HOST + ". Estimates expire after five minutes and do not award points.",
        position = 22, section = "bingoSection")
    default boolean liveStatPreview() { return false; }

    @ConfigItem(keyName = "submitInferredDuplicates", name = "Submit likely duplicate drops for review",
        description = "For a uniquely matched pet or Champion's scroll, send a screenshot as pending staff review. Never grants automatic credit.",
        warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers. Sends inferred duplicate-item activity and a redacted screenshot to " + SoulrendBuild.SITE_HOST + ". Staff must verify the result.",
        position = 23, section = "bingoSection")
    default boolean submitInferredDuplicates() { return false; }

	@ConfigItem(keyName = "hideEvidenceSocialChat", name = "Hide public and clan chat in proofs",
		description = "Black out public, friends and clan chat in automatic screenshots. Game messages stay visible. Turning this off sends other players' names and messages to " + SoulrendBuild.SITE_HOST + ".",
		position = 19, section = "bingoSection")
	default boolean hideEvidenceSocialChat() { return true; }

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
		description = "Play the bundled Retro Game Notification when my objective progress is confirmed.",
		position = 11,
		section = "bingoSection"
	)
	default boolean ownProgressSound() { return true; }

	@ConfigItem(
		keyName = "teammateProgressSound",
		name = "Teammate progress sound",
		description = "Play the bundled Happy Bell when a teammate contributes to a shared objective.",
		position = 12,
		section = "bingoSection"
	)
	default boolean teammateProgressSound() { return true; }

	@ConfigItem(
		keyName = "bingoCompletionSound",
		name = "Bingo completion sound",
		description = "Play the bundled Small Win sound when an objective is completed.",
		position = 13,
		section = "bingoSection"
	)
	default boolean bingoCompletionSound() { return true; }

	@ConfigItem(keyName = "teamBingoCompleteSound", name = "Team bingo completion sound",
		description = "Play the separate victory sound when your team completes the entire bingo.",
		position = 15, section = "bingoSection")
	default boolean teamBingoCompleteSound() { return true; }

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

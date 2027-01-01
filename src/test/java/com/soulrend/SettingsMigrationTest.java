package com.soulrend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import net.runelite.api.Client;
import net.runelite.client.account.SessionManager;
import net.runelite.client.config.ConfigClient;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ProfileManager;
import net.runelite.client.eventbus.EventBus;
import org.junit.After;
import org.junit.Assume;
import org.junit.Test;

public class SettingsMigrationTest
{
	private static final String GROUP = SoulrendBuild.CONFIG_GROUP;
	private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();

	@After
	public void stop()
	{
		executor.shutdownNow();
	}

	@Test
	public void theRemovedChatHidingOptionIsCleared() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".hideEvidenceSocialChat=true\n"
			+ GROUP + ".socialChatHiddenByDefault=true\n");
		plugin.migrateSettings();
		assertNull(plugin.cfgGet("hideEvidenceSocialChat"));
		assertNull(plugin.cfgGet("socialChatHiddenByDefault"));
	}

	@Test
	public void aStagingTokenIsDroppedWithTheSitePicker() throws Exception
	{
		Assume.assumeFalse(SoulrendBuild.STAGING_ONLY);
		SoulrendPlugin plugin = plugin(GROUP + ".server=STAGING\n" + GROUP + ".playerToken=tok\n");
		plugin.migrateSettings();
		assertNull(plugin.cfgGet("playerToken"));
		assertNull(plugin.cfgGet("server"));
	}

	@Test
	public void aProductionTokenIsKept() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".server=PRODUCTION\n" + GROUP + ".playerToken=tok\n");
		plugin.migrateSettings();
		assertEquals("tok", plugin.cfgGet("playerToken"));
	}

	@Test
	public void whoeverDisabledScreenshotsStaysOff() throws Exception
	{
		for (String key : new String[]{EvidenceConsent.KEY, "evidenceConsentV2"})
		{
			SoulrendPlugin plugin = plugin(GROUP + ".playerToken=tok\n" + GROUP + ".automaticEvidence=false\n"
				+ GROUP + "." + key + "=" + EvidenceConsent.marker("tok") + "\n");
			plugin.migrateSettings();
			assertEquals("false", plugin.cfgGet("automaticEvidence"));
		}
	}

	@Test
	public void aSavedOffThatNobodyChoseFollowsTheNewDefaultOnce() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".automaticEvidence=false\n");
		plugin.migrateSettings();
		assertEquals("true", plugin.cfgGet("automaticEvidence"));
		plugin.cfgSet("automaticEvidence", "false");
		plugin.migrateSettings();
		assertEquals("a later choice is kept", "false", plugin.cfgGet("automaticEvidence"));
	}

	@Test
	public void killcamSettingsFollowTheNewDefaultOnceInTheTestBuildOnly() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".killcamMouse=false\n" + GROUP + ".proofKillcams=false\n");
		plugin.migrateSettings();
		// The bingo killcam setting is part of "killcams" since the settings were merged.
		for (String key : new String[]{"killcamMouse", "killcams"})
		{
			assertEquals(key, String.valueOf(SoulrendBuild.STAGING_ONLY), plugin.cfgGet(key));
			plugin.cfgSet(key, "false");
			plugin.migrateSettings();
			assertEquals("a later choice is kept", "false", plugin.cfgGet(key));
		}
	}

	@Test
	public void theBoardOnScreenIsSwitchedOffOnce() throws Exception
	{
		assertFalse(new SoulrendConfig() {}.boardOnScreen());
		SoulrendPlugin plugin = migrated("boardOnScreen=true");
		assertEquals("false", plugin.cfgGet("boardOnScreen"));
		plugin.cfgSet("boardOnScreen", "true");
		plugin.migrateSettings();
		assertEquals("a later choice is kept", "true", plugin.cfgGet("boardOnScreen"));
	}

	@Test
	public void switchedOffPartsOfMergedSettingsStayOff() throws Exception
	{
		SoulrendPlugin plugin = migrated("attemptKillcams=false", "proofKillcams=true", "teamCompletionBanner=false", "selfTileBanner=true",
			"fireworks=false", "bingoPopupAnimations=true", "teammateProgressSound=false", "ownProgressSound=true",
			"bannerSound=true", "saveUncertainEvidence=true", "submitInferredDuplicates=false", "killReceipt=false",
			"showCheers=false", "companionReducedMotion=true", "companionMotion=ENHANCED", "quietFights=true", "evidenceCaptureBanner=true");
		assertEquals("false", plugin.cfgGet("killcams"));
		assertEquals("MINE", plugin.cfgGet("tilePopups"));
		assertEquals("NO_FIREWORKS", plugin.cfgGet("popupEffects"));
		assertEquals("BIG_MOMENTS", plugin.cfgGet("sounds"));
		assertEquals("KEEP", plugin.cfgGet("unclearDrops"));
		assertEquals("false", plugin.cfgGet("attemptCostOverlay"));
		assertEquals("false", plugin.cfgGet("welcomeBack"));
		assertEquals("PERFORMANCE", plugin.cfgGet("companionMotion"));
		for (String gone : new String[]{"attemptKillcams", "proofKillcams", "teamCompletionBanner", "teammateProgressSound", "bannerSound",
			"showCheers", "companionReducedMotion", "quietFights", "evidenceCaptureBanner"}) assertNull(gone, plugin.cfgGet(gone));
		plugin.cfgSet("killcams", "true");
		plugin.cfgSet("sounds", "EVERYTHING");
		plugin.cfgSet("welcomeBack", "true");
		plugin.migrateSettings();
		assertEquals("a later choice is kept", "true", plugin.cfgGet("killcams"));
		assertEquals("EVERYTHING", plugin.cfgGet("sounds"));
		assertEquals("true", plugin.cfgGet("welcomeBack"));
	}

	@Test
	public void untouchedSettingsKeepWorkingTheSame() throws Exception
	{
		SoulrendPlugin plugin = migrated("attemptKillcams=true", "proofKillcams=true", "teamCompletionBanner=true", "selfTileBanner=true",
			"fireworks=true", "bingoPopupAnimations=true", "teammateProgressSound=true", "bannerSound=true",
			"saveUncertainEvidence=false", "submitInferredDuplicates=false", "companionReducedMotion=false", "companionMotion=ENHANCED");
		assertEquals("true", plugin.cfgGet("killcams"));
		assertEquals("EVERYONE", plugin.cfgGet("tilePopups"));
		assertEquals("FIREWORKS", plugin.cfgGet("popupEffects"));
		assertEquals("EVERYTHING", plugin.cfgGet("sounds"));
		assertEquals("IGNORE", plugin.cfgGet("unclearDrops"));
		assertEquals("ENHANCED", plugin.cfgGet("companionMotion"));
		assertEquals("OFF", migrated("bannerSound=false").cfgGet("sounds"));
		assertEquals("SEND", migrated("saveUncertainEvidence=true", "submitInferredDuplicates=true").cfgGet("unclearDrops"));
		assertNull("a new install has nothing to merge", migrated().cfgGet("sounds"));
	}

	private SoulrendPlugin migrated(String... saved) throws Exception
	{
		StringBuilder file = new StringBuilder(GROUP + ".proofKillcamsOnByDefault=true\n");
		for (String line : saved) file.append(GROUP).append('.').append(line).append('\n');
		SoulrendPlugin plugin = plugin(file.toString());
		plugin.migrateSettings();
		return plugin;
	}

	@Test
	public void aConnectionNeedsNoAnswerBeforeScreenshotsWork() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".playerToken=tok\n");
		plugin.migrateSettings();
		String marker = plugin.cfgGet(EvidenceConsent.KEY);
		assertTrue(EvidenceConsent.enabled(true, "tok", marker));
		assertFalse(EvidenceConsent.enabled(false, "tok", marker));
		plugin.migrateSettings();
		assertEquals("queued screenshots survive a restart", marker, plugin.cfgGet(EvidenceConsent.KEY));
	}

	@Test
	public void aProfileWithoutAConnectionTakesTheOneOfThisComputer() throws Exception
	{
		var folder = Files.createTempDirectory("soulrend-connection-test-").toRealPath();
		var constructor = net.runelite.client.util.Filepath.class.getDeclaredConstructor(java.nio.file.Path.class, java.nio.file.Path.class);
		constructor.setAccessible(true);
		var root = constructor.newInstance(folder, folder);
		try
		{
			for (String saved : new String[]{GROUP + ".playerToken=tok\n", "", GROUP + ".playerToken=\n"})
			{
				SoulrendPlugin plugin = plugin(saved);
				plugin.savedConnection.setDirectory(root);
				plugin.shareConnection();
				assertEquals("tok", plugin.cfgGet("playerToken"));
			}
		}
		finally
		{
			root.deleteRecursively();
		}
	}

	/** A real config store over a temporary file; the player's own RuneLite profile is never opened. */
	private SoulrendPlugin plugin(String saved) throws Exception
	{
		var constructor = ConfigManager.class.getDeclaredConstructor(String.class, ScheduledExecutorService.class,
			EventBus.class, Client.class, Gson.class, ConfigClient.class, ProfileManager.class, SessionManager.class);
		constructor.setAccessible(true);
		ConfigManager config = constructor.newInstance(null, executor, new EventBus(), null, new Gson(), null, null, null);
		var profile = ConfigManager.class.getDeclaredField("configProfile");
		profile.setAccessible(true);
		var data = profile.getType().getDeclaredConstructor(File.class);
		data.setAccessible(true);
		var file = Files.createTempFile("soulrend-settings-test-", ".properties");
		try
		{
			Files.writeString(file, saved);
			profile.set(config, data.newInstance(file.toFile()));
		}
		finally
		{
			Files.delete(file);
		}
		SoulrendPlugin plugin = new SoulrendPlugin();
		plugin.configManager = config;
		return plugin;
	}
}

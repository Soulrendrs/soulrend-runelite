package com.soulrend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
	public void forcedChatHidingIsUndoneOnceAndALaterChoiceIsKept() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".hideEvidenceSocialChat=true\n"
			+ GROUP + ".socialChatHiddenByDefault=true\n");
		plugin.migrateSettings();
		assertEquals("false", plugin.cfgGet("hideEvidenceSocialChat"));

		plugin.cfgSet("hideEvidenceSocialChat", "true");
		plugin.migrateSettings();
		assertEquals("true", plugin.cfgGet("hideEvidenceSocialChat"));
	}

	@Test
	public void installsThatWereNeverSwitchedAreLeftAlone() throws Exception
	{
		SoulrendPlugin plugin = plugin(GROUP + ".hideEvidenceSocialChat=true\n");
		plugin.migrateSettings();
		assertEquals("true", plugin.cfgGet("hideEvidenceSocialChat"));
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

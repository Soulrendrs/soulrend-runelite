package com.soulrend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Method;
import net.runelite.client.config.ConfigItem;
import org.junit.Test;

/** Plugin Hub rules for settings that send data to a third-party server. */
public class ConfigDisclosureTest
{
	private static final String REQUIRED =
		"This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers";

	private final SoulrendConfig defaults = new SoulrendConfig() {};

	@Test
	public void sendingSettingsCarryTheRequiredWarningAndExtrasAreOff() throws Exception
	{
		// The install warning covers the first four; everything else is the player's own choice.
		var sending = new java.util.LinkedHashMap<String, Object>();
		for (String name : new String[]{"automaticEvidence", "recordAttempts", "killcams", "killcamMouse"}) sending.put(name, true);
		sending.put("twoFrameEvidence", false);
		sending.put("liveStatPreview", false);
		sending.put("unclearDrops", UnclearDrops.IGNORE);
		for (var entry : sending.entrySet())
		{
			Method setting = SoulrendConfig.class.getMethod(entry.getKey());
			assertTrue(entry.getKey(), setting.getAnnotation(ConfigItem.class).warning().startsWith(REQUIRED));
			assertEquals(entry.getKey(), entry.getValue(), setting.invoke(defaults));
		}
	}

	@Test
	public void everySettingIsInAGroup()
	{
		for (Method setting : SoulrendConfig.class.getMethods())
		{
			ConfigItem item = setting.getAnnotation(ConfigItem.class);
			if (item != null && !item.hidden()) assertFalse(item.keyName(), item.section().isEmpty());
		}
	}

	@Test
	public void releaseHasNoSitePicker()
	{
		for (Method setting : SoulrendConfig.class.getMethods())
		{
			ConfigItem item = setting.getAnnotation(ConfigItem.class);
			if (item != null) assertFalse("server".equals(item.keyName()));
		}
	}
}

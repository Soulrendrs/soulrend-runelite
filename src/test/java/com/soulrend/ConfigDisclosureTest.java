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
		for (String name : new String[]{"automaticEvidence", "twoFrameEvidence", "liveStatPreview", "submitInferredDuplicates", "proofKillcams",
			"recordAttempts", "attemptKillcams", "killcamMouse"})
		{
			Method setting = SoulrendConfig.class.getMethod(name);
			assertTrue(name, setting.getAnnotation(ConfigItem.class).warning().startsWith(REQUIRED));
			// The install warning covers the screenshots, killcams and Lower the Better; everything else is the player's own choice.
			assertEquals(name, java.util.Set.of("automaticEvidence", "recordAttempts", "attemptKillcams", "killcamMouse", "proofKillcams").contains(name), setting.invoke(defaults));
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

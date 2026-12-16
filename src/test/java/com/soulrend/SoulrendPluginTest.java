package com.soulrend;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class SoulrendPluginTest
{
	/** Staging-locked development client. Never runs the rehosting scenario lab. */
	public static void main(String[] args) throws Exception
	{
		if (!SoulrendBuild.STAGING_ONLY) throw new IllegalStateException("Use ./gradlew -PstagingBuild runClient");
		String dev = System.getProperty("soulrend.site", System.getenv("SOULREND_SITE"));
		if (dev != null && !BingoApiClient.STAGING_SITE.equals(dev)) {
			throw new IllegalArgumentException("Staging launcher refuses a non-staging site");
		}
		BingoApiClient.useDevSite(BingoApiClient.STAGING_SITE);
		ActivityEvidenceContract.setExperimentalUpload(Boolean.parseBoolean(System.getProperty("soulrend.experimentalObjectives", "true")));
		// The existing scenario lab can rehost traffic; it is deliberately not loaded in staging QA.
		ExternalPluginManager.loadBuiltin(SoulrendPlugin.class);
		RuneLite.main(args);
	}
}

package com.soulrend;

import com.soulrend.scenario.SoulrendScenarioPlugin;
import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class SoulrendPluginTest
{
	/**
	 * Dev client only. {@code -Dsoulrend.site=https://beta.soulrend.events} (or env SOULREND_SITE) points it
	 * at beta to try a site that isn't released yet. Sign in again after switching: a token is per site.
	 */
	public static void main(String[] args) throws Exception
	{
		if (!SoulrendBuild.STAGING_ONLY) throw new IllegalStateException("Use ./gradlew -PstagingBuild runClient");
		String dev = System.getProperty("soulrend.site", System.getenv("SOULREND_SITE"));
		if (dev != null && !BingoApiClient.STAGING_SITE.equals(dev)) {
			throw new IllegalArgumentException("Staging launcher refuses a non-staging site");
		}
		BingoApiClient.useDevSite(BingoApiClient.STAGING_SITE);
		ActivityEvidenceContract.setExperimentalUpload(Boolean.parseBoolean(System.getProperty("soulrend.experimentalObjectives", "true")));
		// The scenario lab rides along in the dev client only (::soulrend help) — see resources/scenarios/README.md.
		ExternalPluginManager.loadBuiltin(SoulrendPlugin.class, SoulrendScenarioPlugin.class);
		RuneLite.main(args);
	}
}

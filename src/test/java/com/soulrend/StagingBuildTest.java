package com.soulrend;

import net.runelite.client.config.ConfigGroup;
import net.runelite.client.plugins.PluginDescriptor;
import okhttp3.HttpUrl;
import org.junit.Assume;
import org.junit.Test;

import static org.junit.Assert.*;

/** Offline checks against the actual staging-compiled classes, not production or a live server. */
public class StagingBuildTest {
    @Test public void stagingArtifactUsesIsolatedIdentityAndFixedOrigin() {
        Assume.assumeTrue("Run with -PstagingBuild", SoulrendBuild.STAGING_ONLY);
        assertEquals("soulrendbingo-staging", SoulrendConfig.class.getAnnotation(ConfigGroup.class).value());
        assertEquals("soulrend-bingo-staging", SoulrendPlugin.class.getAnnotation(PluginDescriptor.class).internalName());
        assertEquals("https://staging.soulrend.events", BingoApiClient.site());
        String original = BingoApiClient.site;
        try {
            try {
                BingoApiClient.useDevSite(BingoApiClient.CANONICAL_SITE);
                fail("Production override must be refused");
            } catch (IllegalArgumentException expected) { }
            BingoApiClient.site = BingoApiClient.CANONICAL_SITE;
            assertEquals(BingoApiClient.STAGING_SITE, BingoApiClient.site());
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.CANONICAL_SITE + "/api/runelite/v1/me"), "GET"));
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse("https://staging.soulrend.events.evil.test/api/runelite/v1/me"), "GET"));
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse("http://staging.soulrend.events/api/runelite/v1/me"), "GET"));
            assertTrue(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.STAGING_SITE + "/api/runelite/v1/me"), "GET"));
            assertFalse(DeviceSignIn.isConfiguredHomeUrl(BingoApiClient.site(),
                BingoApiClient.CANONICAL_SITE + "/runelite/connect/"));
            assertTrue(DeviceSignIn.isConfiguredHomeUrl(BingoApiClient.site(),
                BingoApiClient.STAGING_SITE + "/runelite/connect/"));
            BingoApiClient.useDevSite(BingoApiClient.STAGING_SITE);
            assertEquals(BingoApiClient.STAGING_SITE, BingoApiClient.site());
        } finally {
            BingoApiClient.site = original;
        }
    }

    @Test public void defaultBuildRetainsExistingConfigurationIdentity() {
        Assume.assumeFalse(SoulrendBuild.STAGING_ONLY);
        assertEquals("soulrendbingo", SoulrendConfig.class.getAnnotation(ConfigGroup.class).value());
        assertEquals("soulrend-bingo", SoulrendPlugin.class.getAnnotation(PluginDescriptor.class).internalName());
    }
}

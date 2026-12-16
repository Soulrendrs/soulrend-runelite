package com.soulrend;

import net.runelite.client.config.ConfigGroup;
import net.runelite.client.plugins.PluginDescriptor;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.Protocol;
import okhttp3.MediaType;
import com.google.gson.Gson;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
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

    @Test public void stagingHttpGateRejectsProductionBeforeTransport() throws Exception {
        Assume.assumeTrue("Run with -PstagingBuild", SoulrendBuild.STAGING_ONLY);
        BingoApiClient api = new BingoApiClient(new Gson(), new OkHttpClient());
        AtomicInteger transports = new AtomicInteger();
        // This terminal interceptor is installed AFTER the production route/origin gate.
        // Every allowed request is satisfied here: the test never contacts a network.
        OkHttpClient offline = api.readClient.newBuilder().addInterceptor(chain -> {
            transports.incrementAndGet();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(ResponseBody.create(MediaType.parse("application/json"), "{}")).build();
        }).build();
        String[] denied = {
            BingoApiClient.CANONICAL_SITE + "/api/runelite/v1/me",
            BingoApiClient.CANONICAL_SITE + "/api/runelite/v1/events/1/evidence",
            "https://staging.soulrend.events.evil.test/api/runelite/v1/me"
        };
        for (String url : denied) {
            try (Response ignored = offline.newCall(new Request.Builder().url(url).build()).execute()) {
                fail("Off-origin request reached transport");
            } catch (IOException expected) { }
        }
        assertEquals(0, transports.get());
        try (Response response = offline.newCall(new Request.Builder()
                .url(BingoApiClient.STAGING_SITE + "/api/runelite/v1/me").build()).execute()) {
            assertEquals(200, response.code());
        }
        assertEquals(1, transports.get());
        assertEquals(BingoApiClient.STAGING_SITE, api.siteLink(BingoApiClient.CANONICAL_SITE + "/events/1/"));
        assertFalse(api.readClient.followRedirects());
        assertFalse(api.readClient.followSslRedirects());
    }

    @Test public void stagingCatalogUsesNegotiatedScopedReadAndNeverWrites() {
        Assume.assumeTrue("Run with -PstagingBuild", SoulrendBuild.STAGING_ONLY);
        AtomicInteger transports = new AtomicInteger();
        String token = "srp_" + "a".repeat(43);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            transports.incrementAndGet();
            assertEquals("GET", request.method());
            assertEquals("staging.soulrend.events", request.url().host());
            assertEquals("https", request.url().scheme());
            assertEquals("/api/runelite/v1/events", request.url().encodedPath());
            assertEquals("1", request.url().queryParameter("companion_schema"));
            assertEquals("sidebar", request.url().queryParameter("view"));
            assertEquals("Fixture Hero", request.url().queryParameter("character"));
            assertEquals("Bearer " + token, request.header("Authorization"));
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(ResponseBody.create(MediaType.parse("application/json"),
                    "{\"companion_schema\":1,\"companion_state\":\"no_available_events\","
                    + "\"companion_events\":[],\"companion_activity\":[],\"companion_truncated\":false}")).build();
        }).build();
        BingoApiClient api = new BingoApiClient(new Gson(), fixture);
        api.configure(token);
        api.setCurrentRsn("Fixture Hero");
        assertEquals(CompanionCatalogResponse.State.READY, api.companionCatalog(token, "Fixture Hero").state);
        assertEquals(1, transports.get());
        assertEquals(CompanionCatalogResponse.State.PAUSED, api.companionCatalog(token, "Other Hero").state);
        assertEquals(CompanionCatalogResponse.State.PAUSED, api.companionCatalog("other-token", "Fixture Hero").state);
        assertEquals(1, transports.get());
    }

    @Test public void stagingLiveSocketTargetsStagingEvenWhenSiteFieldIsTampered() {
        Assume.assumeTrue("Run with -PstagingBuild", SoulrendBuild.STAGING_ONLY);
        String original = BingoApiClient.site;
        try {
            BingoApiClient.site = BingoApiClient.CANONICAL_SITE;
            Request live = BingoApiClient.soulrendLiveRequest("srp_" + "b".repeat(43), "Fixture Hero");
            assertNotNull(live);
            assertEquals("staging.soulrend.events", live.url().host());
            assertEquals(BingoApiClient.STAGING_SITE, live.header("Origin"));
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

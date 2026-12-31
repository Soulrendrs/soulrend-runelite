package com.soulrend;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The shared request helpers in BingoApiClient, driven through a canned-response interceptor. */
public class ApiClientHttpTest
{
	private final List<Request> seen = new ArrayList<>();
	private final List<String> bodies = new ArrayList<>();
	private int code = 200;
	private String reply = "{}";
	private String etag;

	private BingoApiClient client()
	{
		OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
		{
			Request r = chain.request();
			seen.add(r);
			Buffer b = new Buffer();
			if (r.body() != null)
			{
				r.body().writeTo(b);
			}
			bodies.add(b.readUtf8());
			Response.Builder rb = new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("x")
				.body(ResponseBody.create(MediaType.parse("application/json"), reply));
			if (etag != null)
			{
				rb.header("ETag", etag);
			}
			return rb.build();
		}).build();
		BingoApiClient c = new BingoApiClient(new Gson(), http);
		c.configure("tok");
		return c;
	}

    @Test
    public void evidenceUploadReadsTheServerDecisionAndKeepsTheHttpStatus() throws IOException {
        var client = client();
        var proof = new PendingSubmissionStore.PendingSubmission();
        proof.runeliteCaptureId = "123e4567-e89b-12d3-a456-426614174000";
        proof.capturedRsn = "Player";
        proof.eventId = 12;
        proof.tileId = 34;
        proof.evidenceKind = "drop";
        proof.evidenceSource = "npc";
        proof.evidenceId = 995;
        proof.amount = 5;
        reply = "{\"proof_id\":1,\"status\":\"approved\"}";
        var accepted = client.uploadEvidence(proof, "token", new byte[]{1}, false);
        assertEquals(200, accepted.httpStatus);
        assertEquals("approved", accepted.proofStatus);
        assertEquals("/api/runelite/v1/events/12/evidence", seen.get(0).url().encodedPath());
        assertFalse(bodies.get(0).contains("approved"));

        code = 429;
        reply = "{\"status\":\"approved\"}";
        var limited = client.uploadEvidence(proof, "token", new byte[]{1}, false);
        assertEquals(429, limited.httpStatus);
        assertNull(limited.proofStatus);

        code = 200;
        reply = "not JSON";
        var unknown = client.uploadEvidence(proof, "token", new byte[]{1}, false);
        assertEquals(200, unknown.httpStatus);
        assertNull(unknown.proofStatus);
    }

    @Test
    public void aPictureTheSiteDoesNotHaveIsNotAskedAgainWithEveryChange() throws InterruptedException {
        var client = client();
        code = 404;
        for (int i = 0; i < 3; i++) {
            var answered = new java.util.concurrent.CountDownLatch(1);
            client.objectiveIcon("/runescape-assets/npc-icon/415/", icon -> {
                assertNull(icon);
                answered.countDown();
            });
            assertTrue(answered.await(5, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(1, seen.size());
    }

    @Test
    public void devicePairingUsesOnlyFirstPartyRouteAndNonSecretMetadata() {
        BingoApiClient c = client();
        reply = "{\"device_code\":\"secret\",\"user_code\":\"ABCD-EFGH\"}";
        BingoApiClient.DeviceAuthStart start = c.authStart();
        assertEquals("ABCD-EFGH", start.user_code);
        assertEquals("/api/runelite/v1/device/start", seen.get(0).url().encodedPath());
        assertTrue(bodies.get(0).contains("\"device_name\""));
        assertTrue(bodies.get(0).contains("\"plugin_version\""));
        assertFalse(bodies.get(0).contains("playerToken"));
        assertFalse(bodies.get(0).contains("installation_id"));
    }

    @Test
    public void explicit401RevocationDiffersFromTransientServerFailures() {
        BingoApiClient c = client();
        code = 401;
        assertEquals(Boolean.FALSE, c.tokenStillValid("token"));
        code = 500;
        assertNull(c.tokenStillValid("token"));
        code = 200;
        reply = "{\"username\":\"player\",\"device\":{\"name\":\"Gaming PC\",\"activated\":true}}";
        assertEquals(Boolean.TRUE, c.tokenStillValid("token"));
        BingoApiClient.RuneLiteIdentity identity = c.identityForToken("token");
        assertEquals("player", identity.username);
        assertEquals("Gaming PC", identity.device.name);
    }

    @Test
    public void bingoReadDistinguishesRevokedSessionAndRecovery() {
        BingoApiClient c = client();
        code = 401;
        reply = "{\"error\":\"unauthorized\"}";
        assertNull(c.bingoRead("", "test-bearer", "My Character", BingoApiClient.EventList.class));
        assertEquals(401, c.lastBingoHttpStatus);
        assertEquals("Bearer test-bearer", seen.get(0).header("Authorization"));
        assertEquals("My Character", seen.get(0).url().queryParameter("character"));

        code = 200;
        reply = "{\"username\":\"member\",\"events\":[]}";
        BingoApiClient.EventList recovered = c.bingoRead("", "test-bearer", "My Character", BingoApiClient.EventList.class);
        assertEquals("member", recovered.username);
        assertEquals(200, c.lastBingoHttpStatus);
    }

    @Test
    public void renameRecoveryOnlyForCurrentCharacterAndOnlyOncePerHour() {
        BingoApiClient c = client();
        c.playerToken = "test-bearer";
        c.setCurrentRsn("New Name");
        reply = "{\"username\":\"member\",\"events\":[],\"rename_check_available\":true}";
        c.bingoEvents("test-bearer", "Other Name");
        assertEquals(1, seen.size());
        c.bingoEvents("test-bearer", "New Name");
        assertEquals(3, seen.size());
        assertEquals("POST", seen.get(2).method());
        assertEquals("/api/runelite/v1/character/verify", seen.get(2).url().encodedPath());
        assertEquals("New Name", seen.get(2).url().queryParameter("character"));
        assertEquals("Bearer test-bearer", seen.get(2).header("Authorization"));
        c.bingoEvents("test-bearer", "New Name");
        assertEquals(4, seen.size());
    }

    @Test
    public void olderServerWithoutRenameFlagDoesNotTriggerVerification() {
        BingoApiClient c = client();
        c.playerToken = "test-bearer";
        c.setCurrentRsn("New Name");
        reply = "{\"username\":\"member\",\"events\":[]}";
        c.bingoEvents("test-bearer", "New Name");
        assertEquals(1, seen.size());
    }




    @Test
    public void oversizedJsonIsRejectedBeforeParsing() throws IOException {
        try (var body = ResponseBody.create(MediaType.parse("application/json"), "x".repeat((int) BingoApiClient.MAX_JSON_RESPONSE_BYTES + 1))) {
            try {
                BingoApiClient.boundedResponse(body);
                fail("oversized response accepted");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("size limit"));
            }
        }
        try (var body = ResponseBody.create(MediaType.parse("application/json"), "{}")) {
            assertEquals("{}", BingoApiClient.boundedResponse(body));
        }
    }

	@Test
	public void siteLinksStayOnTheSitesHost()
	{
		BingoApiClient c = client();
		String link = c.siteLink("/p/Zezima?tab=records");
		assertTrue(link, link.endsWith("/p/Zezima?tab=records"));
		assertEquals(okhttp3.HttpUrl.parse(c.rootUrl("/")).host(), okhttp3.HttpUrl.parse(link).host());
	}


	@Test
	public void signOutRevokesTheTokenItHeldAndIgnoresAnOlderSite() throws Exception
	{
		BingoApiClient c = client();
		code = 404;
		reply = "<html>Not found</html>";
		c.revokeToken();
		// The sign-out clears the token straight after; the request already carries the old one.
		c.configure("");
		long until = System.currentTimeMillis() + 5000;
		while (seen.isEmpty() && System.currentTimeMillis() < until)
		{
			Thread.sleep(10);
		}
		assertEquals(1, seen.size());
		assertEquals("POST", seen.get(0).method());
		assertEquals("/api/runelite/v1/session/revoke", seen.get(0).url().encodedPath());
		assertEquals("Bearer tok", seen.get(0).header("Authorization"));

		// Signed out already: nothing to revoke, nothing sent.
		c.revokeToken();
		Thread.sleep(100);
		assertEquals(1, seen.size());
	}

}

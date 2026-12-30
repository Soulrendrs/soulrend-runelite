package com.soulrend;

import com.google.gson.Gson;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The on-disk stores went unexercised for a while (they never got their folders), so whatever users
 * have lying around — no folder, an empty one, a half-written file — must read as "nothing there".
 */
public class DiskFilesTest
{
	private Path tmp;
	private Filepath root;
	private String previousSite;

	@Before
	public void setUp() throws Exception
	{
		org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
		previousSite = BingoApiClient.site();
		BingoApiClient.useDevSite("http://127.0.0.1:9");
		tmp = Files.createTempDirectory("soulrend-diskfiles");
		// Filepath has no public way in outside the client; a test-only reflective root.
		Constructor<Filepath> c = Filepath.class.getDeclaredConstructor(Path.class, Path.class);
		c.setAccessible(true);
		root = c.newInstance(tmp, tmp);
	}

	@After
	public void tearDown() throws Exception
	{
		try {
			if (root != null) root.deleteRecursively();
		} finally {
			if (previousSite != null) BingoApiClient.useDevSite(previousSite);
		}
	}

	@Test
	public void absentEmptyAndTruncatedFilesReadAsNothing() throws Exception
	{
		Gson gson = new Gson();
		Filepath dir = root.joinSegment("missing");
		assertTrue(DiskFiles.listFiles(dir, n -> true).isEmpty());
		assertTrue(DiskFiles.listFiles(null, n -> true).isEmpty());
		assertNull(DiskFiles.readJson(gson, dir.joinSegment("x.json"), PendingSubmissionStore.PendingSubmission.class));
		assertNull(DiskFiles.readJson(gson, null, PendingSubmissionStore.PendingSubmission.class));

		Filepath empty = root.joinSegment("empty.json");
		empty.write(new byte[0]);
		assertNull(DiskFiles.readJson(gson, empty, PendingSubmissionStore.PendingSubmission.class));
		Filepath cut = root.joinSegment("cut.json");
		cut.write("{\"savedAt\": 5, \"kc\": {\"Zul");
		assertNull(DiskFiles.readJson(gson, cut, PendingSubmissionStore.PendingSubmission.class));
	}

	@Test
	public void listFilesIsOneLevelAndFiltersByName() throws Exception
	{
		root.joinSegment("a.json").write("{}");
		root.joinSegment("b.png").write("x");
		Filepath sub = root.joinSegment("sounds");
		sub.createDirectories();
		sub.joinSegment("c.json").write("{}");
		List<Filepath> json = DiskFiles.listFiles(root, n -> n.endsWith(".json"));
		assertEquals(1, json.size());
		assertEquals("a.json", json.get(0).getFileName());
	}

    private PendingSubmissionStore.PendingSubmission nativeProof(int tile) {
        var p = new PendingSubmissionStore.PendingSubmission();
        p.tileId = tile;
        p.eventId = 1;
        p.timestamp = System.currentTimeMillis();
        p.runeliteCaptureId = java.util.UUID.randomUUID().toString();
        p.runeliteSession = DiskFiles.fingerprint("test-token");
        p.capturedRsn = "Player One";
        p.evidenceKind = "drop";
        p.evidenceId = 1;
        p.amount = 1;
        p.evidenceSource = "npc";
        p.label = "Bingo evidence";
        return p;
    }

    @Test
    public void nativeQueueRoundTripsAndRejectsInvalidScope() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        assertTrue(store.loadAll().isEmpty());
        var p = nativeProof(7);
        assertNotNull(store.save(p, new byte[]{1, 2, 3}));
        var invalid = nativeProof(8);
        invalid.runeliteSession = null;
        assertNull(store.save(invalid, new byte[]{1}));
        invalid.runeliteSession = p.runeliteSession;
        invalid.runeliteCaptureId = "../foreign";
        assertNull(store.save(invalid, new byte[]{1}));
        var all = store.loadAll();
        assertEquals(1, all.size());
        assertEquals(p.runeliteCaptureId, all.get(0).runeliteCaptureId);
        assertEquals(3, store.readScreenshot(all.get(0)).length);
        assertTrue(all.get(0).belongsTo(p.runeliteSession, "player_one"));
        assertTrue(!all.get(0).belongsTo(p.runeliteSession, "Other"));
        assertTrue(!all.get(0).belongsTo(DiskFiles.fingerprint("other-token"), "Player One"));
    }

    @Test
    public void oldProofsAreNotReplayedAndOnlyExpiredPairsArePruned() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var dir = store.dir();
        long now = System.currentTimeMillis();
        dir.joinSegment("7-1.json").write("{\"timestamp\":" + now + ",\"facts\":[{\"k\":\"loot\"}]}");
        dir.joinSegment("7-1.jpg").write(new byte[]{1});
        dir.joinSegment("8-1.json").write("{\"timestamp\":" + (now - PendingSubmissionStore.MAX_AGE_MS - 1000) + ",\"screenshotFile\":\"7-1.jpg\"}");
        dir.joinSegment("8-1.jpg").write(new byte[]{2});
        dir.joinSegment("other.json").write("{\"timestamp\":1}");
        assertTrue(store.loadAll().isEmpty());
        assertTrue(dir.joinSegment("7-1.json").exists());
        assertTrue(dir.joinSegment("7-1.jpg").exists());
        assertTrue(!dir.joinSegment("8-1.json").exists());
        assertTrue(!dir.joinSegment("8-1.jpg").exists());
        assertTrue(dir.joinSegment("other.json").exists());
    }

    @Test
    public void mismatchedMetadataCannotReadOrDeleteAnotherCapture() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var first = nativeProof(7);
        var second = nativeProof(8);
        String base = store.save(first, new byte[]{1});
        assertNotNull(base);
        assertNotNull(store.save(second, new byte[]{2}));
        first.screenshotFile = second.screenshotFile;
        store.dir().joinSegment(base + ".json").write(new Gson().toJson(first));
        assertNull(store.readScreenshot(first));
        store.remove(first);
        assertEquals(1, store.loadAll().size());
        assertEquals(2, (int) store.readScreenshot(second)[0]);
        assertTrue(store.dir().joinSegment(base + ".json").exists());
    }

    @Test
    public void expiredNativeCaptureIsRemovedWithoutAffectingCurrentEvidence() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var old = nativeProof(1);
        old.timestamp -= PendingSubmissionStore.MAX_AGE_MS + 1000;
        String base = store.save(old, new byte[]{1});
        assertNotNull(base);
        var current = nativeProof(2);
        assertNotNull(store.save(current, new byte[]{2}));
        assertEquals(1, store.loadAll().size());
        assertTrue(!store.dir().joinSegment(base + ".json").exists());
        assertNull(store.readScreenshot(old));
        assertEquals(2, (int) store.readScreenshot(current)[0]);
    }
    @Test
    public void agedNativeOrphansAndCorruptMetadataExpireWithoutTouchingOtherFiles() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var dir = store.dir();
        var proof = nativeProof(7);
        String base = PendingSubmissionStore.captureBase(proof);
        dir.joinSegment(base + ".jpg").write(new byte[]{1});
        dir.joinSegment(base + ".json").write("{");
        dir.joinSegment(base + ".png.tmp").write(new byte[]{2});
        dir.joinSegment("manual.jpg").write(new byte[]{3});
        var old = java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - PendingSubmissionStore.MAX_AGE_MS - 1000);
        for (String name : List.of(base + ".jpg", base + ".json", base + ".png.tmp", "manual.jpg")) {
            Files.setLastModifiedTime(tmp.resolve("pending").resolve(name), old);
        }
        var recent = PendingSubmissionStore.captureBase(nativeProof(8));
        dir.joinSegment(recent + ".jpg").write(new byte[]{4});
        assertTrue(store.loadAll().isEmpty());
        assertTrue(!dir.joinSegment(base + ".jpg").exists());
        assertTrue(!dir.joinSegment(base + ".json").exists());
        assertTrue(!dir.joinSegment(base + ".png.tmp").exists());
        assertTrue(dir.joinSegment("manual.jpg").exists());
        assertTrue(dir.joinSegment(recent + ".jpg").exists());
    }

    @Test
    public void oversizedQueueFilesAreNotReadOrSaved() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var proof = nativeProof(7);
        assertNull(store.save(proof, new byte[PendingSubmissionStore.MAX_SCREENSHOT_BYTES + 1]));
        String base = store.save(proof, new byte[]{1});
        assertNotNull(base);
        store.dir().joinSegment(proof.screenshotFile).write(new byte[PendingSubmissionStore.MAX_SCREENSHOT_BYTES + 1]);
        assertNull(store.readScreenshot(proof));
        store.dir().joinSegment(base + ".json").write(new byte[PendingSubmissionStore.MAX_METADATA_BYTES + 1]);
        assertTrue(store.loadAll().isEmpty());
    }

    @Test
    public void fullQueueRejectsNewCaptureWithoutEvictingExistingFiles() throws Exception {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var first = nativeProof(7);
        assertNotNull(store.save(first, new byte[]{1}));
        var dir = store.dir();
        for (int i = 2; i < PendingSubmissionStore.MAX_NATIVE_FILES; i++) {
            String base = PendingSubmissionStore.captureBase(nativeProof(i + 10));
            dir.joinSegment(base + ".jpg").write(new byte[]{2});
        }
        assertNull(store.save(nativeProof(8), new byte[]{3}));
        assertNotNull(store.readScreenshot(first));
    }

    @Test
    public void withdrawalRemovesOnlyMatchingSessionAndObsoleteConsent() {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var old = nativeProof(7);
        old.consentMarker = EvidenceConsent.freshMarker("test-token");
        var current = nativeProof(8);
        current.consentMarker = EvidenceConsent.freshMarker("test-token");
        var other = nativeProof(9);
        other.runeliteSession = DiskFiles.fingerprint("other-token");
        other.consentMarker = EvidenceConsent.freshMarker("other-token");
        assertNotNull(store.save(old, new byte[]{1}));
        assertNotNull(store.save(current, new byte[]{2}));
        assertNotNull(store.save(other, new byte[]{3}));
        store.discardUnauthorized(current.runeliteSession, current.consentMarker);
        assertNull(store.readScreenshot(old));
        assertNotNull(store.readScreenshot(current));
        assertNotNull(store.readScreenshot(other));
        store.discardUnauthorized(current.runeliteSession, null);
        assertNull(store.readScreenshot(current));
        assertNotNull(store.readScreenshot(other));
    }
    @Test
    public void uploadQueueConsentCleanupAndReadUseOneScan() {
        class CountingStore extends PendingSubmissionStore {
            int scans;
            CountingStore() { super(new Gson()); }
            @Override synchronized List<PendingSubmission> loadAll() {
                scans++;
                return super.loadAll();
            }
        }
        var store = new CountingStore();
        store.setRoot(root.joinSegment("pending"));
        var old = nativeProof(7);
        old.consentMarker = EvidenceConsent.freshMarker("test-token");
        var current = nativeProof(8);
        current.consentMarker = EvidenceConsent.freshMarker("test-token");
        var other = nativeProof(9);
        other.runeliteSession = DiskFiles.fingerprint("other-token");
        other.consentMarker = EvidenceConsent.freshMarker("other-token");
        var expired = nativeProof(10);
        expired.consentMarker = current.consentMarker;
        expired.timestamp -= PendingSubmissionStore.MAX_AGE_MS + 1000;
        assertNotNull(store.save(old, new byte[]{1}));
        assertNotNull(store.save(current, new byte[]{2}));
        assertNotNull(store.save(other, new byte[]{3}));
        assertNotNull(store.save(expired, new byte[]{4}));

        var pending = store.loadAndDiscardUnauthorized(current.runeliteSession, current.consentMarker);
        assertEquals(1, store.scans);
        assertEquals(2, pending.size());
        assertTrue(pending.stream().anyMatch(p -> p.runeliteCaptureId.equals(current.runeliteCaptureId)));
        assertTrue(pending.stream().anyMatch(p -> p.runeliteCaptureId.equals(other.runeliteCaptureId)));
        assertNull(store.readScreenshot(old));
        assertNull(store.readScreenshot(expired));
        assertNotNull(store.readScreenshot(current));
        assertNotNull(store.readScreenshot(other));
        assertEquals(1, store.loadAndDiscardUnauthorized(current.runeliteSession, null).size());
        assertNull(store.readScreenshot(current));
        assertNotNull(store.readScreenshot(other));
    }

    @Test
    public void periodicCleanupScansOnceAndPreservesScopeEvenWithoutCurrentToken() {
        class CountingStore extends PendingSubmissionStore {
            int scans;
            CountingStore() { super(new Gson()); }
            @Override synchronized List<PendingSubmission> loadAll() {
                scans++;
                return super.loadAll();
            }
        }
        var store = new CountingStore();
        store.setRoot(root.joinSegment("pending"));
        var current = nativeProof(11);
        current.consentMarker = EvidenceConsent.freshMarker("test-token");
        var other = nativeProof(12);
        other.runeliteSession = DiskFiles.fingerprint("other-token");
        other.consentMarker = EvidenceConsent.freshMarker("other-token");
        var expired = nativeProof(13);
        expired.timestamp -= PendingSubmissionStore.MAX_AGE_MS + 1000;
        assertNotNull(store.save(current, new byte[]{1}));
        assertNotNull(store.save(other, new byte[]{2}));
        assertNotNull(store.save(expired, new byte[]{3}));
        var plugin = new SoulrendPlugin() {
            @Override String cfgGet(String key) { return current.consentMarker; }
        };
        plugin.pendingSubmissionStore = store;
        plugin.config = new SoulrendConfig() {
            @Override public String playerToken() { return ""; }
        };
        plugin.pruneCurrentEvidence("", true);
        assertEquals(1, store.scans);
        assertNull(store.readScreenshot(expired));
        assertNotNull(store.readScreenshot(current));
        // A stale event from an earlier credential must not remove either device.
        plugin.config = new SoulrendConfig() {
            @Override public String playerToken() { return "test-token"; }
            @Override public boolean automaticEvidence() { return true; }
        };
        plugin.pruneCurrentEvidence(other.runeliteSession, true);
        assertEquals(2, store.scans);
        assertNotNull(store.readScreenshot(other));
        plugin.pruneCurrentEvidence(current.runeliteSession, true);
        assertEquals(3, store.scans);
        assertNotNull(store.readScreenshot(current));
        plugin.config = new SoulrendConfig() {
            @Override public String playerToken() { return "test-token"; }
            @Override public boolean automaticEvidence() { return false; }
        };
        plugin.pruneCurrentEvidence(current.runeliteSession, true);
        assertEquals(4, store.scans);
        assertNull(store.readScreenshot(current));
        assertNotNull(store.readScreenshot(other));
    }

    @Test
    public void characterOptOutOnlyDiscardsMatchingDeviceAndCharacter() {
        var store = new PendingSubmissionStore(new Gson());
        store.setRoot(root.joinSegment("pending"));
        var optedOut = nativeProof(7);
        var otherCharacter = nativeProof(8);
        otherCharacter.capturedRsn = "Other";
        var otherDevice = nativeProof(9);
        otherDevice.runeliteSession = DiskFiles.fingerprint("other-token");
        assertNotNull(store.save(optedOut, new byte[]{1}));
        assertNotNull(store.save(otherCharacter, new byte[]{2}));
        assertNotNull(store.save(otherDevice, new byte[]{3}));
        store.discardCharacter(optedOut.runeliteSession, optedOut.capturedRsn);
        assertNull(store.readScreenshot(optedOut));
        assertNotNull(store.readScreenshot(otherCharacter));
        assertNotNull(store.readScreenshot(otherDevice));
    }
}

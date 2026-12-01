package com.soulrend;

import lombok.Setter;
import com.google.gson.*;
import javax.inject.*;
import net.runelite.client.util.Filepath;

import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

/** Native evidence queue only. Historical proofs are never converted or replayed. */
@Singleton
public class PendingSubmissionStore {
    static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final Pattern NATIVE_JSON = Pattern.compile("runelite-(?:0|[1-9][0-9]*)-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");
    static final int MAX_METADATA_BYTES = 256 * 1024;
    static final int MAX_SCREENSHOT_BYTES = 16 * 1024 * 1024;
    static final int MAX_NATIVE_FILES = 200;
    static final long MAX_QUEUE_BYTES = 256L * 1024 * 1024;
    private static final Pattern NATIVE_FILE = Pattern.compile(
        "runelite-(?:0|[1-9][0-9]*)-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(json|jpg|png)(\\.tmp)?");
    private static final Pattern LEGACY_JSON = Pattern.compile("[0-9]+-[0-9]+\\.json");

    @Setter volatile Filepath root;
    final Gson gson;

    @Inject
    PendingSubmissionStore(Gson gson) {
        this.gson = gson.newBuilder().setPrettyPrinting().create();
    }

    static class PendingSubmission {
        String runeliteCaptureId;
        String runeliteSession;
        String consentMarker;
        String evidenceKind;
        boolean manualOnly, inferredDuplicate;
        String manualReason;
        JsonObject itemBatch;
        JsonObject activityEvidence;
        String activityEpoch;
        String combatFact;
        String evidenceName;
        transient String verificationCodeword; // Already baked into the image; no need to retain separately.
        String objectiveName;
        String evidenceIconPath;
        int evidenceId;
        String evidenceSource;
        boolean evidenceRepeat;
        int eventId;
        int tileId;
        int amount;
        String label;
        String screenshotFile;
        long timestamp;
        String capturedRsn;

        boolean belongsTo(String session, String character) {
            return session != null && session.equals(runeliteSession) && Rsn.same(character, capturedRsn);
        }
    }

    /** Bind metadata to its own capture; never follow filenames supplied by old or corrupt JSON. */
    static String captureBase(PendingSubmission sub) {
        if (sub == null || sub.tileId < 0 || (sub.tileId == 0 && (!sub.manualOnly || !"uncertain".equals(sub.evidenceKind)))
            || sub.eventId <= 0 || sub.timestamp <= 0
            || sub.amount <= 0 || sub.evidenceKind == null || sub.evidenceKind.isBlank()
            || sub.capturedRsn == null || sub.capturedRsn.isBlank()
            || sub.runeliteSession == null || !sub.runeliteSession.matches("[0-9a-f]{16}")
            || sub.runeliteCaptureId == null) return null;
        try {
            var uuid = UUID.fromString(sub.runeliteCaptureId);
            if (!uuid.toString().equals(sub.runeliteCaptureId)) return null;
            return "runelite-" + sub.tileId + "-" + uuid;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String screenshotBase(PendingSubmission sub) {
        var base = captureBase(sub);
        if (base == null) return null;
        return (base + ".jpg").equals(sub.screenshotFile) || (base + ".png").equals(sub.screenshotFile)
            ? base : null;
    }

    Filepath dir() {
        return DiskFiles.ensureDir(root);
    }

    synchronized String save(PendingSubmission sub, byte[] image) {
        var id = captureBase(sub);
        if (id == null || image == null || image.length == 0 || image.length > MAX_SCREENSHOT_BYTES) return null;
        var dir = dir();
        if (dir == null) return null;
        var ext = BingoApiClient.isJpeg(image) ? ".jpg" : ".png";
        var file = dir.joinSegment(id + ext);
        try {
            sub.screenshotFile = id + ext;
            byte[] metadata = gson.toJson(sub).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (metadata.length > MAX_METADATA_BYTES) return null;
            pruneExpiredNativeFiles(dir, System.currentTimeMillis());
            if (!hasQueueCapacity(dir, (long) image.length + metadata.length)) return null;
            DiskFiles.writeAtomic(file, image);
            DiskFiles.writeAtomic(dir.joinSegment(id + ".json"), metadata);
            return id;
        } catch (IOException | RuntimeException e) {
            DiskFiles.deleteQuietly(file);
            return null;
        }
    }

    /** Only the native queue can be uploaded; old files keep the existing seven-day local lifetime. */
    synchronized List<PendingSubmission> loadAll() {
        List<PendingSubmission> result = new ArrayList<>();
        var dir = dir();
        var now = System.currentTimeMillis();
        pruneExpiredNativeFiles(dir, now);
        for (Filepath f : DiskFiles.listFiles(dir, n -> NATIVE_JSON.matcher(n).matches() || LEGACY_JSON.matcher(n).matches())) {
            String name = f.getFileName();
            if (LEGACY_JSON.matcher(name).matches()) {
                var old = readMetadata(f, JsonObject.class);
                if (old != null && old.has("timestamp")) {
                    try {
                        long at = old.get("timestamp").getAsLong();
                        if (at > 0 && now - at > MAX_AGE_MS) prunePair(dir, name.substring(0, name.length() - 5));
                    } catch (RuntimeException ignored) {
                        // Unknown metadata: leave untouched rather than guessing at ownership or age.
                    }
                }
                continue;
            }
            var sub = readMetadata(f, PendingSubmission.class);
            var base = screenshotBase(sub);
            if (base == null || !name.equals(base + ".json")) continue;
            if (sub.timestamp > now || now - sub.timestamp > MAX_AGE_MS) {
                prunePair(dir, base);
                continue;
            }
            result.add(sub);
        }
        return result;
    }

    /** Refuse new captures when full; never evict valid evidence to make room. */
    private static boolean hasQueueCapacity(Filepath dir, long incomingBytes) {
        long total = incomingBytes;
        int count = 2;
        try (var walk = dir.walk(1)) {
            var files = walk.iterator();
            while (files.hasNext()) {
                var file = files.next();
                if (!file.isFile() || !NATIVE_FILE.matcher(file.getFileName()).matches()) continue;
                long size = file.size();
                if (size < 0 || size > MAX_QUEUE_BYTES - total || ++count > MAX_NATIVE_FILES) return false;
                total += size;
            }
            return true;
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    /** Only recognize our exact native names; a recent partial write may be another client's. */
    private static void pruneExpiredNativeFiles(Filepath dir, long now) {
        for (var file : DiskFiles.listFiles(dir, n -> NATIVE_FILE.matcher(n).matches())) {
            try {
                long modified = file.getLastModifiedTime().toMillis();
                if (modified > 0 && modified <= now && now - modified > MAX_AGE_MS)
                    DiskFiles.deleteQuietly(file);
            } catch (IOException | RuntimeException ignored) {
                // Unreadable files are not followed or logged.
            }
        }
    }

    private static byte[] readBounded(Filepath file, int limit) {
        OffThread.check("evidence disk read");
        if (file == null || !file.isFile()) return null;
        try (var in = file.openInputStream()) {
            byte[] bytes = in.readNBytes(limit + 1);
            return bytes.length == 0 || bytes.length > limit ? null : bytes;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private <T> T readMetadata(Filepath file, Class<T> type) {
        byte[] bytes = readBounded(file, MAX_METADATA_BYTES);
        if (bytes == null) return null;
        try {
            return gson.fromJson(new String(bytes, java.nio.charset.StandardCharsets.UTF_8), type);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void prunePair(Filepath dir, String base) {
        DiskFiles.deleteQuietly(dir.joinSegment(base + ".jpg"));
        DiskFiles.deleteQuietly(dir.joinSegment(base + ".png"));
        DiskFiles.deleteQuietly(dir.joinSegment(base + ".json"));
    }

    /** Discard only automatic evidence scoped to the revoked device session. */
    synchronized void discardUnauthorized(String session, String retainedMarker) {
        if (session == null || session.isEmpty()) return;
        loadAndDiscardUnauthorized(session, retainedMarker);
    }

    /** One synchronized queue scan for consent cleanup and the pending upload snapshot. */
    synchronized List<PendingSubmission> loadAndDiscardUnauthorized(String session, String retainedMarker) {
        var pending = loadAll();
        if (session == null || session.isEmpty()) return pending;
        pending.removeIf(proof -> {
            if (!session.equals(proof.runeliteSession)
                || EvidenceConsent.permitsPending(session, retainedMarker, proof.consentMarker))
                return false;
            remove(proof);
            return true;
        });
        return pending;
    }

    /** Local character opt-out must not erase another character or device's evidence. */
    synchronized void discardCharacter(String session, String character) {
        if (session == null || session.isEmpty() || character == null || character.isBlank()) return;
        for (var proof : loadAll()) {
            if (proof.belongsTo(session, character)) remove(proof);
        }
    }

    synchronized boolean retainForManualReview(PendingSubmission sub, String reason) {
        var base = screenshotBase(sub);
        var dir = dir();
        if (dir == null || base == null) return false;
        sub.manualOnly = true;
        sub.manualReason = reason;
        try {
            byte[] metadata = gson.toJson(sub).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (metadata.length > MAX_METADATA_BYTES) return false;
            DiskFiles.writeAtomic(dir.joinSegment(base + ".json"), metadata);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    synchronized List<String> savedProofPaths(String session, String character, String consent, int event) {
        var dir = dir();
        if (dir == null) return List.of();
        var result = new ArrayList<String>();
        for (var proof : loadAndDiscardUnauthorized(session, consent)) {
            if (!proof.manualOnly || proof.eventId != event || !proof.belongsTo(session, character)
                    || !EvidenceConsent.permitsPending(session, consent, proof.consentMarker)) continue;
            var file = dir.joinSegment(proof.screenshotFile);
            if (!file.isFile()) continue;
            result.add((proof.manualReason == null ? "Manual review" : proof.manualReason)
                + "\n" + java.time.Instant.ofEpochMilli(proof.timestamp) + "\n" + file.toString());
        }
        return result;
    }

    synchronized byte[] readScreenshot(PendingSubmission sub) {
        var dir = dir();
        return dir == null || screenshotBase(sub) == null ? null
            : readBounded(dir.joinSegment(sub.screenshotFile), MAX_SCREENSHOT_BYTES);
    }

    synchronized void remove(PendingSubmission sub) {
        var base = screenshotBase(sub);
        var dir = dir();
        if (dir != null && base != null) prunePair(dir, base);
    }
}

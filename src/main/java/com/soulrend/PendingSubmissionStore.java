package com.soulrend;

import lombok.Setter;
import com.google.gson.*;
import javax.inject.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

/** Native evidence queue only. Historical proofs are never converted or replayed. */
@Slf4j
@Singleton
public class PendingSubmissionStore {
    static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final Pattern NATIVE_JSON = Pattern.compile("runelite-[1-9][0-9]*-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");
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
        String evidenceKind;
        JsonObject itemBatch;
        JsonObject activityEvidence;
        String activityEpoch;
        String combatFact;
        String evidenceName;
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
        if (sub == null || sub.tileId <= 0 || sub.eventId <= 0 || sub.timestamp <= 0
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
        if (id == null || image == null || image.length == 0) return null;
        var dir = dir();
        if (dir == null) return null;
        var ext = BingoApiClient.isJpeg(image) ? ".jpg" : ".png";
        var file = dir.joinSegment(id + ext);
        try {
            DiskFiles.writeAtomic(file, image);
            sub.screenshotFile = id + ext;
            DiskFiles.writeAtomic(dir.joinSegment(id + ".json"), gson.toJson(sub));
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
        for (Filepath f : DiskFiles.listFiles(dir, n -> NATIVE_JSON.matcher(n).matches() || LEGACY_JSON.matcher(n).matches())) {
            String name = f.getFileName();
            if (LEGACY_JSON.matcher(name).matches()) {
                var old = DiskFiles.readJson(gson, f, JsonObject.class);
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
            var sub = DiskFiles.readJson(gson, f, PendingSubmission.class);
            var base = screenshotBase(sub);
            if (base == null || !name.equals(base + ".json")) continue;
            if (now - sub.timestamp > MAX_AGE_MS) {
                prunePair(dir, base);
                continue;
            }
            result.add(sub);
        }
        return result;
    }

    private static void prunePair(Filepath dir, String base) {
        DiskFiles.deleteQuietly(dir.joinSegment(base + ".jpg"));
        DiskFiles.deleteQuietly(dir.joinSegment(base + ".png"));
        DiskFiles.deleteQuietly(dir.joinSegment(base + ".json"));
    }

    synchronized byte[] readScreenshot(PendingSubmission sub) {
        var dir = dir();
        return dir == null || screenshotBase(sub) == null ? null
            : DiskFiles.read(dir.joinSegment(sub.screenshotFile));
    }

    synchronized void remove(PendingSubmission sub) {
        var base = screenshotBase(sub);
        var dir = dir();
        if (dir != null && base != null) prunePair(dir, base);
    }
}

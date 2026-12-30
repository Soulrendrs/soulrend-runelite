package com.soulrend;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import net.runelite.api.Client;
import net.runelite.api.NPC;

/**
 * Lower the Better attempt recorder. Short synchronized sections protect queue state;
 * all network calls run on the supplied off-thread executor, never on a game tick.
 */
final class BudgetPilotController {
    private static final int BATCH = 10, BUFFER = 30;
    private final BingoApiClient api;
    private final Executor executor;
    private Run run;
    private Run preparation;
    private Replay replay;
    private String detail = "";
    private long hideAt;
    private String addition = "";
    private int addedId;
    private long displayedGp = -1;
    private long addedUntil;
    private String boss = "";

    synchronized String[] overlay() {
        if (run == null && preparation == null && System.currentTimeMillis() > hideAt) return null;
        boolean fresh = !addition.isEmpty() && System.currentTimeMillis() < addedUntil;
        return new String[]{boss, status, detail, fresh ? addition : "", fresh ? String.valueOf(addedId) : "",
            (run != null || preparation != null) && displayedGp >= 0 ? String.valueOf(displayedGp) : ""};
    }

    synchronized boolean preparing() { return preparation != null; }

    synchronized void prepare(BudgetPilotTransport.PilotChoice choice) {
        if (run != null || preparation != null) return;
        try {
            Run pending = new Run(new BudgetPilotTransport(api, choice.id), null);
            preparation = pending;
            displayedGp = -1;
            detail = addition = "";
            boss = choice.killLabel == null ? "Lower the Better" : choice.killLabel;
            status = "Loading frozen prices…";
            executor.execute(() -> {
                try {
                    BudgetValue value = new BudgetValue(pending.transport.preview());
                    synchronized (this) {
                        if (preparation == pending) pending.value = value;
                    }
                } catch (Exception ex) {
                    synchronized (this) {
                        if (preparation == pending) stop("Preview unavailable");
                    }
                }
            });
        } catch (RuntimeException ex) { stop("Preview unavailable"); }
    }

    synchronized void stop(String reason) {
        if (preparation != null) { preparation = null; status = reason; }
        displayedGp = -1;
        if (reason.contains("Logout") || reason.contains("Identity") || reason.contains("aborted")) status = "No attempt running";
        if (run != null) fail(run, reason);
        // A replay that was still filming the seconds after the kill goes out with what it has.
        else if (replay != null) sendReplay();
        hideAt = reason.startsWith("Bank") || reason.startsWith("Death") ? System.currentTimeMillis() + 5000 : 0;
        detail = addition = "";
    }

    private void describe(BudgetValue value) {
        displayedGp = value.unknown ? -1 : value.total;
        if (value.unknown) { detail = "Unpriced item · estimate unavailable"; return; }
        detail = String.format("Worn %,d · Bag %,d", value.equipment, value.inventory);
        if (value.best >= 0) detail += String.format("\nPB %+,d GP", value.total - value.best);
        if (value.leader >= 0) detail += String.format("\nLeader %+,d GP", value.total - value.leader);
        if (value.added > 0) {
            addedId = value.addedItem;
            addition = String.format("+%,d GP · ", value.added) + (value.addedItem > 0 ? "Item #" + value.addedItem : "New items");
            addedUntil = System.currentTimeMillis() + 3000;
        }
    }
    private String status = "No attempt running";

    private static final class Run {
        final BudgetPilotTransport transport;
        final BudgetAttemptCapture capture = new BudgetAttemptCapture();
        final ArrayDeque<BudgetAttemptCapture.Sample> pending = new ArrayDeque<>();
        final BudgetKillTracker tracker;
        int attemptId, number, nextSequence, sentSequence, killTick = -1;
        boolean inFlight, stopping;
        long gp;
        BudgetValue value;
        Run(BudgetPilotTransport transport, BudgetKillTracker tracker) {
            this.transport = transport;
            this.tracker = tracker;
        }
    }

    /** The film of the running attempt. It waits for the kill to be accepted and never decides anything. */
    private static final class Replay {
        final KillcamRecorder film;
        final BudgetPilotTransport transport;
        int attemptId;
        Replay(KillcamRecorder film, BudgetPilotTransport transport) {
            this.film = film;
            this.transport = transport;
        }
    }

    /** Game thread, every client tick. */
    synchronized void clientTick(Client client) {
        if (replay == null) return;
        replay.film.clientTick(client);
        if (replay.attemptId > 0 && replay.film.finished(client.getGameCycle())) sendReplay();
    }

    synchronized void hitsplat(net.runelite.api.Actor actor, net.runelite.api.Hitsplat splat, int cycle) {
        if (replay != null) replay.film.hit(actor, splat, cycle);
    }

    private void sendReplay() {
        Replay current = replay;
        replay = null;
        KillcamClip clip = current.attemptId > 0 ? current.film.take() : null;
        if (clip == null) return;
        try {
            executor.execute(() -> {
                // The kill already counts. Without its replay the website only shows no killcam.
                try { current.transport.replay(current.attemptId, clip); }
                catch (Exception ignored) { return; }
                synchronized (this) { if (run == null) detail += " · killcam saved"; }
            });
        } catch (RuntimeException ignored) { /* no replay */ }
    }

    BudgetPilotController(BingoApiClient api, Executor executor) {
        this.api = api;
        this.executor = executor;
    }

    synchronized boolean active() { return run != null; }
    synchronized String status() { return status; }

    /** Called only after the sidebar's explicit per-attempt disclosure. */
    synchronized void start(BudgetPilotTransport.PilotChoice choice, boolean killcam) {
        if (run != null) return;
        try {
            BudgetKillTracker tracker = choice.verifiable() ? new BudgetKillTracker(choice.npcIds, choice.killLabel) : null;
            Run current = new Run(new BudgetPilotTransport(api, choice.id), tracker);
            preparation = null;
            displayedGp = -1;
            detail = addition = "";
            boss = choice.killLabel == null ? "Lower the Better" : choice.killLabel;
            run = current;
            replay = killcam && tracker != null ? new Replay(new KillcamRecorder(choice.npcIds), current.transport) : null;
            status = "Starting attempt…";
            executor.execute(() -> begin(current));
        } catch (RuntimeException e) {
            run = null;
            status = "Cannot start: sign in first";
        }
    }

    private void begin(Run current) {
        int attemptId = 0;
        try {
            try { current.value = new BudgetValue(current.transport.preview()); }
            catch (Exception ignored) { /* Older servers still accept the original capture format. */ }
            synchronized (this) { if (run != current) return; }
            current.transport.activate();
            synchronized (this) {
                if (run != current) return;
            }
            JsonObject response;
            try {
                response = current.transport.begin();
            } catch (BudgetPilotTransport.LostResponse lost) {
                throw lost;
            } catch (java.io.IOException refused) {
                // The server refuses once while it expires an idle attempt left by a crash; ask again.
                synchronized (this) { if (run != current) return; }
                response = current.transport.begin();
            }
            attemptId = positiveInt(response, "attempt_id");
            int number = positiveInt(response, "attempt_number");
            boolean fresh = acknowledges(response, attemptId, number, 0, "capturing");
            if (!fresh) {
                // An attempt left open by a crash or lost connection cannot be continued: its frames are
                // gone. Close it, then start once more so the player is not stuck until it expires.
                synchronized (this) { if (run != current) return; status = "Closing interrupted attempt…"; }
                try { current.transport.abort(attemptId); }
                catch (java.io.IOException closed) { /* the server answers a successful abort with 409 */ }
                attemptId = 0;
                synchronized (this) { if (run != current) return; }
                response = current.transport.begin();
                attemptId = positiveInt(response, "attempt_id");
                number = positiveInt(response, "attempt_number");
                fresh = acknowledges(response, attemptId, number, 0, "capturing");
            }
            synchronized (this) {
                if (run != current) {
                    if (attemptId > 0) bestEffortAbort(current, attemptId);
                    return;
                }
                current.attemptId = attemptId;
                current.number = number;
                if (!fresh || current.number <= 0) {
                    fail(current, "Existing capture cannot be resumed");
                    return;
                }
                status = "Attempt " + current.number + " · recording";
            }
        } catch (Exception e) {
            synchronized (this) {
                if (run == current) {
                    if (current.attemptId == 0 && attemptId > 0) current.attemptId = attemptId;
                    fail(current, "Could not start challenge");
                }
                else if (attemptId > 0) bestEffortAbort(current, attemptId);
            }
        }
    }

    /** Game thread: an NPC died. Only the server adapter's NPC IDs can end an attempt. */
    synchronized void npcDied(NPC npc, int tick, int cycle) {
        if (replay != null) replay.film.died(npc, cycle);
        npcDied(npc.getId(), tick);
    }

    synchronized void npcDied(int npcId, int tick) {
        Run current = run;
        if (current != null && current.tracker != null && !current.stopping) current.tracker.npcDied(npcId, tick);
    }

    /** Game thread: a game message, used only to read the boss kill count. */
    synchronized void gameMessage(String message, int tick) {
        Run current = run;
        if (current == null || current.tracker == null) return;
        current.tracker.chat(message, tick);
        if (current.stopping) pump(current);
    }

    synchronized void tick(Client client) {
        if (replay != null) replay.film.gameTick(client);
        if (preparation != null) {
            if (!preparation.transport.sameIdentity()) { stop("Identity changed"); return; }
            if (preparation.value != null) {
                try {
                    BudgetItemContainers.estimate(client, preparation.value);
                    describe(preparation.value);
                    status = preparation.value.unknown ? "Preview incomplete" : String.format("Preview · %,d GP", preparation.value.total);
                } catch (RuntimeException ex) { stop("Preview interrupted"); }
            }
            return;
        }
        Run current = run;
        if (current == null || current.attemptId == 0) return;
        if (current.stopping) {
            if (current.killTick >= 0 && current.tracker.expired(client.getTickCount())) {
                fail(current, "Kill count not confirmed; attempt ended");
            }
            return;
        }
        if (!current.transport.sameIdentity()) {
            fail(current, "Identity changed; capture invalid");
            return;
        }
        try {
            if (current.pending.size() >= BUFFER) {
                fail(current, "Connection too slow; capture invalid");
                return;
            }
            var sample = BudgetItemContainers.capture(client, current.capture);
            if (current.value != null) {
                try {
                    current.value.update(sample.holdings, sample.worn, true, id -> BudgetItemContainers.name(client, id));
                    describe(current.value);
                } catch (RuntimeException ex) { current.value = null; detail = ""; }
            }
            current.pending.addLast(sample);
            current.nextSequence = sample.sequence + 1;
            if (current.tracker != null && current.tracker.died()) {
                // The kill tick is the last scored tick: loot picked up later never counts.
                current.killTick = sample.tick;
                current.capture.finish();
                current.stopping = true;
                status = "Kill detected · confirming";
            }
            pump(current);
        } catch (RuntimeException e) {
            fail(current, "Capture continuity lost");
        }
    }

    synchronized void seal() {
        Run current = run;
        if (current == null) return;
        if (current.attemptId == 0 || current.nextSequence == 0) {
            fail(current, "Capture stopped before baseline");
            return;
        }
        if (current.stopping) return;
        current.capture.finish();
        current.stopping = true;
        status = "Ending attempt…";
        pump(current);
    }

    synchronized void abort() { stop("Attempt aborted"); }

    private void pump(Run current) {
        if (run != current || current.inFlight) return;
        if (!current.pending.isEmpty()
                && (current.stopping || current.sentSequence == 0 || current.pending.size() >= BATCH)) {
            List<BudgetAttemptCapture.Sample> batch = new ArrayList<>();
            while (!current.pending.isEmpty() && batch.size() < BATCH) batch.add(current.pending.removeFirst());
            current.inFlight = true;
            try {
                executor.execute(() -> send(current, batch));
            } catch (RuntimeException e) {
                fail(current, "Capture worker unavailable");
            }
        } else if (current.stopping && current.pending.isEmpty()) {
            boolean kill = current.killTick >= 0;
            if (kill && !current.tracker.confirmed()) return;
            current.inFlight = true;
            try {
                executor.execute(() -> { if (kill) sendKill(current); else finish(current); });
            } catch (RuntimeException e) {
                fail(current, "Capture worker unavailable");
            }
        }
    }

    interface CaptureCall { JsonObject call() throws IOException; }

    /**
     * QA-12: an ambiguous loss (no HTTP response) is replayed exactly once with the same payload,
     * so a write the server already applied is acknowledged instead of abandoning a valid attempt.
     * A second loss, or any refusal, still fails closed.
     */
    static JsonObject replayOnceIfLost(CaptureCall call) throws IOException {
        try {
            return call.call();
        } catch (BudgetPilotTransport.LostResponse lost) {
            return call.call();
        }
    }

    static boolean acknowledges(JsonObject reply, int id, int number, int next, String state) {
        if (id <= 0 || number <= 0 || next < 0 || state == null) return false;
        try {
            return positiveInt(reply, "attempt_id") == id
                && positiveInt(reply, "attempt_number") == number
                && nonNegativeLong(reply, "next_sequence") == next
                && state.equals(strictString(reply, "status"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    static int positiveInt(JsonObject reply, String key) {
        long value = nonNegativeLong(reply, key);
        if (value <= 0 || value > Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid positive integer: " + key);
        return (int) value;
    }

    static long nonNegativeLong(JsonObject reply, String key) {
        var value = reply == null ? null : reply.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !value.getAsString().matches("0|[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("Invalid integer: " + key);
        }
        return Long.parseLong(value.getAsString());
    }

    static String strictString(JsonObject reply, String key) {
        var value = reply == null ? null : reply.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Invalid string: " + key);
        }
        return value.getAsString();
    }

    private void send(Run current, List<BudgetAttemptCapture.Sample> batch) {
        try {
            synchronized (this) { if (run != current) return; }
            JsonObject response = replayOnceIfLost(() -> current.transport.append(current.attemptId, batch));
            int next = batch.get(batch.size() - 1).sequence + 1;
            if (!acknowledges(response, current.attemptId, current.number, next, "capturing")) {
                throw new IllegalStateException("Capture acknowledgement mismatch");
            }
            long gp = nonNegativeLong(response, "provisional_gp");
            synchronized (this) {
                if (run != current) return;
                current.sentSequence = next;
                current.gp = gp;
                current.inFlight = false;
                if (!current.stopping) status = "Attempt " + current.number + " · " + String.format("%,d", gp) + " GP";
                pump(current);
            }
        } catch (Exception e) {
            synchronized (this) {
                if (run == current) fail(current, "Capture rejected or connection lost");
            }
        }
    }

    private void finish(Run current) {
        try {
            synchronized (this) { if (run != current) return; }
            JsonObject response = replayOnceIfLost(() -> current.transport.finish(current.attemptId, current.nextSequence));
            if (!acknowledges(response, current.attemptId, current.number, current.nextSequence, "sealed"))
                throw new IllegalStateException("Capture not sealed");
            synchronized (this) {
                if (run != current) return;
                status = "Attempt ended without a kill · not scored";
                run = null;
                replay = null;
            }
        } catch (Exception e) {
            synchronized (this) {
                if (run == current) fail(current, "Capture could not be sealed");
            }
        }
    }

    private void sendKill(Run current) {
        try {
            synchronized (this) { if (run != current) return; }
            int npc = current.tracker.npc(), count = current.tracker.killCount();
            JsonObject response = replayOnceIfLost(() -> current.transport.kill(current.attemptId,
                current.nextSequence, npc, current.killTick, count));
            if (!acknowledges(response, current.attemptId, current.number, current.nextSequence, "sealed"))
                throw new IllegalStateException("Kill not recorded");
            String verification = strictString(response, "verification");
            if (!"verified".equals(verification) && !"pending".equals(verification))
                throw new IllegalArgumentException("Unknown kill verification status");
            long gp = nonNegativeLong(response, "scored_gp");
            synchronized (this) {
                if (run != current) return;
                status = String.format("%,d", gp) + " GP · " + ("verified".equals(verification)
                    ? "verified" : "kill recorded, awaiting staff review");
                if ("verified".equals(verification) && current.value != null && current.value.best >= 0 && gp < current.value.best)
                    status = String.format("New PB · %,d GP", gp);
                detail = "Kill captured · KC " + count;
                hideAt = System.currentTimeMillis() + 8000;
                run = null;
                // The website keeps the film of the cheapest kill only, so another one is not sent at all.
                var wanted = response.get("killcam_wanted");
                if (wanted == null || !wanted.isJsonPrimitive() || !wanted.getAsBoolean()) replay = null;
                else if (replay != null) replay.attemptId = current.attemptId;
            }
        } catch (Exception e) {
            synchronized (this) {
                if (run == current) fail(current, "Kill could not be recorded");
            }
        }
    }

    private void fail(Run current, String reason) {
        if (run != current) return;
        current.capture.invalidate();
        current.pending.clear();
        run = null;
        replay = null;
        status = reason;
        detail = addition = "";
        hideAt = System.currentTimeMillis() + 5000;
        if (current.attemptId > 0) bestEffortAbort(current, current.attemptId);
    }

    private void bestEffortAbort(Run current, int attemptId) {
        try {
            executor.execute(() -> {
                try { current.transport.abort(attemptId); }
                catch (Exception ignored) { /* server expires incomplete capture */ }
            });
        } catch (RuntimeException ignored) { /* server expires incomplete capture */ }
    }
}

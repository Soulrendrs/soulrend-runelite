package com.soulrend;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import net.runelite.api.Client;

/**
 * Explicit staging pilot only. Short synchronized sections protect queue state;
 * all network calls run on the supplied off-thread executor, never on a game tick.
 */
final class BudgetPilotController {
    private static final int BATCH = 10, BUFFER = 30;
    private final BingoApiClient api;
    private final Executor executor;
    private Run run;
    private String status = "No capture running";

    private static final class Run {
        final BudgetPilotTransport transport;
        final BudgetAttemptCapture capture = new BudgetAttemptCapture();
        final ArrayDeque<BudgetAttemptCapture.Sample> pending = new ArrayDeque<>();
        int attemptId, number, nextSequence, sentSequence;
        boolean inFlight, stopping;
        long gp;
        Run(BudgetPilotTransport transport) { this.transport = transport; }
    }

    BudgetPilotController(BingoApiClient api, Executor executor) {
        this.api = api;
        this.executor = executor;
    }

    synchronized boolean active() { return run != null; }
    synchronized String status() { return status; }

    /** Called only after the staging sidebar's explicit per-attempt disclosure. */
    synchronized void start(int pilotId) {
        if (run != null) return;
        try {
            Run current = new Run(new BudgetPilotTransport(api, pilotId));
            run = current;
            status = "Starting challenge…";
            executor.execute(() -> begin(current));
        } catch (RuntimeException e) {
            run = null;
            status = "Cannot start: sign into staging";
        }
    }

    private void begin(Run current) {
        int attemptId = 0;
        try {
            current.transport.activate();
            synchronized (this) {
                if (run != current) return;
            }
            JsonObject response = current.transport.begin();
            attemptId = response.get("attempt_id").getAsInt();
            boolean fresh = attemptId > 0 && response.get("next_sequence").getAsInt() == 0
                && "capturing".equals(response.get("status").getAsString());
            synchronized (this) {
                if (run != current) {
                    if (attemptId > 0) bestEffortAbort(current, attemptId);
                    return;
                }
                current.attemptId = attemptId;
                current.number = response.get("attempt_number").getAsInt();
                if (!fresh || current.number <= 0) {
                    fail(current, "Existing capture cannot be resumed");
                    return;
                }
                status = "Capturing #" + current.number + " · unranked";
            }
        } catch (Exception e) {
            synchronized (this) {
                if (run == current) fail(current, "Could not start challenge");
                else if (attemptId > 0) bestEffortAbort(current, attemptId);
            }
        }
    }

    synchronized void tick(Client client) {
        Run current = run;
        if (current == null || current.attemptId == 0 || current.stopping) return;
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
            current.pending.addLast(sample);
            current.nextSequence = sample.sequence + 1;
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
        status = "Sealing unranked capture…";
        pump(current);
    }

    synchronized void abort() { if (run != null) fail(run, "Capture aborted"); }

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
            current.inFlight = true;
            try {
                executor.execute(() -> finish(current));
            } catch (RuntimeException e) {
                fail(current, "Capture worker unavailable");
            }
        }
    }

    static boolean acknowledges(JsonObject reply, int id, int number, int next, String state) {
        return reply.get("attempt_id").getAsInt() == id
            && reply.get("attempt_number").getAsInt() == number
            && reply.get("next_sequence").getAsInt() == next
            && state.equals(reply.get("status").getAsString());
    }

    private void send(Run current, List<BudgetAttemptCapture.Sample> batch) {
        try {
            synchronized (this) { if (run != current) return; }
            JsonObject response = current.transport.append(current.attemptId, batch);
            int next = batch.get(batch.size() - 1).sequence + 1;
            if (!acknowledges(response, current.attemptId, current.number, next, "capturing")) {
                throw new IllegalStateException("Capture acknowledgement mismatch");
            }
            long gp = response.get("provisional_gp").getAsLong();
            synchronized (this) {
                if (run != current) return;
                current.sentSequence = next;
                current.gp = gp;
                current.inFlight = false;
                if (!current.stopping) status = "#" + current.number + " · Unranked · " + gp + " GP";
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
            JsonObject response = current.transport.finish(current.attemptId, current.nextSequence);
            if (!acknowledges(response, current.attemptId, current.number, current.nextSequence, "sealed"))
                throw new IllegalStateException("Capture not sealed");
            synchronized (this) {
                if (run != current) return;
                status = "Sealed (unverified) · " + response.get("provisional_gp").getAsLong() + " GP";
                run = null;
            }
        } catch (Exception e) {
            synchronized (this) {
                if (run == current) fail(current, "Capture could not be sealed");
            }
        }
    }

    private void fail(Run current, String reason) {
        if (run != current) return;
        current.capture.invalidate();
        current.pending.clear();
        run = null;
        status = reason;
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

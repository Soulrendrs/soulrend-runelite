package com.soulrend.overhaul.budget;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Isolated batch bookkeeping for the existing pilot append contract. Frames must be immutable.
 * No network, persistence, retry scheduling or authorization; caller owns synchronization and
 * rechecks the identity generation before dispatch. Not wired to the existing recorder.
 */
public final class BudgetBatchLedger<T> {
    private static final int BATCH_LIMIT = 10;
    private static final int BUFFER_LIMIT = 30;
    private final long generation;
    private final int attemptId, attemptNumber;
    private final ArrayDeque<T> pending = new ArrayDeque<>();
    private List<T> outstanding = List.of();
    private int received, acknowledged;
    private boolean invalid, retried;

    public BudgetBatchLedger(long generation, int attemptId, int attemptNumber) {
        if (generation < 0 || attemptId <= 0 || attemptNumber <= 0) throw new IllegalArgumentException("Invalid attempt scope");
        this.generation = generation;
        this.attemptId = attemptId;
        this.attemptNumber = attemptNumber;
    }

    public void add(long currentGeneration, int sequence, T frame) {
        requireScope(currentGeneration);
        if (frame == null || sequence != received || received == Integer.MAX_VALUE || buffered() >= BUFFER_LIMIT) {
            invalidate();
            throw new IllegalStateException("Capture sequence or buffer invalid");
        }
        pending.addLast(frame);
        received++;
    }

    /** Returns the next batch exactly once; unacknowledged frames still count against capacity. */
    public List<T> take(long currentGeneration, boolean stopping) {
        requireScope(currentGeneration);
        if (!outstanding.isEmpty() || pending.isEmpty()
                || (!stopping && acknowledged != 0 && pending.size() < BATCH_LIMIT)) return List.of();
        List<T> batch = new ArrayList<>();
        while (!pending.isEmpty() && batch.size() < BATCH_LIMIT) batch.add(pending.removeFirst());
        outstanding = List.copyOf(batch);
        retried = false;
        return outstanding;
    }

    /** Only for an ambiguous transport loss, never for a refusal or malformed response. */
    public List<T> retryLostResponse(long currentGeneration) {
        requireScope(currentGeneration);
        if (outstanding.isEmpty() || retried) {
            invalidate();
            throw new IllegalStateException("No safe retry remaining");
        }
        retried = true;
        return outstanding;
    }

    /** Only a fully validated receipt can release the outstanding batch. */
    public void acknowledge(long currentGeneration, int id, int number, int next, String state) {
        requireScope(currentGeneration);
        if (outstanding.isEmpty() || id != attemptId || number != attemptNumber
                || next != acknowledged + outstanding.size() || !Objects.equals(state, "capturing")) {
            invalidate();
            throw new IllegalStateException("Capture acknowledgement mismatch");
        }
        acknowledged = next;
        outstanding = List.of();
        retried = false;
    }

    public int buffered() { return pending.size() + outstanding.size(); }
    public int acknowledged() { return acknowledged; }
    public boolean invalid() { return invalid; }
    public boolean canSeal() { return !invalid && received > 0 && received == acknowledged && buffered() == 0; }

    public void invalidate() {
        invalid = true;
        pending.clear();
        outstanding = List.of();
    }

    private void requireScope(long currentGeneration) {
        if (invalid || currentGeneration != generation) {
            invalidate();
            throw new IllegalStateException("Capture scope changed or closed");
        }
    }
}

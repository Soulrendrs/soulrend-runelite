package com.soulrend;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * An explicitly started Lower the Better attempt's raw equipment/inventory
 * samples. Called on the game thread only. No prices or network writes here.
 * The future coordinator must bind this to the authorized attempt, character,
 * consent, boss adapter and device session; invalidate on any continuity loss.
 */
final class BudgetAttemptCapture {
    static final class Sample {
        final int sequence;
        final int tick;
        final Map<Integer, Integer> holdings;
        final Map<Integer, Integer> worn;
        /** What was added this tick from the player's own things on the ground. */
        Map<Integer, Integer> own = Map.of();

        Sample(int sequence, int tick, Map<Integer, Integer> holdings) {
            this(sequence, tick, holdings, Map.of());
        }

        Sample(int sequence, int tick, Map<Integer, Integer> holdings, Map<Integer,Integer> worn) {
            this.worn = Map.copyOf(worn);
            this.sequence = sequence;
            this.tick = tick;
            this.holdings = Collections.unmodifiableMap(new HashMap<>(holdings));
        }
    }

    private int sequence;
    private Integer lastTick;
    private boolean closed;
    private boolean invalid;

    Sample sample(int tick, Map<Integer, Integer> inventory, Map<Integer, Integer> worn) {
        if (closed || invalid) {
            throw new IllegalStateException("Attempt is not capturing");
        }
        try {
            if (tick < 0 || (lastTick != null && (long) tick != (long) lastTick + 1)) {
                throw new IllegalArgumentException("Missing or repeated game tick");
            }
            Map<Integer, Integer> combined = new HashMap<>();
            merge(combined, inventory);
            merge(combined, worn);
            Sample sample = new Sample(sequence, tick, combined, worn);
            sequence = Math.incrementExact(sequence);
            lastTick = tick;
            return sample;
        } catch (RuntimeException e) {
            invalidate();
            throw e;
        }
    }

    private static void merge(Map<Integer, Integer> result, Map<Integer, Integer> source) {
        if (source == null) {
            throw new IllegalArgumentException("Required item container unavailable");
        }
        for (Map.Entry<Integer, Integer> entry : source.entrySet()) {
            Integer id = entry.getKey();
            Integer quantity = entry.getValue();
            if (id == null || quantity == null || id <= 0 || quantity <= 0) {
                throw new IllegalArgumentException("Invalid item stack");
            }
            result.merge(id, quantity, Math::addExact);
        }
    }

    void invalidate() {
        invalid = true;
        closed = true;
    }

    void finish() {
        if (invalid || closed || sequence == 0) {
            throw new IllegalStateException("Incomplete attempt");
        }
        closed = true;
    }

    boolean isInvalid() {
        return invalid;
    }
}

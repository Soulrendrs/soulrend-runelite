package com.soulrend;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pairs a boss death with its kill-count game message for one Lower the Better attempt.
 * This is evidence for the server, not proof of personal kill attribution.
 * Game thread only. The first matching NPC death still ends the capture candidate.
 */
final class BudgetKillTracker {
    static final int WINDOW_TICKS = 5;

    private final Set<Integer> npcIds = new HashSet<>();
    private final String label;
    // At most WINDOW_TICKS + 1 recent ticks before death; conflicting values at one tick map to zero.
    private final TreeMap<Integer, Integer> recent = new TreeMap<>();
    private int deathNpc, deathTick = -1, count;
    private boolean ambiguous;

    BudgetKillTracker(int[] npcIds, String label) {
        if (npcIds == null || npcIds.length == 0 || label == null)
            throw new IllegalArgumentException("Boss adapter required");
        for (int id : npcIds) {
            if (id <= 0) throw new IllegalArgumentException("Invalid NPC ID");
            this.npcIds.add(id);
        }
        this.label = label.trim();
    }

    /** @return true when this is the first death of an adapter NPC in the attempt. */
    boolean npcDied(int npcId, int tick) {
        if (tick < 0 || deathNpc > 0 || !npcIds.contains(npcId)) return false;
        deathNpc = npcId;
        deathTick = tick;
        recent.forEach((when, value) -> {
            if (withinWindow(when)) accept(value);
        });
        recent.clear();
        return true;
    }

    void chat(String message, int tick) {
        if (message == null || tick < 0 || label.isEmpty() || ambiguous || confirmed()) return;
        KillCountLine line = KillCountLine.exact(message.trim());
        // An unreadable number is a count of 0, which never confirms a kill.
        if (line == null || !line.kill || line.count <= 0 || !label.equalsIgnoreCase(line.name)) return;
        if (died()) {
            if (withinWindow(tick)) accept(line.count);
            return;
        }
        recent.merge(tick, line.count, (first, second) -> first.equals(second) ? first : 0);
        long oldest = (long) recent.lastKey() - WINDOW_TICKS;
        recent.entrySet().removeIf(entry -> entry.getKey() < oldest);
    }

    private boolean withinWindow(int tick) {
        return Math.abs((long) tick - deathTick) <= WINDOW_TICKS;
    }

    private void accept(int value) {
        if (value <= 0 || (count > 0 && count != value)) ambiguous = true;
        else count = value;
    }

    boolean died() { return deathNpc > 0; }

    /** Death-only adapters remain staging test fixtures, not proof of a personal kill. */
    boolean confirmed() {
        return died() && (label.isEmpty() || (!ambiguous && count > 0));
    }

    boolean expired(int tick) {
        return died() && !confirmed() && (long) tick - deathTick > WINDOW_TICKS;
    }

    int npc() { return deathNpc; }
    int killCount() { return confirmed() ? (label.isEmpty() ? 1 : count) : 0; }
}

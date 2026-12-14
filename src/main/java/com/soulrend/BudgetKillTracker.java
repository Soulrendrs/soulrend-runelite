package com.soulrend;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pairs a boss death with its kill-count game message for one Lower the Better attempt.
 * The NPC IDs and kill-count label come from the server's boss adapter, never from the
 * player. Both signals must arrive within a few ticks of each other. Game thread only.
 * This is evidence for the server, not proof: the server and staff make the decision.
 */
final class BudgetKillTracker {
    static final int WINDOW_TICKS = 5;
    private static final Pattern KILL_COUNT = Pattern.compile(
        "^Your (.+?) kill count is: ([0-9][0-9,]{0,12})\\.?$");

    private final Set<Integer> npcIds = new HashSet<>();
    private final String label;
    private int deathNpc, deathTick = -1, count, countTick = -1;

    BudgetKillTracker(int[] npcIds, String label) {
        if (npcIds == null || npcIds.length == 0 || label == null)
            throw new IllegalArgumentException("Boss adapter required");
        for (int id : npcIds) this.npcIds.add(id);
        this.label = label.trim();
    }

    /** @return true when this is the first death of an adapter NPC in the attempt. */
    boolean npcDied(int npcId, int tick) {
        if (deathNpc > 0 || !npcIds.contains(npcId)) return false;
        deathNpc = npcId;
        deathTick = tick;
        return true;
    }

    void chat(String message, int tick) {
        if (message == null || count > 0 || label.isEmpty()) return;
        Matcher matcher = KILL_COUNT.matcher(message.trim());
        if (!matcher.matches() || !label.equalsIgnoreCase(matcher.group(1).trim())) return;
        try {
            int value = Integer.parseInt(matcher.group(2).replace(",", ""));
            if (value > 0) {
                count = value;
                countTick = tick;
            }
        } catch (NumberFormatException ignored) {
            // Out of range: never confirms a kill.
        }
    }

    boolean died() { return deathNpc > 0; }

    /** Staging test targets without a kill-count message confirm on the death alone. */
    boolean confirmed() {
        if (label.isEmpty()) return deathNpc > 0;
        return deathNpc > 0 && count > 0 && Math.abs(countTick - deathTick) <= WINDOW_TICKS;
    }

    boolean expired(int tick) {
        return deathNpc > 0 && !confirmed() && tick - deathTick > WINDOW_TICKS;
    }

    int npc() { return deathNpc; }
    int killCount() { return label.isEmpty() ? 1 : count; }
}

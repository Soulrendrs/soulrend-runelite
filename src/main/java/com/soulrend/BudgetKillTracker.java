package com.soulrend;

import java.util.Locale;

/**
 * Decides when one Lower the Better attempt is a kill. The game's own kill count message is what confirms it; a boss
 * without phases also ends the attempt the moment it dies, some ticks before that message.
 * This is evidence for the server, not proof of personal kill attribution. Game thread only.
 */
final class BudgetKillTracker {
    /** Ticks after the death in which the message can come: it waits for the death to play out. */
    static final int WINDOW_TICKS = 25;

    private final BossFight fight;
    private int deathNpc, deathTick = -1, count;

    BudgetKillTracker(BossFight fight) { this.fight = fight; }

    /** @return true when this is the death that ends the attempt. */
    boolean npcDied(int npcId, int tick) {
        if (tick < 0 || fight.byCount || deathNpc > 0 || !fight.isBoss(npcId)) return false;
        deathNpc = npcId;
        deathTick = tick;
        return true;
    }

    void chat(String message, int tick) {
        if (message == null || tick < 0 || confirmed() || expired(tick)) return;
        if (counts(fight, message)) count = KillCountLine.whole(message.trim()).count;
    }

    /** Whether the game says here that this boss was killed. */
    static boolean counts(BossFight fight, String message) {
        KillCountLine line = KillCountLine.whole(message.trim());
        // An unreadable number is a count of 0, which never confirms a kill.
        return line != null && line.count > 0 && !fight.label.isEmpty() && name(line.name).equals(name(fight.label));
    }

    /** The same place, but another mode of it, such as the challenge mode of a raid. */
    static boolean otherMode(BossFight fight, String message) {
        KillCountLine line = KillCountLine.whole(message.trim());
        if (line == null || line.count <= 0) return false;
        String done = name(line.name), asked = name(fight.label);
        return !done.equals(asked) && (done.startsWith(asked + " ") || asked.startsWith(done + " "));
    }

    /** The game writes "Leviathan" and "Theatre of Blood: Hard Mode"; articles and colons say nothing. */
    private static String name(String text) {
        return text.toLowerCase(Locale.ROOT).replace(":", "").replaceFirst("^the ", "").replaceFirst(" normal mode$", "").trim();
    }

    boolean died() { return deathNpc > 0; }

    /** Death-only adapters remain staging test fixtures, not proof of a personal kill. */
    boolean confirmed() { return fight.label.isEmpty() ? died() : count > 0; }

    boolean expired(int tick) {
        return died() && !confirmed() && (long) tick - deathTick > WINDOW_TICKS;
    }

    int npc() { return deathNpc; }
    int killCount() { return confirmed() ? (fight.label.isEmpty() ? 1 : count) : 0; }
}

package com.soulrend;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Reconciles RuneLite's server NPC loot signal with its inferred client loot signal.
 *
 * ServerNpcLoot is authoritative and can emit once per kill in a same-tick group.
 * NpcLootReceived can be absent, delayed, or represent the same kill. Crucially,
 * having seen one server event in a session does not imply every later NPC emits it.
 *
 * Only observed NPC IDs are carried; neither NPC names nor client-side combat
 * heuristics can manufacture credit for an unrelated monster.
 */
final class NpcKillEvidenceSignals {
    private static final int PAIR_WINDOW_TICKS = 2;
    private static final int MAX_SIGNALS = 256;

    private static final class Signal {
        final int id;
        final int tick;

        final Runnable fallback;

        Signal(int id, int tick, Runnable fallback) {
            this.id = id;
            this.tick = tick;
            this.fallback = fallback;
        }
    }

    private final List<Signal> pendingClients = new ArrayList<>();
    private final List<Signal> unmatchedServers = new ArrayList<>();
    private final List<Signal> creditedClients = new ArrayList<>();

    /**
     * @return whether this server kill still needs credit; false when the exact
     * same NPC was already credited through a delayed client fallback.
     */
    synchronized boolean server(int npcId, int tick) {
        if (npcId <= 0) return false;
        if (take(creditedClients, npcId, tick)) return false;
        if (!take(pendingClients, npcId, tick)) {
            add(unmatchedServers, new Signal(npcId, tick, null));
        }
        return true;
    }

    synchronized void client(int npcId, int tick, Runnable fallback) {
        if (npcId <= 0) return;
        if (!take(unmatchedServers, npcId, tick) && fallback != null) {
            add(pendingClients, new Signal(npcId, tick, fallback));
        }
    }

    /** Credit only client loot events for which a server counterpart never arrived. */
    synchronized List<Runnable> expire(int tick) {
        List<Runnable> fallback = new ArrayList<>();
        Iterator<Signal> it = pendingClients.iterator();
        while (it.hasNext()) {
            Signal signal = it.next();
            if (tick < signal.tick) {
                it.remove(); // new game session / reset game clock
            } else if (tick - signal.tick >= PAIR_WINDOW_TICKS) {
                fallback.add(signal.fallback);
                add(creditedClients, new Signal(signal.id, tick, null));
                it.remove();
            }
        }
        unmatchedServers.removeIf(signal ->
            tick < signal.tick || tick - signal.tick > PAIR_WINDOW_TICKS);
        creditedClients.removeIf(signal ->
            tick < signal.tick || tick - signal.tick > PAIR_WINDOW_TICKS * 2);
        return fallback;
    }

    synchronized void clear() {
        pendingClients.clear();
        unmatchedServers.clear();
        creditedClients.clear();
    }

    private static void add(List<Signal> signals, Signal signal) {
        if (signals.size() >= MAX_SIGNALS) signals.remove(0);
        signals.add(signal);
    }

    private static boolean take(List<Signal> signals, int npcId, int tick) {
        for (int i = 0; i < signals.size(); i++) {
            Signal signal = signals.get(i);
            if (signal.id == npcId && tick >= signal.tick && (long) tick - signal.tick <= PAIR_WINDOW_TICKS) {
                signals.remove(i);
                return true;
            }
        }
        return false;
    }
}

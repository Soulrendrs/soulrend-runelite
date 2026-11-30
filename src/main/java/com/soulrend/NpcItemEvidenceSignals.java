package com.soulrend;

import java.util.ArrayList;
import java.util.List;

/** Pair native NPC item observations one-for-one; prefer the authoritative server signal. */
final class NpcItemEvidenceSignals {
    private static final int WINDOW = 2;
    private static final int MAX_SIGNALS = 256;

    private static final class Signal {
        final int id, tick;
        final Runnable fallback;
        Signal(int id, int tick, Runnable fallback) {
            this.id = id;
            this.tick = tick;
            this.fallback = fallback;
        }
    }

    private final List<Signal> clients = new ArrayList<>();
    private final List<Signal> servers = new ArrayList<>();
    private final List<Signal> credited = new ArrayList<>();

    synchronized boolean server(int id, int tick) {
        if (id <= 0) return false;
        if (take(credited, id, tick)) return false;
        if (!take(clients, id, tick)) add(servers, new Signal(id, tick, null));
        return true;
    }

    synchronized void client(int id, int tick, Runnable fallback) {
        if (id <= 0) return;
        if (!take(servers, id, tick) && fallback != null)
            add(clients, new Signal(id, tick, fallback));
    }

    synchronized List<Runnable> expire(int tick) {
        var result = new ArrayList<Runnable>();
        var it = clients.iterator();
        while (it.hasNext()) {
            var signal = it.next();
            if (tick < signal.tick) {
                it.remove();
            } else if (tick - signal.tick >= WINDOW) {
                result.add(signal.fallback);
                add(credited, new Signal(signal.id, tick, null));
                it.remove();
            }
        }
        servers.removeIf(s -> tick < s.tick || tick - s.tick > WINDOW);
        credited.removeIf(s -> tick < s.tick || tick - s.tick > WINDOW);
        return result;
    }

    synchronized void clear() {
        clients.clear();
        servers.clear();
        credited.clear();
    }

    private static void add(List<Signal> signals, Signal signal) {
        if (signals.size() >= MAX_SIGNALS) signals.remove(0);
        signals.add(signal);
    }

    private static boolean take(List<Signal> signals, int id, int tick) {
        for (int i = 0; i < signals.size(); i++) {
            var signal = signals.get(i);
            if (signal.id == id && tick >= signal.tick && (long) tick - signal.tick <= WINDOW) {
                signals.remove(i);
                return true;
            }
        }
        return false;
    }
}

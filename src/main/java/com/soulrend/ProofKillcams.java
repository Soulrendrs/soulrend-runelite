package com.soulrend;

import com.soulrend.PendingSubmissionStore.PendingSubmission;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Hitsplat;
import net.runelite.api.MenuAction;
import net.runelite.api.NPC;

/**
 * Killcams that go with bingo proofs. Films the fights of a player who switched this on, and sends the
 * film of a fight whose kill or drop the website took as proof. The proof and its screenshot never wait
 * for it: they are sent first, and stay as they are when a film fails.
 */
final class ProofKillcams {
    /** Loot, chat lines and combat tasks come within seconds of the death; a death can also come just after them. */
    private static final int LATEST = 500, EARLIEST = 100;
    private static final int MAX_ENDING = 2, MAX_WAITING = 4;
    private static final int PAUSE = 3000; // The rules can be away for a moment while they are refreshed.
    private static final long KEEP_MS = 15 * 60_000L;
    private static final Set<String> WITH_A_FIGHT = Set.of("npc_kill", "drop", "item_pool", "loot_value", "ca", "clog", "combat_clear");

    interface Website {
        /** Sends one film as this signed-in device; a film that cannot be sent is dropped. */
        void send(int event, String capture, String session, KillcamClip clip) throws IOException;
    }

    /** One fight. Several proofs can come from it, and each can count in several bingos. */
    private static final class Fight {
        final KillcamRecorder film;
        Fight(BooleanSupplier mouse) { film = new KillcamRecorder(ProofKillcams::fightsBack, true, mouse); }
        final Set<String> captures = new HashSet<>();
        int diedAt = -1;
        KillcamClip clip;
        boolean over;
    }

    private static final class Accepted {
        final int event;
        final String capture, session;
        final long at = System.currentTimeMillis();
        Accepted(int event, String capture, String session) {
            this.event = event;
            this.capture = capture;
            this.session = session;
        }
    }

    private final Website website;
    private final Executor executor;
    private final BooleanSupplier mouse;
    private Fight running, last;
    private final List<Fight> ending = new ArrayList<>();
    private final Map<String, Fight> byCapture = new LinkedHashMap<>();
    private final List<Accepted> accepted = new ArrayList<>();
    private String early;
    private int earlyAt, onAt, retryAt;

    ProofKillcams(Website website, Executor executor) { this(website, executor, () -> true); }

    ProofKillcams(Website website, Executor executor, BooleanSupplier mouse) {
        this.mouse = mouse;
        this.website = website;
        this.executor = executor;
    }

    private static boolean fightsBack(NPC npc) { return npc.getCombatLevel() > 0; }

    /** Whether this kind of proof comes from a fight. Pickpocketing, chests and skilling do not. */
    static boolean fromFight(String kind, String source) {
        return kind != null && WITH_A_FIGHT.contains(kind)
            && (!Set.of("drop", "item_pool", "loot_value").contains(kind) || "npc".equals(source));
    }

    /** Game thread, every client tick; on while the player wants films and a tile can still use one. */
    synchronized void clientTick(Client client, boolean on) {
        int cycle = client.getGameCycle();
        if (on) {
            onAt = cycle;
            // One fight that could not be filmed does not end all killcams until the next login.
            if (running != null && running.film.failed()) {
                running = null;
                retryAt = cycle + PAUSE;
            }
            if (running == null && cycle >= retryAt) running = new Fight(mouse);
        } else if (cycle - onAt > PAUSE) running = null;
        if (running != null) running.film.clientTick(client);
        for (Fight fight : List.copyOf(ending)) {
            fight.film.clientTick(client);
            // Without a proof yet, wait for late loot: only then is the place of the fight filmed too.
            if (fight.film.finished(cycle) && (!fight.captures.isEmpty() || cycle - fight.diedAt > LATEST)) end(fight);
        }
    }

    synchronized void gameTick(Client client) {
        if (running != null) running.film.gameTick(client);
        for (Fight fight : ending) fight.film.gameTick(client);
    }

    synchronized void clicked(Client client, MenuAction action) {
        if (running != null) running.film.clicked(client, action);
        for (Fight fight : ending) fight.film.clicked(client, action);
    }

    synchronized void hit(Actor actor, Hitsplat splat, int cycle) {
        if (running != null) running.film.hit(actor, splat, cycle);
        for (Fight fight : ending) fight.film.hit(actor, splat, cycle);
    }

    synchronized void died(Client client, NPC npc) {
        int cycle = client.getGameCycle();
        if (running == null || !running.film.died(npc, cycle)) return;
        last = running;
        running = null; // The next fight can start while this one still films the death.
        last.diedAt = cycle;
        ending.add(last);
        if (ending.size() > MAX_ENDING) end(ending.get(0));
        if (early != null && cycle - earlyAt <= EARLIEST) attach(client, early);
        early = null;
    }

    /** Game thread: these proofs are about to be sent. Their fight is the one that just ended. */
    synchronized void captured(Client client, List<PendingSubmission> proofs) {
        for (PendingSubmission proof : proofs) {
            if (proof.inferredDuplicate || !fromFight(proof.evidenceKind, proof.evidenceSource)) continue;
            int cycle = client.getGameCycle();
            if (last != null && cycle - last.diedAt <= LATEST) attach(client, proof.runeliteCaptureId);
            else if (running != null) {
                early = proof.runeliteCaptureId;
                earlyAt = cycle;
            }
            return; // All proofs of one moment share their capture ID.
        }
    }

    private void attach(Client client, String capture) {
        if (last.over && last.clip == null) return;
        last.film.surroundings(client);
        last.captures.add(capture);
        byCapture.put(capture, last);
        while (byCapture.size() > MAX_WAITING) byCapture.remove(byCapture.keySet().iterator().next());
        send();
    }

    /** Any thread: whether the fight behind this proof was filmed, or still is. */
    synchronized boolean filmed(String capture) {
        Fight fight = byCapture.get(capture);
        return fight == null ? capture != null && capture.equals(early) : !fight.over || fight.clip != null;
    }

    /** Any thread: the website took this proof and has room for its film. */
    synchronized void accepted(int event, String capture, String session) {
        accepted.add(new Accepted(event, capture, session));
        send();
    }

    /** Logged out, hopped or switched off: a fight that was won is still sent, the running one is not. */
    synchronized void stop() {
        running = null;
        early = null;
        retryAt = 0;
        for (Fight fight : List.copyOf(ending)) end(fight);
        last = null;
    }

    private void end(Fight fight) {
        ending.remove(fight);
        fight.over = true;
        fight.clip = fight.film.take();
        send();
    }

    private void send() {
        long now = System.currentTimeMillis();
        accepted.removeIf(proof -> {
            Fight fight = byCapture.get(proof.capture);
            if (fight == null || fight.over && fight.clip == null || now - proof.at > KEEP_MS) return true;
            if (!fight.over) return false;
            KillcamClip clip = fight.clip;
            try {
                executor.execute(() -> {
                    try { website.send(proof.event, proof.capture, proof.session, clip); }
                    catch (IOException | RuntimeException ignored) { /* the proof has its screenshot */ }
                });
            } catch (RuntimeException ignored) { /* shutting down */ }
            return true;
        });
    }
}

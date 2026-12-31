package com.soulrend;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.MenuAction;
import net.runelite.api.NPC;
import net.runelite.api.WorldType;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.VarbitID;

/**
 * Records Lower the Better attempts by itself: from the player's first hit on an event's boss until it dies.
 *
 * <p>Short synchronized sections protect the state; all network calls run on the supplied off-thread
 * executor, never on a game tick. Items are only read while the player has a live event.
 */
@Slf4j
final class BudgetPilotController {
    /** Why an attempt ended without a counted kill: the website's name for it, and what the player reads. */
    enum End {
        DEATH("death", "You died, so this attempt is over."),
        BANK("bank", "You opened the bank, so this attempt is over."),
        LOGOUT("logout", "You logged out, so that attempt is over."),
        HOP("hop", "You switched worlds, so that attempt is over."),
        TELEPORT("teleport", "You teleported away, so this attempt is over."),
        UNTRADEABLE("untradeable", "You used an untradeable item, and this event doesn't allow those."),
        LEFT("left", "You were away from the boss for a minute, so this attempt is over."),
        OUTSIDE("left", "You left before the end, so this attempt is over."),
        INCOMPLETE("incomplete", "Not every boss was beaten before the chest was opened, so this one doesn't count."),
        OTHER_MODE("incomplete", "That was a different mode than this event asks for, so it doesn't count."),
        NO_KILL_COUNT("no_kill_count", "The game showed no kill count, so this kill doesn't count."),
        SWITCHED_OFF("switched_off", "Recording was switched off, so that attempt is over."),
        CONNECTION("connection", "The connection was lost, so this attempt couldn't be finished."),
        RECORDING("recording", "RuneLite couldn't read your items, so this attempt couldn't be finished.");

        final String wire, text;
        End(String wire, String text) {
            this.wire = wire;
            this.text = text;
        }
    }

    /** A kill the website accepted. */
    static final class KillResult {
        final String event, boss;
        final long gp;
        /** The player's cheapest kill before this one, also one staff still have to check, or -1. */
        final long best;
        /** The cheapest verified kill of the event before this one, or -1 when the standings are hidden. */
        final long leader;
        /** False while staff still have to check it. */
        final boolean verified;
        KillResult(String event, String boss, long gp, long best, long leader, boolean verified) {
            this.event = event;
            this.boss = boss;
            this.gp = gp;
            this.best = best;
            this.leader = leader;
            this.verified = verified;
        }

        /** The first kill or a cheaper one. A kill that costs the same or more is no news. */
        boolean improves() { return best < 0 || gp < best; }
    }

    /** The moments of an attempt, for sounds and popups. Any thread, and never while the controller is locked. */
    interface Listener {
        default void started() { }
        /** Ended without a counted kill, with the reason for the player. */
        default void stopped(String why) { }
        /** Once, when ten minutes are left. */
        default void timeNearlyUp() { }
        default void counted(KillResult kill) { }
    }

    /** What the overlay in the game shows. */
    static final class View {
        final String boss, line;
        /** "This setup" or "This kill" and what it costs; -1 when there is nothing to show. */
        final String label;
        final long gp;
        /** The cheapest verified kill of the event, or -1 when there is none or the standings are hidden. */
        final long leader;
        /** What was just added, or 0. */
        final long added;
        /** The item that was added or isn't allowed, or 0. */
        final int item;
        final boolean recording;
        View(String boss, String line, String label, long gp, long leader, long added, int item, boolean recording) {
            // "Cow (staging test target)": the addition is for staff.
            this.boss = boss.replaceAll(" \\([^)]*\\)$", "");
            this.line = line;
            this.label = label;
            this.gp = gp;
            this.leader = leader;
            this.added = added;
            this.item = item;
            this.recording = recording;
        }
        /** Not allowed: the card is about the item, not the boss. */
        boolean refused() { return item > 0 && added == 0; }
    }

    private static final int BATCH = 10, BUFFER = 40, RETRY_EVERY = 5, FILM_PAUSE = 3000;
    /** Ticks before the first hit that belong to the attempt: that hit left the weapon a moment earlier. */
    private static final int BEFORE_HIT = 5;
    /** Ticks kept while nothing is recorded, enough to start with a hit that landed while the last kill was sent. */
    private static final int LEAD = 15;
    /** Ticks outside the boss's place before the player has surely left it: a last message can follow. */
    private static final int OUT = 8;
    /** Of the boss's health that may be missing in the hits the game shows of a fight with phases. */
    private static final int UNSEEN = 20;
    private static final int SETTLE = 3, AWAY = 100, NEARLY_UP = 600;
    private static final long LOOK_MS = 60_000L, LOOK_IDLE_MS = 120_000L, LOOK_SOONEST_MS = 10_000L, LOOK_LATEST_MS = 600_000L,
        PRICES_MS = 15 * 60_000L, RESULT_MS = 10_000L;

    private final BingoApiClient api;
    private final Executor executor;
    private final BooleanSupplier record, killcam, mouse;
    private volatile Listener listener = new Listener() { };

    // Which events the player can record for.
    private List<Armed> armed = List.of();
    /** Events with more than ten minutes left; leaving this set is the moment to say so. */
    private final Set<Integer> runsLong = new HashSet<>();
    /** The player's cheapest kill per event since the last price list, which does not know it yet. */
    private final Map<Integer, Long> newBests = new HashMap<>();
    private boolean looking;
    private long nextLook, lastLook, lookPause;

    // The game right now.
    private final ArrayDeque<BudgetItemContainers.Holdings> lead = new ArrayDeque<>();
    /** When the player first hit each boss that is not being recorded. */
    private final Map<NPC, Integer> earlier = new WeakHashMap<>();
    /** Damage on each monster still alive: {everything but other players' hits, other players' hits}. */
    private final Map<NPC, int[]> damage = new WeakHashMap<>();
    /** What was eaten, drunk and picked up again. */
    private final BudgetSupplies supplies = new BudgetSupplies();
    private final TeleportWatch teleports = new TeleportWatch();
    /** A monster's full health by NPC ID, or null when it isn't known. */
    private volatile IntFunction<Integer> fullHealth = id -> null;
    private NPC dying;
    /** The events whose boss has a place of its own where the player is now. */
    private final Set<Integer> inside = new HashSet<>();
    /** For each such event whether a fresh fight can start: the player came in from outside, or finished one there. */
    private final Map<Integer, Boolean> fresh = new HashMap<>();
    private int settled, gameTick;
    private volatile boolean inGame;
    private boolean near, unreadable;
    private BudgetValue setup;
    private Armed setupFor;

    private Run run;
    private KillcamRecorder film;
    private int filmAt;
    private final List<Film> films = new ArrayList<>();
    private int changes;

    // The last result, and what an attempt just cost more.
    private String status = "", resultBoss = "";
    private long resultGp = -1, resultLeader = -1, showUntil, added, addedUntil;
    private int addedItem;

    /** An event whose boss the player can fight now, with its prices. */
    private static final class Armed {
        final BudgetPilotTransport.PilotChoice choice;
        final BudgetPilotTransport transport;
        BudgetValue.Prices prices;
        long pricedAt;
        Armed(BudgetPilotTransport.PilotChoice choice, BudgetPilotTransport transport) {
            this.choice = choice;
            this.transport = transport;
        }
    }

    private static final class Run {
        final Armed event;
        final boolean freeToPlay;
        final BudgetAttemptCapture capture = new BudgetAttemptCapture();
        final ArrayDeque<BudgetAttemptCapture.Sample> pending = new ArrayDeque<>();
        final BudgetKillTracker tracker;
        final Set<NPC> hit = Collections.newSetFromMap(new IdentityHashMap<>());
        final KillcamRecorder film;
        /** A batch the website did not answer yet; sent again exactly as it was. */
        List<BudgetAttemptCapture.Sample> unanswered;
        int attemptId, number, nextSequence, killTick = -1, contactAt, retryAt, failingSince = -1;
        boolean inFlight, stopping, sentFirst;
        /** The boss that died or was fought last, what other players took off it, and what was off it before the attempt. */
        NPC dead, boss;
        int bossId, others, earlier;
        /** Damage in the whole fight: on the boss by anyone, and by other players on any part of it. */
        int taken, helped;
        /** What the player held in the ticks since they left the boss's place. */
        final List<BudgetItemContainers.Holdings> outside = new ArrayList<>();
        /** Which of the boss's {@link BossFight#finished} were seen. */
        final Set<Integer> finished = new HashSet<>();
        List<BudgetSupplies.Use> prepot = List.of();
        long[] prepotCosts = {};
        boolean unseenBoost;
        BudgetAttemptCapture.Sample last;
        End end = End.CONNECTION;
        /** The item that ended it, or 0. */
        int refused;
        long gp = -1;
        final BudgetValue value;
        Run(Armed event, boolean freeToPlay, BudgetValue value, KillcamRecorder film) {
            this.event = event;
            this.freeToPlay = freeToPlay;
            this.value = value;
            this.film = film;
            tracker = new BudgetKillTracker(event.choice.fight);
            bossId = event.choice.fight.npcIds[0];
            value.supplied = event.choice.fight.supplies;
        }
    }

    /** The film of a kill that counts; it goes out once the death is filmed too. */
    private static final class Film {
        final KillcamRecorder recorder;
        final BudgetPilotTransport transport;
        final int attemptId;
        Film(KillcamRecorder recorder, BudgetPilotTransport transport, int attemptId) {
            this.recorder = recorder;
            this.transport = transport;
            this.attemptId = attemptId;
        }
    }

    BudgetPilotController(BingoApiClient api, Executor executor) {
        this(api, executor, () -> true, () -> true);
    }

    BudgetPilotController(BingoApiClient api, Executor executor, BooleanSupplier record, BooleanSupplier killcam) {
        this(api, executor, record, killcam, () -> true);
    }

    /** @param record whether attempts may be recorded, @param killcam whether they are filmed too, @param mouse with the mouse */
    BudgetPilotController(BingoApiClient api, Executor executor, BooleanSupplier record, BooleanSupplier killcam, BooleanSupplier mouse) {
        this.mouse = mouse;
        this.api = api;
        this.executor = executor;
        this.record = record;
        this.killcam = killcam;
    }

    void healthFrom(IntFunction<Integer> fullHealth) { this.fullHealth = fullHealth; }

    void listen(Listener listener) { this.listener = listener; }

    private void tell(Consumer<Listener> moment) {
        try {
            executor.execute(() -> {
                try { moment.accept(listener); }
                catch (RuntimeException ex) { log.warn("A Lower the Better moment could not be shown", ex); }
            });
        } catch (RuntimeException ignored) { /* shutting down */ }
    }

    // What the player sees -------------------------------------------------------------------------------

    synchronized boolean active() { return run != null; }

    /** Whether recording is on in the settings. */
    boolean on() { return record.getAsBoolean(); }

    /** The boss that starts an attempt when hit, or null when there is none now. */
    synchronized String waitingFor() { return armed.isEmpty() || !on() ? null : armed.get(0).choice.boss; }

    /** The running attempt, or how the last one went; empty when there is nothing to say. */
    synchronized String status() { return run == null ? status : running(); }

    /** What the current gear and bag would cost, or -1. */
    synchronized long setupGp() { return run == null && setup != null && setup.refused == 0 ? setup.total : -1; }

    /** Goes up when the website has something new about the player's attempts. */
    synchronized int changes() { return changes; }

    private String running() {
        String attempt = run.number > 0 ? "Attempt " + run.number : "Attempt";
        if (run.stopping) return attempt + " · kill seen, checking it";
        long cost = run.value != null ? run.value.total : run.gp;
        return attempt + (cost < 0 ? " · recording" : String.format(" · %,d GP so far", cost));
    }

    synchronized View overlay() {
        long now = System.currentTimeMillis();
        if (run != null) {
            String line = run.stopping ? "Kill seen, checking it" : run.number > 0 ? "Attempt " + run.number : "Recording";
            boolean fresh = added > 0 && now < addedUntil;
            return new View(run.event.choice.boss, line, "This kill", run.value == null ? run.gp : run.value.total,
                run.event.prices.leader, fresh ? added : 0, fresh ? addedItem : 0, true);
        }
        if (now < showUntil) return new View(resultBoss, status, "This kill", resultGp, resultLeader, 0, 0, false);
        if (near && setup != null && setupFor != null) {
            if (setup.refused != 0) return new View(setupFor.choice.boss, "Not allowed in this event", "", -1, -1, 0, setup.refused, false);
            return new View(setupFor.choice.boss, "Hit to start", "This setup", setup.total, setupFor.prices.leader, 0, 0, false);
        }
        return null;
    }

    private long best(Armed event) {
        long known = event.prices.best;
        Long since = newBests.get(event.choice.id);
        return since == null ? known : known < 0 ? since : Math.min(known, since);
    }

    private void show(Armed event, String text, long gp) {
        status = text;
        resultGp = gp;
        resultLeader = event.prices.leader;
        resultBoss = event.choice.boss;
        showUntil = System.currentTimeMillis() + RESULT_MS;
        changes++;
    }

    // Finding the player's events ------------------------------------------------------------------------

    /** Any thread: something changed on the website, such as an event that started. */
    synchronized void lookSoon() { nextLook = Math.min(nextLook, lastLook + LOOK_SOONEST_MS); }

    private void look() {
        long now = System.currentTimeMillis();
        if (looking || run != null || now < nextLook) return;
        nextLook = now + LOOK_IDLE_MS;
        BudgetPilotTransport discovery;
        try { discovery = BudgetPilotTransport.discovery(api); }
        catch (RuntimeException signedOut) {
            armed = List.of();
            nextLook = now + LOOK_SOONEST_MS;
            return;
        }
        lastLook = now;
        looking = true;
        List<Armed> known = armed;
        Map<Integer, Long> told = new HashMap<>(newBests);
        try { executor.execute(() -> look(discovery, known, told)); }
        catch (RuntimeException busy) { looking = false; }
    }

    private void look(BudgetPilotTransport discovery, List<Armed> known, Map<Integer, Long> told) {
        List<Armed> found = new ArrayList<>();
        Exception problem = null;
        Set<Integer> priced = new HashSet<>();
        try {
            for (var choice : discovery.discover()) {
                if (!choice.playable(System.currentTimeMillis() / 1000)) continue;
                Armed event = new Armed(choice, new BudgetPilotTransport(api, choice.id));
                Armed before = known.stream().filter(old -> old.choice.id == choice.id && old.transport.sameIdentity()).findFirst().orElse(null);
                if (before != null) {
                    event.transport.sameWebsite(before.transport);
                    event.prices = before.prices;
                    event.pricedAt = before.pricedAt;
                }
                if (event.prices == null || told.containsKey(choice.id) || System.currentTimeMillis() - event.pricedAt > PRICES_MS) {
                    event.prices = new BudgetValue.Prices(event.transport.preview());
                    event.pricedAt = System.currentTimeMillis();
                    priced.add(choice.id);
                }
                found.add(event);
            }
        } catch (Exception ex) { problem = ex; }
        synchronized (this) {
            looking = false;
            long now = System.currentTimeMillis();
            if (problem == null) {
                lookPause = 0;
                nextLook = now + (found.isEmpty() ? LOOK_IDLE_MS : LOOK_MS);
            } else {
                lookPause = Math.min(LOOK_LATEST_MS, Math.max(LOOK_MS, lookPause * 2));
                nextLook = now + lookPause;
                log.debug("Lower the Better events could not be read; trying again in {} s", lookPause / 1000, problem);
                // Without an answer the events we know are still going on.
                if (BudgetPilotTransport.passing(problem)) return;
            }
            if (!discovery.sameIdentity()) return;
            armed = List.copyOf(found);
            // A kill that came in during this read stays until the next one.
            told.forEach((id, gp) -> { if (priced.contains(id)) newBests.remove(id, gp); });
        }
    }

    // The game -------------------------------------------------------------------------------------------

    /** Game thread, every client tick. */
    synchronized void clientTick(Client client) {
        int cycle = client.getGameCycle();
        // One fight that could not be filmed does not end all killcams.
        if (film != null && film.failed()) {
            film = null;
            filmAt = cycle + FILM_PAUSE;
        }
        if (film == null && (run == null || run.stopping) && cycle >= filmAt && !armed.isEmpty() && on() && killcam.getAsBoolean())
            film = new KillcamRecorder(this::isBoss, true, mouse);
        recorders().forEach(recorder -> recorder.clientTick(client));
        for (Film done : List.copyOf(films)) if (done.recorder.finished(cycle)) send(done);
    }

    private Set<KillcamRecorder> recorders() {
        Set<KillcamRecorder> all = Collections.newSetFromMap(new IdentityHashMap<>());
        if (film != null) all.add(film);
        if (run != null && run.film != null) all.add(run.film);
        for (Film ending : films) all.add(ending.recorder);
        return all;
    }

    /** The event for which hitting this monster starts an attempt. */
    private Armed eventFor(int npcId) {
        long now = System.currentTimeMillis() / 1000;
        for (Armed event : armed) if (belongs(event, npcId) && event.choice.playable(now)) return event;
        return null;
    }

    private boolean belongs(Armed event, int npcId) {
        BossFight fight = event.choice.fight;
        return fight.everything() ? inside.contains(event.choice.id) : fight.has(npcId);
    }

    /** What the killcam films: of a raid only its last boss. */
    private boolean isBoss(NPC npc) {
        long now = System.currentTimeMillis() / 1000;
        for (Armed event : armed) if (event.choice.fight.isBoss(npc.getId()) && event.choice.playable(now)) return true;
        return false;
    }

    /** Where the player is, for the bosses with a place of their own. */
    private void look(Client client) {
        for (Armed event : armed) {
            if (!event.choice.fight.hasPlace()) continue;
            Boolean here = event.choice.fight.inside(client);
            if (here == null) continue;
            if (here) {
                inside.add(event.choice.id);
                fresh.putIfAbsent(event.choice.id, false); // Already there when recording began.
            } else {
                inside.remove(event.choice.id);
                fresh.put(event.choice.id, true);
            }
        }
    }

    /** Whether a fight that starts now is a whole one. */
    private boolean fromTheStart(Client client, Armed event) {
        BossFight fight = event.choice.fight;
        return (!fight.hasPlace() || inside.contains(event.choice.id) && fresh.getOrDefault(event.choice.id, false))
            && BossFight.set(client, fight.untouched) == 0;
    }

    /** Game thread. The player's own first hit on the boss starts an attempt. */
    synchronized void hitsplat(Client client, Actor actor, Hitsplat splat) {
        recorders().forEach(recorder -> recorder.hit(actor, splat, client.getGameCycle()));
        if (!(actor instanceof NPC)) return;
        NPC npc = (NPC) actor;
        // Poison, venom and the like carry no owner. They count for the player: an honest kill is never short.
        // So does the player's own thrall, which never hits higher than 3.
        boolean fighting = run != null && !run.stopping;
        if (splat.getAmount() > 0 && splat.getHitsplatType() != HitsplatID.HEAL) {
            boolean others = splat.isOthers()
                && !(splat.getAmount() <= 3 && client.getVarbitValue(VarbitID.ARCEUUS_RESURRECTION_ACTIVE) == 1);
            damage.computeIfAbsent(npc, hit -> new int[2])[others ? 1 : 0] += splat.getAmount();
            if (fighting && belongs(run.event, npc.getId())) {
                if (run.event.choice.fight.isBoss(npc.getId())) run.taken += splat.getAmount();
                if (others) run.helped += splat.getAmount();
            }
        }
        if (!splat.isMine()) return;
        if (fighting) {
            if (!belongs(run.event, npc.getId())) return;
            run.hit.add(npc);
            seen(run, npc);
            run.contactAt = gameTick;
        } else {
            // A hit can land after the death it belongs to, but never starts a fight with something dead.
            if (npc.isDead() && dying != npc) return;
            Integer first = earlier.putIfAbsent(npc, gameTick);
            Armed event = run == null && on() ? eventFor(npc.getId()) : null;
            if (event == null || !start(client, event, npc, first == null ? gameTick : first)) return;
            earlier.remove(npc);
        }
        if (dying == npc) killed(npc, client.getTickCount(), client.getGameCycle());
    }

    private static void seen(Run current, NPC npc) {
        if (!current.event.choice.fight.isBoss(npc.getId())) return;
        current.boss = npc;
        current.bossId = npc.getId();
    }

    private boolean start(Client client, Armed event, NPC npc, int firstHit) {
        // Someone who changed gear after the first hit would get a cheaper attempt than the one they fought.
        boolean midway = firstHit < gameTick && firstHit <= gameTick - lead.size();
        if (midway || settled < SETTLE || unreadable || !event.transport.sameIdentity()) {
            if (firstHit >= 0 && (midway || status.isEmpty())) status = "This fight began before recording was ready. The next one is recorded.";
            return false;
        }
        if (!fromTheStart(client, event)) {
            status = "This fight began before recording was ready. The next one is recorded.";
            return false;
        }
        while (lead.size() > gameTick - firstHit + BEFORE_HIT) lead.removeFirst();
        Run current = new Run(event, freeWorld(client), value(client, event), film);
        try {
            for (var held : lead) sample(client, current, held);
        } catch (RuntimeException ex) {
            log.warn("Lower the Better attempt could not start: items could not be read", ex);
            return false;
        }
        if (event.transport.detailed()) {
            current.prepot = supplies.before(lead.isEmpty() ? client.getTickCount() : lead.getFirst().tick);
            current.prepotCosts = current.value.before(current.prepot, id -> BudgetItemContainers.name(client, id));
            current.unseenBoost = supplies.unexplained();
        }
        if (current.value.refused != 0 && !current.value.untradeable) {
            show(event, "Not recorded: " + name(client, current.value.refused) + " isn't allowed in this event.", -1);
            return false;
        }
        lead.clear();
        film = null;
        run = current;
        current.hit.add(npc);
        seen(current, npc);
        int[] before = damage.getOrDefault(npc, new int[2]);
        if (current.bossId == npc.getId()) current.taken = before[0] + before[1];
        current.helped = before[1];
        teleports.reset();
        current.contactAt = gameTick;
        status = "";
        added = 0;
        changes++;
        execute(current, () -> begin(current));
        if (run == current && current.value.untradeable) untradeable(client, current);
        return run == current;
    }

    /** The attempt is used up, so it does go to the website, where the player finds the reason too. */
    private void untradeable(Client client, Run current) {
        current.refused = current.value.refused;
        String item = BudgetItemContainers.name(client, current.refused);
        end(current, End.UNTRADEABLE, null, item == null ? End.UNTRADEABLE.text
            : item + " is untradeable, and this event doesn't allow that. This attempt is over.");
    }

    private static boolean freeWorld(Client client) {
        var types = client.getWorldType();
        return types != null && !types.contains(WorldType.MEMBERS);
    }

    private static BudgetValue value(Client client, Armed event) {
        IntPredicate free = freeWorld(client) ? id -> BudgetItemContainers.members(client, id) : id -> false;
        return new BudgetValue(event.prices, free);
    }

    private static String name(Client client, int id) {
        var item = client.getItemDefinition(id);
        return item == null || item.getName() == null ? "an item" : item.getName();
    }

    private void sample(Client client, Run current, BudgetItemContainers.Holdings held) {
        boolean inside = current.event.transport.countsInside();
        var sample = current.capture.sample(held.tick, held.bag(inside), held.worn);
        if (current.last != null && current.event.transport.detailed()) {
            var before = current.last.holdings;
            Map<Integer, Integer> own = supplies.ownAgain(before, sample.holdings);
            if (inside) held.cameBack(before).forEach((id, quantity) -> {
                int added = sample.holdings.get(id) - before.getOrDefault(id, 0);
                if (added > 0) own.put(id, Math.min(added, own.getOrDefault(id, 0) + quantity));
            });
            sample.own = own;
        }
        current.last = sample;
        current.value.update(sample.holdings, sample.worn, sample.own, true, id -> BudgetItemContainers.name(client, id));
        current.pending.addLast(sample);
        current.nextSequence = sample.sequence + 1;
    }

    /** Game thread, every game tick, also while a new area loads: walking there does not end anything. */
    synchronized void tick(Client client) {
        gameTick++;
        inGame = on();
        settled++;
        look(client);
        recorders().forEach(recorder -> recorder.gameTick(client));
        supplies.tick(client);
        if (!on()) {
            Run last = run;
            if (run != null) end(run, End.SWITCHED_OFF, null);
            pauseTime(last);
            armed = List.of();
            nextLook = 0;
            forget();
        } else {
            look();
            if (run != null) record(client, run);
            else if (!armed.isEmpty()) prepare(client);
            else forget();
        }
        if (dying != null) damage.remove(dying);
        dying = null;
        remind();
    }

    /** The website gives the deadline once the player's time runs. */
    private void remind() {
        long now = System.currentTimeMillis() / 1000;
        for (Armed event : armed) {
            Long deadline = event.choice.deadline;
            if (deadline == null) continue;
            if (deadline - now > NEARLY_UP) runsLong.add(event.choice.id);
            else if (deadline > now && runsLong.remove(event.choice.id)) tell(Listener::timeNearlyUp);
        }
    }

    private void forget() {
        lead.clear();
        setup = null;
        setupFor = null;
        near = false;
        film = null;
    }

    private void prepare(Client client) {
        near = beside(client, null) && armed.stream().allMatch(event -> !inside.contains(event.choice.id) || fromTheStart(client, event));
        if (settled < SETTLE) return;
        BudgetItemContainers.Holdings held;
        try { held = BudgetItemContainers.read(client); }
        catch (RuntimeException ex) {
            if (!unreadable) log.warn("Lower the Better waits: items could not be read", ex);
            unreadable = true;
            lead.clear();
            return;
        }
        unreadable = false;
        if (!lead.isEmpty() && held.tick != lead.getLast().tick + 1) lead.clear();
        lead.addLast(held);
        if (lead.size() > LEAD) lead.removeFirst();
        try {
            var next = armed.get(0);
            var value = value(client, next);
            Map<Integer, Integer> all = new HashMap<>(held.bag(next.transport.countsInside()));
            held.worn.forEach((id, quantity) -> all.merge(id, quantity, Math::addExact));
            value.update(all, held.worn, false, id -> null);
            if (next.transport.detailed()) value.before(supplies.before(held.tick), id -> BudgetItemContainers.name(client, id));
            setup = value;
            setupFor = next;
        } catch (RuntimeException ex) { setup = null; }
    }

    /** Whether a boss is around, or with a run: whether the player and its boss are after each other. */
    private boolean beside(Client client, Run current) {
        var view = client.getTopLevelWorldView();
        var me = client.getLocalPlayer();
        if (view == null || me == null) return false;
        if (current != null && inside.contains(current.event.choice.id)) return true;
        for (NPC npc : view.npcs()) {
            if (npc == null) continue;
            if (current == null ? eventFor(npc.getId()) != null : current.event.choice.fight.has(npc.getId())
                    && (npc.getInteracting() == me || me.getInteracting() == npc)) return true;
        }
        return false;
    }

    private void record(Client client, Run current) {
        if (!current.event.transport.sameIdentity()) { end(current, End.SWITCHED_OFF, null); return; }
        if (current.stopping) {
            if (current.tracker.expired(client.getTickCount())) end(current, End.NO_KILL_COUNT, null);
            else {
                keepLead(client);
                pump(current);
            }
            return;
        }
        if (current.film != null) current.film.surroundings(client);
        if (beside(client, current)) current.contactAt = gameTick;
        BossFight fight = current.event.choice.fight;
        for (int id : fight.finished) if (client.getVarbitValue(id) > 0) current.finished.add(id);
        try {
            var held = BudgetItemContainers.read(client);
            if (fight.hasPlace() && !inside.contains(current.event.choice.id)) {
                // A cave or raid puts the player outside when it is done, sometimes with the reward in the bag already.
                current.outside.add(held);
                if (current.outside.size() > OUT) end(current, End.OUTSIDE, null);
                else pump(current);
                return;
            }
            for (var missed : current.outside) sample(client, current, missed);
            current.outside.clear();
            sample(client, current, held);
        } catch (RuntimeException ex) { end(current, End.RECORDING, ex); return; }
        if (current.value.untradeable) { untradeable(client, current); return; }
        if (current.value.added > 0) {
            addedItem = Math.max(0, current.value.addedItem);
            added = current.value.added;
            addedUntil = System.currentTimeMillis() + 3000;
        }
        if (current.tracker.died()) {
            int[] dealt = damage.getOrDefault(current.dead, new int[2]);
            Integer full = fullHealth.apply(current.dead.getId());
            current.others = dealt[1];
            // A boss that healed took more than its full health, so that never looks like help.
            if (full != null) current.earlier = Math.max(0, full - dealt[0] - dealt[1]);
            finish(current);
        } else if (current.tracker.confirmed()) {
            counted(current, client.getGameCycle());
        } else if (!fight.hasPlace() && !fight.moves && teleported(client, current)) {
            end(current, End.TELEPORT, null);
            return;
        } else if (gameTick - current.contactAt > AWAY) {
            end(current, End.LEFT, null);
            return;
        } else if (current.pending.size() >= BUFFER) {
            end(current, End.CONNECTION, null);
            return;
        }
        pump(current);
    }

    /** The last recorded tick is the last one that costs anything: loot picked up later never counts. */
    private void finish(Run current) {
        current.killTick = current.last.tick;
        supplies.counted();
        current.capture.finish();
        current.stopping = true;
    }

    /** The game counted a kill that no single death ends. */
    private void counted(Run current, int cycle) {
        BossFight fight = current.event.choice.fight;
        if (current.finished.size() < fight.finished.size()) {
            end(current, End.INCOMPLETE, null);
            return;
        }
        current.others = current.helped;
        Integer known = fight.health < 0 ? fullHealth.apply(current.bossId) : (Integer) fight.health;
        int full = known == null ? 0 : known;
        if (full - current.taken > full / UNSEEN) current.earlier = full - current.taken;
        if (current.film != null && current.boss != null) current.film.counted(current.boss, cycle);
        if (fight.hasPlace()) fresh.put(current.event.choice.id, !fight.visit);
        finish(current);
    }

    private boolean teleported(Client client, Run current) {
        var me = client.getLocalPlayer();
        var view = client.getTopLevelWorldView();
        if (me == null || view == null || me.getWorldLocation() == null) return false;
        boolean withBoss = false;
        for (NPC npc : view.npcs()) withBoss |= npc != null && current.hit.contains(npc);
        return teleports.away(me.getWorldLocation(), withBoss);
    }

    /** The next boss can be hit while this kill is still being sent. */
    private void keepLead(Client client) {
        try {
            var held = BudgetItemContainers.read(client);
            if (!lead.isEmpty() && held.tick != lead.getLast().tick + 1) lead.clear();
            lead.addLast(held);
            if (lead.size() > LEAD) lead.removeFirst();
        } catch (RuntimeException ex) { lead.clear(); }
    }

    /** Game thread: an NPC died. Only the event's boss, hit by the player, can end an attempt. */
    synchronized void npcDied(NPC npc, int tick, int cycle) {
        dying = npc;
        // The next phase of a boss is not a new fight.
        if (armed.stream().noneMatch(event -> event.choice.fight.byCount && belongs(event, npc.getId()))) earlier.remove(npc);
        if (run != null && !run.stopping && run.hit.contains(npc)) killed(npc, tick, cycle);
    }

    private void killed(NPC npc, int tick, int cycle) {
        if (!run.tracker.npcDied(npc.getId(), tick)) return;
        run.dead = npc;
        if (run.film != null) run.film.died(npc, cycle);
    }

    /** Game thread: the player clicked an option of an item in the bag. */
    synchronized void itemClicked(String option, int item) { supplies.clicked(option, item); }

    /** Game thread: any click in the game, to tell a ladder from a teleport. */
    synchronized void clicked(MenuAction action, String option, WorldPoint where) { teleports.clicked(action, option, where); }

    /** Game thread: the same click, for the killcam. */
    synchronized void filmClick(Client client, MenuAction action) { recorders().forEach(recorder -> recorder.clicked(client, action)); }

    /** Game thread: something of the player's own is no longer on the ground. */
    synchronized void ownItemLeftGround(int item, int quantity) { supplies.leftGround(item, quantity); }

    /** Game thread: a game message, used only to read the boss kill count. */
    synchronized void gameMessage(String message, int tick, int cycle) {
        if (run == null) {
            for (Armed event : armed) {
                BossFight fight = event.choice.fight;
                if (!fight.byCount || !BudgetKillTracker.counts(fight, message)) continue;
                // A kill that wasn't recorded is over now, so the next one can be.
                earlier.clear();
                if (fight.hasPlace()) fresh.put(event.choice.id, !fight.visit);
            }
            return;
        }
        Run current = run;
        current.tracker.chat(message, tick);
        if (!current.stopping && !current.tracker.died()) {
            if (current.tracker.confirmed()) {
                if (current.last != null) counted(current, cycle); // Else right after the first tick is recorded.
            } else if (current.event.choice.fight.visit && BudgetKillTracker.otherMode(current.event.choice.fight, message))
                end(current, End.OTHER_MODE, null);
        }
        if (current.stopping) pump(current);
    }

    // How an attempt ends without a kill -----------------------------------------------------------------

    synchronized void died() { interrupted(End.DEATH); }

    /** Items can change unseen in a bank, so what was held before it says nothing about the next fight. */
    synchronized void bankOpened() { interrupted(End.BANK); }

    synchronized void loggedOut() { leaveWorld(End.LOGOUT); }
    synchronized void hopped() { leaveWorld(End.HOP); }
    synchronized void connectionLost() { leaveWorld(End.CONNECTION); }
    synchronized void switchedOff() { leaveWorld(End.SWITCHED_OFF); armed = List.of(); newBests.clear(); nextLook = 0; status = ""; showUntil = 0; }

    /** Whether the player's time can run: logged in, with recording on. Any thread. */
    boolean inGame() { return inGame; }

    private void pauseTime(Run last) {
        for (Armed event : armed) {
            if (event.choice.deadline == null && (last == null || last.event.choice.id != event.choice.id)) continue;
            try {
                executor.execute(() -> {
                    try { event.transport.pause(); }
                    catch (Exception ex) { log.debug("The website stops the player's time by itself", ex); }
                });
            } catch (RuntimeException ignored) { /* shutting down: the website notices the silence */ }
        }
        nextLook = 0; // The first look after logging in starts it again.
    }

    private void leaveWorld(End reason) {
        Run last = run;
        interrupted(reason);
        if (inGame && reason != End.HOP) {
            inGame = false;
            pauseTime(last);
        }
        // A film still waiting for the end of the death goes out with what it has.
        for (Film ending : List.copyOf(films)) send(ending);
        forget();
        supplies.forget();
        earlier.clear();
        inside.clear();
        fresh.clear();
        settled = filmAt = 0;
    }

    private void interrupted(End reason) {
        lead.clear();
        // A kill that is already on its way still counts.
        if (run != null && !(run.stopping && run.tracker.confirmed())) end(run, reason, null);
    }

    private void end(Run current, End reason, Exception cause) {
        end(current, reason, cause, cause instanceof BudgetPilotTransport.Refused ? refusal((BudgetPilotTransport.Refused) cause) : reason.text);
    }

    private void end(Run current, End reason, Exception cause, String text) {
        if (run != current) return;
        if (cause == null) log.info("Lower the Better attempt {} ended without a counted kill: {}", current.number, reason.wire);
        else log.warn("Lower the Better attempt {} ended without a counted kill: {}", current.number, reason.wire, cause);
        current.end = reason;
        // The rest of this visit is not a new attempt either.
        fresh.computeIfPresent(current.event.choice.id, (id, was) -> !inside.contains(id));
        current.capture.invalidate();
        current.pending.clear();
        run = null;
        // The rest of this fight is not a new attempt.
        for (NPC npc : current.hit) earlier.put(npc, Integer.MIN_VALUE / 2);
        added = 0;
        show(current.event, text, -1);
        nextLook = 0;
        if (current.attemptId > 0) close(current, current.attemptId);
        // With an untradeable on from the start the website may not even have answered yet.
        if (current.attemptId > 0 || reason == End.UNTRADEABLE) tell(moment -> moment.stopped(text));
    }

    private static String refusal(BudgetPilotTransport.Refused answer) {
        switch (answer.error) {
            case "challenge_expired": return "Your time for this event is up.";
            case "capture_expired": return "Your time is up, or the website didn't hear from RuneLite for too long.";
            case "item_not_in_pilot_allowlist": return "You used an item that isn't allowed in this event.";
            case "untradeable_item": return End.UNTRADEABLE.text;
            case "kill_count_replayed": return "This kill was already counted.";
            case "capture_disabled": return "Recording is switched off on the website right now.";
            case "unauthorized": return "You're signed out. Sign in again in the Soulrend sidebar.";
            case "unavailable": return "You're not on the list of players for this event.";
            case "challenge_unavailable": return "The website can't take another attempt from you right now.";
            default: return "The website didn't accept this attempt" + (answer.error.isEmpty() ? "" : " (" + answer.error.replace('_', ' ') + ")") + ".";
        }
    }

    private void close(Run current, int attemptId) {
        String reason = current.end.wire;
        try {
            executor.execute(() -> {
                try { current.event.transport.abort(attemptId, reason, current.refused); }
                catch (Exception ex) { log.debug("Lower the Better attempt stays open until the website closes it", ex); }
                synchronized (this) {
                    changes++;
                    nextLook = 0;
                }
            });
        } catch (RuntimeException ignored) { /* the website closes an attempt it no longer hears from */ }
    }

    // The website ----------------------------------------------------------------------------------------

    private void execute(Run current, Runnable work) {
        try { executor.execute(work); }
        catch (RuntimeException ex) { end(current, End.CONNECTION, ex); }
    }

    private synchronized boolean over(Run current) { return run != current; }

    private void begin(Run current) {
        var transport = current.event.transport;
        int attemptId = 0;
        try {
            if (current.event.choice.deadline == null) replayOnceIfLost(transport::activate);
            JsonObject response;
            try {
                response = replayOnceIfLost(() -> transport.begin(current.freeToPlay, current.prepot, current.unseenBoost));
            } catch (BudgetPilotTransport.Refused refused) {
                if (!"capture_expired".equals(refused.error) || over(current)) throw refused;
                // The website refuses once while it closes an attempt left by a crash; ask again.
                response = transport.begin(current.freeToPlay, current.prepot, current.unseenBoost);
            }
            attemptId = positiveInt(response, "attempt_id");
            int number = positiveInt(response, "attempt_number");
            if (!acknowledges(response, attemptId, number, 0, "capturing")) {
                // An attempt left open by a crash or lost connection cannot be continued: its frames are
                // gone. Close it, then start once more so the player is not stuck until it expires.
                transport.abort(attemptId, End.CONNECTION.wire);
                attemptId = 0;
                if (over(current)) return;
                response = transport.begin(current.freeToPlay, current.prepot, current.unseenBoost);
                attemptId = positiveInt(response, "attempt_id");
                number = positiveInt(response, "attempt_number");
                if (!acknowledges(response, attemptId, number, 0, "capturing"))
                    throw new IllegalStateException("An older attempt is still open");
            }
            synchronized (this) {
                if (run != current) {
                    close(current, attemptId);
                    return;
                }
                current.attemptId = attemptId;
                current.number = number;
                changes++;
                log.info("Lower the Better attempt {} started", number);
                tell(Listener::started);
                pump(current);
            }
        } catch (Exception ex) {
            synchronized (this) {
                if (run == current) {
                    current.attemptId = attemptId;
                    end(current, End.CONNECTION, ex);
                } else if (attemptId > 0) close(current, attemptId);
            }
        }
    }

    private void pump(Run current) {
        if (run != current || current.attemptId == 0 || current.inFlight || gameTick < current.retryAt) return;
        if (current.unanswered == null && !current.pending.isEmpty()
                && (current.stopping || !current.sentFirst || current.pending.size() >= BATCH)) {
            current.unanswered = new ArrayList<>();
            while (!current.pending.isEmpty() && current.unanswered.size() < BATCH)
                current.unanswered.add(current.pending.removeFirst());
        }
        if (current.unanswered != null) {
            current.inFlight = true;
            List<BudgetAttemptCapture.Sample> batch = current.unanswered;
            execute(current, () -> send(current, batch));
        } else if (current.stopping && current.tracker.confirmed()) {
            current.inFlight = true;
            execute(current, () -> sendKill(current));
        }
    }

    interface CaptureCall { JsonObject call() throws IOException; }

    /**
     * QA-12: an ambiguous loss (no HTTP response) is replayed exactly once with the same payload,
     * so a write the server already applied is acknowledged instead of abandoning a valid attempt.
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
            if (over(current)) return;
            JsonObject response = replayOnceIfLost(() -> current.event.transport.append(current.attemptId, batch));
            int next = batch.get(batch.size() - 1).sequence + 1;
            if (!acknowledges(response, current.attemptId, current.number, next, "capturing"))
                throw new IllegalStateException("The website answered for another moment of the attempt");
            long gp = nonNegativeLong(response, "provisional_gp");
            synchronized (this) {
                if (run != current) return;
                current.gp = gp;
                current.unanswered = null;
                current.sentFirst = true;
                answered(current);
                pump(current);
            }
        } catch (Exception ex) { failed(current, ex); }
    }

    private void answered(Run current) {
        current.inFlight = false;
        current.failingSince = -1;
    }

    /** A hiccup is tried again while there is room for more ticks; the website takes an exact repeat only once. */
    private synchronized void failed(Run current, Exception ex) {
        if (run != current) return;
        if (current.failingSince < 0) current.failingSince = gameTick;
        if (!BudgetPilotTransport.passing(ex) || gameTick - current.failingSince >= BUFFER) {
            end(current, End.CONNECTION, ex);
            return;
        }
        log.debug("Lower the Better attempt {} waits for the website", current.number, ex);
        current.inFlight = false;
        current.retryAt = gameTick + RETRY_EVERY;
    }

    private void sendKill(Run current) {
        KillResult result;
        try {
            if (over(current)) return;
            int npc = current.tracker.npc() > 0 ? current.tracker.npc() : current.bossId, count = current.tracker.killCount();
            JsonObject response = replayOnceIfLost(() -> current.event.transport.kill(current.attemptId,
                current.nextSequence, npc, current.killTick, count, current.others, current.earlier, current.film != null));
            if (!acknowledges(response, current.attemptId, current.number, current.nextSequence, "sealed"))
                throw new IllegalStateException("The website did not record the kill");
            String verification = strictString(response, "verification");
            boolean verified = "verified".equals(verification);
            if (!verified && !"pending".equals(verification))
                throw new IllegalArgumentException("Unknown kill verification status");
            long gp = nonNegativeLong(response, "scored_gp"), best;
            var wanted = response.get("killcam_wanted");
            synchronized (this) {
                if (run != current) return;
                best = best(current.event);
                newBests.merge(current.event.choice.id, gp, Math::min);
                String text = best < 0 ? "First kill" : gp < best ? "New best" : "Kill counted";
                show(current.event, verified ? text : text + ", waiting for a staff check", gp);
                log.info("Lower the Better attempt {} counted", current.number);
                run = null;
                nextLook = 0;
                // The website keeps the film of the cheapest kill only, so another one is not sent at all.
                if (current.film != null && wanted != null && wanted.isJsonPrimitive() && wanted.getAsBoolean())
                    films.add(new Film(current.film, current.event.transport, current.attemptId));
            }
            result = new KillResult(current.event.choice.event, current.event.choice.boss, gp, best,
                current.event.prices.leader, verified);
        } catch (Exception ex) {
            failed(current, ex);
            return;
        }
        tell(moment -> moment.counted(result));
    }

    private void send(Film done) {
        films.remove(done);
        KillcamClip clip = done.recorder.take();
        if (clip == null) return;
        try {
            executor.execute(() -> {
                // The kill already counts. Without its film the website only shows no killcam.
                try { done.transport.replay(done.attemptId, clip); }
                catch (Exception ex) { log.warn("Lower the Better killcam could not be sent", ex); }
            });
        } catch (RuntimeException ignored) { /* no killcam */ }
    }
}

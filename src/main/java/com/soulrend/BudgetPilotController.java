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
        LEFT("left", "You were away from the boss for a minute, so this attempt is over."),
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

    /** One item the player paid for in an attempt. */
    static final class Charge {
        final int item, quantity;
        final String name;
        final long gp;
        Charge(int item, String name, long[] paid) {
            this.item = item;
            this.name = name;
            quantity = (int) Math.min(Integer.MAX_VALUE, paid[0]);
            gp = paid[1];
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
        /** Everything that was paid for, the most expensive first. */
        final List<Charge> charges;
        KillResult(String event, String boss, long gp, long best, long leader, boolean verified, List<Charge> charges) {
            this.event = event;
            this.boss = boss;
            this.gp = gp;
            this.best = best;
            this.leader = leader;
            this.verified = verified;
            this.charges = List.copyOf(charges);
        }

        /** The first kill or a cheaper one. A kill that costs the same or more is no news. */
        boolean improves() { return best < 0 || gp < best; }
    }

    /** The moments of an attempt, for sounds and popups. Any thread, and never while the controller is locked. */
    interface Listener {
        default void started() { }
        /** Ended without a counted kill. */
        default void stopped() { }
        /** Once, when ten minutes are left. */
        default void timeNearlyUp() { }
        default void counted(KillResult kill) { }
    }

    /** What the overlay in the game shows. */
    static final class View {
        final String boss, status, detail, addition;
        /** Animated on its own line; -1 when there is none. */
        final long gp;
        final String gpLabel;
        /** Item in the addition, or 0. */
        final int addedItem;
        View(String boss, String status, String gpLabel, long gp, String detail, String addition, int addedItem) {
            this.boss = boss;
            this.status = status;
            this.gpLabel = gpLabel;
            this.gp = gp;
            this.detail = detail;
            this.addition = addition;
            this.addedItem = addedItem;
        }
    }

    private static final int BATCH = 10, BUFFER = 40, RETRY_EVERY = 5, FILM_PAUSE = 3000;
    /** Ticks before the first hit that belong to the attempt: that hit left the weapon a moment earlier. */
    private static final int BEFORE_HIT = 5;
    /** Ticks kept while nothing is recorded, enough to start with a hit that landed while the last kill was sent. */
    private static final int LEAD = 15;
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
    private String status = "", addition = "", resultBoss = "";
    private long resultGp = -1, showUntil, addedUntil;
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
        /** The boss that died, what other players took off it, and what was off it before the attempt. */
        NPC dead;
        int others, earlier;
        List<BudgetSupplies.Use> prepot = List.of();
        long[] prepotCosts = {};
        boolean unseenBoost;
        BudgetAttemptCapture.Sample last;
        End end = End.CONNECTION;
        long gp = -1;
        final BudgetValue value;
        List<Charge> charges = List.of();
        Run(Armed event, boolean freeToPlay, BudgetValue value, KillcamRecorder film) {
            this.event = event;
            this.freeToPlay = freeToPlay;
            this.value = value;
            this.film = film;
            tracker = new BudgetKillTracker(event.choice.npcIds, event.choice.killLabel);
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
        boolean fresh = !addition.isEmpty() && now < addedUntil;
        if (run != null) {
            String text = run.stopping ? "Kill seen, checking it" : "Recording" + (run.number > 0 ? " attempt " + run.number : "");
            return new View(run.event.choice.boss, text, "Cost so far", run.value == null ? run.gp : run.value.total,
                run.value == null ? "" : compared(run.event, run.value), fresh ? addition : "", fresh ? addedItem : 0);
        }
        if (now < showUntil) return new View(resultBoss, status, "Cost", resultGp, "", "", 0);
        if (near && setup != null && setupFor != null) {
            if (setup.refused != 0) return new View(setupFor.choice.boss, "Not allowed in this event:", "", -1, "", "Item #" + setup.refused, setup.refused);
            return new View(setupFor.choice.boss, "Starts with your first hit", "Your setup", setup.total, compared(setupFor, setup), "", 0);
        }
        return null;
    }

    private long best(Armed event) {
        long known = event.prices.best;
        Long since = newBests.get(event.choice.id);
        return since == null ? known : known < 0 ? since : Math.min(known, since);
    }

    private String compared(Armed event, BudgetValue value) {
        String text = String.format("Worn %,d · Bag %,d", value.equipment, value.inventory);
        if (value.prepot > 0) text += String.format(" · Prepot %,d", value.prepot);
        long best = best(event);
        if (best >= 0) text += String.format("\nYour best %+,d GP", value.total - best);
        if (event.prices.leader >= 0) text += String.format("\nLeader %+,d GP", value.total - event.prices.leader);
        return text;
    }

    private void show(Armed event, String text, long gp) {
        status = text;
        resultGp = gp;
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
            film = new KillcamRecorder(npc -> eventFor(npc.getId()) != null, true, mouse);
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

    private Armed eventFor(int npcId) {
        long now = System.currentTimeMillis() / 1000;
        for (Armed event : armed) if (event.choice.isBoss(npcId) && event.choice.playable(now)) return event;
        return null;
    }

    /** Game thread. The player's own first hit on the boss starts an attempt. */
    synchronized void hitsplat(Client client, Actor actor, Hitsplat splat) {
        recorders().forEach(recorder -> recorder.hit(actor, splat, client.getGameCycle()));
        if (!(actor instanceof NPC)) return;
        NPC npc = (NPC) actor;
        // Poison, venom and the like carry no owner. They count for the player: an honest kill is never short.
        // So does the player's own thrall, which never hits higher than 3.
        if (splat.getAmount() > 0 && splat.getHitsplatType() != HitsplatID.HEAL) {
            boolean others = splat.isOthers()
                && !(splat.getAmount() <= 3 && client.getVarbitValue(VarbitID.ARCEUUS_RESURRECTION_ACTIVE) == 1);
            damage.computeIfAbsent(npc, hit -> new int[2])[others ? 1 : 0] += splat.getAmount();
        }
        if (!splat.isMine()) return;
        if (run != null && !run.stopping) {
            if (!run.event.choice.isBoss(npc.getId())) return;
            run.hit.add(npc);
            run.contactAt = gameTick;
        } else {
            // A hit can land after the death it belongs to, but never starts a fight with something dead.
            if (npc.isDead() && dying != npc) return;
            Integer first = earlier.putIfAbsent(npc, gameTick);
            Armed event = run == null && on() ? eventFor(npc.getId()) : null;
            if (event == null || !start(client, event, first == null ? gameTick : first)) return;
            earlier.remove(npc);
            run.hit.add(npc);
        }
        if (dying == npc) killed(npc, client.getTickCount(), client.getGameCycle());
    }

    private boolean start(Client client, Armed event, int firstHit) {
        // Someone who changed gear after the first hit would get a cheaper attempt than the one they fought.
        boolean midway = firstHit < gameTick && firstHit <= gameTick - lead.size();
        if (midway || settled < SETTLE || unreadable || !event.transport.sameIdentity()) {
            if (firstHit >= 0 && (midway || status.isEmpty())) status = "This fight began before recording was ready. The next one is recorded.";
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
        if (current.value.refused != 0) {
            show(event, "Not recorded: " + name(client, current.value.refused) + " isn't allowed in this event.", -1);
            return false;
        }
        lead.clear();
        film = null;
        run = current;
        teleports.reset();
        current.contactAt = gameTick;
        status = addition = "";
        changes++;
        execute(current, () -> begin(current));
        return run == current;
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
        near = beside(client, null);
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
        for (NPC npc : view.npcs()) {
            if (npc == null) continue;
            if (current == null ? eventFor(npc.getId()) != null : current.event.choice.isBoss(npc.getId())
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
        try { sample(client, current, BudgetItemContainers.read(client)); }
        catch (RuntimeException ex) { end(current, End.RECORDING, ex); return; }
        if (current.value.added > 0) {
            addedItem = Math.max(0, current.value.addedItem);
            addition = String.format("+%,d GP · ", current.value.added) + (addedItem > 0 ? "Item #" + addedItem : "new items");
            addedUntil = System.currentTimeMillis() + 3000;
        }
        if (current.tracker.died()) {
            // The kill tick is the last scored tick: loot picked up later never counts.
            current.killTick = client.getTickCount();
            int[] dealt = damage.getOrDefault(current.dead, new int[2]);
            Integer full = fullHealth.apply(current.dead.getId());
            current.others = dealt[1];
            // A boss that healed took more than its full health, so that never looks like help.
            if (full != null) current.earlier = Math.max(0, full - dealt[0] - dealt[1]);
            supplies.counted();
            current.capture.finish();
            current.stopping = true;
            List<Charge> charges = new ArrayList<>();
            current.value.charged.forEach((id, paid) -> charges.add(new Charge(id, name(client, id), paid)));
            for (int i = 0; i < current.prepotCosts.length; i++) {
                var use = current.prepot.get(i);
                if (current.prepotCosts[i] > 0) charges.add(new Charge(use.item, name(client, use.item) + " before the fight", new long[]{1, current.prepotCosts[i]}));
            }
            charges.sort(Comparator.comparingLong((Charge charge) -> charge.gp).reversed());
            current.charges = charges;
        } else if (teleported(client, current)) {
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
        earlier.remove(npc);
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
    synchronized void gameMessage(String message, int tick) {
        if (run == null) return;
        run.tracker.chat(message, tick);
        if (run.stopping) pump(run);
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
        settled = filmAt = 0;
    }

    private void interrupted(End reason) {
        lead.clear();
        // A kill that is already on its way still counts.
        if (run != null && !(run.stopping && run.tracker.confirmed())) end(run, reason, null);
    }

    private void end(Run current, End reason, Exception cause) {
        if (run != current) return;
        String text = reason.text;
        if (cause instanceof BudgetPilotTransport.Refused) text = refusal((BudgetPilotTransport.Refused) cause);
        if (cause == null) log.info("Lower the Better attempt {} ended without a counted kill: {}", current.number, reason.wire);
        else log.warn("Lower the Better attempt {} ended without a counted kill: {}", current.number, reason.wire, cause);
        current.end = reason;
        current.capture.invalidate();
        current.pending.clear();
        run = null;
        // The rest of this fight is not a new attempt.
        for (NPC npc : current.hit) earlier.put(npc, Integer.MIN_VALUE / 2);
        addition = "";
        show(current.event, text, -1);
        nextLook = 0;
        if (current.attemptId > 0) {
            close(current, current.attemptId);
            tell(Listener::stopped);
        }
    }

    private static String refusal(BudgetPilotTransport.Refused answer) {
        switch (answer.error) {
            case "challenge_expired": return "Your time for this event is up.";
            case "capture_expired": return "Your time is up, or the website didn't hear from RuneLite for too long.";
            case "item_not_in_pilot_allowlist": return "You used an item that isn't allowed in this event.";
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
                try { current.event.transport.abort(attemptId, reason); }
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
            int npc = current.tracker.npc(), count = current.tracker.killCount();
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
                current.event.prices.leader, verified, current.charges);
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

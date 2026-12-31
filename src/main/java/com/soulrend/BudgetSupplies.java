package com.soulrend;

import com.google.gson.JsonArray;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.Skill;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/**
 * What the player ate, drank and picked up again, for Lower the Better. Game thread, only this player's own things.
 * It stays on this computer until an attempt starts, and then only what bears on that fight is sent.
 */
final class BudgetSupplies {
    /** One dose or bite. */
    static final class Use {
        final int item;
        private final int tick, age;
        /** The levels it lifted above normal. */
        private final Set<Skill> raised = EnumSet.noneOf(Skill.class);
        /** The timers of the game it started or renewed, by their place in {@link #timers}. */
        private final Set<Integer> started = new HashSet<>();
        private boolean energy;
        /** Part of a kill that was already paid for. */
        private boolean counted;
        /** Seconds before the fight, as sent. */
        int seconds;
        Use(int item, int tick, int age) {
            this.item = item;
            this.tick = tick;
            this.age = age;
        }
        /** Whether it did more than heal: it lifted a level above normal or gave run energy. */
        boolean raised() { return !raised.isEmpty() || energy; }
    }

    /** Everything used in the last five minutes, and up to twenty minutes back what still works. */
    private static final int FRESH = 500, OLDEST = 2000, MOST = 40, CLICKED = 5, NEARBY = 2;
    /** Run energy (of 10,000) that doesn't come back by itself in a tick. */
    private static final int ENERGY = 200;
    /** What runs on after a stamina, antifire, super antifire, prayer regeneration, goading and stat renewal potion. */
    private static final int[] TIMERS = {VarbitID.STAMINA_DURATION, VarbitID.ANTIFIRE_POTION, VarbitID.SUPER_ANTIFIRE_POTION,
        VarbitID.PRAYER_REGENERATION_POTION_TIMER, VarbitID.GOADING_POTION_TIMER, VarbitID.STATRENEWAL_POTION_TIMER};
    private static final Set<Skill> LEVELS = EnumSet.of(Skill.ATTACK, Skill.STRENGTH, Skill.DEFENCE, Skill.RANGED,
        Skill.MAGIC, Skill.HITPOINTS, Skill.PRAYER);

    /** The parts of a cannon, plain and ornamented, and its balls: they come back without lying on the ground. */
    private static final Set<Integer> CANNON = Set.of(6, 8, 10, 12, 26520, 26522, 26524, 26526, 2, 21728);

    private final ArrayDeque<Use> uses = new ArrayDeque<>();
    private final Map<Integer, Integer> clicked = new HashMap<>();
    /** Own things that left the ground: item to {quantity, tick}. */
    private final Map<Integer, int[]> ground = new HashMap<>();
    private final Map<Skill, Integer> levels = new EnumMap<>(Skill.class), normal = new EnumMap<>(Skill.class);
    /** The time left of {@link #TIMERS}, and last of being immune to poison and venom; null until read. */
    private int[] timers;
    private int energy;
    private Map<Integer, Integer> bag;
    private int now, cannonAt = Integer.MIN_VALUE / 2, storageAt = Integer.MIN_VALUE / 2;

    void clicked(String option, int item) {
        if (item > 0 && ("Eat".equalsIgnoreCase(option) || "Drink".equalsIgnoreCase(option))) clicked.put(item, now);
    }

    void leftGround(int item, int quantity) {
        int[] seen = ground.computeIfAbsent(item, id -> new int[2]);
        seen[0] = seen[1] >= now - NEARBY ? seen[0] + quantity : quantity;
        seen[1] = now;
    }

    /** Every game tick, before anything else is done with it. */
    void tick(Client client) {
        now++;
        Map<Integer, Integer> held;
        try { held = BudgetItemContainers.inventory(client); }
        catch (RuntimeException ex) { held = null; }
        clicked.values().removeIf(at -> now - at > CLICKED);
        if (bag != null && held != null) {
            for (int item : List.copyOf(clicked.keySet())) {
                if (held.getOrDefault(item, 0) >= bag.getOrDefault(item, 0)) continue;
                uses.addLast(new Use(item, client.getTickCount(), now));
                clicked.remove(item);
            }
        }
        bag = held;
        if (client.getVarpValue(VarPlayerID.DROPCANNON) > 0) cannonAt = now;
        if (client.getWidget(InterfaceID.RAIDS_STORAGE_PRIVATE, 0) != null || client.getWidget(InterfaceID.RAIDS_STORAGE_SHARED, 0) != null) storageAt = now;
        for (Skill skill : LEVELS) {
            int level = client.getBoostedSkillLevel(skill), full = client.getRealSkillLevel(skill);
            Integer before = levels.put(skill, level);
            normal.put(skill, full);
            // The level can follow the bag one tick later.
            if (before != null && level > before && level > full && !uses.isEmpty() && now - uses.getLast().age <= 1)
                for (Use use : uses) if (use.age == uses.getLast().age) use.raised.add(skill);
        }
        int[] left = timers(client);
        int run = client.getEnergy();
        if (timers != null && !uses.isEmpty() && now - uses.getLast().age <= 1) {
            for (Use use : uses) {
                if (use.age != uses.getLast().age) continue;
                for (int i = 0; i < left.length; i++) if (left[i] > timers[i]) use.started.add(i);
                if (run - energy >= ENERGY) use.energy = true;
            }
        }
        timers = left;
        energy = run;
        while (!uses.isEmpty() && now - uses.getFirst().age > OLDEST) uses.removeFirst();
    }

    private static int[] timers(Client client) {
        int[] left = new int[TIMERS.length + 1];
        for (int i = 0; i < TIMERS.length; i++) left[i] = client.getVarbitValue(TIMERS[i]);
        left[TIMERS.length] = Math.max(0, -client.getVarpValue(VarPlayerID.POISON)); // Above 0 is poisoned, below it immune.
        return left;
    }

    /** Logged out or hopped: the bag and the levels are read anew, but what was drunk still works. */
    void forget() {
        bag = null;
        timers = null;
        levels.clear();
        normal.clear();
        clicked.clear();
        ground.clear();
        cannonAt = storageAt = Integer.MIN_VALUE / 2;
    }

    private boolean stillRaised(Skill skill) { return levels.getOrDefault(skill, 0) > normal.getOrDefault(skill, 0); }

    /** @param first the first recorded tick: what was used later is still in the items of that tick */
    List<Use> before(int first) {
        List<Use> result = new ArrayList<>();
        Set<Skill> explained = EnumSet.noneOf(Skill.class);
        Set<Integer> renewed = new HashSet<>();
        for (var it = uses.descendingIterator(); it.hasNext() && result.size() < MOST;) {
            Use use = it.next();
            boolean works = use.raised.stream().anyMatch(skill -> !explained.contains(skill) && stillRaised(skill))
                || timers != null && use.started.stream().anyMatch(timer -> !renewed.contains(timer) && timers[timer] > 0);
            explained.addAll(use.raised);
            renewed.addAll(use.started);
            if (use.tick > first || !works && (use.counted || now - use.age > FRESH)) continue;
            use.seconds = Math.max(0, now - use.age) * 3 / 5;
            result.add(0, use);
        }
        return result;
    }

    /** Whether a level is above normal without anything seen that did it. */
    boolean unexplained() {
        return LEVELS.stream().anyMatch(skill -> skill != Skill.PRAYER && stillRaised(skill)
            && uses.stream().noneMatch(use -> use.raised.contains(skill)));
    }

    /** A kill was counted with everything used so far. */
    void counted() { uses.forEach(use -> use.counted = true); }

    /** How much of what was added this tick came from the player's own things on the ground, their cannon or a raid's storage. */
    Map<Integer, Integer> ownAgain(Map<Integer, Integer> before, Map<Integer, Integer> held) {
        Map<Integer, Integer> result = new HashMap<>();
        ground.values().removeIf(seen -> seen[1] < now - NEARBY);
        ground.forEach((item, seen) -> {
            int back = Math.min(seen[0], held.getOrDefault(item, 0) - before.getOrDefault(item, 0));
            if (back <= 0) return;
            seen[0] -= back;
            result.put(item, back);
        });
        ground.values().removeIf(seen -> seen[0] <= 0);
        // The website only believes this up to what was paid for before, so a cannon from before the fight still costs.
        if (now - cannonAt <= NEARBY) for (int item : CANNON) {
            int back = held.getOrDefault(item, 0) - before.getOrDefault(item, 0);
            if (back > 0) result.put(item, back);
        }
        if (now - storageAt <= NEARBY) held.forEach((item, quantity) -> {
            int back = quantity - before.getOrDefault(item, 0);
            if (back > 0) result.put(item, back);
        });
        return result;
    }

    static JsonArray wire(List<Use> uses) {
        JsonArray rows = new JsonArray();
        for (Use use : uses) {
            JsonArray row = new JsonArray();
            row.add(use.item);
            row.add(use.seconds);
            row.add(use.raised());
            rows.add(row);
        }
        return rows;
    }
}

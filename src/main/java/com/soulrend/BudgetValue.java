package com.soulrend;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Device-local estimate. Only a server acknowledgement determines the recorded GP.
 * The charging rules are the website's own ({@code lower_the_better/pilot.py}, {@code valuation.py} and
 * {@code doses.py}); change them together.
 */
final class BudgetValue {
    /** Left behind by the last dose. */
    private static final int EMPTY_VIAL = 229;
    /** "Prayer potion(3)": items that differ only in this number are one family counted in doses. */
    private static final Pattern DOSES = Pattern.compile("(.+?) ?\\(([0-9]{1,2})\\)");

    private static final class Family {
        final String name;
        final int doses;
        Family(String name, int doses) { this.name = name; this.doses = doses; }
    }

    /** The website's price list for one event. Shared by every attempt in it. */
    static final class Prices {
        private final Map<Integer, Long> prices = new HashMap<>(), alch = new HashMap<>();
        /** What an ornamented, charged, locked or noted item is made of. */
        private final Map<Integer, Map<Integer, Integer>> parts = new HashMap<>();
        /** What an item turns into when it is used, and what stays behind when something was eaten or drunk. */
        private final Map<Integer, List<Integer>> leftovers = new HashMap<>();
        private final List<Integer> empties;
        /** Whether staff listed the allowed items. Otherwise an item without any price costs nothing. */
        private final boolean allowlist;
        /** The untradeable items in an event that does not allow them, otherwise empty. */
        private final Set<Integer> untradeables = new HashSet<>();
        final long best, leader;

        Prices(JsonObject payload) {
            best = value(payload, "best_gp");
            leader = value(payload, "leader_gp");
            JsonObject rates = payload.getAsJsonObject("prices");
            if (rates == null || rates.size() > LIMIT) throw new IllegalArgumentException("Invalid catalogue");
            for (String id : rates.keySet()) prices.put(Integer.parseInt(id), value(rates, id));
            // A website from before these tables refuses every item it has no price for.
            allowlist = !payload.has("allowlist") || payload.get("allowlist").getAsBoolean();
            if (payload.has("alch")) {
                JsonObject values = payload.getAsJsonObject("alch");
                if (values.size() > LIMIT) throw new IllegalArgumentException("Invalid catalogue");
                for (String id : values.keySet()) alch.put(Integer.parseInt(id), value(values, id));
            }
            if (payload.has("parts")) {
                JsonObject made = payload.getAsJsonObject("parts");
                if (made.size() > LIMIT) throw new IllegalArgumentException("Invalid catalogue");
                for (String id : made.keySet()) {
                    Map<Integer, Integer> pieces = new HashMap<>();
                    for (var piece : made.getAsJsonArray(id))
                        pieces.put(piece.getAsJsonArray().get(0).getAsInt(), piece.getAsJsonArray().get(1).getAsInt());
                    parts.put(Integer.parseInt(id), pieces);
                }
            }
            if (payload.has("leftovers")) {
                JsonObject left = payload.getAsJsonObject("leftovers");
                if (left.size() > LIMIT) throw new IllegalArgumentException("Invalid catalogue");
                for (String id : left.keySet()) leftovers.put(Integer.parseInt(id), ids(left.getAsJsonArray(id)));
            }
            empties = payload.has("empties") ? ids(payload.getAsJsonArray("empties")) : List.of();
            if (payload.has("untradeables")) {
                JsonArray banned = payload.getAsJsonArray("untradeables");
                if (banned.size() > LIMIT) throw new IllegalArgumentException("Invalid catalogue");
                untradeables.addAll(ids(banned));
            }
        }

        private static List<Integer> ids(JsonArray items) {
            List<Integer> result = new ArrayList<>();
            for (var item : items) result.add(item.getAsInt());
            return result;
        }

        private Map<Integer, Integer> inParts(Map<Integer, Integer> items) {
            Map<Integer, Integer> result = new HashMap<>();
            items.forEach((id, quantity) -> parts.getOrDefault(id, Map.of(id, 1)).forEach(
                (part, count) -> result.merge(part, Math.multiplyExact(count, quantity), Math::addExact)));
            return result;
        }

        /** GP for one, or null when staff did not allow it in this event. */
        private Long of(int id) {
            Long price = prices.get(id);
            return price != null ? price : allowlist ? null : alch.getOrDefault(id, 0L);
        }
    }

    private static final int LIMIT = 20_001;
    private final Map<Integer, Family> families = new HashMap<>();
    private final Prices prices;
    /** Members items on a free-to-play world, where they cannot be used. */
    private final IntPredicate free;
    /** What was paid for so far: item to {quantity, GP}. */
    final Map<Integer, long[]> charged = new HashMap<>();
    private Map<Integer, Integer> previous;
    long total, equipment, inventory, prepot, added;
    int addedItem;
    /** An item staff did not allow, or 0. */
    int refused;
    /** The boss's own place hands out untradeable supplies: then only what is brought along can be refused. */
    boolean supplied;
    /** Whether that is because it is untradeable: then the attempt ends at once. */
    boolean untradeable;

    BudgetValue(Prices prices, IntPredicate free) {
        this.prices = prices;
        this.free = free;
    }

    private static long value(JsonObject data, String key) {
        if (!data.has(key)) return -1;
        String raw = data.get(key).getAsString();
        if (!raw.matches("[0-9]{1,19}")) throw new IllegalArgumentException("Invalid GP");
        return Long.parseLong(raw);
    }

    /** @param names an item's name, or null when it has none to go by */
    void update(Map<Integer,Integer> held, Map<Integer,Integer> equipped, boolean recording, IntFunction<String> names) {
        update(held, equipped, Map.of(), recording, names);
    }

    /** @param own how much of the new items the player had before and picked up again */
    void update(Map<Integer,Integer> held, Map<Integer,Integer> equipped, Map<Integer,Integer> own, boolean recording,
            IntFunction<String> names) {
        Map<Integer, Integer> items = prices.inParts(held), worn = prices.inParts(equipped);
        added = 0;
        addedItem = 0;
        if (!recording) {
            total = prepot = 0;
            refused = 0;
            untradeable = false;
            charged.clear();
        }
        if (!recording || previous == null) equipment = inventory = 0;
        boolean later = recording && previous != null;
        Map<Integer, Integer> used = later ? usedUp(previous, items, names) : Map.of();
        Map<Integer, Integer> back = later && !own.isEmpty() ? ownAgain(prices.inParts(own), names) : Map.of();
        for (var entry : items.entrySet()) {
            int id = entry.getKey(), quantity = entry.getValue();
            int delta = later ? Math.max(0, quantity - previous.getOrDefault(id, 0) - used.getOrDefault(id, 0) - back.getOrDefault(id, 0)) : quantity;
            if (delta == 0 || !(later && supplied) && banned(id)) continue;
            Long unit = free.test(id) ? Long.valueOf(0) : prices.of(id);
            if (unit == null) {
                if (!untradeable) refused = id;
                continue;
            }
            long charge = Math.multiplyExact(unit, (long) delta);
            total = Math.addExact(total, charge);
            long[] paid = charged.computeIfAbsent(id, key -> new long[2]);
            paid[0] += delta;
            paid[1] = Math.addExact(paid[1], charge);
            if (!later) {
                long worth = Math.multiplyExact(unit, (long) worn.getOrDefault(id, 0));
                equipment = Math.addExact(equipment, worth);
                inventory = Math.addExact(inventory, charge - worth);
            } else if (charge > 0) {
                addedItem = added == 0 ? id : -1;
                added = Math.addExact(added, charge);
            }
        }
        if (recording) previous = items;
    }

    /**
     * Adds what was eaten or drunk before the fight: a potion by the dose, food when it raised a level, and food that
     * only healed for nothing. Never free on a free-to-play world, because it could be used.
     *
     * @return the GP of each
     */
    long[] before(List<BudgetSupplies.Use> uses, IntFunction<String> names) {
        long[] costs = new long[uses.size()];
        for (int i = 0; i < costs.length; i++) {
            var use = uses.get(i);
            Family family = family(use.item, names);
            if (family == null && !use.raised() || banned(use.item)) continue;
            Long price = prices.of(use.item);
            if (price == null) {
                if (!untradeable) refused = use.item;
                continue;
            }
            String name = String.valueOf(names.apply(use.item)).toLowerCase(Locale.ROOT);
            int parts = family != null ? family.doses : name.endsWith(" pie") && !name.startsWith("half ") ? 2 : 1;
            costs[i] = (price + parts - 1) / parts;
            prepot = Math.addExact(prepot, costs[i]);
            total = Math.addExact(total, costs[i]);
        }
        return costs;
    }

    /** Also on a free-to-play world, and before any price is looked at. */
    private boolean banned(int id) {
        if (!prices.untradeables.contains(id)) return false;
        // The first one is the reason that is told.
        if (!untradeable) refused = id;
        return untradeable = true;
    }

    /** How much of the player's own things, back from the ground, was paid for before and left the bag. */
    private Map<Integer, Integer> ownAgain(Map<Integer, Integer> pickedUp, IntFunction<String> names) {
        Map<Integer, Integer> paid = new HashMap<>(), result = new HashMap<>();
        charged.forEach((id, row) -> paid.put(id, (int) Math.min(Integer.MAX_VALUE, row[0])));
        Map<String, long[]> bought = totals(paid, names), had = totals(previous, names);
        pickedUp.forEach((id, quantity) -> {
            Family family = family(id, names);
            long left = family == null ? paid.getOrDefault(id, 0) - previous.getOrDefault(id, 0)
                : Math.floorDiv(bought.getOrDefault(family.name, new long[2])[0] - had.getOrDefault(family.name, new long[2])[0], (long) family.doses);
            result.put(id, (int) Math.max(0, Math.min(quantity, left)));
        });
        return result;
    }

    /** Quantities now held only because something was used since the last tick, or poured together. */
    private Map<Integer, Integer> usedUp(Map<Integer, Integer> before, Map<Integer, Integer> now, IntFunction<String> names) {
        Map<Integer, Integer> free = new HashMap<>();
        if (before.equals(now)) return free;
        // Family name to {doses, pieces}.
        Map<String, long[]> had = totals(before, names), have = totals(now, names);
        long vials = 0;
        for (var entry : had.entrySet()) {
            long[] old = entry.getValue(), left = have.getOrDefault(entry.getKey(), new long[2]);
            if (left[0] > old[0]) continue; // More was added: normal charging applies.
            vials += Math.max(0, old[1] - left[1]);
            now.forEach((id, quantity) -> {
                Family family = family(id, names);
                if (family != null && family.name.equals(entry.getKey()))
                    free.put(id, Math.max(0, quantity - before.getOrDefault(id, 0)));
            });
        }
        if (vials > 0) free.put(EMPTY_VIAL, (int) Math.min(vials,
            Math.max(0, now.getOrDefault(EMPTY_VIAL, 0) - before.getOrDefault(EMPTY_VIAL, 0))));
        int emptied = 0;
        for (var entry : before.entrySet()) {
            int item = entry.getKey(), gone = entry.getValue() - now.getOrDefault(item, 0);
            if (gone <= 0) continue;
            for (int left : prices.leftovers.getOrDefault(item, List.of())) free.merge(left, gone, Math::addExact);
            if (!prices.empties.contains(item)) emptied = Math.addExact(emptied, gone);
        }
        if (emptied > 0) for (int item : prices.empties) free.merge(item, emptied, Math::addExact);
        return free;
    }

    private Map<String, long[]> totals(Map<Integer, Integer> items, IntFunction<String> names) {
        Map<String, long[]> totals = new HashMap<>();
        items.forEach((id, quantity) -> {
            Family family = family(id, names);
            if (family == null) return;
            long[] total = totals.computeIfAbsent(family.name, name -> new long[2]);
            total[0] += (long) family.doses * quantity;
            total[1] += quantity;
        });
        return totals;
    }

    private Family family(int id, IntFunction<String> names) {
        if (!families.containsKey(id)) {
            String name = names.apply(id);
            Matcher m = DOSES.matcher(name == null ? "" : name.toLowerCase(Locale.ROOT));
            int doses = m.matches() ? Integer.parseInt(m.group(2)) : 0;
            families.put(id, doses > 0 ? new Family(m.group(1), doses) : null);
        }
        return families.get(id);
    }
}

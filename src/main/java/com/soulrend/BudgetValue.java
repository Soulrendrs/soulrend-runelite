package com.soulrend;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Device-local estimate. Only a server acknowledgement determines the recorded GP.
 * The charging rules are the website's own ({@code lower_the_better/pilot.py} and {@code doses.py});
 * change them together.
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

    private final Map<Integer, Family> families = new HashMap<>();
    final Map<Integer, Long> prices = new HashMap<>();
    final long best, leader;
    private Map<Integer, Integer> previous;
    long total, equipment, inventory, added;
    int addedItem;
    boolean unknown;

    BudgetValue(JsonObject payload) {
        best = value(payload, "best_gp");
        leader = value(payload, "leader_gp");
        JsonObject rates = payload.getAsJsonObject("prices");
        if (rates == null || rates.size() > 20001) throw new IllegalArgumentException("Invalid catalogue");
        for (String id : rates.keySet()) prices.put(Integer.parseInt(id), value(rates, id));
    }

    private static long value(JsonObject data, String key) {
        if (!data.has(key)) return -1;
        String raw = data.get(key).getAsString();
        if (!raw.matches("[0-9]{1,19}")) throw new IllegalArgumentException("Invalid GP");
        return Long.parseLong(raw);
    }

    /** @param names an item's name, or null when it has none to go by */
    void update(Map<Integer,Integer> items, Map<Integer,Integer> worn, boolean recording, IntFunction<String> names) {
        added = 0;
        addedItem = 0;
        if (!recording) {
            total = 0;
            unknown = false;
        }
        if (!recording || previous == null) equipment = inventory = 0;
        boolean later = recording && previous != null;
        Map<Integer, Integer> free = later ? usedUp(previous, items, names) : Map.of();
        for (var entry : items.entrySet()) {
            int id = entry.getKey(), quantity = entry.getValue();
            Long unit = prices.get(id);
            int delta = later ? Math.max(0, quantity - previous.getOrDefault(id, 0) - free.getOrDefault(id, 0)) : quantity;
            if (unit == null) {
                // A part-used potion was already paid for, even when that dose has no price.
                if (delta > 0) unknown = true;
                continue;
            }
            long charge = Math.multiplyExact(unit, (long) delta);
            total = Math.addExact(total, charge);
            if (!later) {
                long equipped = Math.multiplyExact(unit, (long) worn.getOrDefault(id, 0));
                equipment = Math.addExact(equipment, equipped);
                inventory = Math.addExact(inventory, charge - equipped);
            } else if (charge > 0) {
                addedItem = added == 0 ? id : -1;
                added = Math.addExact(added, charge);
            }
        }
        if (recording) previous = items;
    }

    /** Quantities now held only because doses or charges were used since the last tick. */
    private Map<Integer, Integer> usedUp(Map<Integer, Integer> before, Map<Integer, Integer> now, IntFunction<String> names) {
        Map<Integer, Integer> free = new HashMap<>();
        if (before.equals(now)) return free;
        // Family name to {doses, pieces}.
        Map<String, long[]> had = totals(before, names), have = totals(now, names);
        long vials = 0;
        for (var entry : had.entrySet()) {
            long[] old = entry.getValue(), left = have.getOrDefault(entry.getKey(), new long[2]);
            if (left[0] >= old[0]) continue; // Nothing used, or more was added: normal charging applies.
            vials += Math.max(0, old[1] - left[1]);
            now.forEach((id, quantity) -> {
                Family family = family(id, names);
                if (family != null && family.name.equals(entry.getKey()))
                    free.put(id, Math.max(0, quantity - before.getOrDefault(id, 0)));
            });
        }
        if (vials > 0) free.put(EMPTY_VIAL, (int) Math.min(vials,
            Math.max(0, now.getOrDefault(EMPTY_VIAL, 0) - before.getOrDefault(EMPTY_VIAL, 0))));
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

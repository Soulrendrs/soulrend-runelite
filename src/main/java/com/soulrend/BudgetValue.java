package com.soulrend;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;

/** Device-local estimate. Only a server acknowledgement determines the recorded GP. */
final class BudgetValue {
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

    void update(Map<Integer,Integer> items, Map<Integer,Integer> worn, boolean recording) {
        added = 0;
        addedItem = 0;
        if (!recording) {
            total = 0;
            unknown = false;
        }
        if (!recording || previous == null) equipment = inventory = 0;
        for (var entry : items.entrySet()) {
            int id = entry.getKey(), quantity = entry.getValue();
            Long unit = prices.get(id);
            if (unit == null) { unknown = true; continue; }
            int delta = recording && previous != null ? Math.max(0, quantity - previous.getOrDefault(id, 0)) : quantity;
            long charge = Math.multiplyExact(unit, (long) delta);
            total = Math.addExact(total, charge);
            if (!recording || previous == null) {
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
}

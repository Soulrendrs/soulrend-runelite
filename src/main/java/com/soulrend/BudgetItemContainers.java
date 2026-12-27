package com.soulrend;

import java.util.HashMap;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.gameval.InventoryID;

/** Read-only adapter for the two real RuneLite containers; no collection when idle. */
final class BudgetItemContainers {
    private BudgetItemContainers() {}

    static BudgetAttemptCapture.Sample capture(Client client, BudgetAttemptCapture attempt) {
        try {
            return attempt.sample(client.getTickCount(),
                    counts(client, InventoryID.INV),
                    counts(client, InventoryID.WORN));
        } catch (RuntimeException e) {
            attempt.invalidate();
            throw e;
        }
    }

    static void estimate(Client client, BudgetValue value) {
        var items = counts(client, InventoryID.INV);
        var worn = counts(client, InventoryID.WORN);
        worn.forEach((id, count) -> items.merge(id, count, Math::addExact));
        value.update(items, worn, false, id -> name(client, id));
    }

    /** Game thread. A noted item cannot be drunk or used up, so it has no name to count doses by. */
    static String name(Client client, int id) {
        var item = client.getItemDefinition(id);
        return item == null || item.getNote() != -1 ? null : item.getName();
    }

    private static Map<Integer, Integer> counts(Client client, int containerId) {
        var container = client.getItemContainer(containerId);
        if (container == null || container.getItems() == null) {
            throw new IllegalStateException("Required item container unavailable");
        }
        Map<Integer, Integer> result = new HashMap<>();
        for (var item : container.getItems()) {
            if (item == null || item.getId() <= 0) {
                continue;
            }
            if (item.getQuantity() <= 0) {
                throw new IllegalStateException("Invalid item stack");
            }
            result.merge(item.getId(), item.getQuantity(), Math::addExact);
        }
        return result;
    }
}

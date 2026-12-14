package com.soulrend;

import java.util.HashMap;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.InventoryID;

/** Read-only adapter for the two real RuneLite containers; no collection when idle. */
final class BudgetItemContainers {
    private BudgetItemContainers() {}

    static BudgetAttemptCapture.Sample capture(Client client, BudgetAttemptCapture attempt) {
        try {
            return attempt.sample(client.getTickCount(),
                    counts(client, InventoryID.INVENTORY.getId()),
                    counts(client, InventoryID.WORN.getId()));
        } catch (RuntimeException e) {
            attempt.invalidate();
            throw e;
        }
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

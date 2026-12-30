package com.soulrend;

import java.util.HashMap;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.kit.KitType;

/** Read-only adapter for the two real RuneLite containers; no collection when idle. */
final class BudgetItemContainers {
    /** What the player holds at one game tick. */
    static final class Holdings {
        final int tick;
        final Map<Integer, Integer> inventory, worn;

        Holdings(int tick, Map<Integer, Integer> inventory, Map<Integer, Integer> worn) {
            this.tick = tick;
            this.inventory = inventory;
            this.worn = worn;
        }
    }

    private BudgetItemContainers() {}

    /**
     * Game thread, at least a few ticks after login. The game never sends a container that has been empty
     * since login, so a missing one is empty; except when the character is visibly wearing something.
     */
    static Holdings read(Client client) {
        if (client.getItemContainer(InventoryID.WORN) == null && wearsSomething(client))
            throw new IllegalStateException("Worn items not loaded");
        return new Holdings(client.getTickCount(), counts(client, InventoryID.INV), counts(client, InventoryID.WORN));
    }

    private static boolean wearsSomething(Client client) {
        var me = client.getLocalPlayer();
        var outfit = me == null ? null : me.getPlayerComposition();
        if (outfit == null) return false;
        for (KitType slot : KitType.values()) if (outfit.getEquipmentId(slot) > 0) return true;
        return false;
    }

    /** Game thread. A noted item cannot be drunk or used up, so it has no name to count doses by. */
    static String name(Client client, int id) {
        var item = client.getItemDefinition(id);
        return item == null || item.getNote() != -1 ? null : item.getName();
    }

    /** Game thread. */
    static boolean members(Client client, int id) {
        var item = client.getItemDefinition(id);
        return item != null && item.isMembers();
    }

    /** Game thread. */
    static Map<Integer, Integer> inventory(Client client) { return counts(client, InventoryID.INV); }

    private static Map<Integer, Integer> counts(Client client, int containerId) {
        var container = client.getItemContainer(containerId);
        Map<Integer, Integer> result = new HashMap<>();
        if (container == null || container.getItems() == null) return result;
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

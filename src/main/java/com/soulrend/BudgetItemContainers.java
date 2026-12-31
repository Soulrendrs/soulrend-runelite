package com.soulrend;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.EnumID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.kit.KitType;

/** Read-only adapter for what the player holds: bag, worn, rune pouch and Dizana's quiver; no collection when idle. */
final class BudgetItemContainers {
    private static final Set<Integer> POUCHES = Set.of(ItemID.BH_RUNE_POUCH, ItemID.BH_RUNE_POUCH_TROUVER,
        ItemID.DIVINE_RUNE_POUCH, ItemID.DIVINE_RUNE_POUCH_TROUVER);
    private static final Set<Integer> QUIVERS = Set.of(ItemID.SKILLCAPE_MAX_DIZANAS, ItemID.SKILLCAPE_MAX_DIZANAS_TROUVER,
        ItemID.DIZANAS_QUIVER_UNCHARGED, ItemID.DIZANAS_QUIVER_UNCHARGED_TROUVER, ItemID.DIZANAS_QUIVER_CHARGED,
        ItemID.DIZANAS_QUIVER_CHARGED_TROUVER, ItemID.DIZANAS_QUIVER_INFINITE, ItemID.DIZANAS_QUIVER_INFINITE_TROUVER);
    private static final int[] RUNES = {VarbitID.RUNE_POUCH_TYPE_1, VarbitID.RUNE_POUCH_TYPE_2, VarbitID.RUNE_POUCH_TYPE_3,
        VarbitID.RUNE_POUCH_TYPE_4, VarbitID.RUNE_POUCH_TYPE_5, VarbitID.RUNE_POUCH_TYPE_6};
    private static final int[] RUNE_COUNTS = {VarbitID.RUNE_POUCH_QUANTITY_1, VarbitID.RUNE_POUCH_QUANTITY_2,
        VarbitID.RUNE_POUCH_QUANTITY_3, VarbitID.RUNE_POUCH_QUANTITY_4, VarbitID.RUNE_POUCH_QUANTITY_5, VarbitID.RUNE_POUCH_QUANTITY_6};

    /** What the player holds at one game tick. */
    static final class Holdings {
        final int tick;
        final Map<Integer, Integer> inventory, worn, pouch, quiver;

        Holdings(int tick, Map<Integer, Integer> inventory, Map<Integer, Integer> worn, Map<Integer, Integer> pouch,
                Map<Integer, Integer> quiver) {
            this.tick = tick;
            this.inventory = inventory;
            this.worn = worn;
            this.pouch = pouch;
            this.quiver = quiver;
        }

        /** @param inside with what is in the pouch and the quiver, which older websites don't know about */
        Map<Integer, Integer> bag(boolean inside) {
            if (!inside) return inventory;
            Map<Integer, Integer> all = new HashMap<>(inventory);
            pouch.forEach((id, quantity) -> all.merge(id, quantity, Math::addExact));
            quiver.forEach((id, quantity) -> all.merge(id, quantity, Math::addExact));
            return all;
        }

        /** A pouch or quiver that comes back brings along what was in it. */
        Map<Integer, Integer> cameBack(Map<Integer, Integer> before) {
            Map<Integer, Integer> result = new HashMap<>();
            if (Collections.disjoint(before.keySet(), POUCHES)) result.putAll(pouch);
            if (Collections.disjoint(before.keySet(), QUIVERS)) quiver.forEach((id, quantity) -> result.merge(id, quantity, Math::addExact));
            return result;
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
        var inventory = counts(client, InventoryID.INV);
        var worn = counts(client, InventoryID.WORN);
        // The game keeps what is inside also while the pouch or quiver itself is in the bank.
        return new Holdings(client.getTickCount(), inventory, worn,
            holds(inventory, worn, POUCHES) ? pouch(client) : Map.of(),
            holds(inventory, worn, QUIVERS) ? quiver(client) : Map.of());
    }

    private static boolean holds(Map<Integer, Integer> inventory, Map<Integer, Integer> worn, Set<Integer> items) {
        return !Collections.disjoint(inventory.keySet(), items) || !Collections.disjoint(worn.keySet(), items);
    }

    private static Map<Integer, Integer> pouch(Client client) {
        Map<Integer, Integer> result = new HashMap<>();
        var items = client.getEnum(EnumID.RUNEPOUCH_RUNE);
        for (int slot = 0; items != null && slot < RUNES.length; slot++) {
            int type = client.getVarbitValue(RUNES[slot]), quantity = client.getVarbitValue(RUNE_COUNTS[slot]);
            int rune = type <= 0 || quantity <= 0 ? -1 : items.getIntValue(type);
            if (rune > 0) result.merge(rune, quantity, Math::addExact);
        }
        return result;
    }

    private static Map<Integer, Integer> quiver(Client client) {
        int ammo = client.getVarpValue(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO), quantity = client.getVarpValue(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT);
        return ammo > 0 && quantity > 0 ? Map.of(ammo, quantity) : Map.of();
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

package com.soulrend;

import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.coords.WorldPoint;

/**
 * Notices that the player teleported away from a boss, whatever they used for it: every teleport moves them further
 * in one tick than walking can. A ladder, cave or door they clicked does that too and is no teleport, and neither
 * is a fight that moves the player along with the boss. Game thread only.
 */
final class TeleportWatch {
    /** Further than any dash, shortcut or push. */
    private static final int FAR = 15;
    /** A clicked door can be a few tiles wide, and the click names its corner. */
    private static final int BESIDE = 5;
    /** Ticks to wait for the boss to turn up as well. */
    private static final int SURE = 2;

    private WorldPoint last, from, door;
    private int since;

    /** A new attempt. */
    void reset() { last = from = null; }

    void clicked(MenuAction action, String option, WorldPoint where) {
        String kind = action.name();
        if (kind.startsWith("GAME_OBJECT") || kind.endsWith("_ON_GAME_OBJECT"))
            door = option != null && option.toLowerCase(java.util.Locale.ROOT).contains("teleport") ? null : where;
        else if (action == MenuAction.WALK || kind.startsWith("NPC_") || kind.startsWith("GROUND_ITEM_")
                || kind.startsWith("PLAYER_") || kind.contains("_ON_NPC") || kind.contains("_ON_GROUND_ITEM"))
            door = null; // On the way to something else now.
    }

    /** Every tick of an attempt. True once, when the player is surely away. */
    boolean away(WorldPoint now, boolean withBoss) {
        WorldPoint before = last;
        last = now;
        if (from != null) {
            if (from.distanceTo2D(now) <= FAR) from = null;
            else if (++since >= SURE) {
                from = null;
                return !withBoss;
            }
        } else if (before != null && before.distanceTo2D(now) > FAR
                && (door == null || door.distanceTo2D(before) > BESIDE)) {
            from = before;
            since = 0;
        }
        return false;
    }

    static WorldPoint clickedTile(Client client, int sceneX, int sceneY) {
        var view = client.getTopLevelWorldView();
        return view == null ? null : new WorldPoint(view.getBaseX() + sceneX, view.getBaseY() + sceneY, view.getPlane());
    }
}

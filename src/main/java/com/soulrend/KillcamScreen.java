package com.soulrend;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

/**
 * Notes for a killcam what its player saw and did: the camera, the open tab of the side panel and, unless they
 * turned that off, the mouse over the fight and that panel. Nothing of the keyboard, and the mouse counts as
 * away over the chatbox, the minimap and everything else.
 *
 * <p>Only reads. The website draws the pictures itself, so of the panel only their numbers and places are kept.
 */
final class KillcamScreen {
    /** Where the mouse is. Over a tab the first number is which one, else both are pixels in that area. */
    static final int AWAY = 0, FIGHT = 1, PANEL = 2, TAB = 3;
    private static final int LOOK_EVERY = 2, READ_EVERY = 5, TABS = 14, MAX_PARTS = 260, MAX_DEEP = 5, MAX_WORDS = 40;
    /** The interfaces that are kept, by the place of their tab. Of the others only that they were open. */
    private static final Map<Integer, Integer> KEPT = Map.of(0, InterfaceID.COMBAT_INTERFACE, 1, InterfaceID.STATS,
        3, InterfaceID.INVENTORY, 4, InterfaceID.WORNITEMS, 5, InterfaceID.PRAYERBOOK, 6, InterfaceID.MAGIC_SPELLBOOK);
    /** The equipment slot of each gear widget. */
    private static final Map<Integer, Integer> WORN = Map.ofEntries(
        Map.entry(InterfaceID.Wornitems.SLOT0, 0), Map.entry(InterfaceID.Wornitems.SLOT1, 1), Map.entry(InterfaceID.Wornitems.SLOT2, 2),
        Map.entry(InterfaceID.Wornitems.SLOT3, 3), Map.entry(InterfaceID.Wornitems.SLOT4, 4), Map.entry(InterfaceID.Wornitems.SLOT5, 5),
        Map.entry(InterfaceID.Wornitems.SLOT7, 7), Map.entry(InterfaceID.Wornitems.SLOT9, 9), Map.entry(InterfaceID.Wornitems.SLOT10, 10),
        Map.entry(InterfaceID.Wornitems.SLOT12, 12), Map.entry(InterfaceID.Wornitems.SLOT13, 13));

    private final BooleanSupplier mouse;
    private int open = -1, readAt;
    private Rectangle panel;

    KillcamScreen(BooleanSupplier mouse) { this.mouse = mouse; }

    void begin() {
        open = -1;
        readAt = Integer.MIN_VALUE;
        panel = null;
    }

    /** Every client tick of the fight. The camera's place counts from where the film does. */
    void look(Client client, WorldView view, KillcamClip clip, int time, int originX, int originY) {
        if (time % LOOK_EVERY != 0) return;
        boolean exact = client.isGpu();
        int yaw = exact ? turn(client.getCameraFpYaw()) : client.getCameraYaw() & 16383;
        int pitch = exact ? turn(client.getCameraFpPitch()) : client.getCameraPitch() & 16383;
        float x = exact ? client.getCameraFpX() : client.getCameraX(), y = exact ? client.getCameraFpY() : client.getCameraY();
        float height = exact ? client.getCameraFpZ() : client.getCameraZ();
        move(clip.camera, time, view.getBaseX() * 128 + Math.round(x) - originX, Math.round(height),
            view.getBaseY() * 128 + Math.round(y) - originY, yaw, pitch, client.getScale());
        clip.window.add(time, client.getViewportWidth(), client.getViewportHeight());

        int tab = tab(client);
        if (tab != open || time >= readAt) {
            open = tab;
            readAt = time + READ_EVERY;
            clip.panel.add(time, read(client, clip, tab));
        }
        if (mouse.getAsBoolean()) move(clip.mouse, time, spot(client, client.getMouseCanvasPosition()));
        else if (clip.mouse.lastTime() >= 0) clip.mouse.add(time, AWAY, 0, 0);
    }

    /** The player chose something in the game. */
    void clicked(Client client, KillcamClip clip, MenuAction action, int time) {
        if (!mouse.getAsBoolean() || action == MenuAction.CANCEL || clip.clicks.size() >= 5000) return;
        int[] spot = spot(client, client.getMouseCanvasPosition());
        if (spot[0] == AWAY) return;
        clip.clicks.add(new int[]{time, spot[0], spot[1], spot[2], action == MenuAction.WALK ? 0 : 1});
        readAt = 0; // A prayer or attack style that was clicked shows right away.
    }

    private static int turn(float radians) { return Math.round(radians * (float) (8192 / Math.PI)) & 16383; }

    /** What stood still keeps doing so until just before it moves; the website draws a line between two rows. */
    private static void move(KillcamClip.Track track, int time, int... values) {
        if (track.lastTime() >= 0 && !track.same(row(time, values))) track.hold(time - LOOK_EVERY);
        track.add(row(time, values));
    }

    private static int[] row(int time, int[] values) {
        int[] row = new int[values.length + 1];
        row[0] = time;
        System.arraycopy(values, 0, row, 1, values.length);
        return row;
    }

    private static Widget visible(Client client, int id) {
        Widget widget = client.getWidget(id);
        return widget == null || widget.isHidden() ? null : widget;
    }

    /** The first tab button, the first tab and the chatbox of the way the player set up the screen, or null. */
    private static int[] layout(Client client) {
        switch (client.getTopLevelInterfaceId()) {
            case InterfaceID.TOPLEVEL:
                return new int[]{InterfaceID.Toplevel.STONE0, InterfaceID.Toplevel.SIDE0, InterfaceID.Toplevel.CHAT_CONTAINER,
                    InterfaceID.Toplevel.MAPCONTAINER, InterfaceID.Toplevel.STONE7};
            case InterfaceID.TOPLEVEL_OSRS_STRETCH:
                return new int[]{InterfaceID.ToplevelOsrsStretch.STONE0, InterfaceID.ToplevelOsrsStretch.SIDE0,
                    InterfaceID.ToplevelOsrsStretch.CHAT_CONTAINER, InterfaceID.ToplevelOsrsStretch.MAP_CONTAINER, InterfaceID.ToplevelOsrsStretch.STONE7};
            case InterfaceID.TOPLEVEL_PRE_EOC:
                return new int[]{InterfaceID.ToplevelPreEoc.STONE0, InterfaceID.ToplevelPreEoc.SIDE0,
                    InterfaceID.ToplevelPreEoc.CHAT_CONTAINER, InterfaceID.ToplevelPreEoc.MAP_CONTAINER, 0};
            default:
                return null;
        }
    }

    /** The widget of a tab button. In one layout the buttons of the lower row are not in order. */
    private static int stone(int[] layout, int tab) {
        if (tab < 7) return layout[0] + tab;
        if (layout[4] != 0) return layout[4] + tab - 7;
        if (tab == 10) return InterfaceID.ToplevelPreEoc.STONE10;
        return InterfaceID.ToplevelPreEoc.STONE7 + (tab < 10 ? tab - 7 : tab - 8);
    }

    /** The open tab, or -1 when the side panel is closed. */
    private static int tab(Client client) {
        for (Map.Entry<Integer, Integer> kept : KEPT.entrySet())
            if (visible(client, kept.getValue() << 16) != null) return kept.getKey();
        int[] layout = layout(client);
        if (layout != null)
            for (int tab = 0; tab < TABS; tab++)
                if (!KEPT.containsKey(tab) && visible(client, layout[1] + tab) != null) return tab;
        return -1;
    }

    private int[] spot(Client client, Point at) {
        int[] away = {AWAY, 0, 0};
        int[] layout = layout(client);
        if (at == null || layout == null || visible(client, InterfaceID.BANKPIN_KEYPAD << 16) != null) return away;
        int x = at.getX(), y = at.getY();
        if (x < 0 || y < 0) return away;
        for (int tab = 0; tab < TABS; tab++) {
            Widget stone = visible(client, stone(layout, tab));
            if (stone != null && stone.getBounds().contains(x, y)) return new int[]{TAB, tab, 0};
        }
        if (open >= 0 && panel != null && panel.contains(x, y))
            return KEPT.containsKey(open) ? new int[]{PANEL, x - panel.x, y - panel.y} : away;
        for (int id : new int[]{layout[2], layout[3], InterfaceID.CHATBOX << 16}) {
            Widget other = visible(client, id);
            if (other != null && other.getBounds().contains(x, y)) return away;
        }
        x -= client.getViewportXOffset();
        y -= client.getViewportYOffset();
        return x < 0 || y < 0 || x >= client.getViewportWidth() || y >= client.getViewportHeight() ? away : new int[]{FIGHT, x, y};
    }

    /** The number of what the side panel looks like now, or -1 when it is closed. */
    private int read(Client client, KillcamClip clip, int tab) {
        panel = null;
        if (tab < 0) return -1;
        Integer kept = KEPT.get(tab);
        int[] layout = layout(client);
        Widget root = kept != null ? visible(client, kept << 16) : layout == null ? null : visible(client, layout[1] + tab);
        if (root == null) return clip.page(new KillcamClip.Page(tab, 0, 0, List.of(), List.of()));
        panel = root.getBounds();
        if (kept == null) return clip.page(new KillcamClip.Page(tab, 0, 0, List.of(), List.of()));
        List<Integer> pictures = new ArrayList<>();
        List<Object> words = new ArrayList<>();
        if (tab == 3) bag(client, pictures);
        else collect(root, tab, pictures, words, 0);
        return clip.page(new KillcamClip.Page(tab, panel.width, panel.height, pictures, words));
    }

    private void bag(Client client, List<Integer> pictures) {
        Widget items = visible(client, InterfaceID.Inventory.ITEMS);
        Widget[] slots = items == null ? null : items.getDynamicChildren();
        for (int slot = 0; slot < 28; slot++) {
            Widget widget = slots == null || slot >= slots.length ? null : slots[slot];
            Rectangle at = widget == null ? null : widget.getBounds();
            picture(pictures, -1 - slot, at != null && at.width > 0 ? at
                : new Rectangle(panel.x + 16 + slot % 4 * 42, panel.y + 8 + slot / 4 * 36, 36, 32));
        }
    }

    private void picture(List<Integer> pictures, int what, Rectangle at) {
        if (at == null || at.width <= 0 || at.height <= 0 || at.width > 250 || at.height > 80 || !panel.intersects(at)
            || pictures.size() >= MAX_PARTS * 5) return;
        pictures.addAll(List.of(what, at.x - panel.x, at.y - panel.y, at.width, at.height));
    }

    /** Pictures and, of the attack styles and skills, the words. The rest of the panel is not read. */
    private void collect(Widget widget, int tab, List<Integer> pictures, List<Object> words, int deep) {
        if (widget == null || widget.isSelfHidden() || deep > MAX_DEEP) return;
        int id = widget.getId();
        if (id == InterfaceID.Prayerbook.TOOLTIP || id == InterfaceID.MagicSpellbook.TOOLTIP || id == InterfaceID.Stats.TOOLTIP) return;
        Integer slot = tab == 4 ? WORN.get(id) : null;
        if (slot != null) picture(pictures, -1 - slot, widget.getBounds());
        if (widget.getType() == WidgetType.GRAPHIC && widget.getSpriteId() > 0) picture(pictures, widget.getSpriteId(), widget.getBounds());
        if (tab <= 1 && widget.getType() == WidgetType.TEXT) words(widget, words);
        // The bar of the special attack: a box without words.
        if (tab == 0 && widget.getType() == WidgetType.RECTANGLE && widget.isFilled() && widget.getOpacity() < 128) box(widget, words, "");
        if (widget.getType() != WidgetType.LAYER) return;
        for (Widget[] children : new Widget[][]{widget.getStaticChildren(), widget.getDynamicChildren()})
            if (children != null) for (Widget child : children) if (child != widget) collect(child, tab, pictures, words, deep + 1);
    }

    private void words(Widget widget, List<Object> words) {
        String text = widget.getText();
        if (text == null) return;
        text = net.runelite.client.util.Text.removeTags(text.replace("<br>", " ")).replace('\u00a0', ' ').trim();
        if (text.isEmpty() || text.length() > MAX_WORDS || !text.chars().allMatch(letter -> letter >= 32 && letter < 127)) return;
        box(widget, words, text);
    }

    private void box(Widget widget, List<Object> words, String text) {
        Rectangle at = widget.getBounds();
        if (at == null || at.width <= 0 || at.height <= 0 || !panel.intersects(at) || words.size() >= MAX_PARTS) return;
        words.add(List.of(at.x - panel.x, at.y - panel.y, at.width, at.height, widget.getTextColor() & 0xFFFFFF, text));
    }
}

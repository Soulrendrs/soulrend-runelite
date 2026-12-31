package com.soulrend;

import com.google.gson.Gson;
import java.awt.Rectangle;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What the killcam keeps of the player's screen, with a made-up screen. */
public class KillcamScreenTest {
    private static final int STRETCH = InterfaceID.TOPLEVEL_OSRS_STRETCH;
    private final Map<Integer, Widget> widgets = new HashMap<>();
    private final KillcamClip clip = new KillcamClip();
    private boolean withMouse = true;
    private final KillcamScreen screen = new KillcamScreen(() -> withMouse);
    private Point mouse = new Point(100, 100);
    private int yaw = 4096, time;

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            Object answer = answers.get(method.getName());
            if (answer != null) return answer;
            if (method.getName().equals("equals")) return self == args[0];
            if (method.getName().equals("hashCode")) return System.identityHashCode(self);
            Class<?> result = method.getReturnType();
            if (result == boolean.class) return false;
            if (result == int.class) return method.getName().equals("getSpriteId") ? -1 : 0;
            return null;
        });
    }

    private Widget widget(int id, int type, Rectangle at, int sprite, String text, Widget... children) {
        Map<String, Object> answers = new HashMap<>(Map.of("getId", id, "getType", type, "getBounds", at, "getSpriteId", sprite, "getStaticChildren", children));
        if (text != null) answers.put("getText", text);
        Widget widget = fake(Widget.class, answers);
        widgets.put(id, widget);
        return widget;
    }

    private Widget layer(int id, Rectangle at, Widget... children) { return widget(id, WidgetType.LAYER, at, -1, null, children); }

    private final Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class}, (self, method, args) -> {
        switch (method.getName()) {
            case "getWidget": return widgets.get(args.length == 1 ? (int) args[0] : (int) args[0] << 16 | (int) args[1]);
            case "getMouseCanvasPosition": return mouse;
            case "getTopLevelInterfaceId": return STRETCH;
            case "getViewportWidth": return 800;
            case "getViewportHeight": return 600;
            case "getCameraYaw": return yaw;
            case "getCameraX": return 6500;
            case "getScale": return 512;
            case "isGpu": return false;
            default: return method.getReturnType() == int.class ? 0 : null;
        }
    });
    private final WorldView view = fake(WorldView.class, Map.of("getBaseX", 10));

    private void look(int cycles) {
        for (int i = 0; i < cycles; i++) screen.look(client, view, clip, time++, 1280 + 6400, 0);
    }

    private void prayerBook() {
        widgets.remove(InterfaceID.INVENTORY << 16);
        layer(InterfaceID.PRAYERBOOK << 16, new Rectangle(600, 300, 190, 261),
            layer(InterfaceID.Prayerbook.PRAYER1, new Rectangle(605, 310, 34, 34),
                widget(1, WidgetType.GRAPHIC, new Rectangle(607, 312, 30, 30), 115, null)),
            layer(InterfaceID.Prayerbook.TOOLTIP, new Rectangle(605, 310, 90, 34),
                widget(2, WidgetType.GRAPHIC, new Rectangle(607, 312, 30, 30), 999, null)),
            widget(3, WidgetType.TEXT, new Rectangle(605, 500, 60, 12), -1, "43 / 43"));
    }

    private void bag() {
        layer(InterfaceID.INVENTORY << 16, new Rectangle(600, 300, 190, 261));
    }

    private String json() throws Exception {
        clip.end = time;
        clip.killedAt = time;
        byte[] film = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(clip.encode(new Gson()))).readAllBytes();
        return new String(film, java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    public void followsTheOpenTabTheCameraAndTheMouse() throws Exception {
        bag();
        look(10);
        yaw = 5000;
        prayerBook();
        mouse = new Point(610, 320);
        look(10);
        screen.clicked(client, clip, MenuAction.CC_OP, time);
        widgets.clear();
        look(4);
        assertArrayEquals(new int[]{0, 0, 10, 1, 20, -1}, clip.panel.from(0));
        // The place counts from the spot of the film, and what stood still does not drift.
        assertArrayEquals(new int[]{0, 100, 0, 0, 4096, 0, 512, 8, 100, 0, 0, 4096, 0, 512, 10, 100, 0, 0, 5000, 0, 512}, clip.camera.from(0));
        assertArrayEquals(new int[]{0, 1, 100, 100, 8, 1, 100, 100, 10, 2, 10, 20, 18, 2, 10, 20, 20, 1, 610, 320}, clip.mouse.from(0));
        assertArrayEquals(new int[]{20, 2, 10, 20, 1}, clip.clicks.get(0));
        String film = json();
        assertTrue(film.contains("[3,190,261,[-1,16,8,36,32,-2,58,8,36,32,"));
        assertTrue("no tooltip and no words of the prayer book", film.contains("[5,190,261,[115,7,12,30,30],[]]"));
    }

    @Test
    public void theMouseIsAwayOverTheChatboxAndSwitchedOffWithTheSetting() {
        bag();
        layer(InterfaceID.ToplevelOsrsStretch.CHAT_CONTAINER, new Rectangle(0, 400, 519, 165));
        layer(InterfaceID.ToplevelOsrsStretch.STONE5, new Rectangle(700, 260, 33, 36));
        mouse = new Point(50, 450);
        look(2);
        screen.clicked(client, clip, MenuAction.CC_OP, time);
        assertTrue(clip.clicks.isEmpty());
        mouse = new Point(710, 270);
        look(2);
        withMouse = false;
        look(2);
        screen.clicked(client, clip, MenuAction.CC_OP, time);
        assertTrue(clip.clicks.isEmpty());
        assertArrayEquals(new int[]{0, 0, 0, 0, 2, 3, 5, 0, 4, 0, 0, 0}, clip.mouse.from(0));
    }

    @Test
    public void anotherTabIsOnlyNotedAsOpenAndABankPinHidesTheMouse() throws Exception {
        layer(InterfaceID.ToplevelOsrsStretch.SIDE9, new Rectangle(600, 300, 190, 261),
            widget(4, WidgetType.TEXT, new Rectangle(605, 310, 60, 12), -1, "A friend"));
        layer(InterfaceID.BANKPIN_KEYPAD << 16, new Rectangle(0, 0, 500, 300));
        look(6);
        assertArrayEquals(new int[]{0, 0, 0, 0}, clip.mouse.from(0));
        String film = json();
        assertTrue(film.contains("[9,0,0,[],[]]"));
        assertFalse(film.contains("friend"));
    }

    @Test
    public void theWordsOfTheAttackStylesAreKept() throws Exception {
        layer(InterfaceID.COMBAT_INTERFACE << 16, new Rectangle(600, 300, 190, 261),
            widget(5, WidgetType.RECTANGLE, new Rectangle(610, 500, 0, 12), -1, null), // An empty bar.
            widget(InterfaceID.CombatInterface._0_TEXT, WidgetType.TEXT, new Rectangle(620, 370, 60, 12), -1, "<col=ff981f>Slash</col>"));
        look(1);
        assertTrue(json().contains("[0,190,261,[],[[20,70,60,12,0,\"Slash\"]]]"));
        clip.blind();
        assertFalse(json().contains("\"screen\""));
        assertEquals(1, clip.panel.from(0)[0] + 1);
    }

    @Test
    public void aPanelThatKeepsChangingStaysSmall() {
        int last = 0;
        for (int i = 0; i < 1000; i++) last = clip.page(new KillcamClip.Page(5, 190, 261, List.of(i, 0, 0, 1, 1), List.of()));
        assertEquals(399, last);
    }
}

package com.soulrend;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.Color;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.ChatMessageType;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import org.junit.Test;
import static org.junit.Assert.*;

public class EvidenceChatPrivacyTest {
    private static final Rectangle CANVAS = new Rectangle(0, 0, 800, 600);
    private static final Rectangle CHAT = new Rectangle(0, 420, 520, 160);

    private static Widget widget(int type, Rectangle bounds, String text, boolean hidden,
                                 Widget[] children, Object[] listener, int parent) {
        return (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
            (obj, method, args) -> {
                switch (method.getName()) {
                    case "getType": return type;
                    case "getBounds": return bounds;
                    case "getText": return text;
                    case "isHidden": return hidden;
                    case "getChildren": return children;
                    case "getStaticChildren":
                    case "getNestedChildren": return new Widget[0];
                    case "getOnOpListener": return listener;
                    case "getParentId": return parent;
                    default: throw new AssertionError("Unexpected widget access: " + method.getName());
                }
            });
    }

    private static Widget text(int x, int y, int width, String text, boolean hidden) {
        return widget(WidgetType.TEXT, new Rectangle(x, y, width, 15), text, hidden, null, null, 0);
    }

    private static Widget row(ChatMessageType type) {
        return widget(WidgetType.LAYER, CHAT, "", false, null,
            type == null ? null : new Object[]{86, -2147483644, "event_opbase", type.getType()},
            InterfaceID.Chatbox.SCROLLAREA);
    }

    @Test public void normalChatKeepsGameMessagesAndMasksOnlyPrivateRows() {
        Widget[] children = {
            null, text(5, 430, 250, "You get some bones.", false), null, null,
            text(5, 450, 120, "From Player:", false), text(130, 450, 250, "private text", false), null, null,
            text(5, 470, 120, "Clan player:", false), text(130, 470, 250, "hello", false), null, null
        };
        Widget area = widget(WidgetType.LAYER, CHAT, "", false, children, null, 0);
        Widget[] rows = {row(null), row(ChatMessageType.PRIVATECHAT), row(ChatMessageType.CLAN_CHAT)};
        var masks = EvidenceChatPrivacy.normalChatMasks(area, id -> rows[id - InterfaceID.Chatbox.LINE0], false);
        assertNotNull(masks);
        assertEquals(2, masks.size());
        var frame = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
        var graphics = frame.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, 800, 600);
        graphics.dispose();
        var copy = EvidenceFramePrivacy.redact(frame, masks, 800, 600);
        assertEquals(Color.WHITE.getRGB(), copy.getRGB(100, 435));
        assertEquals(Color.BLACK.getRGB(), copy.getRGB(10, 455));
        assertEquals(Color.BLACK.getRGB(), copy.getRGB(160, 455));
        assertEquals(Color.WHITE.getRGB(), copy.getRGB(160, 475));
        assertEquals(Color.WHITE.getRGB(), frame.getRGB(160, 455));
        var privateSocial = EvidenceChatPrivacy.normalChatMasks(area,
            id -> rows[id - InterfaceID.Chatbox.LINE0], true);
        assertEquals(4, privateSocial.size());
    }

    @Test public void splitChatDoesNotMaskEmptyParentOrHiddenMessages() {
        Widget split = widget(WidgetType.LAYER, new Rectangle(0, 0, 520, 600), "", false,
            new Widget[]{text(10, 380, 200, "From Player:", false),
                text(10, 395, 200, "hidden", true), text(10, 410, 200, "", false)}, null, 0);
        var masks = new ArrayList<Rectangle>();
        assertTrue(EvidenceChatPrivacy.splitChildren(split, CANVAS, masks, 0));
        assertEquals(List.of(new Rectangle(8, 378, 204, 19)), masks);
        masks.clear();
        assertTrue(EvidenceChatPrivacy.splitChildren(widget(WidgetType.LAYER, CHAT, "", false,
            new Widget[0], null, 0), CANVAS, masks, 0));
        assertTrue(masks.isEmpty());
    }

    @Test public void unrecognizedLayoutsDoNotProduceSelectiveMasks() {
        Widget[] children = {text(5, 450, 120, "From Player:", false),
            text(130, 450, 250, "private", false), null, null};
        Widget area = widget(WidgetType.LAYER, CHAT, "", false, children, null, 0);
        assertNull(EvidenceChatPrivacy.normalChatMasks(area, id -> null, false));
        assertNull(EvidenceChatPrivacy.normalChatMasks(area, id -> row(null), false));
        Widget malformed = widget(WidgetType.LAYER, CHAT, "", false,
            new Widget[]{children[0]}, null, 0);
        assertNull(EvidenceChatPrivacy.normalChatMasks(malformed, id -> row(ChatMessageType.PRIVATECHAT), false));
    }

    @Test public void reformattedPrivateLabelIsRedactedEvenWithoutNativeListener() {
        Widget[] children = {null, text(5, 450, 250, "<col=ff0000>[12:34] To Player: secret</col>", false), null, null};
        Widget area = widget(WidgetType.LAYER, CHAT, "", false, children, null, 0);
        var masks = EvidenceChatPrivacy.normalChatMasks(area, id -> row(null), false);
        assertEquals(List.of(new Rectangle(3, 448, 254, 19)), masks);
    }

    @Test public void unknownSplitWidgetFailsClosed() {
        Widget split = widget(WidgetType.LAYER, CANVAS, "", false,
            new Widget[]{widget(WidgetType.MODEL, CHAT, "", false, null, null, 0)}, null, 0);
        assertFalse(EvidenceChatPrivacy.splitChildren(split, CANVAS, new ArrayList<>(), 0));
    }

    @Test public void privateTypesAreAlwaysRedactedAndPublicTypesAreOptional() {
        for (ChatMessageType type : List.of(ChatMessageType.PRIVATECHAT,
            ChatMessageType.PRIVATECHATOUT, ChatMessageType.MODPRIVATECHAT)) {
            assertEquals(type, EvidenceChatPrivacy.rowType(new Object[]{86, -2147483644, "event_opbase", type.getType()}));
            assertTrue(EvidenceChatPrivacy.redactType(type, false));
        }
        assertFalse(EvidenceChatPrivacy.redactType(ChatMessageType.GAMEMESSAGE, true));
        assertFalse(EvidenceChatPrivacy.redactType(ChatMessageType.PUBLICCHAT, false));
        assertTrue(EvidenceChatPrivacy.redactType(ChatMessageType.PUBLICCHAT, true));
        assertNull(EvidenceChatPrivacy.rowType(new Object[]{86, 3}));
        assertNull(EvidenceChatPrivacy.rowType(new Object[]{86, 0, "event_opbase", 99999}));
    }
}

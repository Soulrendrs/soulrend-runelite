package com.soulrend;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

/** Screenshot-only native chat redaction; no message contents are retained or exported. */
final class EvidenceChatPrivacy {
    private static final int CHILDREN_PER_LINE = 4;
    // The native ChatBuilder sets script 86 (operation, target, message type)
    // on player chat rows. RuneLite ChatHistoryPlugin uses the same LINE0/4-child
    // mapping for Copy to clipboard. Keep the fallback if this layout changes.
    private static final int CHAT_ROW_OP = 86;
    private static final int MARGIN = 2;

    private EvidenceChatPrivacy() {}

    static List<Rectangle> masks(Client client, boolean hideSocial, boolean splitChatAbsent, int width, int height) {
        var area = client.getWidget(InterfaceID.Chatbox.SCROLLAREA);
        var input = client.getWidget(InterfaceID.Chatbox.INPUT);
        var prompt = client.getWidget(InterfaceID.Chatbox.MES_LAYER);
        if (area == null && input == null && prompt == null) return null;
        var masks = new ArrayList<Rectangle>();
        var canvas = new Rectangle(0, 0, width, height);
        if (canvas.isEmpty()) return null;

        // Split messages are normally off the screen for this frame (SplitChatHider). If the game
        // showed them again before it was drawn, black them out instead.
        var split = client.getWidget(InterfaceID.PmChat.CONTAINER);
        if (!splitChatAbsent && visible(split)) {
            var splitMasks = new ArrayList<Rectangle>();
            if (splitChildren(split, canvas, splitMasks, 0)) masks.addAll(splitMasks);
            // Never replace an unknown split layout with a viewport-sized black box.
            // Its parent can span the entire left side of the game.
            else return null;
        }
        // Only split private messages are hidden unless the player asks to hide the chatbox too.
        if (!hideSocial) return masks;

        if (visible(area)) {
            var chatMasks = normalChatMasks(area, client::getWidget);
            if (chatMasks == null) {
                if (!addBounds(area, canvas, masks)) return null;
            } else {
                for (Rectangle mask : chatMasks) {
                    var clipped = mask.intersection(canvas);
                    if (!clipped.isEmpty()) masks.add(clipped);
                }
            }
        }
        if (visible(input) && !addBounds(input, canvas, masks)) return null;
        if (visible(prompt) && !addBounds(prompt, canvas, masks)) return null;
        return masks;
    }

    /** Only the rendered split-PM text/graphics, never its empty parent surface. */
    static boolean splitChildren(Widget widget, Rectangle clip, List<Rectangle> masks, int depth) {
        if (!visible(widget)) return true;
        if (depth > 8) return false;
        int type = widget.getType();
        if (type == WidgetType.TEXT && hasText(widget) || type == WidgetType.GRAPHIC) {
            if (!addBounds(widget, clip, masks)) return false;
        } else if (type != WidgetType.LAYER && type != WidgetType.TEXT) {
            // Unknown renderable widgets could hold private content.
            return false;
        }
        var children = widget.getChildren();
        if (children != null) {
            for (Widget child : children) {
                if (!splitChildren(child, clip, masks, depth + 1)) return false;
            }
        }
        var statics = widget.getStaticChildren();
        if (statics != null) {
            for (Widget child : statics) {
                if (!splitChildren(child, clip, masks, depth + 1)) return false;
            }
        }
        // Unexpected nested interfaces are not part of the native split-PM layout.
        var nested = widget.getNestedChildren();
        return nested == null || nested.length == 0;
    }

    static List<Rectangle> normalChatMasks(Widget area, IntFunction<Widget> rowLookup) {
        Rectangle clip = area.getBounds();
        if (clip == null || clip.isEmpty()) return null;
        Widget[] children = area.getChildren(); // sparse array, indices must be preserved
        if (children == null || children.length % CHILDREN_PER_LINE != 0) return null;
        if (area.getNestedChildren() != null && area.getNestedChildren().length != 0) return null;
        var masks = new ArrayList<Rectangle>();
        for (int i = 0; i < children.length; i += CHILDREN_PER_LINE) {
            boolean populated = false;
            for (int j = 0; j < CHILDREN_PER_LINE; j++) {
                Widget w = children[i + j];
                if (visible(w) && (hasText(w) || w.getType() == WidgetType.GRAPHIC)) populated = true;
            }
            if (!populated) continue;
            Widget row = rowLookup.apply(InterfaceID.Chatbox.LINE0 + i / CHILDREN_PER_LINE);
            if (row == null || row.getParentId() != InterfaceID.Chatbox.SCROLLAREA || row.isHidden()) return null;
            var listener = row.getOnOpListener();
            ChatMessageType type = rowType(listener);
            // A malformed native row operation, or an unclassified named message, is
            // unsafe. A normal unnamed game/system line does not have the player op.
            if (listener != null && listener.length > 0 && Integer.valueOf(CHAT_ROW_OP).equals(listener[0])
                && type == null) return null;
            if (type == null && visible(children[i]) && hasText(children[i])
                && visible(children[i + 1]) && hasText(children[i + 1])) return null;
            // A PM may be reformatted by other chat plugins. Native type metadata
            // remains authoritative; also redact rows with native PM labels if the
            // listener is missing or replaced. Never use text to unmask a row.
            boolean privateLabel = false;
            for (int j = 0; j < CHILDREN_PER_LINE; j++) {
                Widget w = children[i + j];
                if (visible(w) && hasText(w) && hasPrivateLabel(w.getText())) privateLabel = true;
            }
            if (!privateLabel && !redactType(type)) continue;
            for (int j = 0; j < CHILDREN_PER_LINE; j++) {
                Widget w = children[i + j];
                if (visible(w) && (hasText(w) || w.getType() == WidgetType.GRAPHIC)
                    && !addBounds(w, clip, masks)) return null;
            }
        }
        return masks;
    }

    static ChatMessageType rowType(Object[] listener) {
        if (listener == null || listener.length != 4
            || !Integer.valueOf(CHAT_ROW_OP).equals(listener[0])
            || !"event_opbase".equals(listener[2]) || !(listener[3] instanceof Integer)) return null;
        ChatMessageType type = ChatMessageType.of((Integer) listener[3]);
        return type == ChatMessageType.UNKNOWN ? null : type;
    }

    private static boolean hasPrivateLabel(String text) {
        // Strip presentation tags and an optional timestamp, not message content
        // from the live client. The value is only inspected locally.
        String plain = net.runelite.client.util.Text.removeTags(text).trim()
            .replaceFirst("^\\[?\\d{1,2}:\\d{2}(?::\\d{2})?\\]?\\s*", "");
        return plain.matches("(?is)^(?:From|To)\\s+[^:]+:.*");
    }

    static boolean redactType(ChatMessageType type) {
        return type == ChatMessageType.PRIVATECHAT || type == ChatMessageType.PRIVATECHATOUT
            || type == ChatMessageType.MODPRIVATECHAT || type == ChatMessageType.PUBLICCHAT || type == ChatMessageType.MODCHAT
            || type == ChatMessageType.AUTOTYPER || type == ChatMessageType.MODAUTOTYPER
            || type == ChatMessageType.FRIENDSCHAT || type == ChatMessageType.CLAN_CHAT
            || type == ChatMessageType.CLAN_GUEST_CHAT || type == ChatMessageType.CLAN_GIM_CHAT
            || type == ChatMessageType.CLAN_MESSAGE || type == ChatMessageType.CLAN_GUEST_MESSAGE
            || type == ChatMessageType.CLAN_GIM_MESSAGE || type == ChatMessageType.FRIENDSCHATNOTIFICATION
            || type == ChatMessageType.LOGINLOGOUTNOTIFICATION;
    }

    private static boolean visible(Widget widget) { return widget != null && !widget.isHidden(); }

    private static boolean hasText(Widget widget) {
        return widget != null && widget.getText() != null && !widget.getText().isEmpty();
    }

    private static boolean addBounds(Widget widget, Rectangle clip, List<Rectangle> masks) {
        Rectangle bounds = widget.getBounds();
        if (bounds == null || bounds.isEmpty()) return false;
        var padded = new Rectangle(bounds);
        padded.grow(MARGIN, MARGIN);
        var intersection = padded.intersection(clip);
        if (!intersection.isEmpty()) masks.add(intersection);
        return true;
    }
}

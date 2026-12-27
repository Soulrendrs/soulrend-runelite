package com.soulrend;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

/** Fallback masks for split private messages that are still in a frame. The chatbox stays visible. */
final class EvidenceChatPrivacy {
    private static final int MARGIN = 2;

    private EvidenceChatPrivacy() {}

    static List<Rectangle> masks(Client client, boolean splitChatAbsent, int width, int height) {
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

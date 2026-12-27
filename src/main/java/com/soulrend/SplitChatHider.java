package com.soulrend;

import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;

/**
 * Takes the split private messages off the screen for the one frame a proof is made from, the way
 * Dink does, so the game is visible where they were. Client thread only.
 */
final class SplitChatHider {
    private int captures;
    private boolean hidden;

    /** Call before the frame is drawn. The messages return when the last overlapping capture is released. */
    Capture hide(Client client) {
        captures++;
        var split = client.getWidget(InterfaceID.PmChat.CONTAINER);
        if (split != null && !split.isHidden()) {
            split.setHidden(true);
            hidden = true;
        }
        return new Capture(client);
    }

    final class Capture {
        private final Client client;
        private boolean released;
        private boolean absentFromFrame;

        private Capture(Client client) { this.client = client; }

        /** Record the state as the frame completes, before another plugin's screenshot restores the widget. */
        void frameDrawn() {
            var split = client.getWidget(InterfaceID.PmChat.CONTAINER);
            absentFromFrame = split == null || split.isHidden();
        }

        /** False if the game showed the messages again before the frame was drawn. */
        boolean absentFromFrame() { return absentFromFrame; }

        boolean released() { return released; }

        void release() {
            if (released) return;
            released = true;
            if (--captures > 0 || !hidden) return;
            hidden = false;
            var split = client.getWidget(InterfaceID.PmChat.CONTAINER);
            if (split != null) split.setHidden(false);
        }
    }
}

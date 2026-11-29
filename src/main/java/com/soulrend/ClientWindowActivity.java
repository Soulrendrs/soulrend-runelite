package com.soulrend;

import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/** Avoid updating animated artwork while the client window is in the background. */
final class ClientWindowActivity {
    private static volatile boolean active = true;
    private static Window watched;
    private static final WindowAdapter FRONT = new WindowAdapter() {
        @Override public void windowActivated(WindowEvent e) { active = true; }
        @Override public void windowDeactivated(WindowEvent e) { active = false; }
    };

    static boolean clientActive() { return active; }

    /** Call on the EDT. */
    static void watch(Window window) {
        if (watched != null) watched.removeWindowListener(FRONT);
        watched = window;
        active = true;
        if (window != null) window.addWindowListener(FRONT);
    }
}

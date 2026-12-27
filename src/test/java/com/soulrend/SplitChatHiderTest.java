package com.soulrend;

import java.lang.reflect.Proxy;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Test;
import static org.junit.Assert.*;

public class SplitChatHiderTest {
    private boolean hidden;
    private boolean loaded = true;
    private final Widget split = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(),
        new Class<?>[]{Widget.class}, (obj, method, args) -> {
            switch (method.getName()) {
                case "isHidden": return hidden;
                case "setHidden": hidden = (Boolean) args[0]; return obj;
                default: throw new AssertionError("Unexpected widget access: " + method.getName());
            }
        });
    private final Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(),
        new Class<?>[]{Client.class}, (obj, method, args) -> {
            assertEquals("getWidget", method.getName());
            assertEquals(InterfaceID.PmChat.CONTAINER, args[0]);
            return loaded ? split : null;
        });
    private final SplitChatHider hider = new SplitChatHider();

    @Test public void messagesAreHiddenForTheFrameAndComeBack() {
        var capture = hider.hide(client);
        assertTrue(hidden);
        capture.frameDrawn();
        assertTrue(capture.absentFromFrame());
        capture.release();
        assertFalse(hidden);
        capture.release();
        assertFalse(hidden);
    }

    @Test public void overlappingCapturesRestoreOnlyAfterTheLast() {
        var first = hider.hide(client);
        var second = hider.hide(client);
        first.release();
        first.release();
        assertTrue(hidden);
        second.release();
        assertFalse(hidden);
    }

    @Test public void messagesHiddenBySomethingElseStayHidden() {
        hidden = true;
        hider.hide(client).release();
        assertTrue(hidden);
    }

    @Test public void anotherPluginRestoringAfterTheFrameDoesNotCountAsVisible() {
        var capture = hider.hide(client);
        capture.frameDrawn();
        hidden = false;
        assertTrue(capture.absentFromFrame());
    }

    @Test public void messagesShownAgainBeforeTheFrameAreReported() {
        var capture = hider.hide(client);
        hidden = false;
        capture.frameDrawn();
        assertFalse(capture.absentFromFrame());
        capture.release();
        assertFalse(hidden);
    }

    @Test public void anUnloadedInterfaceIsHarmless() {
        var capture = hider.hide(client);
        loaded = false;
        capture.frameDrawn();
        assertTrue(capture.absentFromFrame());
        capture.release();
        loaded = true;
        hidden = false;
        hider.hide(client).release();
        assertFalse(hidden);
    }
}

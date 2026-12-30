package com.soulrend;

import java.awt.Component;
import java.awt.Container;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;

public class NativeSoundControlsTest {
    @Test public void allBundledCuesRemainAvailable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SoulrendSidebarPanel panel = new SoulrendSidebarPanel(
                new SoulrendSidebarDataSource(null), null, null, null, null, null, null);
            JPanel controls = panel.buildBingoSoundControls();
            for (String cue : new String[]{"My progress", "Teammate progress", "BINGOOOOO!", "Team bingo complete",
                "Line complete", "Mission unlocked", "Secret tile unlocked", "Final tile unlocked", "Event start", "Bingo end",
                "Attempt starts", "Attempt stopped", "Kill counted", "New personal best", "New event record", "Time nearly up", "Countdown", "Round starts", "Found", "You were found", "Wrong guess", "Last hider", "Round over", "Welcome back", "Cheer", "Needed drop"})
                assertTrue(cue, hasButton(controls, "Preview: " + cue));
            assertEquals(BannerSoundService.BingoCue.values().length, buttons(controls));
        });
    }

    private static int buttons(Component c) {
        int count = c instanceof JButton ? 1 : 0;
        if (c instanceof Container) for (Component child : ((Container)c).getComponents()) count += buttons(child);
        return count;
    }

    private static boolean hasButton(Component c, String text) {
        if (c instanceof JButton && text.equals(((JButton)c).getText())) return true;
        if (c instanceof Container)
            for (Component child : ((Container)c).getComponents())
                if (hasButton(child, text)) return true;
        return false;
    }
}

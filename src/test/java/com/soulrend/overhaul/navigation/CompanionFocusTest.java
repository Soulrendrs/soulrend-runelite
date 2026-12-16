package com.soulrend.overhaul.navigation;

import com.soulrend.overhaul.EventKey;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompanionFocusTest {
    @Test public void findsOnlyEnabledReplacementForSameTypedAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EventKey classic = new EventKey(EventKey.CLASSIC_BINGO, 7);
            EventKey budget = new EventKey(EventKey.LOWER_THE_BETTER, 7);
            JButton old = CompanionPanel.identifyAction(new JButton(), classic, "open");
            Object action = old.getClientProperty("soulrend.eventFocusAction");

            JPanel list = new JPanel();
            JPanel card = new JPanel();
            list.add(CompanionPanel.identifyAction(new JButton(), budget, "open"));
            list.add(card);
            JButton replacement = CompanionPanel.identifyAction(new JButton(), classic, "open");
            card.add(replacement);
            assertSame(replacement, CompanionPanel.findEventAction(list, action));
            replacement.setEnabled(false);
            assertNull(CompanionPanel.findEventAction(list, action));
            replacement.setEnabled(true);
            card.setVisible(false);
            assertNull(CompanionPanel.findEventAction(list, action));
        });
    }
}

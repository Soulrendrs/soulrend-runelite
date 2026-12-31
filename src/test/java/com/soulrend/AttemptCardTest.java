package com.soulrend;

import java.awt.image.BufferedImage;
import org.junit.Test;
import static org.junit.Assert.*;

public class AttemptCardTest {
    private static BudgetPilotController.View view(String line, long gp, long leader, long added, int item) {
        return new BudgetPilotController.View("Cow (staging test target)", line, "This kill", gp, leader, added, item, true);
    }

    @Test public void greenOnlyWhileCheaperThanFirstPlace() {
        assertEquals(BingoCompletionCard.MINT, AttemptCard.accent(view("", 87_999, 88_000, 0, 0)));
        assertEquals(BingoCompletionCard.RED, AttemptCard.accent(view("", 88_000, 88_000, 0, 0)));
        assertEquals("nobody to beat yet", BingoCompletionCard.MINT, AttemptCard.accent(view("", 88_000, -1, 0, 0)));
        assertEquals("not allowed", BingoCompletionCard.RED, AttemptCard.accent(view("", -1, -1, 0, 4151)));
    }

    @Test public void showsTheAdditionForAMomentAndLeavesOutTheStaffNote() {
        var view = view("Attempt 3", 900, 800, 812, 385);
        assertEquals("Cow", view.boss);
        assertFalse(view.refused());
        assertEquals("+812 Shark", AttemptCard.line(view, "Shark"));
        assertEquals("+812 new items", AttemptCard.line(view, null));
        assertEquals("Attempt 3", AttemptCard.line(view("Attempt 3", 900, 800, 0, 0), null));
    }

    @Test public void growsWithItsTextAndDrawsEveryState() {
        var image = new BufferedImage(AttemptCard.WIDTH, 200, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            var normal = view("Attempt 3", 900, 800, 0, 0);
            int height = AttemptCard.height(g, normal, null);
            assertTrue("no 1st place, no line for it", AttemptCard.height(g, view("Attempt 3", 900, -1, 0, 0), null) < height);
            int most = 0;
            for (var end : BudgetPilotController.End.values()) {
                var over = view(end.text, -1, -1, 0, 0);
                most = Math.max(most, AttemptCard.height(g, over, null));
                AttemptCard.paint(g, over, -1, null, null);
            }
            assertTrue(most > 44 && most < 100);
            AttemptCard.paint(g, normal, 900, null, null);
        } finally {
            g.dispose();
        }
    }
}

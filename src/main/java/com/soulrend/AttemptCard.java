package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.awt.Color;
import java.awt.Graphics2D;
import java.util.Locale;
import javax.swing.Icon;

/** What Lower the Better puts on the {@link ScreenCard}: what this kill costs and what 1st place costs. */
final class AttemptCard {
    static final int WIDTH = ScreenCard.WIDTH;

    private AttemptCard() {}

    /** Green while this would be the new 1st place, red when it costs too much for that. */
    static Color accent(BudgetPilotController.View view) {
        if (view.refused()) return BingoCompletionCard.RED;
        if (view.gp < 0) return BingoCompletionCard.EVIDENCE;
        return view.leader < 0 || view.gp < view.leader ? BingoCompletionCard.MINT : BingoCompletionCard.RED;
    }

    static int height(Graphics2D g, BudgetPilotController.View view, String itemName) {
        return card(view, view.gp, null, itemName).height(g);
    }

    /** "+812 Shark" for a moment after something was added. */
    static String line(BudgetPilotController.View view, String itemName) {
        return view.added == 0 ? view.line
            : String.format(Locale.ROOT, "+%,d %s", view.added, itemName == null ? "new items" : itemName);
    }

    /** @param gp the cost to show, which may still be counting up to the real one */
    static void paint(Graphics2D graphics, BudgetPilotController.View view, long gp, Icon icon, String itemName) {
        card(view, gp, icon, itemName).paint(graphics);
    }

    private static ScreenCard card(BudgetPilotController.View view, long gp, Icon icon, String itemName) {
        var accent = accent(view);
        var card = new ScreenCard(icon != null ? icon : BingoCompletionCard.eventPicture(EventType.LOWER_THE_BETTER),
            view.refused() && itemName != null ? itemName : view.boss, line(view, itemName), accent,
            view.added > 0 ? BingoCompletionCard.GOLD : view.refused() ? accent : BingoCompletionCard.EVIDENCE);
        card.recording = view.recording;
        if (view.gp < 0) return card;
        card.row(view.label, amount(gp), accent, true);
        if (view.leader >= 0) card.row("1st place", amount(view.leader), BingoCompletionCard.GOLD, false);
        return card;
    }

    private static String amount(long gp) { return String.format(Locale.ROOT, "%,d", gp); }
}

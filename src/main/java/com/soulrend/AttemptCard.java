package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.List;
import java.util.Locale;
import javax.swing.Icon;
import net.runelite.client.ui.FontManager;

/** The small Lower the Better card on screen: what this kill costs and what 1st place costs. Looks like the popups. */
final class AttemptCard {
    static final int WIDTH = 212;
    private static final int TEXT_X = 44, EDGE = 13, ROW = 19, LINES = 4;

    private AttemptCard() {}

    /** Green while this would be the new 1st place, red when it costs too much for that. */
    static Color accent(BudgetPilotController.View view) {
        if (view.refused()) return BingoCompletionCard.RED;
        if (view.gp < 0) return BingoCompletionCard.EVIDENCE;
        return view.leader < 0 || view.gp < view.leader ? BingoCompletionCard.MINT : BingoCompletionCard.RED;
    }

    private static List<String> lines(Graphics2D g, String text) {
        return BingoClogBannerOverlay.wrap(text, g.getFontMetrics(small(text)), WIDTH - TEXT_X - EDGE, LINES);
    }

    private static Font small(String text) { return Ui.fit(FontManager.getRunescapeSmallFont(), text); }

    private static int rowsY(int lines) { return Math.max(41, 25 + 12 * lines + 4); }

    static int height(Graphics2D g, BudgetPilotController.View view, String itemName) {
        int top = rowsY(lines(g, line(view, itemName)).size());
        if (view.gp < 0) return top + 3;
        return top + ROW + (view.leader >= 0 ? ROW : 0) + 6;
    }

    /** "+812 Shark" for a moment after something was added. */
    static String line(BudgetPilotController.View view, String itemName) {
        return view.added == 0 ? view.line
            : String.format(Locale.ROOT, "+%,d %s", view.added, itemName == null ? "new items" : itemName);
    }

    /** @param gp the cost to show, which may still be counting up to the real one */
    static void paint(Graphics2D graphics, BudgetPilotController.View view, long gp, Icon icon, String itemName) {
        var g = (Graphics2D) graphics.create();
        try {
            int height = height(g, view, itemName);
            var accent = accent(view);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            g.setColor(new Color(0x100b16));
            g.fillRoundRect(2, 3, WIDTH - 2, height - 3, 14, 14);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2f2442), 0, height, new Color(0x15101c)));
            g.fillRoundRect(1, 1, WIDTH - 3, height - 4, 14, 14);
            g.setColor(accent);
            g.drawRoundRect(1, 1, WIDTH - 3, height - 4, 14, 14);

            BingoCompletionCard.drawPicture(g, icon != null ? icon : BingoCompletionCard.eventPicture(EventType.LOWER_THE_BETTER), 8, 8, 30, 1);
            String title = view.refused() && itemName != null ? itemName : view.boss;
            var bold = Ui.fit(FontManager.getRunescapeBoldFont(), title);
            int room = WIDTH - TEXT_X - EDGE - (view.recording ? 14 : 0);
            for (String part : BingoClogBannerOverlay.wrap(title, g.getFontMetrics(bold), room, 1))
                BingoCompletionCard.draw(g, part, bold, TEXT_X, 8, BingoCompletionCard.PARCHMENT);
            if (view.recording) {
                g.setColor(new Color(0xff5a50));
                g.fillOval(WIDTH - 21, 12, 8, 8);
            }
            String line = line(view, itemName);
            var lines = lines(g, line);
            for (int i = 0; i < lines.size(); i++)
                BingoCompletionCard.draw(g, lines.get(i), small(line), TEXT_X, 24 + 12 * i,
                    view.added > 0 ? BingoCompletionCard.GOLD : view.refused() ? accent : BingoCompletionCard.EVIDENCE);
            if (view.gp < 0) return;
            int y = rowsY(lines.size());
            g.setColor(BingoCompletionCard.fade(accent, 45));
            g.fillRoundRect(7, y, WIDTH - 15, ROW, 8, 8);
            row(g, view.label, gp, y + 3, accent);
            if (view.leader >= 0) row(g, "1st place", view.leader, y + ROW + 3, BingoCompletionCard.GOLD);
        } finally {
            g.dispose();
        }
    }

    private static void row(Graphics2D g, String label, long gp, int y, Color color) {
        var bold = FontManager.getRunescapeBoldFont();
        String amount = String.format(Locale.ROOT, "%,d", gp);
        BingoCompletionCard.draw(g, label, bold, EDGE, y, color);
        BingoCompletionCard.draw(g, amount, bold, WIDTH - EDGE - g.getFontMetrics(bold).stringWidth(amount), y, color);
    }
}

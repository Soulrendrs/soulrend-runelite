package com.soulrend;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import javax.swing.Icon;
import net.runelite.client.ui.FontManager;

/** The small card that stays on screen while an event is played, for every event type. Looks like the popups. */
final class ScreenCard {
    static final int WIDTH = 212;
    private static final int TEXT_X = 44, EDGE = 13, ROW = 19, LINES = 4;

    private static final class Row {
        final String label, value;
        final Color color;
        final boolean marked;

        Row(String label, String value, Color color, boolean marked) {
            this.label = label;
            this.value = value;
            this.color = color;
            this.marked = marked;
        }
    }

    private final Icon icon;
    private final String title, line;
    private final Color accent, lineColor;
    private final List<Row> rows = new ArrayList<>();
    /** A red light behind the title. */
    boolean recording;

    ScreenCard(Icon icon, String title, String line, Color accent, Color lineColor) {
        this.icon = icon;
        this.title = title;
        this.line = line;
        this.accent = accent;
        this.lineColor = lineColor;
    }

    /** @param marked the row this card is about, with a bar of light behind it */
    ScreenCard row(String label, String value, Color color, boolean marked) {
        rows.add(new Row(label, value, color, marked));
        return this;
    }

    private static Font small(String text) { return Ui.fit(FontManager.getRunescapeSmallFont(), text); }

    private List<String> lines(Graphics2D g) {
        return BingoClogBannerOverlay.wrap(line, g.getFontMetrics(small(line)), WIDTH - TEXT_X - EDGE, LINES);
    }

    private static int rowsY(int lines) { return Math.max(41, 25 + 12 * lines + 4); }

    int height(Graphics2D g) {
        return rowsY(lines(g).size()) + (rows.isEmpty() ? 3 : ROW * rows.size() + 6);
    }

    void paint(Graphics2D graphics) {
        var g = (Graphics2D) graphics.create();
        try {
            int height = height(g);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            g.setColor(new Color(0x100b16));
            g.fillRoundRect(2, 3, WIDTH - 2, height - 3, 14, 14);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2f2442), 0, height, new Color(0x15101c)));
            g.fillRoundRect(1, 1, WIDTH - 3, height - 4, 14, 14);
            g.setColor(accent);
            g.drawRoundRect(1, 1, WIDTH - 3, height - 4, 14, 14);

            BingoCompletionCard.drawPicture(g, icon, 8, 8, 30, 1);
            var bold = Ui.fit(FontManager.getRunescapeBoldFont(), title);
            int room = WIDTH - TEXT_X - EDGE - (recording ? 14 : 0);
            for (String part : BingoClogBannerOverlay.wrap(title, g.getFontMetrics(bold), room, 1))
                BingoCompletionCard.draw(g, part, bold, TEXT_X, 8, BingoCompletionCard.PARCHMENT);
            if (recording) {
                g.setColor(new Color(0xff5a50));
                g.fillOval(WIDTH - 21, 12, 8, 8);
            }
            var lines = lines(g);
            for (int i = 0; i < lines.size(); i++)
                BingoCompletionCard.draw(g, lines.get(i), small(line), TEXT_X, 24 + 12 * i, lineColor);
            int y = rowsY(lines.size());
            for (Row row : rows) {
                if (row.marked) {
                    g.setColor(BingoCompletionCard.fade(row.color, 45));
                    g.fillRoundRect(7, y, WIDTH - 15, ROW, 8, 8);
                }
                var font = FontManager.getRunescapeBoldFont();
                BingoCompletionCard.draw(g, row.label, font, EDGE, y + 3, row.color);
                BingoCompletionCard.draw(g, row.value, font, WIDTH - EDGE - g.getFontMetrics(font).stringWidth(row.value), y + 3, row.color);
                y += ROW;
            }
        } finally {
            g.dispose();
        }
    }
}

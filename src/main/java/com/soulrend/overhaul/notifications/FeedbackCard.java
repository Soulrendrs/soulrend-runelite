package com.soulrend.overhaul.notifications;

import com.soulrend.overhaul.EventKey;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;

/** Native static card and optional bounded animation frame; no owned timers or I/O.
 * The visual/overlay owner supplies normalized frame progress and a cached sprite. */
public final class FeedbackCard extends JComponent {
    private static final Color SURFACE = new Color(0x202127), GOLD = new Color(0xD4AF69),
            PURPLE = new Color(0xAA92DA), TEXT = new Color(0xF1EEE8),
            MUTED = new Color(0xB4B1BC), ERROR = new Color(0xF29A9A);
    private final EventActivity activity;
    private final BufferedImage sprite;
    private boolean reducedMotion = true;
    private float fraction = 1;

    public FeedbackCard(EventActivity activity, BufferedImage sprite) {
        this.activity = java.util.Objects.requireNonNull(activity);
        this.sprite = sprite;
        setOpaque(false);
        setFont(UIManager.getFont("Label.font"));
        setPreferredSize(new Dimension(200, 104));
        setMinimumSize(new Dimension(160, 104));
        getAccessibleContextSafe();
        setToolTipText(null);
    }

    private void getAccessibleContextSafe() {
        // JComponent has no default accessible context; the card is a passive visual
        // companion to the text-based activity list, not an interactive control.
        setName(activity.eventName + " — " + activity.displayMessage() + " — " + activity.statusLabel());
    }

    /** EDT only. With reduced motion or invalid input, show the stable final frame. */
    public void frame(float progress, boolean reducedMotion) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("EDT required");
        this.reducedMotion = reducedMotion;
        this.fraction = Float.isFinite(progress) ? Math.max(0, Math.min(1, progress)) : 1;
        repaint();
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            int w = getWidth(), h = getHeight();
            if (w < 40 || h < 36) return;
            float f = reducedMotion ? 1 : fraction;
            g.setComposite(AlphaComposite.SrcOver.derive(f));
            g.translate(0, Math.round((1 - f) * 5));
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color accent = activity.status == EventActivity.Status.REJECTED
                    || activity.status == EventActivity.Status.INVALIDATED ? ERROR
                    : EventKey.LOWER_THE_BETTER.equals(activity.event.type()) ? PURPLE : GOLD;
            g.setColor(SURFACE);
            g.fillRoundRect(0, 0, w - 1, h - 1, 8, 8);
            g.setColor(activity.achievement() ? GOLD : accent);
            g.drawRoundRect(0, 0, w - 1, h - 1, 8, 8);
            int x = 10;
            if (sprite != null && w >= 190) {
                g.drawImage(sprite, 10, 17, 26, 26, null);
                x = 44;
            }
            Font font = getFont() != null ? getFont() : new Font(Font.SANS_SERIF, Font.PLAIN, 12);
            g.setFont(font.deriveFont(Font.PLAIN, 10f));
            line(g, activity.eventName + " · " + activity.event.type().replace('_', ' '), x, 17, w - x - 8, accent);
            g.setFont(font.deriveFont(Font.BOLD, 13f));
            line(g, activity.displayMessage(), x, 35, w - x - 8, TEXT);
            g.setFont(font.deriveFont(Font.PLAIN, 11f));
            line(g, activity.statusLabel(), x, 51, w - x - 8, MUTED);
            if (activity.status == EventActivity.Status.CONFIRMED)
                line(g, activity.detail, x, 67, w - x - 8, MUTED);
            if (activity.progress >= 0 && activity.status == EventActivity.Status.CONFIRMED && h >= 90) {
                g.setColor(new Color(0x3B3D46));
                g.fillRoundRect(10, h - 15, w - 20, 6, 6, 6);
                g.setColor(accent);
                g.fillRoundRect(10, h - 15, Math.round((w - 20) * activity.progress / 100f * f), 6, 6, 6);
            }
        } finally { g.dispose(); }
    }

    private static void line(Graphics2D g, String value, int x, int y, int width, Color color) {
        if (width <= 0) return;
        FontMetrics fm = g.getFontMetrics();
        String shown = value;
        if (fm.stringWidth(shown) > width) {
            int end = shown.length();
            while (end > 0 && fm.stringWidth(shown.substring(0, end) + "…") > width) end--;
            shown = end == 0 ? "" : shown.substring(0, end) + "…";
        }
        g.setColor(color);
        g.drawString(shown, x, y);
    }
}

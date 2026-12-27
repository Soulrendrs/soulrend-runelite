package com.soulrend.overhaul.visual;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.Objects;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicToggleButtonUI;
import javax.swing.text.DefaultCaret;
import javax.swing.text.View;

/** Composable, presentation-only widgets. No event authorization or transport. */
public final class VisualComponents {
    public enum State { NEUTRAL, SUCCESS, WARNING, ERROR, LOADING }
    private final VisualTheme theme;
    private final VisualTheme.Fonts fonts;

    public VisualComponents(VisualTheme theme, VisualTheme.Fonts fonts) {
        this.theme = Objects.requireNonNull(theme);
        this.fonts = Objects.requireNonNull(fonts);
    }

    public VisualTheme theme() { return theme; }
    public Font boldFont() { return fonts.bold; }

    /** Width-tracking stack for use inside a vertical JScrollPane. */
    public JPanel stack() { return new Stack(); }
    private final class Stack extends JPanel implements Scrollable {
        Stack() {
            setBackground(theme.background);
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        }
        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(225, 600); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) { return Math.max(16, r.height - 16); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** The card surface, for panels that manage their own layout. */
    public void paintCard(Graphics graphics, int width, int height) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(theme.shadow);
            g.fillRoundRect(1, 2, width - 2, height - 2, VisualTheme.RADIUS, VisualTheme.RADIUS);
            g.setPaint(new GradientPaint(0, 0, theme.raised, 0, Math.max(1, height), theme.surface));
            g.fillRoundRect(0, 0, width - 1, height - 3, VisualTheme.RADIUS, VisualTheme.RADIUS);
            g.setColor(theme.border);
            g.drawRoundRect(0, 0, width - 1, height - 3, VisualTheme.RADIUS, VisualTheme.RADIUS);
        } finally { g.dispose(); }
    }
    public JPanel card() {
        JPanel panel = new JPanel() {
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                paintCard(graphics, getWidth(), getHeight());
            }
        };
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(VisualTheme.MD, VisualTheme.MD, 14, VisualTheme.MD));
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return panel;
    }

    public JLabel heading(String title) { return label(title, fonts.bold, theme.gold); }
    public JLabel label(String value, Font font, Color color) {
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setText(value);
        label.setFont(fonts.forText(font, value));
        label.setForeground(color);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    public JTextArea body(String value) { return text(value, fonts.regular, theme.text); }
    private JTextArea text(String value, Font font, Color color) {
        JTextArea text = new JTextArea(value) {
            @Override public Dimension getPreferredSize() {
                int width = getWidth();
                if (width <= 0) width = 140;
                View view = getUI().getRootView(this);
                view.setSize(width, Integer.MAX_VALUE);
                return new Dimension(120, Math.max(getFontMetrics(getFont()).getHeight(), (int) Math.ceil(view.getPreferredSpan(View.Y_AXIS))));
            }
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
            @Override public Dimension getMinimumSize() { return new Dimension(20, getPreferredSize().height); }
            @Override public void setBounds(int x, int y, int w, int h) {
                boolean changed = w != getWidth();
                super.setBounds(x, y, w, h);
                if (changed) revalidate();
            }
        };
        // A caret scrolls its text into view when laid out, which would move the whole page.
        DefaultCaret caret = new DefaultCaret();
        caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        text.setCaret(caret);
        text.setEditable(false);
        text.setFocusable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setOpaque(false);
        text.setBorder(null);
        text.setMargin(new Insets(0, 0, 0, 0));
        text.setFont(fonts.forText(font, value));
        text.setForeground(color);
        text.setAlignmentX(Component.LEFT_ALIGNMENT);
        return text;
    }

    private Color stateColor(State state) {
        switch (state) {
            case SUCCESS: return theme.success;
            case WARNING: return theme.warning;
            case ERROR: return theme.error;
            case LOADING: return theme.purple;
            default: return theme.muted;
        }
    }
    public JLabel status(String value, State state) { return label(value, fonts.small, stateColor(state)); }

    public JButton button(String text, Runnable action) { return button(text, action, false); }
    /** A button that fills its row, for the actions of a card. */
    public JButton wideButton(String text, Runnable action) { return button(text, action, true); }
    private JButton button(String text, Runnable action, boolean wide) {
        JButton button = new JButton() {
            @Override public Dimension getMaximumSize() {
                Dimension size = super.getMaximumSize();
                return wide ? new Dimension(Integer.MAX_VALUE, size.height) : size;
            }
        };
        style(button, text, theme.text);
        button.addActionListener(e -> action.run());
        return button;
    }

    /** Gives an existing button this look, with its own resting text colour. */
    public void style(JButton button, Color foreground) { style(button, button.getText(), foreground); }
    private void style(JButton button, String text, Color foreground) {
        button.setUI(new BasicButtonUI() {
            // The basic look draws disabled labels darker than the button, which is unreadable here.
            @Override protected void paintText(Graphics g, AbstractButton b, Rectangle area, String value) {
                if (b.isEnabled()) { super.paintText(g, b, area, value); return; }
                g.setFont(b.getFont());
                g.setColor(theme.muted);
                g.drawString(value, area.x, area.y + g.getFontMetrics().getAscent());
            }
        });
        styleButton(button, text, foreground);
    }

    private void styleButton(AbstractButton button, String text) { styleButton(button, text, theme.text); }
    private void styleButton(AbstractButton button, String text, Color foreground) {
        button.putClientProperty("html.disable", Boolean.TRUE);
        button.setText(text);
        button.setFont(fonts.forText(fonts.bold, text));
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.setRolloverEnabled(true);
        button.setOpaque(true);
        button.setContentAreaFilled(true);
        Border normal = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(theme.border), new EmptyBorder(6, 9, 6, 9));
        Border highlighted = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(theme.gold), new EmptyBorder(6, 9, 6, 9));
        Runnable update = () -> {
            ButtonModel model = button.getModel();
            button.setForeground(!button.isEnabled() ? theme.muted : model.isSelected() ? theme.gold : foreground);
            button.setBackground(model.isPressed() || model.isSelected() ? theme.surface : model.isRollover() ? theme.background : theme.raised);
            Border border = button.hasFocus() || model.isRollover() || model.isSelected() ? highlighted : normal;
            if (button.getBorder() != border) button.setBorder(border);
        };
        button.addChangeListener(e -> update.run());
        button.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusGained(java.awt.event.FocusEvent e) { update.run(); }
            @Override public void focusLost(java.awt.event.FocusEvent e) { update.run(); }
        });
        update.run();
    }

    public JButton iconButton(Icon icon, String name, Runnable action) {
        JButton button = button("", action);
        button.setIcon(icon);
        button.getAccessibleContext().setAccessibleName(name);
        button.setToolTipText(name);
        return button;
    }

    public JProgressBar progress(int percent) {
        JProgressBar bar = new JProgressBar(0, 100) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int w = getWidth(), h = getHeight(), filled = (int) Math.round(w * getPercentComplete());
                    g.setColor(theme.raised);
                    g.fillRoundRect(0, 0, w, h, 6, 6);
                    g.setColor(theme.gold);
                    g.fillRoundRect(0, 0, filled, h, 6, 6);
                    g.setFont(getFont());
                    String value = getString();
                    FontMetrics fm = g.getFontMetrics();
                    int x = (w - fm.stringWidth(value)) / 2, y = (h - fm.getHeight()) / 2 + fm.getAscent();
                    g.setColor(theme.text);
                    g.drawString(value, x, y);
                    g.clipRect(0, 0, filled, h);
                    g.setColor(theme.background);
                    g.drawString(value, x, y);
                } finally { g.dispose(); }
            }
        };
        bar.setBorderPainted(false);
        bar.setValue(Math.max(0, Math.min(100, percent)));
        bar.setStringPainted(true);
        bar.setFont(fonts.small);
        bar.setPreferredSize(new Dimension(120, 18));
        bar.setMinimumSize(new Dimension(24, 18));
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 18));
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        return bar;
    }

    public JLabel countdown(Duration remaining) { return label(formatCountdown(remaining), fonts.bold, theme.gold); }
    public static String formatCountdown(Duration remaining) {
        long seconds = Math.max(0, remaining.getSeconds());
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    public JComponent artwork(BufferedImage image, String description, int height) {
        return new Artwork(image, description, Math.max(24, Math.min(160, height)));
    }
    /** Accept a resolved ItemManager/SpriteManager image; no loading in paint. */
    public JComponent sprite(BufferedImage image, String description) {
        JComponent sprite = artwork(image, description, 32);
        Dimension size = new Dimension(36, 32);
        sprite.setMinimumSize(size);
        sprite.setPreferredSize(size);
        sprite.setMaximumSize(size);
        return sprite;
    }
    private final class Artwork extends JPanel {
        private final BufferedImage image;
        Artwork(BufferedImage image, String description, int height) {
            this.image = image;
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setPreferredSize(new Dimension(120, height));
            setMinimumSize(new Dimension(24, height));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
            getAccessibleContext().setAccessibleName(description);
        }
        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                int w = getWidth(), h = getHeight();
                g.setPaint(new GradientPaint(0, 0, theme.raised, w, Math.max(1, h), theme.background));
                g.fillRect(0, 0, w, h);
                if (image != null) {
                    double scale = Math.min(w / (double) image.getWidth(), h / (double) image.getHeight());
                    int iw = (int) (image.getWidth() * scale), ih = (int) (image.getHeight() * scale);
                    g.drawImage(image, (w-iw)/2, (h-ih)/2, iw, ih, null);
                } else {
                    g.setColor(theme.gold);
                    int x = w / 2, y = h / 2, r = Math.min(16, h / 3);
                    g.drawLine(x, y-r, x+r, y);
                    g.drawLine(x+r, y, x, y+r);
                    g.drawLine(x, y+r, x-r, y);
                    g.drawLine(x-r, y, x, y-r);
                    g.drawLine(x, y-r/2, x, y+r/2);
                    g.drawLine(x-r/2, y, x+r/2, y);
                }
            } finally { g.dispose(); }
        }
    }

    public JPanel eventCard(String name, String detail, String phase, State state, BufferedImage image) {
        JPanel p = card();
        p.add(artwork(image, name + " artwork", 68));
        p.add(Box.createVerticalStrut(8));
        p.add(text(name, fonts.bold, theme.text));
        p.add(text(phase, fonts.small, stateColor(state)));
        p.add(Box.createVerticalStrut(4));
        p.add(body(detail));
        return p;
    }

    public JPanel message(String title, String detail, State state) {
        JPanel p = card();
        p.add(text(title, fonts.bold, stateColor(state)));
        p.add(Box.createVerticalStrut(4));
        p.add(body(detail));
        return p;
    }
    public JPanel empty(String detail) { return message("No events", detail, State.NEUTRAL); }
    public JPanel error(String detail, Runnable retry) {
        JPanel p = message("Unable to load", detail, State.ERROR);
        if (retry != null) { p.add(Box.createVerticalStrut(6)); p.add(button("Retry", retry)); }
        return p;
    }
    public JPanel loading() {
        JPanel p = message("Loading", "Fetching event information", State.LOADING);
        JComponent skeleton = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(theme.border);
                g.fillRoundRect(0, 5, getWidth() * 3 / 4, 7, 4, 4);
                g.fillRoundRect(0, 17, getWidth() / 2, 7, 4, 4);
            }
        };
        skeleton.setOpaque(false);
        skeleton.setAlignmentX(Component.LEFT_ALIGNMENT);
        skeleton.setPreferredSize(new Dimension(120, 28));
        skeleton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
        skeleton.getAccessibleContext().setAccessibleName("Loading placeholder");
        p.add(skeleton);
        return p;
    }
    public JPanel characterCard(String character, String detail) { return message(character, detail, State.NEUTRAL); }
    public JPanel achievementCard(String achievement, String detail) { return message(achievement, detail, State.SUCCESS); }
    /** Presentation only: use exclusively with an authorized standings source. */
    public JPanel leaderboardRow(String rank, String name, String result) {
        JPanel p = card();
        p.add(text(rank + "  " + name, fonts.bold, theme.text));
        p.add(text(result, fonts.small, theme.muted));
        return p;
    }

    public JPanel expandable(String title, JComponent content) {
        JPanel p = card();
        JToggleButton toggle = new JToggleButton();
        toggle.setUI(new BasicToggleButtonUI());
        styleButton(toggle, title);
        content.setVisible(false);
        toggle.addActionListener(e -> {
            content.setVisible(toggle.isSelected());
            p.revalidate();
            p.repaint();
        });
        p.add(toggle);
        p.add(content);
        return p;
    }
    /** Optional animated disclosure; close it alongside the owning event renderer. */
    public Disclosure animatedExpandable(String title, JComponent content, VisualMotion.Profile profile, boolean reduced) {
        return new Disclosure(title, content, profile, reduced);
    }
    public final class Disclosure extends JPanel implements AutoCloseable {
        private final RevealPanel reveal;
        private final JToggleButton toggle;
        private Disclosure(String title, JComponent content, VisualMotion.Profile profile, boolean reduced) {
            setOpaque(false);
            setLayout(new BorderLayout());
            setAlignmentX(Component.LEFT_ALIGNMENT);
            JPanel card = card();
            toggle = new JToggleButton();
            toggle.setUI(new BasicToggleButtonUI());
            styleButton(toggle, title);
            JPanel inner = new JPanel(new BorderLayout());
            inner.setOpaque(false);
            inner.setBorder(new EmptyBorder(8, 0, 0, 0));
            inner.add(content);
            reveal = new RevealPanel(inner, RevealPanel.Transition.EXPAND, profile, reduced, false);
            toggle.addActionListener(e -> reveal.showContent(toggle.isSelected()));
            card.add(toggle);
            card.add(reveal);
            add(card);
        }
        @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        public void setExpanded(boolean expanded) { toggle.setSelected(expanded); reveal.showContent(expanded); }
        public void configure(VisualMotion.Profile profile, boolean reduced) { reveal.configure(profile, reduced); }
        @Override public void close() { reveal.close(); toggle.setEnabled(false); }
    }
    public boolean confirm(Component parent, String title, String text) {
        return JOptionPane.showConfirmDialog(parent, body(text), title, JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
    }
}

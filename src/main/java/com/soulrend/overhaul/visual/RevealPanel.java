package com.soulrend.overhaul.visual;

import java.awt.*;
import java.util.Objects;
import javax.swing.*;

/** A finite transition around actual Swing content. Own and close with the renderer. */
public final class RevealPanel extends JPanel implements AutoCloseable {
    public enum Transition { FADE, SLIDE, EXPAND }
    private final JComponent content;
    private final Transition transition;
    private final VisualMotion motion;
    private double fraction;
    private boolean closed;

    public RevealPanel(JComponent content, Transition transition, VisualMotion.Profile profile,
                       boolean reduced, boolean visible) {
        VisualMotion.requireEdt();
        this.content = Objects.requireNonNull(content);
        this.transition = Objects.requireNonNull(transition);
        fraction = visible ? 1 : 0;
        setOpaque(false);
        setLayout(null);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        add(content);
        setVisible(visible);
        motion = new VisualMotion(this, profile, reduced);
    }

    public void showContent(boolean visible) {
        VisualMotion.requireEdt();
        if (closed) throw new IllegalStateException("Reveal disposed");
        motion.finish();
        double from = fraction, to = visible ? 1 : 0;
        if (from == to) { setVisible(visible); return; }
        if (visible) setVisible(true);
        motion.play(t -> {
            fraction = from + (to - from) * t;
            if (transition == Transition.EXPAND) revalidate();
            repaint();
            if (t == 1 && !visible) setVisible(false);
        });
    }
    public void configure(VisualMotion.Profile profile, boolean reduced) { motion.configure(profile, reduced); }
    public boolean running() { return motion.running(); }
    @Override public Dimension getPreferredSize() {
        Dimension size = content.getPreferredSize();
        return new Dimension(size.width, transition == Transition.EXPAND ? (int) Math.ceil(size.height * fraction) : size.height);
    }
    @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
    @Override public Dimension getMinimumSize() { return new Dimension(0, getPreferredSize().height); }
    @Override public void doLayout() {
        content.setBounds(0, 0, getWidth(), transition == Transition.EXPAND ? content.getPreferredSize().height : getHeight());
    }
    @Override protected void paintChildren(Graphics graphics) {
        if (transition == Transition.EXPAND || fraction == 1) { super.paintChildren(graphics); return; }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setComposite(AlphaComposite.SrcOver.derive((float) fraction));
            if (transition == Transition.SLIDE) g.translate(0, (int) (12 * (1 - fraction)));
            super.paintChildren(g);
        } finally { g.dispose(); }
    }
    @Override public void close() {
        VisualMotion.requireEdt();
        if (closed) return;
        closed = true;
        motion.close();
        setVisible(false);
    }
}

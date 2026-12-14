package com.soulrend.overhaul.visual;

import java.awt.*;
import java.util.Objects;
import javax.swing.*;

/** Local bounded effects; no gameplay hooks. One timer for this surface. */
public final class EffectPanel extends JPanel implements AutoCloseable {
    public enum Effect { FADE, SLIDE, PULSE, SWEEP, SHIMMER, RANK, COMPLETION, TROPHY }
    private final VisualTheme theme;
    private final VisualMotion motion;
    private Effect effect;
    private double fraction = 1;
    private int particles;
    private final int[] particleX = new int[12], particleY = new int[12];

    public EffectPanel(VisualTheme theme, VisualMotion.Profile profile, boolean reduced) {
        this.theme = Objects.requireNonNull(theme);
        setOpaque(false);
        setPreferredSize(new Dimension(120, 48));
        motion = new VisualMotion(this, profile, reduced);
        for (int i = 0; i < particleX.length; i++) {
            particleX[i] = (i * 43 % 91) - 45;
            particleY[i] = (i * 23 % 45) - 22;
        }
    }

    public void configure(VisualMotion.Profile profile, boolean reduced) { motion.configure(profile, reduced); }
    public void play(Effect next) {
        motion.finish();
        effect = Objects.requireNonNull(next);
        particles = motion.particleLimit();
        motion.play(value -> { fraction = value; repaint(); });
    }
    public boolean running() { return motion.running(); }
    @Override public void close() { motion.close(); fraction = 1; repaint(); }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (effect == null) return;
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            int w = getWidth(), h = getHeight(), x = w / 2, y = h / 2;
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(theme.gold);
            float alpha = (float) Math.max(0, Math.min(1, fraction));
            switch (effect) {
                case FADE:
                case SLIDE:
                case RANK:
                    g.setComposite(AlphaComposite.SrcOver.derive(alpha));
                    int shift = effect == Effect.FADE ? 0 : (int) (12 * (1 - fraction));
                    g.drawLine(x - 20, y + shift, x + 20, y + shift);
                    break;
                case PULSE:
                case SWEEP:
                case SHIMMER:
                    if (fraction < 1) {
                        g.setComposite(AlphaComposite.SrcOver.derive((float) Math.sin(Math.PI * fraction)));
                        if (effect == Effect.PULSE) g.drawRoundRect(1, 1, w - 3, h - 3, 8, 8);
                        else {
                            int left = (int) (fraction * w);
                            g.fillRect(left, 1, Math.min(18, w - left), effect == Effect.SWEEP ? 2 : h - 2);
                        }
                    }
                    break;
                case COMPLETION:
                case TROPHY:
                    if (effect == Effect.TROPHY) {
                        int rise = (int) (10 * (1 - fraction));
                        g.fillRoundRect(x - 10, y - 10 + rise, 20, 12, 4, 4);
                        g.fillRect(x - 2, y + 2 + rise, 4, 7);
                        g.fillRect(x - 8, y + 9 + rise, 16, 3);
                    }
                    if (fraction < 1) {
                        g.setComposite(AlphaComposite.SrcOver.derive(1 - alpha));
                        for (int i = 0; i < particles; i++) {
                            int px = x + (int) (particleX[i] * fraction);
                            int py = y + (int) (particleY[i] * fraction);
                            g.fillRect(px, py, 2, 2);
                        }
                    }
                    break;
                default: break;
            }
        } finally { g.dispose(); }
    }
}

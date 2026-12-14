package com.soulrend.overhaul.visual;

import java.awt.*;
import javax.swing.*;

/** Optional actual native Swing window checks. Never launches RuneLite. */
public final class VisualFrameworkNativeChecks {
    private static int assertions;
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        assertions++;
    }
    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) throw new IllegalStateException("Native display required");
        SwingUtilities.invokeAndWait(() -> {
            for (VisualTheme theme : VisualTheme.values()) {
                Font f = new Font(Font.DIALOG, Font.PLAIN, 12);
                VisualComponents ui = new VisualComponents(theme, new VisualTheme.Fonts(f, f, f.deriveFont(Font.BOLD)));
                for (int width : new int[]{200, 225, 260, 320}) {
                    JFrame frame = new JFrame();
                    try {
                        JPanel stack = ui.stack();
                        JPanel card = ui.eventCard("A deliberately long event title to exercise wrapping", "Long details on a narrow panel must remain readable", "Upcoming", VisualComponents.State.NEUTRAL, null);
                        stack.add(card);
                        JScrollPane scroll = new JScrollPane(stack, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                        frame.setContentPane(scroll);
                        frame.setSize(width, 420);
                        frame.setVisible(true);
                        frame.validate();
                        stack.doLayout(); card.doLayout();
                        check(stack.getWidth() == scroll.getViewport().getExtentSize().width, "viewport tracking " + width);
                        check(card.getWidth() <= stack.getWidth(), "card fits");
                        for (Component child : card.getComponents())
                            check(child.getX() >= 0 && child.getX() + child.getWidth() <= card.getWidth(), "child fits");
                        JPanel active = new JPanel();
                        stack.add(active);
                        frame.validate();
                        VisualMotion motion = new VisualMotion(active, VisualMotion.Profile.ENHANCED, false);
                        double[] value = {-1};
                        try {
                            motion.play(t -> value[0] = t);
                            check(motion.running(), "active animation");
                            active.setVisible(false);
                            check(!motion.running() && value[0] == 1, "hidden transition settles");
                        } finally { motion.close(); }
                        EffectPanel effect = new EffectPanel(theme, VisualMotion.Profile.ENHANCED, false);
                        stack.add(effect); frame.validate();
                        try {
                            effect.play(EffectPanel.Effect.TROPHY);
                            check(effect.running(), "effect started");
                            effect.configure(VisualMotion.Profile.BALANCED, true);
                            check(!effect.running(), "effect reduced motion");
                        } finally { effect.close(); }
                    } finally { frame.dispose(); }
                }
            }
        });
        System.out.println("PASS: " + assertions + " native Swing window assertions");
    }
}

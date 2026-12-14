package com.soulrend.overhaul.visual;

import javax.swing.JLabel;
import javax.swing.JProgressBar;

/** Host-owned motion; never starts its own timer. */
public final class AnimatedValues {
    private AnimatedValues() {}
    public static void progress(VisualMotion motion, JProgressBar bar, int target) {
        VisualMotion.requireEdt();
        motion.finish();
        int from = bar.getValue(), to = Math.max(bar.getMinimum(), Math.min(bar.getMaximum(), target));
        motion.play(t -> bar.setValue((int) Math.round(from + (to - (double) from) * t)));
    }
    public static void number(VisualMotion motion, JLabel label, long from, long to) {
        VisualMotion.requireEdt();
        motion.play(t -> label.setText(Long.toString(t == 1 ? to : t == 0 ? from :
            Math.round(from * (1 - t) + to * t))));
    }
}

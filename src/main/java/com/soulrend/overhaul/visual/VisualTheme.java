package com.soulrend.overhaul.visual;

import java.awt.Color;
import java.awt.Font;
import java.util.Objects;

/** Immutable visual tokens. The host supplies RuneLite fonts on the EDT. */
public enum VisualTheme {
    OBSIDIAN(0x16171C, 0x202127, 0x292B33, 0x3B3D46, 0xD4AF69, 0xAA92DA),
    CLASSIC(0x211C16, 0x2C251D, 0x372E23, 0x66553D, 0xE2BC73, 0xC5ACDA),
    BLOODREND(0x21171B, 0x302127, 0x3C2931, 0x6B4752, 0xE0B477, 0xE5A0AD),
    SHADOW(0x16151E, 0x22202D, 0x302C3D, 0x514961, 0xD4AF69, 0xBBA4EE);

    public static final int XS = 4, SM = 8, MD = 12, LG = 16, RADIUS = 8;
    public final Color background, surface, raised, border, gold, purple;
    public final Color text = new Color(0xF1EEE8), muted = new Color(0xB4B1BC),
        success = new Color(0x82C89A), warning = new Color(0xE9B96B), error = new Color(0xF29A9A);
    public final Color shadow = new Color(0, 0, 0, 65);

    /** Shown in the theme pickers; stored by constant name. */
    @Override public String toString() { return name().charAt(0) + name().substring(1).toLowerCase(java.util.Locale.ROOT); }

    VisualTheme(int background, int surface, int raised, int border, int gold, int purple) {
        this.background = new Color(background);
        this.surface = new Color(surface);
        this.raised = new Color(raised);
        this.border = new Color(border);
        this.gold = new Color(gold);
        this.purple = new Color(purple);
    }

    public static final class Fonts {
        public final Font regular, small, bold;
        public Fonts(Font regular, Font small, Font bold) {
            this.regular = Objects.requireNonNull(regular);
            this.small = Objects.requireNonNull(small);
            this.bold = Objects.requireNonNull(bold);
        }
        public Font forText(Font font, String text) {
            return font.canDisplayUpTo(text) < 0 ? font :
                new Font(Font.DIALOG, font.getStyle(), font.getSize());
        }
    }

    public static double contrast(Color a, Color b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }
    private static double luminance(Color c) {
        return .2126 * linear(c.getRed()) + .7152 * linear(c.getGreen()) + .0722 * linear(c.getBlue());
    }
    private static double linear(int value) {
        double s = value / 255.0;
        return s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4);
    }
}

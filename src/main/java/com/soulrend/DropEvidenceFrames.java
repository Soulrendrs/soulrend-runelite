package com.soulrend;

import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/** Compose only independently privacy-redacted frames; labels never obscure gameplay. */
final class DropEvidenceFrames {
    private DropEvidenceFrames() {}

    static BufferedImage combine(BufferedImage first, BufferedImage second) {
        if (second == null) return first;
        int gutter = 6, label = 23;
        int w1 = Math.min(first.getWidth(), 957), w2 = Math.min(second.getWidth(), 957);
        int h1 = Math.max(1, (int) Math.round(first.getHeight() * (w1 / (double) first.getWidth())));
        int h2 = Math.max(1, (int) Math.round(second.getHeight() * (w2 / (double) second.getWidth())));
        // Avoid extreme portrait or malformed frames expanding the output.
        if (Math.max(h1, h2) > 1250) return first;
        var output = new BufferedImage(w1 + gutter + w2, label + Math.max(h1, h2), BufferedImage.TYPE_INT_RGB);
        var g = output.createGraphics();
        try {
            g.setColor(new Color(0x18121f));
            g.fillRect(0, 0, output.getWidth(), output.getHeight());
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(first, 0, label, w1, h1, null);
            g.drawImage(second, w1 + gutter, label, w2, h2, null);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
            g.setColor(Color.WHITE);
            g.drawString("Initial drop", 8, 16);
            g.drawString("Later frame", w1 + gutter + 8, 16);
        } finally {
            g.dispose();
        }
        return output;
    }
}

package com.soulrend;

import org.junit.Test;
import static org.junit.Assert.*;
import java.awt.Color;
import java.awt.image.BufferedImage;

public class DropEvidenceFramesTest {
    @Test public void twoFramesStaySeparateAndDoNotCoverGameplay() {
        var a = new BufferedImage(100, 50, BufferedImage.TYPE_INT_RGB);
        var b = new BufferedImage(80, 60, BufferedImage.TYPE_INT_RGB);
        a.setRGB(1, 1, Color.RED.getRGB());
        b.setRGB(1, 1, Color.BLUE.getRGB());
        var combined = DropEvidenceFrames.combine(a, b);
        assertEquals(186, combined.getWidth());
        assertEquals(83, combined.getHeight());
        assertEquals(Color.RED.getRGB(), combined.getRGB(1, 24));
        assertEquals(Color.BLUE.getRGB(), combined.getRGB(107, 24));
        assertSame(a, DropEvidenceFrames.combine(a, null));
    }
}

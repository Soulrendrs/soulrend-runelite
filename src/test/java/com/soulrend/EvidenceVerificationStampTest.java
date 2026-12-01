package com.soulrend;
import org.junit.Test;
import static org.junit.Assert.*;
import java.awt.image.BufferedImage;
public class EvidenceVerificationStampTest {
    @Test public void utcAndCodewordAreAppendedWithoutCoveringFrame() {
        var frame = new BufferedImage(765, 503, BufferedImage.TYPE_INT_RGB);
        frame.setRGB(12, 12, 0xff123456);
        String text = EvidenceCaptureCard.verificationText(1704067200000L, "VERIFY", 42);
        assertEquals("Event #42  |  2024-01-01 00:00:00 UTC  |  Codeword: VERIFY", text);
        var stamped = EvidenceCaptureCard.stamp(frame, 1704067200000L, "VERIFY", 42);
        assertEquals(frame.getWidth(), stamped.getWidth());
        assertTrue(stamped.getHeight() > frame.getHeight());
        assertEquals(frame.getRGB(12, 12), stamped.getRGB(12, 12));
    }
}

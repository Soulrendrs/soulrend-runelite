package com.soulrend;

import java.awt.Color;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class HuntSpotCameraTest {
	private static final Rectangle VIEW = new Rectangle(0, 0, 1000, 800);

	@Test public void theSquareKeepsOutOfTheInterface() {
		Rectangle chat = new Rectangle(0, 600, 520, 200), map = new Rectangle(780, 0, 220, 200);
		Rectangle square = HuntSpotCamera.around(500, 400, VIEW, List.of(chat, map, new Rectangle(0, 0, 1000, 800)));
		assertEquals(new Rectangle(300, 200, 400, 400), square);
		assertFalse(square.intersects(chat));
		assertFalse(square.intersects(map));
	}

	@Test public void aCharacterNearTheEdgeNeedsAnotherCameraAngle() {
		assertNull(HuntSpotCamera.around(30, 400, VIEW, List.of()));
		assertNull(HuntSpotCamera.around(100, 700, VIEW, List.of(new Rectangle(0, 600, 520, 200))));
	}

	@Test public void aStretchedFrameIsCutAtTheSamePlace() {
		var frame = new BufferedImage(2000, 1600, BufferedImage.TYPE_INT_RGB);
		for (int x = 600; x < 1400; x++) for (int y = 400; y < 1200; y++) frame.setRGB(x, y, Color.GREEN.getRGB());
		var cut = HuntSpotCamera.cut(frame, new Rectangle(300, 200, 400, 400), 1000, 800);
		assertEquals(HuntSpotCamera.SIZE, cut.getWidth());
		for (int at : new int[]{2, 240, 477}) assertEquals(Color.GREEN.getRGB(), cut.getRGB(at, at));
	}

	@Test public void theFirstPartIsTheMiddle() {
		assertEquals(67, HuntSpot.first(new BufferedImage(480, 480, BufferedImage.TYPE_INT_RGB)).getWidth());
	}
}

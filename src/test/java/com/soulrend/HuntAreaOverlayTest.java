package com.soulrend;

import com.google.gson.Gson;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;

public class HuntAreaOverlayTest {
	/** The corner of the loaded part of the world. The area is Varrock Square. */
	static final int BASE_X = 3160, BASE_Y = 3376, WIDTH = 900, HEIGHT = 600;
	private static final String AREA = "{\"min_x\":3196,\"min_y\":3407,\"max_x\":3225,\"max_y\":3444}";

	@SuppressWarnings("unchecked")
	private static <T> T fake(Class<T> type, Map<String, Object> answers) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
			if (answers.containsKey(method.getName())) return answers.get(method.getName());
			Class<?> result = method.getReturnType();
			return result == int.class ? 0 : result == boolean.class ? false : result == double.class ? 0d : result == float.class ? 0f : null;
		});
	}

	/** A camera south of the player that looks down at them over flat ground. */
	static Client client(int x, int y, boolean instance) {
		var view = fake(WorldView.class, Map.of("getBaseX", BASE_X, "getBaseY", BASE_Y, "isInstance", instance, "getSizeX", 104, "getSizeY", 104,
			"getId", WorldView.TOPLEVEL, "getTileSettings", new byte[4][104][104], "getTileHeights", new int[4][105][105]));
		var at = new LocalPoint((x - BASE_X) * 128 + 64, (y - BASE_Y) * 128 + 64, WorldView.TOPLEVEL);
		var me = fake(Player.class, Map.of("getLocalLocation", at, "getWorldView", view));
		return fake(Client.class, Map.ofEntries(Map.entry("getTopLevelWorldView", view), Map.entry("getWorldView", view), Map.entry("getLocalPlayer", me),
			Map.entry("getCameraX", at.getX()), Map.entry("getCameraY", at.getY() - 1800), Map.entry("getCameraZ", -1500),
			Map.entry("getCameraPitch", 1550), Map.entry("getCameraYaw", 0), Map.entry("getScale", 600),
			Map.entry("getViewportWidth", WIDTH), Map.entry("getViewportHeight", HEIGHT)));
	}

	static HuntRound round(String phase, String area, String next) throws Exception {
		return HuntRound.parse(new Gson(), "{\"token\":\"1\",\"server_time_epoch\":1000,\"event\":{\"key\":\"prop_hunt:4\",\"type\":\"prop_hunt\",\"name\":\"Crates\"},"
			+ "\"round\":{\"id\":7,\"number\":1,\"phase\":\"" + phase + "\",\"area_name\":\"Varrock Square\",\"area\":" + area + ",\"next_area\":" + next + "},"
			+ "\"me\":{\"id\":1,\"role\":\"seeker\",\"can_seek\":true},\"players\":[],\"hints\":[]}", 0);
	}

	static BufferedImage paint(Client client, HuntRound round) {
		var image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		new HuntAreaOverlay(client, () -> round, false).render(g);
		g.dispose();
		return image;
	}

	/** The colour of the strongest pixel, or null when nothing was drawn. */
	private static Color drawn(BufferedImage image) {
		int best = 0;
		for (int pixel : image.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH)) if (pixel >>> 24 > best >>> 24) best = pixel;
		return best == 0 ? null : new Color(best);
	}

	@Test public void theBorderIsGoldInsideAndRedAtTheEdgeAndOutside() throws Exception {
		var round = round("seeking", AREA, "null");
		Color inside = drawn(paint(client(3210, 3436, false), round)), edge = drawn(paint(client(3210, 3443, false), round)),
			outside = drawn(paint(client(3210, 3402, false), round));
		assertTrue(inside + "", inside.getGreen() > 150);
		assertTrue(edge + "", edge.getGreen() < 130);
		assertTrue(outside + "", outside.getGreen() < 130);
	}

	@Test public void theWallStandsOnTheOuterEdgeOfTheLastTileInside() throws Exception {
		var client = client(3210, 3436, false);
		var image = paint(client, round("seeking", AREA, "null"));
		var foot = Perspective.localToCanvas(client, new LocalPoint((3210 - BASE_X) * 128, (3445 - BASE_Y) * 128, WorldView.TOPLEVEL), 0);
		assertTrue(image.getRGB(foot.getX(), foot.getY()) >>> 24 > 150);
		assertEquals(0, image.getRGB(foot.getX(), foot.getY() + 12) >>> 24);
	}

	@Test public void nothingIsDrawnWithoutAnAreaInAnInstanceOrFarAway() throws Exception {
		assertNull(drawn(paint(client(3210, 3436, false), round("seeking", "null", "null"))));
		assertNull(drawn(paint(client(3210, 3436, true), round("seeking", AREA, "null"))));
		assertNull(drawn(paint(client(3262, 3436, false), round("seeking", AREA, "null"))));
		assertNull(drawn(paint(client(3210, 3436, false), null)));
	}

	@Test public void theBreakShowsTheNextArea() throws Exception {
		assertNull(drawn(paint(client(3210, 3436, false), round("finished", AREA, "null"))));
		assertNotNull(drawn(paint(client(3210, 3436, false), round("finished", "null", AREA))));
	}

	@Test public void aRegionOfTwoBoxesHasNoBorderWhereTheyOverlap() throws Exception {
		// The square, and a second box that goes on to the north.
		String region = "{\"min_x\":3196,\"min_y\":3407,\"max_x\":3225,\"max_y\":3500,\"parts\":[" + AREA
			+ ",{\"min_x\":3196,\"min_y\":3430,\"max_x\":3225,\"max_y\":3500}]}";
		var round = round("seeking", region, "null");
		var area = round.round.area;
		assertEquals(7, area.inside(3210, 3437));
		assertTrue(area.contains(new WorldPoint(3210, 3480, 0)));
		assertFalse(area.contains(new WorldPoint(3190, 3437, 0)));
		// The north side of the square is drawn for the square alone, not for the region.
		var client = client(3210, 3436, false);
		var foot = Perspective.localToCanvas(client, new LocalPoint((3210 - BASE_X) * 128, (3445 - BASE_Y) * 128, WorldView.TOPLEVEL), 0);
		assertEquals(0, paint(client, round).getRGB(foot.getX(), foot.getY()) >>> 24);
		assertNotNull(drawn(paint(client, round)));
	}

	@Test public void distanceToTheEdge() throws Exception {
		var area = round("seeking", AREA, "null").round.area;
		assertEquals(0, area.inside(3196, 3420));
		assertEquals(-1, area.inside(3226, 3420));
		assertEquals(2, area.inside(3210, 3442));
		assertTrue(area.contains(new WorldPoint(3225, 3444, 0)));
		assertFalse(area.contains(new WorldPoint(3225, 3445, 0)));
	}
}

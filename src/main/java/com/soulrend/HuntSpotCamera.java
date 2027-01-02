package com.soulrend;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Renderable;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;

/**
 * Takes the picture of a hider's own spot, only after they press the button. It is a square around their character
 * without chat, minimap and side panel. Players and the border are left out of that one frame: seekers start with the
 * very middle, and a cape says nothing about the place.
 */
final class HuntSpotCamera implements HuntSpot.Camera {
	static final int SIZE = 480;
	/** Smaller than this around the character, and nobody can see what it is. */
	private static final int SMALLEST_HALF = 70;
	private static final long FRAME_NANOS = 1_000_000_000L;
	static final String MOVE_CAMERA = "Turn the camera so your character is in the middle of the screen, then try again.";

	private final Client client;
	private final Consumer<Runnable> clientThread;
	private final Consumer<Consumer<BufferedImage>> frames;
	/** Until when no player is drawn. Client thread. */
	private long emptyUntil;

	HuntSpotCamera(Client client, Consumer<Runnable> clientThread, Consumer<Consumer<BufferedImage>> frames) {
		this.client = client;
		this.clientThread = clientThread;
		this.frames = frames;
	}

	boolean draw(Renderable renderable) {
		return !(renderable instanceof Player) || !busy();
	}

	/** A picture is being taken right now. */
	boolean busy() {
		if (emptyUntil != 0 && System.nanoTime() - emptyUntil > 0) emptyUntil = 0;
		return emptyUntil != 0;
	}

	@Override public void take(BiConsumer<BufferedImage, String> done) {
		clientThread.accept(() -> {
			var size = client.getRealDimensions();
			Rectangle square = size == null ? null : square();
			if (square == null) {
				done.accept(null, MOVE_CAMERA);
				return;
			}
			photograph(square, size, done);
		});
	}

	void photograph(Rectangle square, Dimension size, BiConsumer<BufferedImage, String> done) {
		emptyUntil = System.nanoTime() + FRAME_NANOS;
		frames.accept(image -> {
			BufferedImage cut = cut(image, square, size.width, size.height);
			clientThread.accept(() -> {
				emptyUntil = 0;
				done.accept(cut, "");
			});
		});
	}

	private Rectangle square() {
		Player me = client.getLocalPlayer();
		if (me == null || me.getLocalLocation() == null) return null;
		Point middle = Perspective.localToCanvas(client, me.getLocalLocation(), client.getTopLevelWorldView().getPlane(), me.getLogicalHeight() / 2);
		if (middle == null) return null;
		var covered = new ArrayList<Rectangle>();
		for (int id : interfaces(client.getTopLevelInterfaceId())) {
			Widget widget = client.getWidget(id);
			if (widget != null && !widget.isHidden()) covered.add(widget.getBounds());
		}
		return around(middle.getX(), middle.getY(), new Rectangle(client.getViewportXOffset(), client.getViewportYOffset(),
			client.getViewportWidth(), client.getViewportHeight()), covered);
	}

	/** Chat, minimap and side panel of the way the player set up the screen. */
	private static int[] interfaces(int layout) {
		switch (layout) {
			case InterfaceID.TOPLEVEL_OSRS_STRETCH:
				return new int[]{InterfaceID.ToplevelOsrsStretch.CHAT_CONTAINER, InterfaceID.ToplevelOsrsStretch.MAP_CONTAINER,
					InterfaceID.ToplevelOsrsStretch.SIDE_CONTAINER, InterfaceID.ToplevelOsrsStretch.SIDE_MENU};
			case InterfaceID.TOPLEVEL_PRE_EOC:
				return new int[]{InterfaceID.ToplevelPreEoc.CHAT_CONTAINER, InterfaceID.ToplevelPreEoc.MAP_CONTAINER,
					InterfaceID.ToplevelPreEoc.SIDE_STATIC_LAYER, InterfaceID.ToplevelPreEoc.SIDE_MOVABLE_LAYER};
			default:
				return new int[0];  // Fixed size: everything lies outside the viewport.
		}
	}

	/** The largest square with this middle that stays in the view and touches nothing in front of it, or null. */
	static Rectangle around(int x, int y, Rectangle view, List<Rectangle> covered) {
		int half = Math.min(Math.min(x - view.x, view.x + view.width - x), Math.min(y - view.y, view.y + view.height - y));
		for (Rectangle other : covered) {
			// A layer over the whole screen is not an interface that hides the game.
			if (other == null || other.isEmpty() || other.contains(x, y) && other.width * 2 > view.width && other.height * 2 > view.height) continue;
			int beside = Math.max(other.x - x, x - other.x - other.width), above = Math.max(other.y - y, y - other.y - other.height);
			half = Math.min(half, Math.max(beside, above));
		}
		return half < SMALLEST_HALF ? null : new Rectangle(x - half, y - half, 2 * half, 2 * half);
	}

	/** The frame can be larger than the game's own size: stretched mode, or a high-resolution screen. */
	static BufferedImage cut(BufferedImage frame, Rectangle square, int width, int height) {
		double across = frame.getWidth() / (double) width, down = frame.getHeight() / (double) height;
		int size = Math.min(SIZE, (int) (square.width * Math.min(across, down)));
		var cut = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = cut.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.drawImage(frame, 0, 0, size, size, (int) (square.x * across), (int) (square.y * down),
				(int) ((square.x + square.width) * across), (int) ((square.y + square.height) * down), null);
		} finally {
			graphics.dispose();
		}
		return cut;
	}
}

package com.soulrend;

import java.awt.Shape;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Renderable;
import net.runelite.api.RuneLiteObject;
import net.runelite.api.SpritePixels;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.VarbitID;

/**
 * Draws hiders as props and turns a seeker's right-click into a guess. Everything here is local:
 * a prop is drawn where this client already sees the player, and no position leaves the client.
 *
 * <p>The approach (hide the player, draw a RuneLiteObject on the same spot, blank the minimap dots
 * and pick by the model's outline) is adapted from the Prop Hunt plugin by IdylRS and willrobaggins,
 * BSD-2-Clause. See META-INF/LICENSE-PropHunt.txt.</p>
 *
 * <p>All methods run on the client thread.</p>
 */
final class PropDisguises {
	/** Dot sprites for other players: player, friend, team, friends chat, clan. */
	private static final int[] PLAYER_DOTS = {2, 3, 4, 5, 6};

	private final Client client;
	private final Map<String, Shown> shown = new HashMap<>();
	private final Map<String, Model> models = new HashMap<>();
	/** Gets the hider's name, or null for a wrong guess. */
	private final Consumer<String> onGuess;
	private PropRound round = PropRound.NONE;
	private boolean running;
	private SpritePixels[] savedDots;

	private static final class Shown {
		final PropRound.Disguise disguise;
		final RuneLiteObject object;
		final String name;

		Shown(PropRound.Disguise disguise, RuneLiteObject object, String name) {
			this.disguise = disguise;
			this.object = object;
			this.name = name;
		}
	}

	PropDisguises(Client client, Consumer<String> onGuess) {
		this.client = client;
		this.onGuess = onGuess;
	}

	void setRound(PropRound next) {
		round = next;
		running = next.seeking || !next.empty();
		if (!running) clear();
	}

	void stop() {
		setRound(PropRound.NONE);
		models.clear();
	}

	/** Never hide a player anywhere they could fight someone. */
	private boolean safe() {
		return client.getGameState() == GameState.LOGGED_IN
			&& !WorldType.isPvpWorld(client.getWorldType())
			&& client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) == 0;
	}

	void clientTick() {
		if (!running) return;
		if (!safe()) {
			clear();
			return;
		}
		if (round.seeking) hideDots();
		else restoreDots();
		Set<String> present = new HashSet<>();
		for (Player player : client.getTopLevelWorldView().players()) {
			if (player == null) continue;
			var disguise = round.of(player.getName());
			if (disguise == null) continue;
			String key = Rsn.normalize(player.getName());
			Shown current = shown.get(key);
			if (current == null || current.disguise.prop != disguise.prop
				|| current.disguise.turns != disguise.turns) {
				Model model = model(disguise.prop);
				if (model == null) continue;
				if (current != null) current.object.setActive(false);
				RuneLiteObject object = client.createRuneLiteObject();
				object.setModel(model);
				object.setOrientation(disguise.orientation());
				current = new Shown(disguise, object, player.getName());
				shown.put(key, current);
			}
			current.object.setLocation(player.getLocalLocation(), player.getWorldLocation().getPlane());
			if (!current.object.isActive()) current.object.setActive(true);
			present.add(key);
		}
		shown.entrySet().removeIf(entry -> {
			if (present.contains(entry.getKey())) return false;
			entry.getValue().object.setActive(false);
			return true;
		});
	}

	/** A player is hidden only while their prop is really on screen. */
	boolean draw(Renderable renderable, boolean drawingUi) {
		return shown.isEmpty() || !(renderable instanceof Player)
			|| !shown.containsKey(Rsn.normalize(((Player) renderable).getName()));
	}

	/** Keep "Walk here" as the left click, so hovering a prop doesn't show a player's name. */
	void menuEntryAdded(MenuEntry entry) {
		if (round.seeking && entry.getPlayer() != null
			&& shown.containsKey(Rsn.normalize(entry.getPlayer().getName()))) entry.setDeprioritized(true);
	}

	/**
	 * Every right-click on the world is a guess while seeking. The menu names any player under the
	 * mouse, so a free right-click would give hiders away.
	 */
	void menuOpened(MenuEntry[] entries) {
		if (!running || !round.seeking || !safe()) return;
		boolean world = Arrays.stream(entries).anyMatch(entry -> entry.getType() == MenuAction.WALK);
		if (!world) return;
		for (MenuEntry entry : entries) {
			Shown hit = entry.getPlayer() == null ? null : shown.get(Rsn.normalize(entry.getPlayer().getName()));
			if (hit != null) {
				onGuess.accept(hit.name);
				return;
			}
		}
		onGuess.accept(under(client.getMouseCanvasPosition()));
	}

	/** The nearest prop whose outline holds this point, or null. */
	private String under(Point mouse) {
		String best = null;
		long bestDistance = Long.MAX_VALUE;
		for (Shown entry : shown.values()) {
			RuneLiteObject object = entry.object;
			Shape outline = Perspective.getClickbox(client, client.getTopLevelWorldView(), object.getModel(),
				object.getOrientation(), object.getX(), object.getY(), object.getZ());
			if (outline == null || !outline.contains(mouse.getX(), mouse.getY())) continue;
			long dx = object.getX() - client.getCameraX(), dy = object.getY() - client.getCameraY();
			long distance = dx * dx + dy * dy;
			if (distance < bestDistance) {
				best = entry.name;
				bestDistance = distance;
			}
		}
		return best;
	}

	private Model model(PropCatalog.Prop prop) {
		Model known = models.get(prop.key);
		if (known != null) return known;
		// Null until the game has fetched the model; the next tick asks again.
		ModelData data = client.loadModelData(prop.model);
		if (data == null) return null;
		data = data.shallowCopy();
		if (prop.find.length > 0) {
			data.cloneColors();
			for (int i = 0; i < prop.find.length; i++) data.recolor(prop.find[i], prop.replace[i]);
		}
		if (prop.scaleX != 128 || prop.scaleHeight != 128 || prop.scaleZ != 128) {
			data.cloneVertices();
			data.scale(prop.scaleX, prop.scaleHeight, prop.scaleZ);
		}
		Model model = data.light(ModelData.DEFAULT_AMBIENT + prop.ambient, ModelData.DEFAULT_CONTRAST + prop.contrast,
			ModelData.DEFAULT_X, ModelData.DEFAULT_Y, ModelData.DEFAULT_Z);
		models.put(prop.key, model);
		return model;
	}

	private void clear() {
		shown.values().forEach(entry -> entry.object.setActive(false));
		shown.clear();
		restoreDots();
	}

	private void hideDots() {
		SpritePixels[] dots = client.getMapDots();
		if (dots == null || savedDots != null) return;
		savedDots = dots.clone();
		for (int dot : PLAYER_DOTS) {
			if (dot < dots.length) dots[dot] = client.createSpritePixels(new int[0], 0, 0);
		}
	}

	private void restoreDots() {
		SpritePixels[] dots = client.getMapDots();
		if (savedDots == null || dots == null) return;
		System.arraycopy(savedDots, 0, dots, 0, Math.min(savedDots.length, dots.length));
		savedDots = null;
	}
}

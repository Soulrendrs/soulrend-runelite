package com.soulrend;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.soulrend.overhaul.visual.VisualComponents;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.swing.Box;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import net.runelite.api.Client;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.Renderable;

/** Prop Hunt: hiders look like objects, and every right-click a seeker makes on the world is a guess. */
final class PropHuntGame implements HuntGame {
	private final Client client;
	private final Reports reports;
	private final Consumer<Runnable> clientThread;
	private final PropDisguises props;
	/** RuneLite draws names over other players, also over a prop. */
	private final BooleanSupplier namesShown;
	private volatile HuntRound round;
	/** The last wrong guess: clicking on in the same spot is still that guess. */
	private Point missedAt;
	private int missedCycle;

	PropHuntGame(Client client, Reports reports, Consumer<Runnable> clientThread, BooleanSupplier namesShown) {
		this.client = client;
		this.reports = reports;
		this.clientThread = clientThread;
		this.namesShown = namesShown;
		props = new PropDisguises(client, this::guessed);
	}

	@Override public String type() { return "prop_hunt"; }

	@Override public void roundChanged(HuntRound next) {
		HuntRound before = round;
		round = next;
		if (next == null || before == null || before.round.id != next.round.id) missedAt = null;
		if (next == null) props.stop();
		else props.setRound(disguises(next));
	}

	@Override public void clientTick() { props.clientTick(); }
	@Override public boolean draw(Renderable renderable, boolean drawingUi) { return props.draw(renderable, drawingUi); }

	@Override public void menuOpened(MenuEntry[] entries) {
		// Someone who hopped away for a moment is not guessing.
		if (round.round.world == null || round.round.world == client.getWorld()) props.menuOpened(entries);
	}

	private void guessed(String name) {
		if (!round.mayFind()) return;
		if (name == null) {
			if (!sameMiss()) reports.reportMiss();
			return;
		}
		// A prop this player already reported costs nothing.
		HuntRound.Player hider = round.target(name);
		if (hider != null) reports.reportFind(hider.id);
	}

	/** Within a hand's shake and two seconds of the last click. Any other spot is a new guess, however fast. */
	private boolean sameMiss() {
		Point mouse = client.getMouseCanvasPosition();
		int cycle = client.getGameCycle();
		boolean same = missedAt != null && cycle - missedCycle <= 100
			&& Math.abs(mouse.getX() - missedAt.getX()) <= 6 && Math.abs(mouse.getY() - missedAt.getY()) <= 6;
		if (!same) missedAt = mouse;
		missedCycle = cycle;
		return same;
	}

	static PropRound disguises(HuntRound round) {
		if (!round.hiding() && !round.seeking()) return PropRound.NONE;
		var hiders = new HashMap<String, PropRound.Disguise>();
		for (HuntRound.Player player : round.players) {
			// With "everyone who finds a hider scores", a found hider stays a prop for who still looks.
			if (!"hider".equals(player.role) || player.found && !player.can_claim) continue;
			PropRound.Disguise disguise = disguise(player.state());
			if (disguise != null) hiders.put(player.name, disguise);
		}
		return new PropRound(round.seeking() && seeks(round), hiders);
	}

	/** Null when the website hides it. A prop this plugin version doesn't have yet becomes the first one, never a visible hider. */
	private static PropRound.Disguise disguise(JsonObject state) {
		if (state == null || !(state.get("prop") instanceof JsonPrimitive)) return null;
		PropCatalog.Prop prop = PropCatalog.find(state.get("prop").getAsString());
		if (prop == null) prop = PropCatalog.ALL.get(0);
		int turns = state.get("turns") instanceof JsonPrimitive && state.getAsJsonPrimitive("turns").isNumber()
			? state.get("turns").getAsInt() : 0;
		return new PropRound.Disguise(prop, turns);
	}

	/** This hider's own disguise. The website gives everyone one, also before they choose. */
	private static PropRound.Disguise own(HuntRound round) {
		if (round == null || round.me == null) return null;
		for (HuntRound.Player player : round.players) if (player.id == round.me.id) return disguise(player.state());
		return null;
	}

	@Override public String tip(boolean hider) {
		return hider ? "Pick your disguise in the side panel, then stand still." : "Every right-click on the world is a guess.";
	}

	/**
	 * Other plugins draw what they like, and RuneLite's rules don't let a plugin touch that or another plugin's
	 * settings. So a seeker is asked to switch it off. It never depends on who is near: that would be a hint.
	 */
	@Override public String warning(HuntRound round) {
		return seeks(round) && (round.hiding() || round.seeking()) && namesShown.getAsBoolean()
			? "Turn off Player Indicators: it shows names on props" : "";
	}

	private static boolean seeks(HuntRound round) {
		return round.me != null && (!round.hider() || round.me.can_seek);
	}

	@Override public Icon picture(HuntRound round) {
		PropRound.Disguise now = round.hider() && !round.out() ? own(round) : null;
		return now == null ? null : now.prop.picture();
	}

	@Override public JComponent panel(VisualComponents visuals) {
		PropRound.Disguise now = own(round);
		PropCatalog.Prop[] chosen = {now == null ? null : now.prop};
		int[] turns = {now == null ? 0 : now.turns};
		JPanel rows = visuals.stack();
		rows.setOpaque(false);
		JLabel title = visuals.heading("");
		title.setIconTextGap(8);
		Runnable show = () -> {
			title.setText(chosen[0] == null ? "Pick your disguise" : "You are: " + chosen[0].name);
			title.setIcon(chosen[0] == null ? null : small(chosen[0].picture(), 44));
		};
		show.run();
		rows.add(title);
		rows.add(Box.createVerticalStrut(6));
		Runnable send = () -> {
			if (chosen[0] == null) return;
			Map<String, Object> state = Map.of("prop", chosen[0].key, "turns", turns[0]);
			clientThread.accept(() -> reports.setState(state));
		};
		rows.add(visuals.wideButton("Turn a quarter", () -> {
			turns[0] = (turns[0] + 1) % 4;
			send.run();
		}));
		rows.add(Box.createVerticalStrut(6));
		var buttons = new HashMap<PropCatalog.Prop, JButton>();
		for (var group : PropCatalog.GROUPS.entrySet()) {
			rows.add(visuals.heading(group.getValue()));
			rows.add(Box.createVerticalStrut(3));
			var grid = new JPanel(new GridLayout(0, 4, 3, 3)) {
				@Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
			};
			grid.setOpaque(false);
			grid.setAlignmentX(JComponent.LEFT_ALIGNMENT);
			for (PropCatalog.Prop prop : PropCatalog.ALL) {
				if (!prop.group.equals(group.getKey())) continue;
				JButton button = visuals.iconButton(small(prop.picture(), 30), prop.name, () -> {
					if (buttons.containsKey(chosen[0])) buttons.get(chosen[0]).setSelected(false);
					chosen[0] = prop;
					buttons.get(prop).setSelected(true);
					show.run();
					send.run();
				});
				button.setMargin(new java.awt.Insets(0, 0, 0, 0));
				button.setPreferredSize(new Dimension(30, 40));
				button.setSelected(prop == chosen[0]);
				buttons.put(prop, button);
				grid.add(button);
			}
			rows.add(grid);
			rows.add(Box.createVerticalStrut(6));
		}
		return rows;
	}

	/** A picture at about half its size, so it stays sharp on a scaled screen, with a soft light behind it: some props are as dark as the panel. */
	private static Icon small(Icon picture, int size) {
		return new Icon() {
			@Override public int getIconWidth() { return size; }
			@Override public int getIconHeight() { return size; }
			@Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
				var g = (Graphics2D) graphics.create();
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
				g.translate(x, y);
				g.setPaint(new RadialGradientPaint(size / 2f, size / 2f, size / 2f, new float[]{0, 1},
					new Color[]{new Color(255, 255, 255, 80), new Color(255, 255, 255, 0)}));
				g.fillRect(0, 0, size, size);
				g.scale(size / (double) picture.getIconWidth(), size / (double) picture.getIconHeight());
				picture.paintIcon(component, g, 0, 0);
				g.dispose();
			}
		};
	}
}

package com.soulrend;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.soulrend.overhaul.visual.VisualComponents;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import net.runelite.api.Client;
import net.runelite.api.MenuEntry;
import net.runelite.api.Renderable;

/** Prop Hunt: hiders look like objects, and every right-click a seeker makes on the world is a guess. */
final class PropHuntGame implements HuntGame {
	private final Client client;
	private final Reports reports;
	private final Consumer<Runnable> clientThread;
	private final PropDisguises props;
	private volatile HuntRound round;

	PropHuntGame(Client client, Reports reports, Consumer<Runnable> clientThread) {
		this.client = client;
		this.reports = reports;
		this.clientThread = clientThread;
		props = new PropDisguises(client, this::guessed);
	}

	@Override public String type() { return "prop_hunt"; }

	@Override public void roundChanged(HuntRound next) {
		round = next;
		if (next == null) props.stop();
		else props.setRound(disguises(next));
	}

	@Override public void clientTick() { props.clientTick(); }
	@Override public void menuEntryAdded(MenuEntry entry) { props.menuEntryAdded(entry); }
	@Override public boolean draw(Renderable renderable, boolean drawingUi) { return props.draw(renderable, drawingUi); }

	@Override public void menuOpened(MenuEntry[] entries) {
		// Someone who hopped away for a moment is not guessing.
		if (round.round.world == null || round.round.world == client.getWorld()) props.menuOpened(entries);
	}

	private void guessed(String name) {
		if (!round.mayFind()) return;
		if (name == null) {
			reports.reportMiss();
			return;
		}
		// A prop this player already reported costs nothing.
		HuntRound.Player hider = round.target(name);
		if (hider != null) reports.reportFind(hider.id);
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
		return new PropRound(round.seeking() && round.me != null && (!round.hider() || round.me.can_seek), hiders);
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

	@Override public JComponent panel(VisualComponents visuals) {
		PropRound.Disguise now = own(round);
		var choices = new JComboBox<>(PropCatalog.ALL.toArray(new PropCatalog.Prop[0]));
		choices.setSelectedItem(now == null ? null : now.prop);
		choices.getAccessibleContext().setAccessibleName("Your disguise");
		SoulrendSidebarPanel.styleCombo(choices);
		int[] turns = {now == null ? 0 : now.turns};
		Runnable choose = () -> {
			var prop = (PropCatalog.Prop) choices.getSelectedItem();
			if (prop == null) return;
			Map<String, Object> state = Map.of("prop", prop.key, "turns", turns[0]);
			clientThread.accept(() -> reports.setState(state));
		};
		choices.addActionListener(event -> choose.run());
		JPanel rows = visuals.stack();
		rows.setOpaque(false);
		rows.add(visuals.heading("Your disguise"));
		choices.setAlignmentX(JComponent.LEFT_ALIGNMENT);
		rows.add(choices);
		rows.add(visuals.wideButton("Turn a quarter", () -> {
			turns[0] = (turns[0] + 1) % 4;
			choose.run();
		}));
		return rows;
	}
}

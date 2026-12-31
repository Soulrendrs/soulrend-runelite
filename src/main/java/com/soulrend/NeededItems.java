package com.soulrend;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

/**
 * A gold glow on items that still count for an open tile, on the ground and in the inventory. The items come
 * from the player's own boards on the website. The ground stays unmarked while bingo screenshots are sent:
 * the drop then counts without help, and the mark would only be in the way. It never shows in the
 * Wilderness or on a PvP world, and never on something that only another player can take. The chat line comes
 * from the loot of the player's own kills, never from what lies on the ground.
 */
class NeededItems {
	private static final Color GOLD = new Color(255, 215, 110);
	static final long TELL_GAP_MS = 5000;
	static final String LABEL = "Needed for your bingo";

	private final Client client;
	private final SoulrendConfig config;
	private final ItemManager items;
	private final Supplier<Map<Integer, String>> needed;
	/** Gets the names of the items from one kill. */
	private final Consumer<String> dropped;
	private long toldAt;
	/** Everything on the ground that this player may take, by its ordinary (not noted) item id. */
	private final Map<TileItem, Tile> ground = new HashMap<>();
	final Overlay onGround = new OnGround();
	final WidgetItemOverlay inBag = new InBag();

	NeededItems(Client client, SoulrendConfig config, ItemManager items, Supplier<Map<Integer, String>> needed, Consumer<String> dropped) {
		this.client = client;
		this.config = config;
		this.items = items;
		this.needed = needed;
		this.dropped = dropped;
	}

	void spawned(Tile tile, TileItem item) {
		if (item.getOwnership() == TileItem.OWNERSHIP_OTHER) return;
		ground.put(item, tile);
	}

	/** The loot of one of the player's own kills. */
	void looted(Collection<ItemStack> loot) {
		if (loot == null || !on()) return;
		var names = new LinkedHashSet<String>();
		for (var item : loot) if (isNeeded(item.getId())) names.add(name(item.getId()));
		long now = System.currentTimeMillis();
		if (names.isEmpty() || now - toldAt < TELL_GAP_MS) return;
		toldAt = now;
		dropped.accept(String.join(", ", names));
	}

	String name(int itemId) { return items.getItemComposition(itemId).getName(); }

	void despawned(TileItem item) { ground.remove(item); }

	void clear() { ground.clear(); }

	boolean isNeeded(int itemId) {
		var wanted = needed.get();
		return !wanted.isEmpty() && (wanted.containsKey(itemId) || wanted.containsKey(items.canonicalize(itemId)));
	}

	boolean on() {
		return config.highlightNeededItems() && !needed.get().isEmpty()
			&& !WorldType.isPvpWorld(client.getWorldType()) && client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) == 0;
	}

	boolean onGround() { return !config.automaticEvidence() && on(); }

	/** 0 to 1, slowly up and down; steady when animations are off. */
	private double pulse() {
		return PopupMood.animates(config) ? 0.65 + 0.35 * Math.sin(System.currentTimeMillis() / 350.0) : 0.8;
	}

	private final class OnGround extends Overlay {
		OnGround() {
			setPosition(OverlayPosition.DYNAMIC);
			setLayer(OverlayLayer.ABOVE_SCENE);
		}

		@Override public Dimension render(Graphics2D g) {
			if (ground.isEmpty() || !onGround()) return null;
			var view = client.getTopLevelWorldView();
			var labelled = new HashSet<Tile>();
			double pulse = pulse();
			for (var entry : ground.entrySet()) {
				Tile tile = entry.getValue();
				if (!isNeeded(entry.getKey().getId()) || tile.getPlane() != view.getPlane() || !labelled.add(tile)) continue;
				var at = tile.getLocalLocation();
				var shape = Perspective.getCanvasTilePoly(client, at);
				if (shape == null) continue;
				OverlayUtil.renderPolygon(g, shape, new Color(255, 215, 110, (int) (255 * pulse)),
					new Color(255, 215, 110, (int) (60 * pulse)), new BasicStroke(2));
				g.setFont(FontManager.getRunescapeSmallFont());
				var text = Perspective.getCanvasTextLocation(client, g, at, LABEL, 60);
				if (text != null) OverlayUtil.renderTextLocation(g, text, LABEL, GOLD);
			}
			return null;
		}
	}

	private final class InBag extends WidgetItemOverlay {
		InBag() { showOnInventory(); }

		@Override public void renderItemOverlay(Graphics2D g, int itemId, WidgetItem item) {
			if (!isNeeded(itemId) || !on()) return;
			var box = item.getCanvasBounds();
			g.drawImage(items.getItemOutline(itemId, item.getQuantity(), GOLD), box.x, box.y, null);
		}
	}
}

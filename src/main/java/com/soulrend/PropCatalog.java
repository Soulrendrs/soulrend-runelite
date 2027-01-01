package com.soulrend;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import net.runelite.client.util.ImageUtil;

/**
 * The fixed props a hider can become. The website sends a key from this list, never a model ID,
 * so nobody can load arbitrary models. Keys must match hunts/props.py on the website.
 * Models, recolours, scale and lighting are those of real game objects (cache of 16 December 2026).
 */
final class PropCatalog {
	private static final short[] NONE = {};
	private static final Map<String, Icon> PICTURES = new ConcurrentHashMap<>();

	/** The same groups in the same order as on the website. */
	static final Map<String, String> GROUPS = new LinkedHashMap<>();
	static {
		GROUPS.put("storage", "Storage");
		GROUPS.put("furniture", "Furniture");
		GROUPS.put("nature", "Plants and rocks");
		GROUPS.put("town", "Town and yard");
	}

	static final class Prop {
		final String key, name, group;
		final int model;
		final short[] find, replace;
		final int scaleX, scaleHeight, scaleZ, ambient, contrast;

		Prop(String key, String name, String group, int model, short[] find, short[] replace,
			int scaleX, int scaleHeight, int scaleZ, int ambient, int contrast) {
			this.key = key;
			this.name = name;
			this.group = group;
			this.model = model;
			this.find = find;
			this.replace = replace;
			this.scaleX = scaleX;
			this.scaleHeight = scaleHeight;
			this.scaleZ = scaleZ;
			this.ambient = ambient;
			this.contrast = contrast;
		}

		/** The website's picture of this prop. */
		Icon picture() {
			return PICTURES.computeIfAbsent(key, file -> new ImageIcon(ImageUtil.loadImageResource(PropCatalog.class, "props/" + file + ".png")));
		}

		@Override public String toString() { return name; }
	}

	static final List<Prop> ALL = List.of(
		new Prop("crate", "Crate", "storage", 7685, new short[]{6443, 6439, 6563, 6558, 6682, 6806}, new short[]{7587, 7582, 7706, 7830, 7954, 8078}, 128, 128, 128, 20, 0),
		new Prop("boxes", "Boxes", "storage", 5283, new short[]{5417, 5413, 5537, 5532, 5656, 5652}, new short[]{7587, 7582, 7706, 7830, 7954, 8078}, 128, 128, 128, 10, 0),
		new Prop("barrel", "Barrel", "storage", 8232, new short[]{5388, 5541, 5665, 5660, 5784, 5904}, new short[]{790, 7587, 7582, 7706, 7830, 7954}, 128, 128, 128, 25, 0),
		new Prop("sack", "Sack", "storage", 5494, NONE, NONE, 125, 125, 125, 40, 0),
		new Prop("sacks", "Sacks", "storage", 7907, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("bucket", "Bucket", "storage", 2397, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("chest", "Chest", "storage", 5272, new short[]{14499, 12698, 12818, 5665, 13194}, new short[]{7587, 7582, 7706, 7830, 7954}, 128, 128, 128, 0, 0),
		new Prop("crates", "Crates", "storage", 7700, new short[]{6443, 6439, 6563, 6558, 6682, 6806}, new short[]{5541, 5665, 5660, 5784, 5908, 6032}, 128, 128, 128, 35, 0),
		new Prop("stacked_barrels", "Stacked barrels", "storage", 4615, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("basket", "Basket", "storage", 52375, NONE, NONE, 128, 128, 128, 10, 750),
		new Prop("apple_basket", "Apple basket", "storage", 30227, NONE, NONE, 128, 128, 128, 20, 250),
		new Prop("fish_barrel", "Barrel of fish", "storage", 58756, NONE, NONE, 128, 128, 128, 10, 375),
		new Prop("clay_pot", "Clay pot", "storage", 52378, NONE, NONE, 128, 128, 128, 10, 750),
		new Prop("stool", "Stool", "furniture", 1258, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("chair", "Chair", "furniture", 1170, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("table", "Table", "furniture", 9590, new short[]{6451, 6443, 6439, 6563}, new short[]{7587, 7582, 7706, 7830}, 128, 128, 128, 25, 0),
		new Prop("bookcase", "Bookcase", "furniture", 12415, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("candles", "Candles", "furniture", 14204, NONE, NONE, 128, 128, 128, 40, 500),
		new Prop("urn", "Urn", "furniture", 40073, NONE, NONE, 128, 128, 128, 30, 250),
		new Prop("potted_plant", "Potted plant", "furniture", 936, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("spinning_wheel", "Spinning wheel", "furniture", 2248, new short[]{6051, 127, 41, 6049}, new short[]{5683, 5229, 5409, 5675}, 128, 128, 128, 0, 0),
		new Prop("bench", "Bench", "furniture", 1496, new short[]{6044}, new short[]{5660}, 128, 128, 128, 15, 500),
		new Prop("drawers", "Drawers", "furniture", 1155, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("hat_stand", "Hat stand", "furniture", 1185, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("armour", "Suit of armour", "furniture", 1214, new short[]{61, 10153}, new short[]{18, 801}, 128, 128, 128, 25, 625),
		new Prop("mannequin", "Mannequin", "furniture", 24718, NONE, NONE, 128, 128, 128, 30, 0),
		new Prop("vine_pot", "Vine pot", "furniture", 49023, new short[]{-22376, -15082, -16236, -1140}, new short[]{8371, 3131, 7341, 14753}, 128, 128, 128, 30, 750),
		new Prop("rocking_chair", "Rocking chair", "furniture", 1188, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("wardrobe", "Wardrobe", "furniture", 1951, new short[]{9104, 7050, 0, 24}, new short[]{5532, 5904, -3194, 7446}, 128, 128, 128, 15, 500),
		new Prop("stepladder", "Stepladder", "furniture", 1168, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("stone_bench", "Stone bench", "furniture", 52304, NONE, NONE, 128, 128, 128, 10, 750),
		new Prop("globe", "Globe", "furniture", 7398, new short[]{6430, 5400}, new short[]{9915, 9915}, 128, 128, 128, 20, 500),
		new Prop("potted_fern", "Potted fern", "furniture", 1619, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("potted_flower", "Potted flower", "furniture", 1680, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("plant", "Plant", "nature", 1643, new short[]{61, 49, 24, 41, 37, 33}, new short[]{16916, 13840, 14216, 3350, 3346, 3470}, 128, 128, 128, 40, 0),
		new Prop("dead_bush", "Dead bush", "nature", 1640, new short[]{5388}, new short[]{8483}, 80, 80, 80, 0, 0),
		new Prop("tree_stump", "Tree stump", "nature", 1685, new short[]{6028, 7054}, new short[]{3470, 3470}, 128, 128, 128, 15, 500),
		new Prop("rock", "Rock", "nature", 1388, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("mushrooms", "Mushrooms", "nature", 1722, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("flowers", "Flowers", "nature", 237, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("sunflower", "Sunflower", "nature", 13137, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("cabbage", "Cabbage", "nature", 8196, NONE, NONE, 128, 128, 128, 17, 0),
		new Prop("tree", "Tree", "nature", 1570, new short[]{3470}, new short[]{5665}, 128, 128, 128, 15, 500),
		new Prop("evergreen", "Evergreen tree", "nature", 1667, new short[]{3470}, new short[]{5665}, 128, 128, 128, 15, 500),
		new Prop("dead_tree", "Dead tree", "nature", 1716, new short[]{6028, 7054}, new short[]{3470, 3470}, 128, 128, 128, 15, 500),
		new Prop("chopping_block", "Chopping block", "nature", 5495, new short[]{61}, new short[]{5652}, 128, 128, 128, 10, 500),
		new Prop("fern", "Fern", "nature", 1707, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("daisies", "Daisies", "nature", 1699, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("tulips", "Tulips", "nature", 1656, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("thistle", "Thistle", "nature", 1724, NONE, NONE, 128, 128, 128, 30, 0),
		new Prop("bullrushes", "Bullrushes", "nature", 5564, NONE, NONE, 100, 110, 100, 0, 0),
		new Prop("cactus", "Cactus", "nature", 1597, NONE, NONE, 128, 128, 128, 10, 375),
		new Prop("cactus_cluster", "Cactus cluster", "nature", 1598, NONE, NONE, 128, 128, 128, 10, 375),
		new Prop("boulder", "Boulder", "nature", 1405, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("fungus", "Fungus", "nature", 1609, new short[]{6090, 5594, 5970}, new short[]{8732, 10541, 10541}, 128, 128, 128, 0, 0),
		new Prop("tall_mushroom", "Tall mushroom", "nature", 4093, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("hollow_log", "Hollow log", "nature", 1659, new short[]{4537, 4531}, new short[]{5786, 6674}, 128, 128, 128, 15, 500),
		new Prop("hay_bale", "Hay bale", "town", 8247, NONE, NONE, 128, 128, 128, 30, 0),
		new Prop("log_pile", "Log pile", "town", 1468, NONE, NONE, 128, 128, 128, 10, 750),
		new Prop("cauldron", "Cauldron", "town", 2241, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("anvil", "Anvil", "town", 1251, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("signpost", "Signpost", "town", 1402, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("torch", "Standing torch", "town", 5439, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("gravestone", "Gravestone", "town", 14666, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("statue", "Statue", "town", 7708, new short[]{70, 61, 49, 45}, new short[]{10287, 10283, 10279, 10275}, 128, 128, 128, 25, 0),
		new Prop("skeleton", "Skeleton", "town", 1078, new short[]{6241}, new short[]{17587}, 128, 128, 128, 0, 0),
		new Prop("wheelbarrow", "Wheelbarrow", "town", 9592, NONE, NONE, 128, 128, 128, 10, 0),
		new Prop("cart", "Cart", "town", 1480, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("well", "Well", "town", 1410, NONE, NONE, 90, 100, 90, 15, 500),
		new Prop("fountain", "Fountain", "town", 1497, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("scarecrow", "Scarecrow", "town", 1443, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("market_stall", "Market stall", "town", 1421, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("bell", "Bell", "town", 6811, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("beehive", "Beehive", "town", 1505, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("grave_marker", "Wooden grave marker", "town", 1366, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("training_dummy", "Training dummy", "town", 1286, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("anchor", "Anchor", "town", 9529, NONE, NONE, 128, 128, 128, 25, 0),
		new Prop("broom", "Broom", "town", 1218, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("dairy_churn", "Dairy churn", "town", 9837, NONE, NONE, 128, 128, 128, 15, 250),
		new Prop("bird_bath", "Bird bath", "town", 40774, NONE, NONE, 128, 128, 128, 40, 0));

	private static final Map<String, Prop> BY_KEY = new LinkedHashMap<>();
	static {
		for (Prop prop : ALL) BY_KEY.put(prop.key, prop);
	}

	private PropCatalog() {
	}

	/** Null when this plugin version doesn't know the prop. */
	static Prop find(String key) {
		return key == null ? null : BY_KEY.get(key);
	}
}

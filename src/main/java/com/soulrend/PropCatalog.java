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
		new Prop("stool", "Stool", "furniture", 1258, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("chair", "Chair", "furniture", 1170, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("table", "Table", "furniture", 9590, new short[]{6451, 6443, 6439, 6563}, new short[]{7587, 7582, 7706, 7830}, 128, 128, 128, 25, 0),
		new Prop("bookcase", "Bookcase", "furniture", 12415, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("candles", "Candles", "furniture", 14204, NONE, NONE, 128, 128, 128, 40, 500),
		new Prop("urn", "Urn", "furniture", 40073, NONE, NONE, 128, 128, 128, 30, 250),
		new Prop("potted_plant", "Potted plant", "furniture", 936, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("spinning_wheel", "Spinning wheel", "furniture", 2248, new short[]{6051, 127, 41, 6049}, new short[]{5683, 5229, 5409, 5675}, 128, 128, 128, 0, 0),
		new Prop("plant", "Plant", "nature", 1643, new short[]{61, 49, 24, 41, 37, 33}, new short[]{16916, 13840, 14216, 3350, 3346, 3470}, 128, 128, 128, 40, 0),
		new Prop("dead_bush", "Dead bush", "nature", 1640, new short[]{5388}, new short[]{8483}, 80, 80, 80, 0, 0),
		new Prop("tree_stump", "Tree stump", "nature", 1685, new short[]{6028, 7054}, new short[]{3470, 3470}, 128, 128, 128, 15, 500),
		new Prop("rock", "Rock", "nature", 1388, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("mushrooms", "Mushrooms", "nature", 1722, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("flowers", "Flowers", "nature", 237, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("sunflower", "Sunflower", "nature", 13137, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("cabbage", "Cabbage", "nature", 8196, NONE, NONE, 128, 128, 128, 17, 0),
		new Prop("hay_bale", "Hay bale", "town", 8247, NONE, NONE, 128, 128, 128, 30, 0),
		new Prop("log_pile", "Log pile", "town", 1468, NONE, NONE, 128, 128, 128, 10, 750),
		new Prop("cauldron", "Cauldron", "town", 2241, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("anvil", "Anvil", "town", 1251, NONE, NONE, 128, 128, 128, 15, 500),
		new Prop("signpost", "Signpost", "town", 1402, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("torch", "Standing torch", "town", 5439, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("gravestone", "Gravestone", "town", 14666, NONE, NONE, 128, 128, 128, 0, 0),
		new Prop("statue", "Statue", "town", 7708, new short[]{70, 61, 49, 45}, new short[]{10287, 10283, 10279, 10275}, 128, 128, 128, 25, 0),
		new Prop("skeleton", "Skeleton", "town", 1078, new short[]{6241}, new short[]{17587}, 128, 128, 128, 0, 0));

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

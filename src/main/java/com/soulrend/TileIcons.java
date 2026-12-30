package com.soulrend;

import java.util.Locale;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Skill;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;

/** The picture of a tile, wherever the plugin draws one in the game. Client thread. */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
class TileIcons {
	private final ItemManager items;
	private final SkillIconManager skills;
	private final BingoApiClient api;

	/** Hands over the picture now or once it is loaded; never, when the tile has none. */
	void load(int itemId, String skill, String iconPath, Consumer<Icon> done) {
		if (itemId > 0) done.accept(new ImageIcon(items.getImage(itemId)));
		else if (skill != null) {
			try {
				done.accept(new ImageIcon(skills.getSkillImage(Skill.valueOf(skill.toUpperCase(Locale.ROOT)), true)));
			} catch (IllegalArgumentException ignored) {
				// Unrecognized metrics use the default picture.
			}
		} else if (BingoApiClient.isBingoIconPath(iconPath)) api.objectiveIcon(iconPath, done);
	}
}

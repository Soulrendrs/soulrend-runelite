package com.soulrend;

import java.awt.Dimension;
import java.awt.Graphics2D;
import javax.swing.Icon;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;

/** What an attempt costs, near the boss and while recording. Never waits for a picture or the network while rendering. */
final class BudgetValueOverlay extends Overlay {
    private final SoulrendPlugin plugin;
    private long previous = -1, target = -1, changedAt;
    private int item;
    private String itemName, boss;
    private Icon itemIcon, bossIcon;

    BudgetValueOverlay(SoulrendPlugin plugin) {
        super(plugin);
        this.plugin = plugin;
        setPosition(OverlayPosition.TOP_LEFT);
    }

    @Override public Dimension render(Graphics2D graphics) {
        BudgetPilotController pilot = plugin.budgetPilot;
        var view = pilot == null || !plugin.config.attemptCostOverlay() ? null : pilot.overlay();
        if (view == null) {
            previous = target = -1;
            return null;
        }
        if (!view.boss.equals(boss)) {
            String name = boss = view.boss;
            bossIcon = null;
            plugin.tileIcons.load(0, null, KillReceipt.bossIcon(name), icon -> { if (name.equals(boss)) bossIcon = icon; });
        }
        if (view.item != item) {
            item = view.item;
            itemName = item > 0 ? plugin.itemManager.getItemComposition(item).getName() : null;
            itemIcon = null;
            plugin.tileIcons.load(item, null, null, icon -> itemIcon = icon);
        }
        long shown = view.gp;
        if (view.gp >= 0) {
            if (view.gp != target) {
                previous = target < 0 ? view.gp : target;
                target = view.gp;
                changedAt = System.nanoTime();
            }
            double part = plugin.config.companionMotion().durationMillis == 0 ? 1 :
                    Math.min(1, (System.nanoTime() - changedAt) / 300_000_000.0);
            shown = previous + Math.round((target - previous) * part);
        } else previous = target = -1;
        AttemptCard.paint(graphics, view, shown, item > 0 ? itemIcon : bossIcon, itemName);
        return new Dimension(AttemptCard.WIDTH, AttemptCard.height(graphics, view, itemName));
    }
}

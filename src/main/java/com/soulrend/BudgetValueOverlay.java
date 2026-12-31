package com.soulrend;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;

/** What an attempt costs, near the boss and while recording. Never performs a network read while rendering. */
final class BudgetValueOverlay extends OverlayPanel {
    private final SoulrendPlugin plugin;
    private long previous = -1, target = -1, changedAt;
    private int itemId;
    private String name;

    BudgetValueOverlay(SoulrendPlugin plugin) {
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
        String addition = view.addition;
        if (view.addedItem > 0) {
            if (itemId != view.addedItem) {
                itemId = view.addedItem;
                name = plugin.itemManager.getItemComposition(itemId).getName();
            }
            if (name != null) addition = addition.replace("Item #" + itemId, name);
        }
        String cost = "";
        if (view.gp >= 0) {
            if (view.gp != target) {
                previous = target < 0 ? view.gp : target;
                target = view.gp;
                changedAt = System.nanoTime();
            }
            double part = plugin.config.companionMotion().durationMillis == 0 ? 1 :
                    Math.min(1, (System.nanoTime() - changedAt) / 300_000_000.0);
            cost = view.gpLabel + String.format(" · %,d GP", previous + Math.round((target - previous) * part));
        } else previous = target = -1;
        for (String line : String.join("\n", view.boss, view.status, cost, view.detail, addition).split("\n")) {
            if (line.isEmpty()) continue;
            Color color = line.contains(" -") || line.startsWith("New best") ? Color.GREEN
                : line.contains("+") ? Color.ORANGE : Color.WHITE;
            panelComponent.getChildren().add(LineComponent.builder().left(line).leftColor(color).build());
        }
        return super.render(graphics);
    }
}

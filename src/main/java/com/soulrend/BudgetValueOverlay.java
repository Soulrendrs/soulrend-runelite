package com.soulrend;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;

/** In-memory, opt-in and staging-only. Never performs a network read while rendering. */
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
        if (pilot == null || !plugin.config.budgetOverlay()) return null;
        String[] lines = pilot.overlay();
        if (lines == null) {
            previous = target = -1;
            return null;
        }
        if (!lines[4].isEmpty()) {
            int id = Integer.parseInt(lines[4]);
            if (id > 0) {
                if (itemId != id) {
                    itemId = id;
                    name = plugin.itemManager.getItemComposition(id).getName();
                }
                if (name != null) lines[3] = lines[3].replace("Item #" + id, name);
            }
        }
        if (!lines[5].isEmpty()) {
            long next = Long.parseLong(lines[5]);
            if (next != target) {
                previous = target < 0 ? next : target;
                target = next;
                changedAt = System.nanoTime();
            }
            double part = plugin.config.companionReducedMotion() ? 1 :
                    Math.min(1, (System.nanoTime() - changedAt) / 300_000_000.0);
            long estimate = previous + Math.round((target - previous) * part);
            if (pilot.preparing()) lines[1] = String.format("Preview · %,d GP", estimate);
            else lines[2] += String.format("\nEstimate · %,d GP", estimate);
        } else previous = target = -1;
        for (int index = 0; index < 4; index++) {
            String block = lines[index];
            for (String line : block.split("\n")) {
                if (line.isEmpty()) continue;
                Color color = line.contains(" -") || line.startsWith("New PB") ? Color.GREEN
                    : line.contains("+") ? Color.ORANGE : Color.WHITE;
                panelComponent.getChildren().add(LineComponent.builder().left(line).leftColor(color).build());
            }
        }
        return super.render(graphics);
    }
}

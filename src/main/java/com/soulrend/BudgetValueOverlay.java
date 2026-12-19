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

    BudgetValueOverlay(SoulrendPlugin plugin) {
        this.plugin = plugin;
        setPosition(OverlayPosition.TOP_LEFT);
    }

    @Override public Dimension render(Graphics2D graphics) {
        BudgetPilotController pilot = plugin.budgetPilot;
        if (pilot == null || !plugin.config.budgetOverlay()) return null;
        String[] lines = pilot.overlay();
        if (lines == null) return null;
        for (String block : lines) {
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

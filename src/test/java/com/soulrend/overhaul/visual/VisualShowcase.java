package com.soulrend.overhaul.visual;

import java.awt.*;
import java.time.Duration;
import javax.swing.*;

/** Offline native Swing preview; run this class directly, not the RuneLite launcher. */
public final class VisualShowcase {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("Soulrend visual showcase - synthetic fixtures");
            frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            JPanel root = new JPanel(new GridLayout(1, 4, 8, 0));
            for (VisualTheme theme : VisualTheme.values()) {
                Font f = new Font(Font.DIALOG, Font.PLAIN, 12);
                VisualComponents ui = new VisualComponents(theme, new VisualTheme.Fonts(f, f, f.deriveFont(Font.BOLD)));
                JPanel p = ui.stack();
                p.setBackground(theme.background);
                p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
                p.add(ui.heading(theme.name()));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.eventCard("Trial by Bingo", "Synthetic event fixture", "Upcoming", VisualComponents.State.NEUTRAL, null));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.countdown(Duration.ofHours(48)));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.progress(63));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.characterCard("Example player", "Eligible"));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.achievementCard("Milestone", "Objective complete"));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.empty("No upcoming events"));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.error("Connection unavailable", () -> {}));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.loading());
                p.add(Box.createVerticalStrut(8));
                VisualComponents.Disclosure disclosure = ui.animatedExpandable("Details", ui.body("Example expanded content"), VisualMotion.Profile.BALANCED, false);
                p.add(disclosure);
                JButton disabled = ui.button("Unavailable", () -> {});
                disabled.setEnabled(false);
                p.add(Box.createVerticalStrut(8));
                p.add(disabled);
                EffectPanel effects = new EffectPanel(theme, VisualMotion.Profile.BALANCED, false);
                p.add(Box.createVerticalStrut(8));
                p.add(effects);
                p.add(Box.createVerticalStrut(8));
                JComboBox<EffectPanel.Effect> effectChoice = new JComboBox<>(EffectPanel.Effect.values());
                effectChoice.setSelectedItem(EffectPanel.Effect.TROPHY);
                effectChoice.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
                effectChoice.setAlignmentX(Component.LEFT_ALIGNMENT);
                p.add(effectChoice);
                p.add(ui.button("Preview effect", () -> effects.play((EffectPanel.Effect) effectChoice.getSelectedItem())));
                JComboBox<VisualMotion.Profile> profile = new JComboBox<>(VisualMotion.Profile.values());
                profile.setSelectedItem(VisualMotion.Profile.BALANCED);
                profile.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
                profile.setAlignmentX(Component.LEFT_ALIGNMENT);
                p.add(profile);
                JCheckBox reduced = new JCheckBox("Reduced motion");
                reduced.setOpaque(false);
                reduced.setForeground(theme.text);
                reduced.setAlignmentX(Component.LEFT_ALIGNMENT);
                p.add(reduced);
                Runnable settings = () -> {
                    VisualMotion.Profile selected = (VisualMotion.Profile) profile.getSelectedItem();
                    effects.configure(selected, reduced.isSelected());
                    disclosure.configure(selected, reduced.isSelected());
                };
                profile.addActionListener(e -> settings.run());
                reduced.addActionListener(e -> settings.run());
                p.add(Box.createVerticalStrut(8));
                p.add(ui.leaderboardRow("#2", "Example player", "Fixture only"));
                p.add(Box.createVerticalStrut(8));
                p.add(ui.sprite(null, "Example item sprite"));
                frame.addWindowListener(new java.awt.event.WindowAdapter() {
                    @Override public void windowClosed(java.awt.event.WindowEvent e) { effects.close(); disclosure.close(); }
                });
                JScrollPane scroll = new JScrollPane(p, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                scroll.setBorder(null);
                scroll.getVerticalScrollBar().setUnitIncrement(16);
                scroll.setPreferredSize(new Dimension(225, 1120));
                root.add(scroll);
            }
            frame.setContentPane(root);
            frame.pack();
            frame.setVisible(true);
        });
    }
}

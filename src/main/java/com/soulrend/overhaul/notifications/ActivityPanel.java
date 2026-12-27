package com.soulrend.overhaul.notifications;

import com.soulrend.overhaul.EventKey;
import com.soulrend.overhaul.visual.VisualTheme;
import java.awt.*;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.text.AttributedString;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.swing.*;

/** EDT-owned, snapshot-fed activity centre. No polling, timers or server calls. */
public final class ActivityPanel extends JPanel {
    private final Color BACK, TEXT, SURFACE, SELECTED;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM HH:mm");
    private final JComboBox<Object> event = new JComboBox<>(), type = new JComboBox<>(),
            kind = new JComboBox<>(), status = new JComboBox<>();
    private final JPanel rows = new JPanel();
    private List<EventActivity> data = Collections.emptyList();
    private boolean updating;

    public ActivityPanel() { this(VisualTheme.OBSIDIAN); }

    public ActivityPanel(VisualTheme theme) {
        requireEdt();
        BACK = theme.background; TEXT = theme.text; SURFACE = theme.surface; SELECTED = theme.border;
        setLayout(new BorderLayout(0, 8));
        setBackground(BACK);
        JPanel filters = new JPanel();
        filters.setLayout(new BoxLayout(filters, BoxLayout.Y_AXIS));
        filters.setOpaque(false);
        addFilter(filters, event, "All events");
        addFilter(filters, type, "All event types");
        addFilter(filters, kind, "All activity types");
        addFilter(filters, status, "All statuses");
        add(filters, BorderLayout.NORTH);
        rows.setLayout(new GridBagLayout());
        rows.setBackground(BACK);
        JScrollPane scroll = new JScrollPane(rows);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(BACK);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                rows.revalidate();
            }
        });
        add(scroll, BorderLayout.CENTER);
        render();
    }

    private void addFilter(JPanel filters, JComboBox<Object> box, String label) {
        box.setBackground(SURFACE);
        box.setForeground(TEXT);
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                // Treat server-provided names as plain text; Swing HTML can load external images.
                putClientProperty("html.disable", Boolean.TRUE);
                Object label = value;
                if (value instanceof Enum<?>) {
                    String plain = ((Enum<?>) value).name().toLowerCase(Locale.ROOT).replace('_', ' ');
                    label = Character.toUpperCase(plain.charAt(0)) + plain.substring(1);
                } else if (value instanceof String) {
                    label = typeName((String) value);
                }
                super.getListCellRendererComponent(list, label, index, selected, focus);
                setForeground(TEXT);
                setBackground(selected ? SELECTED : SURFACE);
                return this;
            }
        });
        box.setAlignmentX(LEFT_ALIGNMENT);
        box.setVisible(false);
        box.addItem(label);
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
        box.setToolTipText(label);
        box.getAccessibleContext().setAccessibleName(label);
        box.addActionListener(e -> { if (!updating) render(); });
        filters.add(box);
    }

    /** Provide a current scoped snapshot only. Call with empty data on scope invalidation. */
    public void update(List<EventActivity> snapshot) {
        requireEdt();
        Objects.requireNonNull(snapshot);
        data = new ArrayList<>(snapshot.subList(0, Math.min(snapshot.size(), ActivityStore.HISTORY_LIMIT)));
        updating = true;
        try {
            Map<EventKey, EventChoice> events = new LinkedHashMap<>();
            Set<String> types = new LinkedHashSet<>();
            Set<EventActivity.Kind> kinds = EnumSet.noneOf(EventActivity.Kind.class);
            Set<EventActivity.Status> statuses = EnumSet.noneOf(EventActivity.Status.class);
            for (EventActivity a : data) {
                events.putIfAbsent(a.event, new EventChoice(a.event, a.eventName));
                types.add(a.event.type());
                kinds.add(a.kind);
                statuses.add(a.status);
            }
            replace(event, "All events", events.values());
            replace(type, "All event types", types);
            replace(kind, "All activity types", kinds);
            replace(status, "All statuses", statuses);
        } finally { updating = false; }
        render();
    }

    private static void replace(JComboBox<Object> box, String all, Collection<?> values) {
        Object old = box.getSelectedItem();
        box.removeAllItems();
        box.addItem(all);
        for (Object value : values) box.addItem(value);
        for (int i = 0; i < box.getItemCount(); i++)
            if (Objects.equals(old, box.getItemAt(i))) { box.setSelectedIndex(i); break; }
        // A filter with a single choice only takes up room.
        box.setVisible(values.size() > 1);
    }

    private static String typeName(String type) {
        if (EventKey.CLASSIC_BINGO.equals(type)) return "Classic Bingo";
        if (EventKey.LOWER_THE_BETTER.equals(type)) return "Lower the Better";
        return type.replace('_', ' ');
    }

    private void render() {
        requireEdt();
        rows.removeAll();
        Object e = event.getSelectedItem(), t = type.getSelectedItem(),
                k = kind.getSelectedItem(), s = status.getSelectedItem();
        GridBagConstraints rowConstraints = new GridBagConstraints();
        rowConstraints.gridx = 0;
        rowConstraints.gridy = 0;
        rowConstraints.weightx = 1;
        rowConstraints.fill = GridBagConstraints.HORIZONTAL;
        rowConstraints.anchor = GridBagConstraints.NORTHWEST;
        rowConstraints.insets = new Insets(0, 0, 3, 0);
        for (EventActivity a : data) {
            if (e instanceof EventChoice && !((EventChoice) e).key.equals(a.event)) continue;
            if (type.getSelectedIndex() > 0 && !Objects.equals(t, a.event.type())) continue;
            if (k instanceof EventActivity.Kind && k != a.kind) continue;
            if (s instanceof EventActivity.Status && s != a.status) continue;
            JTextArea row = text(a.eventName + "\n"
                    + a.displayMessage() + "\n" + a.statusLabel() + " · "
                    + TIME.format(a.timestamp.atZone(ZoneId.systemDefault()))
                    + (a.status == EventActivity.Status.CONFIRMED && !a.detail.isEmpty() ? "\n" + a.detail : ""));
            row.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            rows.add(row, rowConstraints);
            rowConstraints.gridy++;
        }
        if (rows.getComponentCount() == 0) {
            rows.add(text(data.isEmpty() ? "No activity yet. Your proofs and attempts show up here." : "No activity matches these filters."), rowConstraints);
            rowConstraints.gridy++;
        }
        rowConstraints.weighty = 1;
        rowConstraints.fill = GridBagConstraints.BOTH;
        rows.add(Box.createGlue(), rowConstraints);
        rows.revalidate();
        rows.repaint();
    }

    private JTextArea text(String value) {
        JTextArea area = new JTextArea(value) {
            @Override public Dimension getPreferredSize() {
                // GridBagLayout asks for preferred height before assigning the new row width.
                // Measure wrapped paragraphs against the actual parent width, not text columns.
                Insets insets = getInsets();
                int width = getParent() != null && getParent().getWidth() > 0
                        ? getParent().getWidth() : 180;
                int available = Math.max(20, width - insets.left - insets.right - 4);
                FontMetrics metrics = getFontMetrics(getFont());
                int lines = 0;
                for (String paragraph : getText().split("\\n", -1)) {
                    if (paragraph.isEmpty()) { lines++; continue; }
                    AttributedString attributed = new AttributedString(paragraph);
                    attributed.addAttribute(TextAttribute.FONT, getFont());
                    LineBreakMeasurer measurer = new LineBreakMeasurer(attributed.getIterator(),
                            metrics.getFontRenderContext());
                    while (measurer.getPosition() < paragraph.length()) {
                        measurer.nextLayout(available);
                        lines++;
                    }
                }
                return new Dimension(150, lines * metrics.getHeight() + insets.top + insets.bottom + 2);
            }
        };
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBackground(SURFACE);
        area.setForeground(TEXT);

        return area;
    }

    public void dispose() { update(Collections.emptyList()); }

    private static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("EDT required");
    }

    private static final class EventChoice {
        final EventKey key;
        final String name;
        EventChoice(EventKey key, String name) { this.key = key; this.name = name; }
        @Override public String toString() { return name; }
        @Override public boolean equals(Object other) {
            return other instanceof EventChoice && key.equals(((EventChoice) other).key);
        }
        @Override public int hashCode() { return key.hashCode(); }
    }
}

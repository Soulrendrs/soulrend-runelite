package com.soulrend.overhaul.notifications;

import com.soulrend.overhaul.EventKey;
import java.awt.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.swing.*;

/** EDT-owned, snapshot-fed activity centre. No polling, timers or server calls. */
public final class ActivityPanel extends JPanel {
    private static final Color BACK = new Color(0x16171C), TEXT = new Color(0xF1EEE8);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd MMM HH:mm:ss");
    private final JComboBox<Object> event = new JComboBox<>(), type = new JComboBox<>(),
            kind = new JComboBox<>(), status = new JComboBox<>();
    private final JPanel rows = new JPanel();
    private List<EventActivity> data = Collections.emptyList();
    private boolean updating;

    public ActivityPanel() {
        requireEdt();
        setLayout(new BorderLayout(0, 8));
        setBackground(BACK);
        JPanel filters = new JPanel(new GridLayout(4, 1, 0, 4));
        filters.setOpaque(false);
        addFilter(filters, event, "All events");
        addFilter(filters, type, "All event types");
        addFilter(filters, kind, "All activity types");
        addFilter(filters, status, "All statuses");
        for (EventActivity.Kind k : EventActivity.Kind.values()) kind.addItem(k);
        for (EventActivity.Status s : EventActivity.Status.values()) status.addItem(s);
        add(filters, BorderLayout.NORTH);
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        rows.setBackground(BACK);
        JScrollPane scroll = new JScrollPane(rows);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);
        render();
    }

    private void addFilter(JPanel filters, JComboBox<Object> box, String label) {
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                // Treat server-provided names as plain text; Swing HTML can load external images.
                putClientProperty("html.disable", Boolean.TRUE);
                return super.getListCellRendererComponent(list, value, index, selected, focus);
            }
        });
        box.addItem(label);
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
            for (EventActivity a : data) {
                events.putIfAbsent(a.event, new EventChoice(a.event, a.eventName));
                types.add(a.event.type());
            }
            replace(event, "All events", events.values());
            replace(type, "All event types", types);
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
    }

    private void render() {
        requireEdt();
        rows.removeAll();
        Object e = event.getSelectedItem(), t = type.getSelectedItem(),
                k = kind.getSelectedItem(), s = status.getSelectedItem();
        for (EventActivity a : data) {
            if (e instanceof EventChoice && !((EventChoice) e).key.equals(a.event)) continue;
            if (type.getSelectedIndex() > 0 && !Objects.equals(t, a.event.type())) continue;
            if (k instanceof EventActivity.Kind && k != a.kind) continue;
            if (s instanceof EventActivity.Status && s != a.status) continue;
            JTextArea row = text(a.eventName + " · " + a.event.type().replace('_', ' ') + "\n"
                    + a.displayMessage() + "\n" + a.statusLabel() + " · "
                    + TIME.format(a.timestamp.atZone(ZoneId.systemDefault()))
                    + (a.status == EventActivity.Status.CONFIRMED && !a.detail.isEmpty() ? "\n" + a.detail : ""));
            row.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            rows.add(row);
        }
        if (rows.getComponentCount() == 0) rows.add(text("No activity matches these filters."));
        rows.revalidate();
        rows.repaint();
    }

    private static JTextArea text(String value) {
        JTextArea area = new JTextArea(value);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBackground(BACK);
        area.setForeground(TEXT);
        area.setColumns(14);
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
        @Override public String toString() { return name + " (" + key.type().replace('_', ' ') + ")"; }
        @Override public boolean equals(Object other) {
            return other instanceof EventChoice && key.equals(((EventChoice) other).key);
        }
        @Override public int hashCode() { return key.hashCode(); }
    }
}

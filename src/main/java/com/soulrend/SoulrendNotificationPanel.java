package com.soulrend;

import java.awt.*;
import java.time.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import com.soulrend.overhaul.visual.VisualComponents;
import net.runelite.client.util.LinkBrowser;

import static com.soulrend.SidebarLook.*;

/** Private Soulrend inbox; all I/O runs on the sidebar's interactive executor, never the game thread. */
final class SoulrendNotificationPanel extends JPanel {
    private final SoulrendSidebarPanel owner;
    private final BingoApiClient api;
    private final JLabel heading = new JLabel("Notifications");
    private final JLabel message = new JLabel("Open the inbox to load notifications.");
    private final JPanel rows = new JPanel();
    private final JButton older = new JButton("Show older");
    private final JButton readAll = new JButton("Mark all read");
    private final Map<String, JButton> filters = new LinkedHashMap<>();
    private final JButton back;
    private String selectedTab = "all";
    private String nextCursor;
    private long generation;

    SoulrendNotificationPanel(SoulrendSidebarPanel owner, BingoApiClient api) {
        this.owner = owner;
        this.api = api;
        setLayout(new BorderLayout(0, 10));
        setBackground(BACKGROUND);
        setBorder(new EmptyBorder(8, 0, 6, 0));

        var top = new JPanel(new BorderLayout(0, 8));
        top.setBackground(BACKGROUND);
        back = SoulrendSidebarPanel.flatButton("Back", "Back to bingo overview", TEXT,
            () -> owner.selectTab(SoulrendSidebarPanel.Tab.CLAN));
        heading.setForeground(GOLD);
        heading.setFont(Ui.BOLD);
        var headingRow = Ui.row(4);
        headingRow.add(heading, BorderLayout.CENTER);
        headingRow.add(back, BorderLayout.EAST);
        top.add(headingRow, BorderLayout.NORTH);

        // Spare width is shared, so the longest name still fits beside a scrollbar.
        var tabs = new JPanel(new GridBagLayout());
        var cell = new GridBagConstraints();
        cell.weightx = 1;
        cell.fill = GridBagConstraints.HORIZONTAL;
        tabs.setBackground(BACKGROUND);
        for (var tab : List.of("all", "unread", "mentions")) {
            var button = new JButton(tab.substring(0, 1).toUpperCase(Locale.ROOT) + tab.substring(1));
            VISUALS.style(button, TEXT);
            button.setToolTipText(tab.equals("all") ? "All notifications" : "Only " + tab);
            button.addActionListener(e -> {
                selectedTab = tab;
                styleTabs();
                refresh(true);
            });
            filters.put(tab, button);
            cell.insets = new Insets(0, filters.size() == 1 ? 0 : 4, 0, 0);
            tabs.add(button, cell);
        }
        top.add(tabs, BorderLayout.CENTER);
        VISUALS.style(readAll, TEXT);
        VISUALS.style(older, TEXT);
        readAll.addActionListener(e -> {
            readAll.setEnabled(false);
            owner.async(() -> api.markNotificationRead(null), result -> {
                readAll.setEnabled(true);
                if (result == null) {
                    setMessage("Couldn't update the inbox. Check your connection.");
                } else {
                    updateCount(result.unread_count);
                    refresh(true);
                }
            });
        });
        top.add(readAll, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        rows.setBackground(BACKGROUND);
        var list = new JPanel(new BorderLayout(0, 8));
        list.setBackground(BACKGROUND);
        list.add(rows, BorderLayout.NORTH);
        var footer = new JPanel(new BorderLayout());
        footer.setBackground(BACKGROUND);
        footer.add(message, BorderLayout.NORTH);
        message.setForeground(Ui.MUTED);
        older.setVisible(false);
        older.addActionListener(e -> refresh(false));
        footer.add(older, BorderLayout.SOUTH);
        list.add(footer, BorderLayout.SOUTH);
        add(list, BorderLayout.CENTER);
        styleTabs();
    }

    void showBack(boolean visible) { back.setVisible(visible); }

    private void styleTabs() {
        filters.forEach((name, button) -> {
            button.setSelected(name.equals(selectedTab));
        });
    }

    private void setMessage(String text) {
        boolean show = text != null && !text.isEmpty();
        message.setText(show ? Ui.wrapHtml(Ui.esc(Ui.fontSafe(text)), SoulrendSidebarPanel.STATUS_WRAP_PX) : "");
        message.setVisible(show);
    }

    /** Once on entry; the shared sidebar timer makes no notification network calls while closed. */
    void refresh(boolean firstPage) {
        if (api.needsSignIn()) {
            ++generation;
            rows.removeAll();
            nextCursor = null;
            older.setVisible(false);
            setMessage("Connect your Soulrend account to view notifications.");
            revalidate();
            repaint();
            return;
        }
        if (!firstPage && nextCursor == null) return;
        final long request = ++generation;
        final String tab = selectedTab;
        final String cursor = firstPage ? null : nextCursor;
        if (firstPage) {
            rows.removeAll();
            nextCursor = null;
            setMessage("Loading notifications…");
        } else {
            older.setEnabled(false);
        }
        owner.async(() -> api.readNotifications(tab, cursor), response -> {
            if (request != generation || !selectedTab.equals(tab)) return;
            older.setEnabled(true);
            if (response == null) {
                setMessage("Notifications are unavailable. Select a tab to retry.");
                older.setVisible(cursor != null);
                revalidate();
                repaint();
                return;
            }
            updateCount(response.unread_count);
            if (response.items != null) for (var item : response.items) rows.add(itemRow(item));
            nextCursor = response.next_cursor;
            older.setVisible(nextCursor != null && !nextCursor.isEmpty());
            if (rows.getComponentCount() == 0)
                setMessage("mentions".equals(tab) ? "No mentions yet." :
                    "unread".equals(tab) ? "No unread notifications." : "No notifications yet.");
            else setMessage("");
            revalidate();
            repaint();
        });
    }

    void updateCount(int unread) {
        heading.setText(unread > 0 ? "Notifications · " + (unread > 99 ? "99+" : unread) + " unread" : "Notifications");
        owner.notificationCountChanged(unread);
    }

    private JPanel itemRow(BingoApiClient.NotificationItem item) {
        boolean unread = item.read_at == null;
        // The same card, with its title in gold while the notification is new.
        var card = VISUALS.message(item.title == null ? "Notification" : item.title,
            item.description == null ? "" : item.description,
            unread ? VisualComponents.State.WARNING : VisualComponents.State.NEUTRAL);
        if (item.description == null || item.description.isEmpty()) card.remove(card.getComponentCount() - 1);
        card.add(VISUALS.status((unread ? "New · " : "") + relative(item.created_at), VisualComponents.State.NEUTRAL));
        card.add(Box.createVerticalStrut(6));

        var destination = safeDestination(item.url);
        var actions = new ArrayList<JButton>();
        if (destination != null) actions.add(SoulrendSidebarPanel.flatButton("Open", "Open on the Soulrend website", TEXT, () -> {
            if (unread) {
                owner.async(() -> api.markNotificationRead(item.id), result -> {
                    if (result != null) {
                        updateCount(result.unread_count);
                        refresh(true);
                    }
                    // Website rechecks current permissions; a notification is never an access grant.
                    LinkBrowser.browse(destination);
                });
            } else LinkBrowser.browse(destination);
        }));
        if (unread) {
            var mark = new JButton("Mark read");
            VISUALS.style(mark, TEXT);
            mark.setToolTipText("Mark this notification as read");
            mark.addActionListener(e -> {
                mark.setEnabled(false);
                owner.async(() -> api.markNotificationRead(item.id), result -> {
                    if (result == null) {
                        mark.setEnabled(true);
                        setMessage("Couldn't save read state; try again.");
                    } else {
                        updateCount(result.unread_count);
                        refresh(true);
                    }
                });
            });
            actions.add(mark);
        }
        if (!actions.isEmpty()) card.add(SoulrendSidebarPanel.actionGrid(actions));

        var wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(card, BorderLayout.CENTER);
        wrapper.add(Box.createVerticalStrut(6), BorderLayout.SOUTH);
        wrapper.setAlignmentX(Component.LEFT_ALIGNMENT);
        return wrapper;
    }

    static String safeDestination(String path) {
        if (path == null || !path.startsWith("/") || path.startsWith("//")
            || path.indexOf('\\') >= 0 || path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0)
            return null;
        return BingoApiClient.site() + path;
    }

    static String relative(String date) {
        try {
            long minutes = Math.max(0, Duration.between(Instant.parse(date), Instant.now()).toMinutes());
            if (minutes < 1) return "Just now";
            if (minutes < 60) return minutes + "m ago";
            if (minutes < 1440) return minutes / 60 + "h ago";
            return minutes / 1440 + "d ago";
        } catch (Exception e) {
            return "";
        }
    }
}

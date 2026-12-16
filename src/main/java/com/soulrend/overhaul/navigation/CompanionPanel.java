package com.soulrend.overhaul.navigation;

import com.soulrend.overhaul.*;
import com.soulrend.overhaul.visual.*;
import java.awt.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** EDT-only presentation shell. The coordinator owns identity, transport and legacy actions. */
public final class CompanionPanel extends JPanel {
    public enum State {
        LOADING("Loading events", "Checking the event catalog."),
        READY("No events available", "Check again later or refresh."),
        UNLINKED("Character not linked", "Link your character using Account."),
        INELIGIBLE("No eligible character", "Check your character and event requirements."),
        OFFLINE("Server unavailable", "Refresh when your connection returns."),
        MALFORMED("Invalid event response", "Refresh to request a valid catalog."),
        RATE_LIMITED("Refresh temporarily limited", "Wait before requesting another refresh."),
        EXPIRED("Session expired", "Reconnect using Account."),
        PAUSED("Character paused", "Check your account controls."),
        INCOMPATIBLE("Plugin version incompatible", "Update through your approved plugin channel.");
        final String title, message;
        State(String title, String message) { this.title = title; this.message = message; }
    }
    private static final String FOCUS_ACTION = "soulrend.eventFocusAction";
    private final Color BG, SURFACE, GOLD, TEXT, MUTED;
    private final VisualComponents visuals;
    private final VisualMotion.Profile motion;
    private final boolean reducedMotion;
    private RevealPanel reveal;
    private final EventActions actions;
    private final EventRendererRegistry registry;
    private final JPanel body, account, list;
    private final JScrollPane scroll;
    private JTextArea connection;
    private final JPanel connectionRow;
    private final JButton inbox, refresh;
    private final JPanel tabs = new JPanel(new GridLayout(1, 3, 3, 0));
    private final Map<EventKey, EventDescriptor> rows = new LinkedHashMap<>();
    private final Map<EventKey, Long> pending = new HashMap<>();
    private final Set<EventKey> awaitingStatus = new HashSet<>(), retryBlocked = new HashSet<>();
    private final Map<EventKey, String> feedback = new HashMap<>();
    private final JComponent activity, profile;
    private State state = State.LOADING;
    private EventKey selected;
    private EventRenderer renderer;
    private EventDescriptor renderedDescriptor;
    private String tab = "Events";
    private boolean completedExpanded, visible = true, disposed;
    private long identityGeneration, viewGeneration, attemptSequence;
    private int listScroll, detailScroll;

    public CompanionPanel(EventActions actions, EventRendererRegistry registry, JComponent activity,
                          JComponent profile, Runnable onRefresh, Runnable onInbox, Runnable onSettings,
                          Runnable onAccount) {
        this(actions, registry, activity, profile, onRefresh, onInbox, onSettings, onAccount,
            VisualTheme.OBSIDIAN, VisualMotion.Profile.BALANCED, true);
    }
    public CompanionPanel(EventActions actions, EventRendererRegistry registry, JComponent activity,
                          JComponent profile, Runnable onRefresh, Runnable onInbox, Runnable onSettings,
                          Runnable onAccount, VisualTheme theme, VisualMotion.Profile motion, boolean reducedMotion) {
        super(new BorderLayout(0, 6));
        edt();
        BG = theme.background; SURFACE = theme.surface; GOLD = theme.gold; TEXT = theme.text; MUTED = theme.muted;
        this.motion = Objects.requireNonNull(motion); this.reducedMotion = reducedMotion;
        Font font = UIManager.getFont("Label.font");
        if (font == null) font = new Font(Font.DIALOG, Font.PLAIN, 12);
        visuals = new VisualComponents(theme, new VisualTheme.Fonts(font, font.deriveFont(11f), font.deriveFont(Font.BOLD)));
        body = new JPanel(new BorderLayout()); body.setBackground(BG);
        account = column(SURFACE); list = visuals.stack();
        scroll = new JScrollPane(list); connection = wrap("Disconnected", MUTED);
        connectionRow = column(BG);
        this.actions = Objects.requireNonNull(actions); this.registry = Objects.requireNonNull(registry);
        this.activity = Objects.requireNonNull(activity); this.profile = Objects.requireNonNull(profile);
        setBackground(BG); setBorder(new EmptyBorder(6, 6, 6, 6));
        JPanel header = column(BG);
        JLabel title = label("Soulrend", GOLD); title.setFont(title.getFont().deriveFont(Font.BOLD, 19f));
        header.add(title);
        JPanel controls = new JPanel(new GridLayout(1, 3, 3, 0)); controls.setOpaque(false); controls.setAlignmentX(LEFT_ALIGNMENT);
        refresh = button("", "Refresh events", onRefresh); refresh.setIcon(new HeaderIcon(0, false));
        inbox = button("", "Notifications", onInbox); inbox.setIcon(new HeaderIcon(1, false));
        controls.add(refresh); controls.add(inbox); JButton settings = button("", "Settings", onSettings); settings.setIcon(new HeaderIcon(2, false)); controls.add(settings);
        header.add(controls); connectionRow.add(connection); header.add(connectionRow);
        account.setBorder(new EmptyBorder(6, 6, 6, 6));
        account.add(wrap("No character linked", TEXT));
        JButton accountAction = button("Account", "Manage account", onAccount);
        account.add(accountAction);
        header.add(Box.createVerticalStrut(6)); header.add(account);
        tabs.setOpaque(false); tabs.setAlignmentX(LEFT_ALIGNMENT);
        for (String name : List.of("Events", "Activity", "Profile")) tabs.add(button(name, name, () -> navigate(name)));
        header.add(Box.createVerticalStrut(6)); header.add(tabs); add(header, BorderLayout.NORTH);
        scroll.setBorder(null); scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16); body.add(scroll); add(body, BorderLayout.CENTER);
        render();
    }
    public void updateAccount(String character, Icon accountType, String websiteAccount, String status, int unread) {
        edt(); if (disposed) return;
        account.remove(0);
        JPanel summary = column(SURFACE);
        JLabel type = label(accountType == null ? "Character" : "Account type", MUTED); type.setIcon(accountType);
        summary.add(type); summary.add(wrap(character == null || character.isBlank() ? "No character linked" : character, TEXT));
        if (websiteAccount != null && !websiteAccount.isBlank()) summary.add(wrap("Soulrend: " + websiteAccount, MUTED));
        account.add(summary, 0); account.revalidate(); account.repaint();
        connectionRow.removeAll(); connection = wrap(status == null ? "Disconnected" : status, MUTED); connectionRow.add(connection); connectionRow.revalidate(); connectionRow.repaint();
        inbox.setIcon(new HeaderIcon(1, unread > 0)); inbox.setToolTipText(unread > 0 ? "Notifications: " + unread + " unread" : "Notifications");
        inbox.getAccessibleContext().setAccessibleName(inbox.getToolTipText());
    }
    /** READY is the only state in which a snapshot may be used. No cached actions on failure. */
    public void showSnapshot(State next, List<EventDescriptor> events) {
        edt(); if (disposed) return;
        Objects.requireNonNull(next); Objects.requireNonNull(events);
        Map<EventKey, EventDescriptor> replacement = new LinkedHashMap<>();
        if (next == State.READY) for (EventDescriptor row : events) {
            if (replacement.putIfAbsent(row.key(), row) != null) { next = State.MALFORMED; replacement.clear(); break; }
        }
        Window window = SwingUtilities.getWindowAncestor(this);
        Component oldFocus = window == null ? null : window.getFocusOwner();
        boolean focusedEvent = oldFocus != null && SwingUtilities.isDescendingFrom(oldFocus, list);
        Object action = focusedEvent && oldFocus instanceof JComponent
            ? ((JComponent) oldFocus).getClientProperty(FOCUS_ACTION) : null;
        saveScroll(); state = next; rows.clear(); rows.putAll(replacement);
        if (state == State.READY) {
            // Do not forget in-flight writes just because a catalog row disappears.
            // A successful submission remains blocked until an authoritative non-OPEN state arrives.
            awaitingStatus.removeIf(key -> rows.containsKey(key) && rows.get(key).registration() != EventDescriptor.Registration.OPEN);
            feedback.keySet().removeIf(key -> rows.containsKey(key) && rows.get(key).registration() != EventDescriptor.Registration.OPEN);
            retryBlocked.clear();
            if (selected != null && !rows.containsKey(selected)) selected = null;
        }
        render();
        if (focusedEvent) {
            long view = viewGeneration;
            SwingUtilities.invokeLater(() -> {
                if (disposed || view != viewGeneration || !"Events".equals(tab) || !isShowing()) return;
                if (window == null || SwingUtilities.getWindowAncestor(this) != window || !window.isFocused()) return;
                Component focus = window.getFocusOwner();
                if (focus != null && focus != oldFocus && !SwingUtilities.isDescendingFrom(focus, this)) return;
                JButton replacementButton = findEventAction(list, action);
                (replacementButton == null ? refresh : replacementButton).requestFocusInWindow();
            });
        }
    }

    /** Mark equivalent actions across snapshot renders, including controls supplied by renderers. */
    public static JButton identifyAction(JButton button, EventKey key, String action) {
        button.putClientProperty(FOCUS_ACTION, (key == null ? "" : key.canonicalKey()) + "/" + action);
        return button;
    }

    static JButton findEventAction(Container container, Object action) {
        if (action == null) return null;
        for (Component child : container.getComponents()) {
            if (!child.isVisible() || !child.isEnabled()) continue;
            if (child instanceof JButton && action.equals(((JButton) child).getClientProperty(FOCUS_ACTION)))
                return (JButton) child;
            if (child instanceof Container) {
                JButton found = findEventAction((Container) child, action);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Must be called before any site, bearer session or character change. */
    public void clearIdentity() {
        edt(); if (disposed) return;
        identityGeneration++; rows.clear(); pending.clear(); awaitingStatus.clear(); retryBlocked.clear(); feedback.clear(); selected = null;
        listScroll = 0; detailScroll = 0; completedExpanded = false; state = State.LOADING; tab = "Events";
        updateAccount(null, null, null, "Disconnected", 0); render();
    }
    private void navigate(String next) { if (disposed) return; saveScroll(); tab = next; render(); }
    private void saveScroll() {
        if (!"Events".equals(tab) || state != State.READY) return;
        if (selected == null) listScroll = scroll.getVerticalScrollBar().getValue();
        else detailScroll = scroll.getVerticalScrollBar().getValue();
    }
    private void render() {
        long generation = ++viewGeneration;
        refresh.setEnabled(state != State.LOADING);
        for (Component component : tabs.getComponents()) if (component instanceof JButton) {
            JButton b = (JButton) component; b.setEnabled(!b.getText().equals(tab));
        }
        EventDescriptor detail = state == State.READY && "Events".equals(tab) ? rows.get(selected) : null;
        if (renderer != null && (detail == null || !detail.key().equals(renderedDescriptor.key()) || !registry.find(detail).isPresent())) releaseRenderer();
        body.removeAll(); list.removeAll();
        if (!"Events".equals(tab)) body.add("Activity".equals(tab) ? activity : profile);
        else {
            body.add(scroll);
            if (state != State.READY || rows.isEmpty()) addState(state);
            else if (detail != null) detail(detail);
            else {
                group("Active events", EventDescriptor.Phase.ACTIVE, true);
                group("Upcoming events", EventDescriptor.Phase.UPCOMING, true);
                group("Completed events", EventDescriptor.Phase.COMPLETED, completedExpanded);
                group("Other events", EventDescriptor.Phase.CANCELLED, true);
                group("Status unavailable", EventDescriptor.Phase.UNKNOWN, true);
            }
        }
        body.revalidate(); body.repaint();
        SwingUtilities.invokeLater(() -> {
            if (!disposed && generation == viewGeneration && "Events".equals(tab)) scroll.getVerticalScrollBar().setValue(selected == null ? listScroll : detailScroll);
        });
    }
    private void addState(State value) { list.add(card(value.title, value.message)); }
    private void group(String title, EventDescriptor.Phase phase, boolean expanded) {
        List<EventDescriptor> events = new ArrayList<>();
        for (EventDescriptor row : rows.values()) if (row.phase() == phase) events.add(row);
        if (events.isEmpty()) return;
        if (phase == EventDescriptor.Phase.COMPLETED) list.add(identifyAction(button((expanded ? "− " : "+ ") + title + " (" + events.size() + ")", title, () -> { saveScroll(); completedExpanded = !completedExpanded; render(); }), null, "completed-group"));
        else list.add(label(title + " (" + events.size() + ")", GOLD));
        if (expanded) for (EventDescriptor row : events) {
            JPanel card = eventCard(row);
            card.add(Box.createVerticalStrut(4)); card.add(identifyAction(button("View event", "View " + row.name(), () -> { if (!disposed && state == State.READY && rows.containsKey(row.key())) { saveScroll(); selected = row.key(); detailScroll = 0; render(); } }), row.key(), "view-event"));
            list.add(card); list.add(Box.createVerticalStrut(6));
        }
    }
    private JPanel eventCard(EventDescriptor row) {
        JPanel card = card(row.name(), type(row.key()) + " · " + readable(row.phase()));
        card.add(Box.createVerticalStrut(3)); card.add(wrap("Registration: " + readable(row.registration()), MUTED));
        card.add(wrap("Eligibility: " + readable(row.eligibility()), MUTED));
        if (row.phase() == EventDescriptor.Phase.UPCOMING) card.add(wrap("Event not started", MUTED));
        return card;
    }
    private void detail(EventDescriptor row) {
        list.add(identifyAction(button("‹ Events", "Back to event list", () -> { selected = null; render(); }), row.key(), "back"));
        JPanel card = eventCard(row); list.add(card);
        if (!row.description().isBlank()) card.add(wrap(row.description(), MUTED));
        DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());
        if (row.startsAt() != null) card.add(wrap("Starts: " + format.format(Instant.ofEpochSecond(row.startsAt())), MUTED));
        if (row.endsAt() != null) card.add(wrap("Ends: " + format.format(Instant.ofEpochSecond(row.endsAt())), MUTED));
        if (row.allows(EventDescriptor.Capability.REQUEST_REGISTRATION)) {
            JButton register = identifyAction(button("Request registration", "Request event registration", () -> register(row.key())), row.key(), "request-registration");
            register.setEnabled(!pending.containsKey(row.key()) && !awaitingStatus.contains(row.key()) && !retryBlocked.contains(row.key())); card.add(register);
        }
        if (feedback.containsKey(row.key())) card.add(wrap(feedback.get(row.key()), MUTED));
        Optional<EventRenderer.Factory> factory = registry.find(row);
        if (factory.isPresent()) {
            if (renderer == null) {
                renderer = factory.get().create(row, actions);
                renderer.onVisibilityChanged(visible);
                reveal = new RevealPanel(renderer.component(), RevealPanel.Transition.FADE, motion, reducedMotion, false);
                RevealPanel opening = reveal;
                SwingUtilities.invokeLater(() -> {
                    if (!disposed && reveal == opening && visible) opening.showContent(true);
                });
            } else renderer.update(row);
            renderedDescriptor = row; list.add(reveal);
        }
    }
    private void register(EventKey key) {
        EventDescriptor row = rows.get(key);
        if (disposed || state != State.READY || row == null || !key.equals(selected) || !"Events".equals(tab)
            || !row.allows(EventDescriptor.Capability.REQUEST_REGISTRATION) || retryBlocked.contains(key)
            || awaitingStatus.contains(key) || pending.containsKey(key)) return;
        long generation = identityGeneration, attempt = ++attemptSequence;
        pending.put(key, attempt);
        feedback.put(key, "Submitting registration…"); saveScroll(); render();
        actions.requestRegistration(key, outcome -> {
            edt(); if (disposed || generation != identityGeneration || !Objects.equals(pending.get(key), attempt)) return;
            pending.remove(key);
            EventDescriptor current = rows.get(key);
            if (current != null && current.registration() != EventDescriptor.Registration.OPEN) {
                feedback.remove(key); // Current server status is authoritative.
            } else if (outcome == EventActions.Outcome.SUCCESS) {
                awaitingStatus.add(key); feedback.put(key, "Request received. Refresh for organizer status.");
            } else {
                retryBlocked.add(key); feedback.put(key, registrationFailure(outcome));
            }
            saveScroll(); render();
        });
    }
    private static String registrationFailure(EventActions.Outcome outcome) {
        if (outcome == EventActions.Outcome.UNAUTHORIZED) return "Registration not authorized. Check your account and refresh.";
        if (outcome == EventActions.Outcome.PAUSED) return "Character paused. Check your account and refresh.";
        if (outcome == EventActions.Outcome.RATE_LIMITED) return "Registration temporarily limited. Wait and refresh before retrying.";
        if (outcome == EventActions.Outcome.UNSUPPORTED) return "Registration not supported by this server or plugin version.";
        return "Registration not confirmed. Refresh before retrying.";
    }
    public void setCompanionVisible(boolean value) { edt(); visible = value; if (renderer != null) renderer.onVisibilityChanged(value); }
    public void dispose() { edt(); if (disposed) return; clearIdentity(); disposed = true; releaseRenderer(); removeAll(); }
    private void releaseRenderer() {
        if (renderer != null) {
            if (reveal != null) { reveal.close(); reveal = null; }
            renderer.onVisibilityChanged(false); renderer.dispose(); renderer = null; renderedDescriptor = null;
        }
    }
    private static void edt() { if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("EDT required"); }
    private static String type(EventKey key) { return EventKey.CLASSIC_BINGO.equals(key.type()) ? "Classic Bingo" : EventKey.LOWER_THE_BETTER.equals(key.type()) ? "Lower the Better" : "Other event"; }
    private static String readable(Enum<?> value) { String s = value.name().toLowerCase(Locale.ROOT).replace('_', ' '); return Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    private static JPanel column(Color color) { JPanel p = new JPanel(); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS)); p.setBackground(color); p.setAlignmentX(LEFT_ALIGNMENT); return p; }
    private static JLabel label(String value, Color color) { JLabel l = new JLabel(); l.putClientProperty("html.disable", Boolean.TRUE); l.setText(value); l.setForeground(color); l.setAlignmentX(LEFT_ALIGNMENT); return l; }
    private JTextArea wrap(String value, Color color) { return wrap(value, color, false); }
    private JTextArea wrap(String value, Color color, boolean bold) {
        JTextArea text = visuals.body(value);
        text.setForeground(color);
        if (bold) text.setFont(text.getFont().deriveFont(Font.BOLD));
        return text;
    }
    private JPanel card(String title, String subtitle) {
        JPanel p = visuals.card();
        p.add(wrap(title, TEXT, true)); p.add(Box.createVerticalStrut(3)); p.add(wrap(subtitle, MUTED));
        return p;
    }
    private final class HeaderIcon implements Icon {
        final int kind; final boolean unread;
        HeaderIcon(int kind, boolean unread) { this.kind = kind; this.unread = unread; }
        public int getIconWidth() { return 18; }
        public int getIconHeight() { return 18; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.translate(x, y); g.setColor(c.getForeground()); g.setStroke(new BasicStroke(1.6f));
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (kind == 0) { g.drawArc(3, 3, 12, 12, 35, 285); g.drawLine(15, 2, 15, 7); g.drawLine(15, 7, 10, 7); }
                else if (kind == 1) { g.drawArc(5, 3, 8, 10, 0, 180); g.drawLine(5, 8, 3, 13); g.drawLine(13, 8, 15, 13); g.drawLine(3, 13, 15, 13); g.fillOval(8, 15, 3, 2); if (unread) { g.setColor(GOLD); g.fillOval(13, 1, 5, 5); } }
                else { g.drawOval(5, 5, 8, 8); g.drawOval(8, 8, 2, 2); for (int i = 0; i < 8; i++) { g.rotate(Math.PI / 4, 9, 9); g.drawLine(9, 2, 9, 5); } }
            } finally { g.dispose(); }
        }
    }
    private JButton button(String text, String description, Runnable action) {
        JButton b = visuals.button(text, action);
        b.setToolTipText(description); b.getAccessibleContext().setAccessibleName(description);
        return b;
    }
}

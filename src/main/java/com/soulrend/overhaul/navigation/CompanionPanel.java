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
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** EDT-only presentation shell. The coordinator owns identity, transport and legacy actions. */
public final class CompanionPanel extends JPanel {
    public enum State {
        LOADING("Loading your events", "One moment…"),
        READY("No events yet", "This character isn't signed up for an event. Sign up on the Soulrend website and it shows up here by itself."),
        UNLINKED("Character not linked", "Add this character to your profile on the Soulrend website. It then shows up here by itself."),
        INELIGIBLE("No events for this character", "Try another character, or check the event on the website."),
        OFFLINE("Can't reach Soulrend", "The website isn't answering right now. We'll keep trying."),
        MALFORMED("Something went wrong", "The event list didn't come through. Try again in a moment."),
        RATE_LIMITED("Just a moment", "That was a lot of refreshes. Your events come back by themselves."),
        EXPIRED("Please connect again", "Your connection to Soulrend has ended."),
        PAUSED("This character is paused", "Press Account to track it again."),
        INCOMPATIBLE("Event list unavailable", "This plugin version can't show the event list. Your bingo board still works.");
        final String title, message;
        State(String title, String message) { this.title = title; this.message = message; }
        /** Short text for the connection line. */
        public String label() { return this == LOADING ? "Checking connection" : this == READY ? "Connected" : title; }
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
    private final JLabel character, website;
    private final JScrollPane scroll;
    private final JLabel connection;
    private final JButton inbox, refresh, accountButton;
    private final JPanel tabs = new JPanel(new GridLayout(1, 3, 3, 0));
    private final Map<EventKey, EventDescriptor> rows = new LinkedHashMap<>();
    private final JComponent activity, profile;
    private State state = State.LOADING;
    private EventKey selected;
    /** The running event that was last opened without a click, or left again. */
    private EventKey opened;
    private Supplier<EventKey> playing = () -> null;
    private EventRenderer renderer;
    private EventDescriptor renderedDescriptor;
    private String tab = "Events";
    private boolean completedExpanded, visible = true, disposed;
    private long viewGeneration;
    private int listScroll, detailScroll;
    /** A coordinator-owned view shown in place of the tab body, such as a board or the inbox. */
    private JComponent page;
    private Runnable pageClosed;
    /** Shown instead of the events while nobody is playing on a connected account, or null. */
    private JComponent lobby;
    private final Map<State, Map.Entry<String, Runnable>> stateActions = new EnumMap<>(State.class);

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
        scroll = new JScrollPane(list); scroll.getViewport().setBackground(BG);
        connection = label("Disconnected", MUTED);
        this.actions = Objects.requireNonNull(actions); this.registry = Objects.requireNonNull(registry);
        this.activity = Objects.requireNonNull(activity); this.profile = Objects.requireNonNull(profile);
        setBackground(BG); setBorder(new EmptyBorder(6, 6, 6, 6));
        JPanel header = column(BG);
        JLabel title = label("Soulrend", GOLD); title.setFont(title.getFont().deriveFont(Font.BOLD, 19f));
        JPanel controls = new JPanel(new GridLayout(1, 3, 3, 0)); controls.setOpaque(false);
        refresh = button("", "Refresh events", onRefresh); refresh.setIcon(new HeaderIcon(0, false));
        inbox = button("", "Notifications", onInbox); inbox.setIcon(new HeaderIcon(1, false));
        JButton settings = button("", "Settings", onSettings); settings.setIcon(new HeaderIcon(2, false));
        controls.add(refresh); controls.add(inbox); controls.add(settings);
        header.add(row(title, controls));
        header.add(Box.createVerticalStrut(6));
        account.setBorder(new EmptyBorder(6, 8, 6, 6));
        character = label("No character linked", TEXT); character.setFont(character.getFont().deriveFont(Font.BOLD));
        website = label("", MUTED); website.setVisible(false);
        JPanel identity = column(SURFACE);
        identity.add(character); identity.add(website); identity.add(connection);
        accountButton = button("Account", "Manage account", onAccount);
        account.add(row(identity, accountButton));
        header.add(account);
        tabs.setOpaque(false); tabs.setAlignmentX(LEFT_ALIGNMENT);
        for (String name : List.of("Events", "Activity", "Profile")) tabs.add(button(name, name, () -> navigate(name)));
        header.add(Box.createVerticalStrut(6)); header.add(tabs); add(header, BorderLayout.NORTH);
        scroll.setBorder(null); scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16); body.add(scroll); add(body, BorderLayout.CENTER);
        render();
    }
    public void updateAccount(String character, Icon accountType, String websiteAccount, String status, int unread) {
        edt(); if (disposed) return;
        boolean linked = character != null && !character.isBlank();
        text(this.character, linked ? character : "No character linked");
        this.character.setIcon(accountType);
        boolean named = websiteAccount != null && !websiteAccount.isBlank();
        text(website, named ? "Soulrend: " + websiteAccount : ""); website.setVisible(named);
        text(connection, status == null ? "Disconnected" : status);
        account.revalidate(); account.repaint();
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
        if (state == State.READY && selected != null && !rows.containsKey(selected)) selected = null;
        // Someone in a running event wants to see it, not a list of one. Once: after "Events" the list stays.
        EventKey current = state == State.READY ? currentEvent() : null;
        if (selected == null && current != null && !current.equals(opened)) {
            selected = opened = current; detailScroll = 0;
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

    /** The event with a round going on right now, or null. */
    public void playing(Supplier<EventKey> event) { edt(); playing = Objects.requireNonNull(event); }

    /** The one running event this character is in. With several, the one with a round going on, or null. */
    private EventKey currentEvent() {
        List<EventKey> running = new ArrayList<>();
        for (EventDescriptor row : rows.values())
            if (row.phase() == EventDescriptor.Phase.ACTIVE && row.registration() == EventDescriptor.Registration.ACCEPTED) running.add(row.key());
        EventKey round = playing.get();
        return running.size() == 1 ? running.get(0) : running.contains(round) ? round : null;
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
        rows.clear(); selected = null; opened = null;
        listScroll = 0; detailScroll = 0; completedExpanded = false; state = State.LOADING; tab = "Events"; page = null; pageClosed = null;
        updateAccount(null, null, null, "Disconnected", 0); render();
    }
    public JButton accountButton() { return accountButton; }
    /** A button under a state's message; READY is the empty event list. */
    public void stateAction(State when, String label, Runnable action) { stateActions.put(when, Map.entry(label, action)); }
    /** Show a view under the same header until the player goes back or picks a tab. Snapshots leave it alone. */
    public void showPage(JComponent next, Runnable onClosed) {
        edt(); if (disposed) return;
        saveScroll(); page = Objects.requireNonNull(next); pageClosed = Objects.requireNonNull(onClosed);
        JPanel back = new JPanel(new BorderLayout()); back.setOpaque(false); back.setBorder(new EmptyBorder(0, 0, 6, 0));
        back.add(button("‹ Back", lobby == null ? "Back to " + tab.toLowerCase(Locale.ROOT) : "Back", this::closePage), BorderLayout.WEST);
        body.removeAll(); body.add(back, BorderLayout.NORTH); body.add(page, BorderLayout.CENTER);
        render(); body.revalidate(); body.repaint();
    }
    public void closePage() {
        edt(); if (disposed || page == null) return;
        Runnable closed = pageClosed;
        page = null; pageClosed = null;
        render(); closed.run();
    }
    /** There are no events to show yet, only the way to them, in the same frame. */
    public void showLobby(JComponent view) {
        edt(); if (disposed) return;
        lobby = Objects.requireNonNull(view);
        tabs.setVisible(false);
        render();
    }
    /** Without a Soulrend account there is no account line, inbox or anything to refresh. */
    public void lobbyAccount(boolean signedIn) {
        edt(); if (disposed) return;
        account.setVisible(signedIn); inbox.setEnabled(signedIn); refresh.setEnabled(signedIn);
    }
    private void navigate(String next) {
        if (disposed || lobby != null || page == null && next.equals(tab)) return;
        saveScroll(); tab = next;
        if (page != null) closePage(); else render();
    }
    private void saveScroll() {
        if (page != null || !"Events".equals(tab) || state != State.READY) return;
        if (selected == null) listScroll = scroll.getVerticalScrollBar().getValue();
        else detailScroll = scroll.getVerticalScrollBar().getValue();
    }
    private void render() {
        long generation = ++viewGeneration;
        if (lobby == null) refresh.setEnabled(state != State.LOADING || page != null);
        for (Component component : tabs.getComponents()) if (component instanceof JButton) {
            JButton b = (JButton) component; b.setSelected(b.getText().equals(tab));
        }
        if (page != null) return;
        EventDescriptor detail = state == State.READY && "Events".equals(tab) ? rows.get(selected) : null;
        if (renderer != null && (detail == null || !detail.key().equals(renderedDescriptor.key()) || !registry.find(detail).isPresent())) releaseRenderer();
        body.removeAll(); list.removeAll();
        if (lobby != null) { list.add(lobby); body.add(scroll); }
        else if (!"Events".equals(tab)) body.add("Activity".equals(tab) ? activity : profile);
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
    private void addState(State value) {
        JPanel card = card(value.title, value.message); list.add(card);
        Map.Entry<String, Runnable> action = stateActions.get(value);
        if (action != null) {
            card.add(Box.createVerticalStrut(6)); card.add(wide(action.getKey(), action.getKey(), action.getValue()));
        }
    }
    private void group(String title, EventDescriptor.Phase phase, boolean expanded) {
        List<EventDescriptor> events = new ArrayList<>();
        for (EventDescriptor row : rows.values()) if (row.phase() == phase) events.add(row);
        // Accepted before awaiting approval; server order is kept otherwise.
        events.sort(Comparator.comparing(row -> row.registration() != EventDescriptor.Registration.ACCEPTED));
        if (events.isEmpty()) return;
        if (phase == EventDescriptor.Phase.COMPLETED) list.add(identifyAction(button((expanded ? "− " : "+ ") + title + " (" + events.size() + ")", title, () -> { saveScroll(); completedExpanded = !completedExpanded; render(); }), null, "completed-group"));
        else list.add(label(title + " (" + events.size() + ")", GOLD));
        list.add(Box.createVerticalStrut(4));
        if (expanded) for (EventDescriptor row : events) {
            JPanel card = eventCard(row);
            card.add(Box.createVerticalStrut(6)); card.add(identifyAction(wide("View event", "View " + row.name(), () -> { if (!disposed && state == State.READY && rows.containsKey(row.key())) { saveScroll(); selected = row.key(); detailScroll = 0; render(); } }), row.key(), "view-event"));
            list.add(card); list.add(Box.createVerticalStrut(6));
        }
    }
    private JPanel eventCard(EventDescriptor row) {
        JPanel card = card(row.name(), type(row.key()) + " · " + readable(row.phase()));
        card.add(Box.createVerticalStrut(3)); card.add(participation(row));
        String timing = timing(row, Instant.now().getEpochSecond());
        if (timing != null) card.add(wrap(timing, MUTED));
        return card;
    }
    /** One plain line instead of separate registration and eligibility fields. */
    private JTextArea participation(EventDescriptor row) {
        VisualTheme theme = visuals.theme();
        boolean over = row.phase() == EventDescriptor.Phase.COMPLETED || row.phase() == EventDescriptor.Phase.CANCELLED;
        boolean blocked = row.eligibility() == EventDescriptor.Eligibility.INELIGIBLE;
        switch (row.registration()) {
            case ACCEPTED: return blocked && !over ? wrap("Signed up, but this character can't take part", theme.warning)
                : wrap(over ? "You took part" : "You're in", theme.success);
            case PENDING: return wrap("Awaiting approval", theme.warning);
            default: return wrap("Registration status unavailable", MUTED);
        }
    }
    static String timing(EventDescriptor row, long now) {
        if (row.phase() == EventDescriptor.Phase.UPCOMING)
            return row.startsAt() == null ? "Not started yet" : row.startsAt() <= now ? "Starting soon" : "Starts in " + span(row.startsAt() - now);
        if (row.phase() == EventDescriptor.Phase.ACTIVE && row.endsAt() != null)
            return row.endsAt() <= now ? "Ending now" : "Ends in " + span(row.endsAt() - now);
        return null;
    }
    private static String span(long seconds) {
        long minutes = Math.max(1, seconds / 60), hours = minutes / 60, days = hours / 24;
        return days > 0 ? days + "d " + hours % 24 + "h" : hours > 0 ? hours + "h " + minutes % 60 + "m" : minutes + "m";
    }
    private void detail(EventDescriptor row) {
        list.add(identifyAction(button("‹ Events", "Back to event list", () -> { opened = currentEvent(); selected = null; render(); }), row.key(), "back"));
        list.add(Box.createVerticalStrut(6));
        JPanel card = eventCard(row); list.add(card);
        if (!row.description().isBlank()) { card.add(Box.createVerticalStrut(6)); card.add(wrap(row.description(), TEXT)); card.add(Box.createVerticalStrut(6)); }
        DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());
        if (row.startsAt() != null) card.add(wrap("Starts: " + format.format(Instant.ofEpochSecond(row.startsAt())), MUTED));
        if (row.endsAt() != null) card.add(wrap("Ends: " + format.format(Instant.ofEpochSecond(row.endsAt())), MUTED));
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
            renderedDescriptor = row; list.add(Box.createVerticalStrut(6)); list.add(reveal);
        }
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
    private static String type(EventKey key) { EventType known = EventType.of(key.type()); return known == null ? "Other event" : known.label; }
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
    private static void text(JLabel label, String value) {
        label.setText(value); label.setToolTipText(value.isEmpty() ? null : value);
        label.setMinimumSize(new Dimension(0, label.getPreferredSize().height));
    }
    /** Left part takes the spare width and clips with an ellipsis; right part keeps its size. */
    private static JPanel row(JComponent left, JComponent right) {
        JPanel line = new JPanel(new BorderLayout(6, 0)) {
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        };
        line.setOpaque(false); line.setAlignmentX(LEFT_ALIGNMENT);
        JPanel end = new JPanel(new GridBagLayout()); end.setOpaque(false); end.add(right);
        line.add(left, BorderLayout.CENTER); line.add(end, BorderLayout.EAST);
        return line;
    }
    private JButton wide(String text, String description, Runnable action) {
        return describe(visuals.wideButton(text, action), description);
    }
    private JButton button(String text, String description, Runnable action) {
        return describe(visuals.button(text, action), description);
    }
    private static JButton describe(JButton b, String description) {
        b.setToolTipText(description); b.getAccessibleContext().setAccessibleName(description);
        return b;
    }
}

package com.soulrend.overhaul.profile;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.Dimension;
import java.awt.Font;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/**
 * Session 7 presentation only. No transport, account credentials, capture controller or
 * storage. Construct and call on EDT. Owner supplies authorized, scoped snapshots and
 * the existing local configuration adapter; never infer identity or consent here.
 */
public final class PlayerExperience {
    private final com.soulrend.overhaul.visual.VisualTheme theme;
    public enum Verification { UNKNOWN, VERIFIED, PAUSED, OTHER_ACCOUNT, SIGNED_OUT }
    public enum Capture { UNKNOWN, INACTIVE, CLASSIC_ACTIVE, COMPETITION_ACTIVE }
    public enum Consent { UNKNOWN, NOT_REVIEWED, DECLINED, ENABLED }
    public enum Environment { UNKNOWN, STAGING, PRODUCTION }
    public enum Connection { UNKNOWN, CONNECTED, OFFLINE, REVOKED, PAUSED }
    public enum Transport { UNKNOWN, ACTIVE, INACTIVE, UNAVAILABLE }
    public enum AwardState { LOCKED, EARNED }
    public enum Preference {
        POPUP_ANIMATIONS("bingoPopupAnimations", "Animate bingo notifications"),
        SELF_POPUP("selfTileBanner", "My objective popups"),
        TEAM_POPUP("teamCompletionBanner", "Team completion popups"),
        UNLOCK_POPUP("bingoUnlockPopups", "Objective unlock popups"),
        CAPTURE_POPUP("evidenceCaptureBanner", "Evidence capture popup (display only)"),
        POPUP_SIZE("bingoPopupScale", "Popup size (%)", 75, 150),
        SOUND("bannerSound", "Notification sounds"),
        VOLUME("bannerSoundVolume", "Sound volume (%)", 0, 100),
        OWN_SOUND("ownProgressSound", "My objective sound"),
        TEAM_SOUND("teammateProgressSound", "Teammate progress sound"),
        COMPLETION_SOUND("bingoCompletionSound", "Objective completion sound"),
        VICTORY_SOUND("teamBingoCompleteSound", "Team victory sound"),
        ONE_PANEL("trackerOnePanel", "Group pinned tiles into one panel");
        public final String key, label;
        final int min, max;
        Preference(String key, String label) { this(key, label, -1, -1); }
        Preference(String key, String label, int min, int max) {
            this.key = key; this.label = label; this.min = min; this.max = max;
        }
        boolean valid(Object value) {
            return min < 0 ? value instanceof Boolean :
                value instanceof Integer && (Integer) value >= min && (Integer) value <= max;
        }
    }

    /** Nonblocking local RuneLite config access only. Null means unavailable, not a default. */
    public interface Settings {
        Object read(Preference key);
        void write(Preference key, Object value);
    }

    public static final class Award {
        public final String name, description;
        public final AwardState state;
        public Award(String name, String description, AwardState state) {
            this.name = Objects.requireNonNull(name);
            this.description = Objects.requireNonNull(description);
            this.state = Objects.requireNonNull(state);
        }
    }

    public static final class Profile {
        public final String account, character, accountType;
        public final List<String> linked, participation, history, statistics;
        public final List<Award> awards;
        /** Caller must filter ownership, visibility and compliance before constructing. */
        public Profile(String account, String character, String accountType, List<String> linked,
                       List<String> participation, List<String> history, List<String> statistics,
                       List<Award> awards) {
            this.account = account; this.character = character; this.accountType = accountType;
            this.linked = copy(linked); this.participation = copy(participation);
            this.history = copy(history); this.statistics = copy(statistics);
            this.awards = copy(awards);
        }
        private static <T> List<T> copy(List<T> value) {
            return value == null ? List.of() : List.copyOf(value);
        }
    }

    public static final class Diagnostics {
        public final String version;
        public final Environment environment;
        public final Connection connection;
        public final Transport socket, fallback;
        public final Verification verification;
        public final Instant lastSync;
        public final Long pending;
        public Diagnostics(String version, Environment environment, Connection connection,
                           Transport socket, Transport fallback, Verification verification,
                           Instant lastSync, Long pending) {
            // Accept only the packaged numeric version and the known development suffix.
            this.version = version != null && version.matches("[0-9]{1,6}(\\.[0-9]{1,6}){1,3}(-dev)?")
                ? version : "Unknown";
            this.environment = Objects.requireNonNull(environment);
            this.connection = Objects.requireNonNull(connection);
            this.socket = Objects.requireNonNull(socket);
            this.fallback = Objects.requireNonNull(fallback);
            this.verification = Objects.requireNonNull(verification);
            this.lastSync = lastSync;
            this.pending = pending != null && pending >= 0 ? pending : null;
        }
        /** Field allowlist; never export profile, identifiers, raw errors or arbitrary URLs. */
        public String export() {
            return "Soulrend " + version + "\nEnvironment: " + environment +
                "\nConnection: " + connection + "\nWebSocket: " + socket +
                "\nHTTP fallback: " + fallback + "\nVerification: " + verification +
                "\nLast successful sync: " + (lastSync == null ? "Unknown" : lastSync) +
                "\nPending evidence: " + (pending == null ? "Unknown" : pending);
        }
    }

    private final JPanel profile = column(), awards = column(), settings = column(),
        privacy = column(), diagnostics = column();
    private final Settings store;
    private final Runnable reviewConsent, refreshConnection;
    private final JTextArea saveStatus = text("");
    private long generation;
    private boolean awaiting, disposed;

    public PlayerExperience(Settings store, Runnable reviewConsent, Runnable refreshConnection) {
        this(store, reviewConsent, refreshConnection, com.soulrend.overhaul.visual.VisualTheme.OBSIDIAN);
    }

    public PlayerExperience(Settings store, Runnable reviewConsent, Runnable refreshConnection,
                            com.soulrend.overhaul.visual.VisualTheme theme) {
        edt();
        this.theme = Objects.requireNonNull(theme);
        this.store = Objects.requireNonNull(store);
        this.reviewConsent = reviewConsent;
        this.refreshConnection = refreshConnection;
        invalidate();
        refreshSettings();
    }

    public JComponent profilePanel() { edt(); return profile; }
    public JComponent awardsPanel() { edt(); return awards; }
    public JComponent settingsPanel() { edt(); return settings; }
    public JComponent privacyPanel() { edt(); return privacy; }
    public JComponent diagnosticsPanel() { edt(); return diagnostics; }

    /** Invalidate on every account/character/site change, refresh, logout and shutdown. */
    public long invalidate() {
        edt();
        if (disposed) throw new IllegalStateException("Disposed");
        awaiting = true;
        generation++;
        render(null, Consent.UNKNOWN, Capture.UNKNOWN, null, null);
        return generation;
    }

    /** Accept exactly one response for current generation; stale identities are never rendered. */
    public boolean publish(long scope, Profile value, Consent consent, Capture capture, Diagnostics state) {
        return publish(scope, value, consent, capture, state, null);
    }

    /** captureEvent is a current, authorized event display name, never a hidden event. */
    public boolean publish(long scope, Profile value, Consent consent, Capture capture, Diagnostics state, String captureEvent) {
        edt();
        if (disposed || !awaiting || scope != generation) return false;
        Objects.requireNonNull(consent); Objects.requireNonNull(capture);
        awaiting = false;
        // An unknown or unverified identity never reveals personal history or awards.
        Profile allowed = state != null && state.verification == Verification.VERIFIED
            && state.connection == Connection.CONNECTED ? value : null;
        render(allowed, consent, capture, state, allowed == null ? null : captureEvent);
        return true;
    }

    public void dispose() {
        edt();
        if (disposed) return;
        invalidate();
        disposed = true;
        awaiting = false;
        for (JPanel panel : List.of(profile, awards, settings, privacy, diagnostics)) {
            panel.removeAll(); panel.revalidate(); panel.repaint();
        }
    }

    private void render(Profile value, Consent consent, Capture capture, Diagnostics state, String captureEvent) {
        reset(profile, "Player profile");
        reset(awards, "Achievements & awards");
        reset(privacy, "Privacy centre");
        reset(diagnostics, "Connection diagnostics");
        if (value == null) {
            add(profile, "No verified profile available.");
            add(awards, "No verified awards available.");
        } else {
            add(profile, "Soulrend account: " + known(value.account));
            add(profile, "Current character: " + known(value.character));
            add(profile, "Account type: " + known(value.accountType));
            section(profile, "Linked characters", value.linked);
            section(profile, "Event participation", value.participation);
            section(profile, "Personal statistics", value.statistics);
            section(profile, "Competition history", value.history);
            if (value.awards.isEmpty()) add(awards, "No award data available.");
            for (Award award : value.awards) {
                JPanel card = column();
                card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createEtchedBorder(), new EmptyBorder(8, 8, 8, 8)));
                heading(card, award.state == AwardState.EARNED ? "Earned" : "Locked");
                add(card, award.name);
                add(card, award.description);
                awards.add(card);
                awards.add(Box.createVerticalStrut(8));
            }
        }
        add(privacy, "Connected account: " + (value == null ? "Unknown" : known(value.account)));
        add(privacy, "Current character: " + (value == null ? "Unknown" : known(value.character)));
        heading(privacy, capture == Capture.CLASSIC_ACTIVE || capture == Capture.COMPETITION_ACTIVE
            ? "RECORDING ACTIVE" : capture == Capture.INACTIVE ? "Recording inactive" : "Recording state unknown");
        add(privacy, "Capture type: " + label(capture) + "\nScreenshot consent: " + label(consent));
        if (capture == Capture.CLASSIC_ACTIVE || capture == Capture.COMPETITION_ACTIVE)
            add(privacy, "Recording event: " + known(captureEvent));
        add(privacy, "Classic Bingo: matching event activity and proof screenshots may be sent when authorized. "
            + "Existing screenshot redaction and consent apply. Live previews are separately controlled.");
        add(privacy, "Competition attempts: an explicitly started, authorized attempt may collect inventory, worn "
            + "items, ticks and kill evidence until it ends or is aborted. Opening an event does not start capture.");
        add(privacy, "The configured Soulrend service receives authorized data and your IP address. "
            + "Destination: " + (state == null ? "Unknown" : label(state.environment)) + ".");
        add(privacy, "Pending evidence: " + (state == null || state.pending == null ? "Unknown" : state.pending)
            + ". Existing consent, queue and identity rules govern retries; this panel does not upload or delete evidence.");
        action(privacy, "Review screenshot consent", reviewConsent, state != null
            && state.connection == Connection.CONNECTED && state.verification == Verification.VERIFIED);
        if (state == null) add(diagnostics, "Connection information unavailable.");
        else {
            if (state.connection == Connection.REVOKED) add(diagnostics, "Reconnect using the existing account menu.");
            if (state.connection == Connection.OFFLINE) add(diagnostics, "Check your network and configured environment.");
            if (state.socket == Transport.UNAVAILABLE) add(diagnostics, "Check fallback status; live updates may be delayed.");
            JTextArea export = text(state.export());
            export.getAccessibleContext().setAccessibleName("Sanitized diagnostic export");
            action(diagnostics, "Select diagnostic report", () -> {
                export.requestFocusInWindow(); export.selectAll();
            }, true);
            add(diagnostics, "Copy selected report using your usual copy shortcut.");
            diagnostics.add(export);
        }
        action(diagnostics, "Refresh connection status", refreshConnection, true);
        for (JPanel panel : List.of(profile, awards, privacy, diagnostics)) {
            applyTheme(panel); panel.revalidate(); panel.repaint();
        }
    }

    /** Re-read on view entry or external config change. No polling, duplicate persistence or consent edits. */
    public void refreshSettings() {
        edt();
        if (disposed) return;
        reset(settings, "Settings");
        heading(settings, "General"); add(settings, "Account and server: use the existing connection controls.");
        heading(settings, "Appearance"); controls(Preference.POPUP_ANIMATIONS);
        add(settings, "Theme, animation profile and reduced motion are in Companion appearance.");
        heading(settings, "Events"); add(settings, "Event artwork controls await shared configuration.");
        heading(settings, "Classic Bingo"); controls(Preference.CAPTURE_POPUP);
        heading(settings, "Competitions"); add(settings, "No independent competition settings are available yet.");
        heading(settings, "Notifications"); controls(Preference.SELF_POPUP, Preference.TEAM_POPUP,
            Preference.UNLOCK_POPUP, Preference.POPUP_SIZE);
        add(settings, "Notification duration awaits shared configuration.");
        heading(settings, "Sounds"); controls(Preference.SOUND, Preference.VOLUME, Preference.OWN_SOUND,
            Preference.TEAM_SOUND, Preference.COMPLETION_SOUND, Preference.VICTORY_SOUND);
        heading(settings, "Overlays"); controls(Preference.ONE_PANEL);
        add(settings, "Overlay visibility remains in existing pin controls.");
        heading(settings, "Privacy"); add(settings, "Review consent and redaction using existing privacy controls.");
        heading(settings, "Advanced"); add(settings, "Connection information is in diagnostics.");
        saveStatus.setText("");
        settings.add(saveStatus);
        applyTheme(settings);
        settings.revalidate(); settings.repaint();
    }

    private void applyTheme(Component component) {
        component.setForeground(theme.text);
        if (component instanceof JPanel) component.setBackground(theme.background);
        else if (component instanceof AbstractButton || component instanceof JComboBox || component instanceof JSpinner)
            component.setBackground(theme.raised);
        if (component instanceof Container)
            for (Component child : ((Container)component).getComponents()) applyTheme(child);
    }

    private void controls(Preference... keys) {
        for (Preference key : keys) {
            Object value;
            try { value = store.read(key); } catch (RuntimeException ex) { value = null; }
            if (!key.valid(value)) { add(settings, key.label + " (unavailable)"); continue; }
            if (value instanceof Boolean) {
                JCheckBox box = new JCheckBox("", (Boolean) value);
                box.getAccessibleContext().setAccessibleName(key.label);
                JTextArea label = text(key.label);
                JPanel row = new JPanel(new BorderLayout(4, 0)) {
                    @Override public Dimension getPreferredSize() {
                        int width = Math.max(1, getWidth() - box.getPreferredSize().width - 4);
                        return new Dimension(getWidth(), Math.max(measure(label, width), box.getPreferredSize().height));
                    }
                };
                row.setOpaque(false); row.setAlignmentX(Component.LEFT_ALIGNMENT);
                row.add(label, BorderLayout.CENTER); row.add(box, BorderLayout.EAST);
                settings.add(row);
                box.addActionListener(e -> {
                    if (row.getParent() == settings) save(key, box.isSelected(), () -> {
                        Object previous = store.read(key);
                        if (!key.valid(previous)) throw new IllegalStateException();
                        box.setSelected((Boolean) previous);
                    });
                });
            } else {
                add(settings, key.label);
                JSpinner spinner = new JSpinner(new SpinnerNumberModel((int) value, key.min, key.max, 1));
                spinner.getAccessibleContext().setAccessibleName(key.label);
                spinner.setMaximumSize(new Dimension(Integer.MAX_VALUE, spinner.getPreferredSize().height));
                settings.add(spinner);
                spinner.addChangeListener(e -> {
                    if (spinner.getParent() == settings) save(key, spinner.getValue(), () -> spinner.setValue(store.read(key)));
                });
            }
        }
    }

    private boolean saving;
    private void save(Preference key, Object value, Runnable restore) {
        if (disposed || saving || !key.valid(value)) return;
        saving = true;
        try {
            store.write(key, value);
            if (!Objects.equals(store.read(key), value)) throw new IllegalStateException();
            saveStatus.setText("Saved.");
        } catch (RuntimeException ex) {
            try { restore.run(); } catch (RuntimeException ignored) { refreshSettings(); }
            saveStatus.setText("Setting could not be verified. Reopen settings to retry.");
        } finally { saving = false; }
    }

    private static void edt() {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("EDT required");
    }
    private static int measure(Component child, int width) {
        Dimension old = child.getSize();
        try {
            child.setSize(width, child instanceof JTextArea ? Short.MAX_VALUE : old.height);
            return child.getPreferredSize().height;
        } finally { child.setSize(old); }
    }

    /** Local layout: measure wrapped text at actual sidebar width; never stretch rows vertically. */
    private static final class WidthStack implements LayoutManager {
        @Override public void addLayoutComponent(String name, Component child) { }
        @Override public void removeLayoutComponent(Component child) { }
        private int width(Container parent) { return parent.getWidth() > 0 ? parent.getWidth() : 225; }
        @Override public Dimension preferredLayoutSize(Container parent) {
            Insets in = parent.getInsets();
            int width = width(parent), inner = Math.max(1, width - in.left - in.right);
            int y = in.top + in.bottom;
            for (Component child : parent.getComponents()) if (child.isVisible()) y += measure(child, inner);
            return new Dimension(width, y);
        }
        @Override public Dimension minimumLayoutSize(Container parent) { return new Dimension(0, 0); }
        @Override public void layoutContainer(Container parent) {
            Insets in = parent.getInsets();
            int inner = Math.max(1, parent.getWidth() - in.left - in.right), y = in.top;
            for (Component child : parent.getComponents()) if (child.isVisible()) {
                int height = measure(child, inner);
                child.setBounds(in.left, y, inner, height);
                y += height;
            }
        }
    }
    private static final class ScrollColumn extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, (orientation == SwingConstants.VERTICAL ? visible.height : visible.width) - 16);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }
    private static JPanel column() {
        JPanel panel = new ScrollColumn();
        panel.setLayout(new WidthStack());
        panel.setBorder(new EmptyBorder(8, 8, 8, 8));
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return panel;
    }
    private static JTextArea text(String value) {
        JTextArea area = new JTextArea(value);
        area.setEditable(false); area.setOpaque(false); area.setLineWrap(true); area.setWrapStyleWord(true);
        Font font = UIManager.getFont("Label.font");
        if (font != null) area.setFont(font);
        area.setAlignmentX(Component.LEFT_ALIGNMENT);
        area.setBorder(new EmptyBorder(2, 0, 6, 0));
        return area;
    }
    private static void reset(JPanel panel, String title) { panel.removeAll(); heading(panel, title); }
    private static void heading(JPanel panel, String title) {
        JTextArea area = text(title); area.setFont(area.getFont().deriveFont(Font.BOLD)); panel.add(area);
    }
    private static void add(JPanel panel, String value) { panel.add(text(value)); }
    private static void section(JPanel panel, String title, List<String> values) {
        heading(panel, title);
        if (values.isEmpty()) add(panel, "No data available.");
        else for (String value : values) add(panel, value);
    }
    private void action(JPanel panel, String name, Runnable callback, boolean enabled) {
        JButton button = new JButton(name);
        button.setMargin(new java.awt.Insets(4, 5, 4, 5));
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.setEnabled(enabled && callback != null);
        button.addActionListener(e -> { if (!disposed && button.getParent() == panel && callback != null) callback.run(); });
        panel.add(button);
    }
    private static String known(String value) { return value == null || value.isBlank() ? "Unknown" : value; }
    private static String label(Enum<?> value) { return value.name().replace('_', ' ').toLowerCase(java.util.Locale.ROOT); }
}

package com.soulrend;

import com.soulrend.overhaul.*;
import com.soulrend.overhaul.navigation.CompanionPanel;
import com.soulrend.overhaul.notifications.ActivityPanel;
import com.soulrend.overhaul.notifications.EventActivity;
import com.soulrend.overhaul.profile.PlayerExperience;
import com.soulrend.overhaul.visual.VisualComponents;
import com.soulrend.overhaul.visual.VisualTheme;
import com.soulrend.overhaul.visual.VisualMotion;
import net.runelite.client.util.LinkBrowser;

import javax.swing.*;
import java.awt.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

/**
 * EDT-owned event companion: the one sidebar for every event type. The bingo board, inbox and sign-in
 * are {@link SoulrendSidebarPanel}'s own controls, shown as pages inside this frame.
 */
final class CompanionSidebarSession implements AutoCloseable, EventActions {
    private final SoulrendSidebarPanel owner;
    private final BingoApiClient api;
    private final String token, character;
    /** Nobody is signed in on a tracked character yet, so there are no events to list. */
    final boolean lobby;
    private enum Page { NONE, BOARD, INBOX }
    private Page page = Page.NONE;
    private final EventCatalog catalog = new EventCatalog();
    private final ActivityPanel activity;
    private final VisualTheme theme;
    private final VisualMotion.Profile motion;
    private final boolean reducedMotion;
    private final PlayerExperience profile;
    private final CompanionPanel panel;
    private final VisualComponents visuals;
    private final LobbyView lobbyView;
    private CompanionCatalogResponse current;
    private Instant lastSync;
    private long nextRead, readStarted;
    private boolean reading, readAgain, closed;
    private int unread;

    CompanionSidebarSession(SoulrendSidebarPanel owner, String token, String character) {
        this.owner = owner; this.api = owner.api; this.token = token; this.character = character;
        this.lobby = !api.trackerIdentityMatches(token, character);
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("EDT required");
        Font font = UIManager.getFont("Label.font");
        if (font == null) font = new Font(Font.DIALOG, Font.PLAIN, 12);
        theme = preference(VisualTheme.class, "companionTheme", VisualTheme.OBSIDIAN);
        motion = preference(VisualMotion.Profile.class, "companionMotion", VisualMotion.Profile.BALANCED);
        reducedMotion = !"false".equals(owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "companionReducedMotion"));
        activity = new ActivityPanel(theme);
        visuals = new VisualComponents(theme,
            new VisualTheme.Fonts(font, font.deriveFont(11f), font.deriveFont(Font.BOLD)));
        profile = new PlayerExperience(new PlayerExperience.Settings() {
            @Override public Object read(PlayerExperience.Preference key) {
                String value = owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, key.key);
                if (value == null) return null;
                if ("true".equals(value) || "false".equals(value)) return Boolean.valueOf(value);
                try { return Integer.valueOf(value); } catch (NumberFormatException ignored) { return null; }
            }
            @Override public void write(PlayerExperience.Preference key, Object value) {
                if (!valid()) throw new IllegalStateException("Identity changed");
                owner.configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, key.key, value);
            }
        }, () -> refresh(true), theme);
        panel = new CompanionPanel(this, new EventRendererRegistry(
            Arrays.stream(EventType.values()).map(type -> factory(type.wire)).collect(Collectors.toList())),
            activity, profileView(), () -> refresh(true),
            this::toggleInbox, this::settings, this::accountMenu, theme, motion, reducedMotion);
        panel.stateAction(CompanionPanel.State.INCOMPATIBLE, "Open bingo board", () -> openPage(Page.BOARD, 0));
        panel.stateAction(CompanionPanel.State.READY, "Open Soulrend website", owner::openWebsite);
        panel.stateAction(CompanionPanel.State.UNLINKED, "Open Soulrend website", owner::openWebsite);
        panel.stateAction(CompanionPanel.State.EXPIRED, "Connect again", owner::reconnect);
        for (CompanionPanel.State failed : List.of(CompanionPanel.State.OFFLINE, CompanionPanel.State.MALFORMED))
            panel.stateAction(failed, "Try again", () -> refresh(true));
        lobbyView = lobby ? new LobbyView(owner, visuals) : null;
        if (lobby) panel.showLobby(lobbyView);
        else panel.updateAccount(character, null, null, "Checking connection", 0);
    }

    private <T extends Enum<T>> T preference(Class<T> type, String key, T fallback) {
        String value = owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, key);
        try { return value == null ? fallback : Enum.valueOf(type, value); }
        catch (IllegalArgumentException ex) { return fallback; }
    }

    JComponent component() { return panel; }

    void renderLobby(LobbyView.State state, String note, String code) {
        boolean signedIn = !api.needsSignIn();
        panel.lobbyAccount(signedIn);
        if (signedIn) panel.updateAccount(character == null ? "Not in the game" : character, null, owner.connectedWebsiteUser,
            state == LobbyView.State.UNREACHABLE ? "Trying again" : state == LobbyView.State.PAUSED ? "Paused" : "Connected", unread);
        lobbyView.show(state, note, code);
    }

    void signInExpiresIn(long seconds) { if (lobbyView != null) lobbyView.expiresIn(seconds); }

    boolean boardShown() { return page == Page.BOARD; }

    private void openPage(Page next, int eventId) {
        if (!valid() || lobby && next != Page.INBOX) return;
        page = next;
        panel.showPage(owner.companionPage(next == Page.INBOX, eventId), () -> {
            page = Page.NONE;
            refresh(true);
        });
        if (next == Page.BOARD) owner.readBingos(true);
    }

    private void toggleInbox() {
        if (!valid()) return;
        if (page == Page.INBOX) panel.closePage();
        else openPage(Page.INBOX, 0);
    }

    private void accountMenu() {
        if (!valid()) return;
        owner.refreshAccountRow();
        owner.showAccountMenu(panel.accountButton());
    }

    /** The outcome of an account action, on the connection line until the next read. */
    void accountNotice(String text) {
        if (!valid() || lobby || text == null || text.isEmpty()) return;
        panel.updateAccount(character, null, current == null ? null : current.username, text, unread);
    }

    private final JPanel pilotHost = new JPanel(new BorderLayout());
    private String pilotShown;
    private int pilotChanges;
    private boolean pilotOffered;
    /** The event page's clock, or null. */
    private Runnable clock;
    /** The open event page's round, or null. */
    private HuntPanel huntPanel;

    /** Mirrors the attempt recorder's state while the event page is open. */
    void refreshPilot() {
        if (huntPanel != null) huntPanel.refresh();
        if (clock != null) clock.run();
        BudgetPilotController pilot = owner.budgetPilot();
        // The website has something new about the player's attempts and their time.
        if (pilot != null && pilot.changes() != pilotChanges) {
            pilotChanges = pilot.changes();
            nextRead = 0;
        }
        if (pilot != null && pilotOffered && pilot.on() && !pilot.active() && pilot.waitingFor() == null) pilot.lookSoon();
        String text = pilot == null ? null : String.join("\n", String.valueOf(pilot.active()), String.valueOf(pilot.on()),
            String.valueOf(pilot.waitingFor()), pilot.status(), String.valueOf(pilot.setupGp()));
        if (Objects.equals(text, pilotShown)) return;
        pilotShown = text;
        pilotHost.removeAll();
        if (pilot != null) {
            JPanel controls = visuals.stack();
            controls.setOpaque(false);
            boolean running = pilot.active();
            var ready = CompanionCatalogResponse.GameplayState.RECORDING_READY;
            String boss = pilot.waitingFor();
            controls.add(running ? visuals.message("Recording", pilot.status(), VisualComponents.State.SUCCESS)
                : !pilot.on() ? visuals.message("Recording is off", "Turn on \"Record my attempts\" in the plugin settings to take part.", VisualComponents.State.NEUTRAL)
                : visuals.message(ready.title, boss == null ? ready.message : ready.message.replace("the boss", boss), VisualComponents.State.SUCCESS));
            if (!running && pilot.setupGp() >= 0) {
                controls.add(Box.createVerticalStrut(4));
                controls.add(visuals.body(String.format(Locale.ROOT, "Your setup now: %,d GP", pilot.setupGp())));
            }
            if (!running && !pilot.status().isEmpty()) {
                controls.add(Box.createVerticalStrut(4));
                controls.add(visuals.body(pilot.status()));
            }
            pilotHost.add(controls);
        }
        pilotHost.revalidate(); pilotHost.repaint();
    }
    boolean matches(String token, String character) {
        return !closed && Objects.equals(this.token, token) && Objects.equals(this.character, character)
            && lobby != api.trackerIdentityMatches(token, character);
    }
    private boolean valid() {
        return !closed && owner.onScreen && owner.companionSession == this
            && lobby != api.trackerIdentityMatches(token, character);
    }

    /** Coalesced scoped push/receipt: bypass the healthy polling deadline, never the outage
     * backoff. The normal refresh path discards a superseded in-flight response. */
    void liveInvalidated() {
        refresh(current == null || current.state == CompanionCatalogResponse.State.READY);
    }

    /** At most one read in flight; an open board is read instead of the event list, not beside it. */
    void refresh(boolean manual) {
        if (!valid()) return;
        if (boardShown()) { owner.readBingos(manual); return; }
        if (manual && page == Page.INBOX) owner.notificationPanel.refresh(true);
        if (lobby) {
            if (manual) owner.nextSessionProbeAt = 0;
            owner.refreshLobby();
            owner.refreshDeviceSessionIfDue();
            return;
        }
        if (reading) { if (manual) readAgain = true; return; }
        if (!manual && System.currentTimeMillis() < nextRead) return;
        reading = true;
        readStarted = System.currentTimeMillis();
        long ticket = catalog.beginRefresh();
        try {
            owner.interactive().execute(() -> {
                CompanionCatalogResponse result = api.companionCatalog(token, character);
                SwingUtilities.invokeLater(() -> {
                    if (!valid()) return;
                    reading = false;
                    if (readAgain) {
                        readAgain = false;
                        refresh(true);
                        return;
                    }
                    apply(ticket, result);
                });
            });
        } catch (RuntimeException unavailable) {
            reading = false;
            apply(ticket, CompanionCatalogResponse.failure(CompanionCatalogResponse.State.OFFLINE));
        }
    }

    private void apply(long ticket, CompanionCatalogResponse result) {
        if (!valid()) return;
        current = result;
        if (result.state == CompanionCatalogResponse.State.READY && !catalog.publish(ticket, result.events))
            current = CompanionCatalogResponse.failure(CompanionCatalogResponse.State.MALFORMED);
        if (current.state != CompanionCatalogResponse.State.READY) catalog.invalidate();
        else lastSync = Instant.now();
        // Counted from the start of a healthy read, so a slow answer does not cost a whole extra tick.
        nextRead = current.state == CompanionCatalogResponse.State.READY
            ? readStarted + (owner.data.liveBingoUpdates() ? SoulrendSidebarPanel.LIVE_READ_INTERVAL_MS
                : SoulrendSidebarPanel.LIST_READ_INTERVAL_MS)
            : System.currentTimeMillis() + 60_000L;
        CompanionPanel.State state = CompanionPanel.State.valueOf(current.state.name());
        panel.updateAccount(character, null, current.username, connectionLabel(), unread);
        panel.showSnapshot(state, current.events);
        // Full authorized snapshot only. The server has not supplied replay IDs/cursors.
        // Row-local IDs are never passed to ActivityStore, an overlay or a sound service.
        List<EventActivity> rows = new ArrayList<>();
        for (CompanionCatalogResponse.ProofActivity proof : current.activity) {
            String name = current.events.stream().filter(e -> e.key().equals(proof.key))
                .map(EventDescriptor::name).findFirst().orElse(null);
            if (name == null || name.replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim().isEmpty()) continue;
            EventActivity.Kind kind = "approved".equals(proof.status) ? EventActivity.Kind.PROOF_ACCEPTED
                : "rejected".equals(proof.status) ? EventActivity.Kind.PROOF_REJECTED : EventActivity.Kind.PROOF_SUBMITTED;
            EventActivity.Status status = "approved".equals(proof.status) ? EventActivity.Status.CONFIRMED
                : "rejected".equals(proof.status) ? EventActivity.Status.REJECTED : EventActivity.Status.UPLOADED;
            String id = "snapshot-row-" + rows.size();
            rows.add(new EventActivity(proof.key, name, id, id, kind, status, Instant.ofEpochSecond(proof.epoch),
                "approved".equals(proof.status) ? "Proof approved" : "rejected".equals(proof.status)
                ? "Proof rejected" : "Proof awaiting review", "", -1));
        }
        // Authorized own-attempt history is a read-only snapshot, not an alert feed.
        for (EventDescriptor event : current.events) {
            var budget = current.budgets.get(event.key());
            if (!event.allows(EventDescriptor.Capability.VIEW_DETAILS) || budget == null || event.name().replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim().isEmpty()) continue;
            for (var attempt : budget.attempts) {
                if ("capturing".equals(attempt.status) || "none".equals(attempt.verification) && !"invalid".equals(attempt.status)) continue;
                EventActivity.Status status = "invalid".equals(attempt.status) ? EventActivity.Status.INVALIDATED
                    : "verified".equals(attempt.verification) ? EventActivity.Status.CONFIRMED
                    : "rejected".equals(attempt.verification) ? EventActivity.Status.REJECTED : EventActivity.Status.UPLOADED;
                String id = "attempt-snapshot-" + attempt.number;
                rows.add(new EventActivity(event.key(), event.name(), id, id,
                    EventActivity.Kind.ATTEMPT_RECORDED, status, Instant.ofEpochSecond(attempt.ended == null ? attempt.started : attempt.ended),
                    "Attempt " + attempt.number + ("invalid".equals(attempt.status) ? " didn't count"
                        : "verified".equals(attempt.verification) ? " verified"
                        : "rejected".equals(attempt.verification) ? " rejected" : " waiting for a staff check"), "", -1));
            }
        }
        rows.sort(Comparator.comparing((EventActivity a) -> a.timestamp).reversed());
        activity.update(rows);
        updateProfile();
    }

    void notificationCount(int count) {
        unread = Math.max(0, count);
        if (!valid()) return;
        if (lobby) { owner.refreshLobby(); return; }
        panel.updateAccount(character, null, current == null ? null : current.username,
            connectionLabel(), unread);
    }

    private String connectionLabel() {
        if (current == null) return CompanionPanel.State.LOADING.label();
        if (current.state == CompanionCatalogResponse.State.READY && current.truncated) return "Connected · event list limited";
        return CompanionPanel.State.valueOf(current.state.name()).label();
    }

    private void updateProfile() {
        long generation = profile.invalidate();
        boolean verified = current != null && current.state == CompanionCatalogResponse.State.READY;
        PlayerExperience.Profile data = verified ? new PlayerExperience.Profile(current.username, character, null,
            List.of(), current.events.stream().filter(e -> e.allows(EventDescriptor.Capability.VIEW_BOARD)
                || e.registration() == EventDescriptor.Registration.ACCEPTED).map(EventDescriptor::name)
                .collect(java.util.stream.Collectors.toList()), List.of(), List.of(), List.of()) : null;
        PlayerExperience.Screenshots screenshots = "true".equals(owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "automaticEvidence"))
            ? PlayerExperience.Screenshots.ON : PlayerExperience.Screenshots.OFF;
        PlayerExperience.Connection connection = verified ? PlayerExperience.Connection.CONNECTED
            : current.state == CompanionCatalogResponse.State.EXPIRED ? PlayerExperience.Connection.REVOKED
            : current.state == CompanionCatalogResponse.State.PAUSED ? PlayerExperience.Connection.PAUSED
            : current.state == CompanionCatalogResponse.State.OFFLINE ? PlayerExperience.Connection.OFFLINE
            : PlayerExperience.Connection.UNKNOWN;
        PlayerExperience.Capture capture = owner.data.fromPlugin(p -> p.budgetPilot != null && p.budgetPilot.active(), false)
            ? PlayerExperience.Capture.COMPETITION_ACTIVE : PlayerExperience.Capture.UNKNOWN;
        profile.publish(generation, data, screenshots, capture, new PlayerExperience.Diagnostics(
            BingoApiClient.PLUGIN_VERSION, SoulrendBuild.STAGING_ONLY ? PlayerExperience.Environment.STAGING : PlayerExperience.Environment.PRODUCTION, connection,
            owner.data.liveBingoUpdates() ? PlayerExperience.Transport.ACTIVE : PlayerExperience.Transport.UNKNOWN,
            verified ? PlayerExperience.Transport.ACTIVE : PlayerExperience.Transport.UNKNOWN,
            verified ? PlayerExperience.Verification.VERIFIED : PlayerExperience.Verification.UNKNOWN,
            lastSync, null));
    }

    private JComponent profileView() {
        JPanel host = new JPanel(new BorderLayout(0, 6));
        host.setBackground(theme.background);
        // No server sends awards yet, so an always-empty Awards page is not offered.
        String[] names = {"Profile", "Privacy", "Diagnostics"};
        JComboBox<String> choices = new JComboBox<>(names);
        choices.getAccessibleContext().setAccessibleName("Profile section");
        CardLayout cards = new CardLayout();
        JPanel body = new JPanel(cards);
        JComponent[] views = {profile.profilePanel(), profile.privacyPanel(), profile.diagnosticsPanel()};
        for (int i = 0; i < names.length; i++) {
            JScrollPane scroll = new JScrollPane(views[i]);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setBorder(null);
            scroll.getViewport().setBackground(theme.background);
            body.add(scroll, names[i]);
        }
        choices.addActionListener(e -> cards.show(body, (String) choices.getSelectedItem()));
        host.add(choices, BorderLayout.NORTH); host.add(body, BorderLayout.CENTER);
        return host;
    }

    private void settings() {
        if (!valid()) return;
        profile.refreshSettings();
        JPanel preferences = visuals.card();
        preferences.add(visuals.heading("Appearance"));
        JComboBox<VisualTheme> themeChoice = new JComboBox<>(VisualTheme.values());
        themeChoice.setSelectedItem(theme);
        themeChoice.getAccessibleContext().setAccessibleName("Companion theme");
        JComboBox<VisualMotion.Profile> motionChoice = new JComboBox<>(VisualMotion.Profile.values());
        motionChoice.setSelectedItem(motion);
        motionChoice.getAccessibleContext().setAccessibleName("Animation profile");
        JCheckBox reduce = new JCheckBox("Reduce motion", reducedMotion);
        for (JComponent control : List.of(themeChoice, motionChoice, reduce)) control.setAlignmentX(Component.LEFT_ALIGNMENT);
        reduce.setOpaque(false); reduce.setForeground(theme.text);
        preferences.add(visuals.body("Theme")); preferences.add(themeChoice);
        preferences.add(visuals.body("Animations")); preferences.add(motionChoice);
        preferences.add(reduce);
        JPanel settings = visuals.stack();
        settings.add(preferences); settings.add(profile.settingsPanel());
        JScrollPane scroll = new JScrollPane(settings);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(270, 450));
        scroll.getViewport().setBackground(theme.background);
        SwingUtilities.invokeLater(() -> scroll.getViewport().setViewPosition(new Point(0, 0)));
        // Every switch below is saved as it is changed, so there is nothing to cancel.
        Object[] done = {"Done"};
        JOptionPane.showOptionDialog(panel, scroll, "Soulrend settings", JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE, null, done, done[0]);
        if (valid() && (themeChoice.getSelectedItem() != theme || motionChoice.getSelectedItem() != motion
                || reduce.isSelected() != reducedMotion)) {
            owner.configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "companionTheme", ((VisualTheme)themeChoice.getSelectedItem()).name());
            owner.configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "companionMotion", ((VisualMotion.Profile)motionChoice.getSelectedItem()).name());
            owner.configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "companionReducedMotion", reduce.isSelected());
        }
        if (valid()) refresh(true);
    }

    private EventRenderer.Factory factory(String type) {
        return new EventRenderer.Factory() {
            @Override public String eventType() { return type; }
            @Override public EventRenderer create(EventDescriptor descriptor, EventActions actions) {
                return new EventRenderer() {
                    final JPanel content = visuals.card();
                    private HuntPanel round;
                    { update(descriptor); }
                    @Override public JComponent component() { return content; }
                    @Override public void update(EventDescriptor event) {
                        content.removeAll();
                        var budget = current == null ? null : current.budgets.get(event.key());
                        if (budget != null) renderBudget(content, event, budget,
                            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()));
                        HuntClient hunts = owner.hunts();
                        if (hunts != null && hunts.plays(type) && event.phase() == EventDescriptor.Phase.ACTIVE) {
                            if (round == null) round = new HuntPanel(hunts, event.key(), visuals);
                            huntPanel = round;
                            content.add(round);
                        }
                        if (event.allows(EventDescriptor.Capability.VIEW_BOARD))
                        {
                            content.add(CompanionPanel.identifyAction(visuals.wideButton("Open bingo board",
                                () -> actions.open(event.key())), event.key(), "open-board"));
                            content.add(Box.createVerticalStrut(6));
                        }
                        content.add(CompanionPanel.identifyAction(visuals.wideButton("View event on website",
                            () -> openWebsite(event.key())), event.key(), "website-detail"));
                        content.revalidate(); content.repaint();
                    }
                    @Override public void onVisibilityChanged(boolean visible) { }
                    @Override public void dispose() { if (huntPanel == round) huntPanel = null; clock = null; pilotOffered = false; content.removeAll(); }
                };
            }
        };
    }

    private void renderBudget(JPanel content, EventDescriptor event, CompanionCatalogResponse.BudgetDetail budget, DateTimeFormatter format) {
        boolean over = event.phase() == EventDescriptor.Phase.COMPLETED || event.phase() == EventDescriptor.Phase.CANCELLED;
        var gameplay = budget.gameplay;
        boolean ready = gameplay == CompanionCatalogResponse.GameplayState.RECORDING_READY;
        BudgetPilotController pilot = owner.budgetPilot();
        pilotOffered = event.phase() == EventDescriptor.Phase.ACTIVE && ready;
        if (event.phase() == EventDescriptor.Phase.ACTIVE && pilot != null && (ready || pilot.active())) {
            pilotHost.setOpaque(false); pilotHost.setAlignmentX(Component.LEFT_ALIGNMENT);
            pilotShown = null;
            refreshPilot();
            content.add(pilotHost);
        } else content.add(visuals.message(gameplay.title, gameplay.message,
            ready ? VisualComponents.State.SUCCESS : VisualComponents.State.NEUTRAL));
        content.add(Box.createVerticalStrut(8));
        content.add(visuals.heading("Challenge"));
        content.add(visuals.body("Boss: " + (budget.boss == null ? "Shown when the event starts" : bossName(budget.boss))));
        clock = null;
        if (event.phase() == EventDescriptor.Phase.ACTIVE && budget.deadline != null) {
            var left = visuals.body("");
            var time = new PlayTime(budget);
            content.add(left);
            clock = () -> left.setText(time.text(System.nanoTime(), playing()));
            clock.run();
        } else if (!over) content.add(visuals.body("Your time: " + duration(budget.challengeMinutes * 60)
            + (budget.deadline == null ? ", from your first hit" : "")));
        content.add(visuals.body("Attempts: " + (budget.used == null ? "" : budget.used + " used, ")
            + (budget.maxAttempts == null ? "no limit" : budget.maxAttempts + " allowed")));
        if (budget.used != null && budget.maxAttempts != null)
            content.add(visuals.progress((int)Math.min(100, 100.0 * budget.used / budget.maxAttempts)));
        if (budget.prize != null && !budget.prize.isBlank()) content.add(visuals.body("Prize: " + budget.prize));
        if (budget.buyIn != null && !budget.buyIn.isBlank()) content.add(visuals.body("Buy-in: " + budget.buyIn));
        content.add(Box.createVerticalStrut(8));
        if (budget.used == null) return;
        content.add(visuals.heading("Your attempts"));
        if (budget.attempts.isEmpty()) content.add(visuals.body("None yet. Your cheapest kill counts."));
        for (var attempt : budget.attempts) {
            boolean verified = "verified".equals(attempt.verification);
            String state = "invalid".equals(attempt.status) ? "Didn't count"
                : "capturing".equals(attempt.status) ? "Recording"
                : verified ? "Counts"
                : "pending".equals(attempt.verification) ? "Waiting for a staff check"
                : "rejected".equals(attempt.verification) ? "Not accepted by staff" : "Ended without a kill";
            content.add(Box.createVerticalStrut(4));
            content.add(visuals.label("#" + attempt.number + (attempt.gp == null ? "" : " · " + String.format(Locale.ROOT, "%,d GP", attempt.gp)),
                visuals.boldFont(), theme.text));
            content.add(visuals.status(state, verified ? VisualComponents.State.SUCCESS
                : "rejected".equals(attempt.verification) ? VisualComponents.State.ERROR : VisualComponents.State.NEUTRAL));
            if (!attempt.note.isBlank()) content.add(visuals.body(attempt.note));
            content.add(visuals.status(format.format(Instant.ofEpochSecond(attempt.started)), VisualComponents.State.NEUTRAL));
        }
        content.add(Box.createVerticalStrut(8));
    }

    private boolean playing() {
        var pilot = owner.budgetPilot();
        return pilot != null && pilot.inGame();
    }

    /** The player's time: counts down in the game from what the website said, and stands still outside it. */
    static final class PlayTime {
        private final Long deadline;
        private long left, last = Long.MIN_VALUE;

        PlayTime(CompanionCatalogResponse.BudgetDetail budget) {
            deadline = budget.timeLeft == null ? budget.deadline : null;
            left = budget.timeLeft == null ? 0 : java.util.concurrent.TimeUnit.SECONDS.toNanos(budget.timeLeft);
        }

        String text(long nanos, boolean playing) {
            if (playing && last != Long.MIN_VALUE) left -= nanos - last;
            last = nanos;
            long seconds = deadline != null ? deadline - Instant.now().getEpochSecond()
                : java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(left);
            if (seconds <= 0) return "Your time is up";
            return "Time left: " + String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                + (deadline != null || playing ? "" : ", paused");
        }
    }

    /** "6 hours", "1 hour 30 minutes". */
    static String duration(long seconds) {
        long hours = seconds / 3600, minutes = seconds / 60 % 60;
        String text = hours == 0 ? "" : hours + (hours == 1 ? " hour" : " hours");
        return minutes == 0 && hours > 0 ? text : (text + " " + minutes + (minutes == 1 ? " minute" : " minutes")).trim();
    }

    /** "abyssal_sire" to "Abyssal Sire". */
    static String bossName(String key) {
        StringBuilder name = new StringBuilder();
        for (String word : key.split("_")) {
            if (word.isEmpty()) continue;
            if (name.length() > 0) name.append(' ');
            name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return name.toString();
    }

    private void openWebsite(EventKey key) {
        // A button may outlive the snapshot that rendered it.
        if (valid() && catalog.allows(key, EventDescriptor.Capability.VIEW_DETAILS))
            LinkBrowser.browse(BingoApiClient.site() + EventType.of(key.type()).websitePath(key.id()));
    }

    @Override public void open(EventKey key) {
        if (valid() && EventKey.CLASSIC_BINGO.equals(key.type()) && key.id() <= Integer.MAX_VALUE
                && catalog.allows(key, EventDescriptor.Capability.VIEW_BOARD))
            openPage(Page.BOARD, (int) key.id());
    }

    @Override public void close() {
        if (closed) return;
        closed = true; catalog.invalidate(); current = null; lastSync = null;
        activity.dispose(); profile.dispose(); panel.dispose();
    }
}

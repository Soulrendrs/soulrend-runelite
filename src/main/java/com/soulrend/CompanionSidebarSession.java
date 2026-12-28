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
import java.util.function.Consumer;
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
    private CompanionCatalogResponse current;
    private Instant lastSync;
    private long nextRead;
    private boolean reading, readAgain, writing, closed;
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
        }, () -> { if (valid()) { owner.chooseEvidenceConsent(); refresh(true); } }, () -> refresh(true), theme);
        panel = new CompanionPanel(this, new EventRendererRegistry(
            Arrays.stream(EventType.values()).map(type -> factory(type.wire)).collect(Collectors.toList())),
            activity, profileView(), () -> refresh(true),
            this::toggleInbox, this::settings, this::accountMenu, theme, motion, reducedMotion);
        panel.onIncompatible("Open bingo board", () -> openPage(Page.BOARD, 0));
        panel.updateAccount(character, null, null, "Checking connection", 0);
    }

    private <T extends Enum<T>> T preference(Class<T> type, String key, T fallback) {
        String value = owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, key);
        try { return value == null ? fallback : Enum.valueOf(type, value); }
        catch (IllegalArgumentException ex) { return fallback; }
    }

    JComponent component() { return panel; }

    void showLobby(JComponent signIn) { panel.showLobby(signIn); }

    boolean boardShown() { return lobby || page == Page.BOARD; }

    private void openPage(Page next, int eventId) {
        if (!valid() || lobby) return;
        page = next;
        panel.showPage(owner.companionPage(next == Page.INBOX, eventId), () -> {
            page = Page.NONE;
            refresh(true);
        });
        if (next == Page.BOARD) owner.readBingos(true);
    }

    private void toggleInbox() {
        if (!valid()) return;
        if (lobby) owner.selectTab(owner.tab == SoulrendSidebarPanel.Tab.NOTIFICATIONS
            ? SoulrendSidebarPanel.Tab.CLAN : SoulrendSidebarPanel.Tab.NOTIFICATIONS);
        else if (page == Page.INBOX) panel.closePage();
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
    private boolean pilotRunning;
    /** The open event page's round, or null. */
    private HuntPanel huntPanel;

    /** Mirrors the attempt recorder's state while the event page is open. */
    void refreshPilot() {
        if (huntPanel != null) huntPanel.refresh();
        BudgetPilotController pilot = owner.budgetPilot();
        boolean running = pilot != null && pilot.active();
        if (pilotRunning && !running) nextRead = 0; // the attempt list just changed on the server
        pilotRunning = running;
        String text = pilot == null ? null : owner.budgetPilotLabel(pilot) + "\n" + pilot.status();
        if (Objects.equals(text, pilotShown)) return;
        pilotShown = text;
        pilotHost.removeAll();
        if (pilot != null) {
            JPanel controls = visuals.stack();
            controls.setOpaque(false);
            var ready = CompanionCatalogResponse.GameplayState.RECORDING_READY;
            controls.add(running ? visuals.message("Attempt running", pilot.status(), VisualComponents.State.SUCCESS)
                : visuals.message(ready.title, ready.message, VisualComponents.State.SUCCESS));
            controls.add(Box.createVerticalStrut(6));
            controls.add(visuals.wideButton(owner.budgetPilotLabel(pilot), () -> { if (valid()) owner.budgetPilotAction(); }));
            if (!running && !"No attempt running".equals(pilot.status())) {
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
        if (writing || reading) { if (manual) readAgain = true; return; }
        if (!manual && System.currentTimeMillis() < nextRead) return;
        reading = true;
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
        nextRead = System.currentTimeMillis() + (current.state == CompanionCatalogResponse.State.READY
            ? 30_000L : 60_000L);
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
            var detail = current.details.get(event.key());
            if (!event.allows(EventDescriptor.Capability.VIEW_DETAILS) || detail == null || detail.budget == null || event.name().replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim().isEmpty()) continue;
            for (var attempt : detail.budget.attempts) {
                if ("capturing".equals(attempt.status) || "none".equals(attempt.verification) && !"invalid".equals(attempt.status)) continue;
                EventActivity.Status status = "invalid".equals(attempt.status) ? EventActivity.Status.INVALIDATED
                    : "verified".equals(attempt.verification) ? EventActivity.Status.CONFIRMED
                    : "rejected".equals(attempt.verification) ? EventActivity.Status.REJECTED : EventActivity.Status.UPLOADED;
                String id = "attempt-snapshot-" + attempt.number;
                rows.add(new EventActivity(event.key(), event.name(), id, id,
                    EventActivity.Kind.ATTEMPT_RECORDED, status, Instant.ofEpochSecond(attempt.ended == null ? attempt.started : attempt.ended),
                    "Attempt " + attempt.number + ("invalid".equals(attempt.status) ? " invalidated"
                        : "verified".equals(attempt.verification) ? " verified"
                        : "rejected".equals(attempt.verification) ? " rejected" : " awaiting review"), "", -1));
            }
        }
        rows.sort(Comparator.comparing((EventActivity a) -> a.timestamp).reversed());
        activity.update(rows);
        updateProfile();
    }

    void notificationCount(int count) {
        unread = Math.max(0, count);
        if (!valid()) return;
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
        PlayerExperience.Consent consent = !owner.evidenceConsentReviewed() ? PlayerExperience.Consent.NOT_REVIEWED
            : "true".equals(owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "automaticEvidence"))
                ? PlayerExperience.Consent.ENABLED : PlayerExperience.Consent.DECLINED;
        PlayerExperience.Connection connection = verified ? PlayerExperience.Connection.CONNECTED
            : current.state == CompanionCatalogResponse.State.EXPIRED ? PlayerExperience.Connection.REVOKED
            : current.state == CompanionCatalogResponse.State.PAUSED ? PlayerExperience.Connection.PAUSED
            : current.state == CompanionCatalogResponse.State.OFFLINE ? PlayerExperience.Connection.OFFLINE
            : PlayerExperience.Connection.UNKNOWN;
        PlayerExperience.Capture capture = owner.data.fromPlugin(p -> p.budgetPilot != null && p.budgetPilot.active(), false)
            ? PlayerExperience.Capture.COMPETITION_ACTIVE : PlayerExperience.Capture.UNKNOWN;
        profile.publish(generation, data, consent, capture, new PlayerExperience.Diagnostics(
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
                        CompanionCatalogResponse.Detail detail = current == null ? null : current.details.get(event.key());
                        boolean websiteRegistration = detail != null && detail.allowsWebsiteRegistration(event);
                        if (detail != null) {
                            DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                                .withZone(ZoneId.systemDefault());
                            if (detail.budget != null) renderBudget(content, event, detail.budget, format);
                        }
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
                        content.add(CompanionPanel.identifyAction(visuals.wideButton(
                            websiteRegistration ? "Register on Soulrend" : "View event on website",
                            () -> openWebsite(event.key(), websiteRegistration)), event.key(),
                            websiteRegistration ? "website-registration" : "website-detail"));
                        content.revalidate(); content.repaint();
                    }
                    @Override public void onVisibilityChanged(boolean visible) { }
                    @Override public void dispose() { if (huntPanel == round) huntPanel = null; content.removeAll(); }
                };
            }
        };
    }

    private void renderBudget(JPanel content, EventDescriptor event, CompanionCatalogResponse.BudgetDetail budget, DateTimeFormatter format) {
        boolean over = event.phase() == EventDescriptor.Phase.COMPLETED || event.phase() == EventDescriptor.Phase.CANCELLED;
        var gameplay = budget.gameplay;
        boolean ready = gameplay == CompanionCatalogResponse.GameplayState.RECORDING_READY;
        BudgetPilotController pilot = owner.budgetPilot();
        if (event.phase() == EventDescriptor.Phase.ACTIVE && pilot != null && (ready || pilot.active() || pilot.preparing())) {
            pilotHost.setOpaque(false); pilotHost.setAlignmentX(Component.LEFT_ALIGNMENT);
            pilotShown = null;
            refreshPilot();
            content.add(pilotHost);
        } else content.add(visuals.message(gameplay.title, gameplay.message,
            ready ? VisualComponents.State.SUCCESS : over ? VisualComponents.State.NEUTRAL : VisualComponents.State.WARNING));
        content.add(Box.createVerticalStrut(8));
        content.add(visuals.heading("Challenge"));
        content.add(visuals.body("Boss: " + (budget.boss == null ? "Revealed at kickoff" : bossName(budget.boss))));
        content.add(visuals.body("Your time: " + budget.challengeMinutes + " minutes from your first attempt"));
        content.add(visuals.body("Attempts: " + (budget.used == null ? "" : budget.used + " used, ")
            + (budget.maxAttempts == null ? "no limit" : budget.maxAttempts + " allowed")));
        if (budget.used != null && budget.maxAttempts != null)
            content.add(visuals.progress((int)Math.min(100, 100.0 * budget.used / budget.maxAttempts)));
        if (budget.deadline != null)
            content.add(visuals.body("Deadline: " + format.format(Instant.ofEpochSecond(budget.deadline))));
        if (budget.prize != null && !budget.prize.isBlank()) content.add(visuals.body("Prize: " + budget.prize));
        if (budget.buyIn != null && !budget.buyIn.isBlank()) content.add(visuals.body("Buy-in: " + budget.buyIn));
        content.add(Box.createVerticalStrut(8));
        if (budget.used == null) return;
        content.add(visuals.heading("Your attempts"));
        if (budget.attempts.isEmpty()) content.add(visuals.body("None yet. The cheapest verified kill counts."));
        for (var attempt : budget.attempts) {
            boolean verified = "verified".equals(attempt.verification);
            String state = "invalid".equals(attempt.status) ? "Invalidated"
                : "capturing".equals(attempt.status) ? "Still open on the server"
                : verified ? "Verified"
                : "pending".equals(attempt.verification) ? "Awaiting staff review"
                : "rejected".equals(attempt.verification) ? "Rejected" : "Ended without a kill";
            content.add(Box.createVerticalStrut(4));
            content.add(visuals.label("#" + attempt.number + (attempt.gp == null ? "" : " · " + String.format(Locale.ROOT, "%,d GP", attempt.gp)),
                visuals.boldFont(), theme.text));
            content.add(visuals.status(state, verified ? VisualComponents.State.SUCCESS
                : "invalid".equals(attempt.status) || "rejected".equals(attempt.verification) ? VisualComponents.State.ERROR
                : "pending".equals(attempt.verification) ? VisualComponents.State.WARNING : VisualComponents.State.NEUTRAL));
            content.add(visuals.status(format.format(Instant.ofEpochSecond(attempt.started)), VisualComponents.State.NEUTRAL));
        }
        content.add(Box.createVerticalStrut(8));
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

    private void openWebsite(EventKey key, boolean registration) {
        if (!valid() || !catalog.allows(key, EventDescriptor.Capability.VIEW_DETAILS)) return;
        // A button may outlive the snapshot that rendered it. Re-check registration against
        // the current authorized row before deciding which website destination to open.
        EventDescriptor event = current == null ? null : current.events.stream()
            .filter(row -> row.key().equals(key)).findFirst().orElse(null);
        CompanionCatalogResponse.Detail detail = current == null ? null : current.details.get(key);
        if (event == null || !event.allows(EventDescriptor.Capability.VIEW_DETAILS)) return;
        String route = websitePath(key, registration && detail != null && detail.allowsWebsiteRegistration(event));
        if (route != null) LinkBrowser.browse(BingoApiClient.site() + route);
    }

    static String websitePath(EventKey key, boolean registration) {
        EventType type = EventType.of(key.type());
        return type == null ? null : type.websitePath(key.id(), registration);
    }

    @Override public void open(EventKey key) {
        if (valid() && EventKey.CLASSIC_BINGO.equals(key.type()) && key.id() <= Integer.MAX_VALUE
                && catalog.allows(key, EventDescriptor.Capability.VIEW_BOARD))
            openPage(Page.BOARD, (int) key.id());
    }

    @Override public void requestRegistration(EventKey key, Consumer<Outcome> callback) {
        if (!valid() || writing || reading || !EventKey.CLASSIC_BINGO.equals(key.type())
                || key.id() > Integer.MAX_VALUE || !catalog.allows(key, EventDescriptor.Capability.REQUEST_REGISTRATION)) {
            callback.accept(Outcome.UNAVAILABLE); return;
        }
        CompanionCatalogResponse.Detail detail = current.details.get(key);
        if (detail == null || !"legacy".equals(detail.registrationChannel) || detail.buyIn == null) {
            callback.accept(Outcome.UNSUPPORTED); return;
        }
        String name = current.events.stream().filter(e -> e.key().equals(key)).map(EventDescriptor::name).findFirst().orElse("");
        if (!ClassicRegistration.confirm(panel, name, detail.buyIn, detail.outsideClan)) {
            callback.accept(Outcome.UNAVAILABLE); refresh(true); return;
        }
        if (!valid() || reading || writing || current == null || current.details.get(key) != detail
                || !catalog.allows(key, EventDescriptor.Capability.REQUEST_REGISTRATION)) {
            callback.accept(Outcome.UNAVAILABLE); return;
        }
        writing = true;
        ClassicRegistration.dispatch(owner.interactive(), () ->
            catalog.allows(key, EventDescriptor.Capability.REQUEST_REGISTRATION)
                && api.trackerIdentityMatches(token, character)
                ? api.registrationRequest((int) key.id(), token, character) : 0, outcome -> {
            if (!valid()) return;
            writing = false;
            callback.accept(outcome);
            readAgain = false;
            refresh(true);
        });
    }

    @Override public void close() {
        if (closed) return;
        closed = true; catalog.invalidate(); current = null; lastSync = null;
        activity.dispose(); profile.dispose(); panel.dispose();
    }
}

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

/** EDT-owned transitional staging host. All legacy gameplay/control paths remain authoritative. */
final class CompanionSidebarSession implements AutoCloseable, EventActions {
    private final SoulrendSidebarPanel owner;
    private final BingoApiClient api;
    private final String token, character;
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
        panel = new CompanionPanel(this, new EventRendererRegistry(List.of(
            factory(EventKey.CLASSIC_BINGO), factory(EventKey.LOWER_THE_BETTER))),
            activity, profileView(), () -> refresh(true),
            () -> owner.openLegacyFromCompanion(0, true), this::settings,
            () -> owner.openLegacyFromCompanion(0, false), theme, motion, reducedMotion);
        panel.updateAccount(character, null, null, "Checking connection", 0);
    }

    private <T extends Enum<T>> T preference(Class<T> type, String key, T fallback) {
        String value = owner.configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, key);
        try { return value == null ? fallback : Enum.valueOf(type, value); }
        catch (IllegalArgumentException ex) { return fallback; }
    }

    JComponent component() { return panel; }
    boolean matches(String token, String character) {
        return !closed && Objects.equals(this.token, token) && Objects.equals(this.character, character);
    }
    private boolean valid() {
        return !closed && owner.onScreen && owner.companionSession == this && owner.companionPreviewEnabled()
            && api.trackerIdentityMatches(token, character);
    }

    /** At most one read in flight; legacy reads are not polled alongside the companion. */
    void refresh(boolean manual) {
        if (!valid()) return;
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
        panel.updateAccount(character, null, current.username, current.state == CompanionCatalogResponse.State.READY
            ? (current.truncated ? "Connected · event list limited" : "Connected") : state.name().replace('_', ' '), unread);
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
            current == null ? "Checking connection" : current.state == CompanionCatalogResponse.State.READY
                ? (current.truncated ? "Connected · event list limited" : "Connected") : current.state.name(), unread);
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
            BingoApiClient.PLUGIN_VERSION, PlayerExperience.Environment.STAGING, connection,
            owner.data.liveBingoUpdates() ? PlayerExperience.Transport.ACTIVE : PlayerExperience.Transport.UNKNOWN,
            verified ? PlayerExperience.Transport.ACTIVE : PlayerExperience.Transport.UNKNOWN,
            verified ? PlayerExperience.Verification.VERIFIED : PlayerExperience.Verification.UNKNOWN,
            lastSync, null));
    }

    private JComponent profileView() {
        JPanel host = new JPanel(new BorderLayout(0, 6));
        String[] names = {"Profile", "Awards", "Privacy", "Diagnostics"};
        JComboBox<String> choices = new JComboBox<>(names);
        choices.getAccessibleContext().setAccessibleName("Profile section");
        CardLayout cards = new CardLayout();
        JPanel body = new JPanel(cards);
        JComponent[] views = {profile.profilePanel(), profile.awardsPanel(), profile.privacyPanel(), profile.diagnosticsPanel()};
        for (int i = 0; i < names.length; i++) {
            JScrollPane scroll = new JScrollPane(views[i]);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setBorder(null);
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
        preferences.add(visuals.heading("Companion appearance"));
        JComboBox<VisualTheme> themeChoice = new JComboBox<>(VisualTheme.values());
        themeChoice.setSelectedItem(theme);
        themeChoice.getAccessibleContext().setAccessibleName("Companion theme");
        JComboBox<VisualMotion.Profile> motionChoice = new JComboBox<>(VisualMotion.Profile.values());
        motionChoice.setSelectedItem(motion);
        motionChoice.getAccessibleContext().setAccessibleName("Animation profile");
        JCheckBox reduce = new JCheckBox("Reduce motion", reducedMotion);
        preferences.add(visuals.body("Theme")); preferences.add(themeChoice);
        preferences.add(visuals.body("Animation profile")); preferences.add(motionChoice);
        preferences.add(reduce);
        JPanel settings = visuals.stack();
        settings.add(preferences); settings.add(profile.settingsPanel());
        JScrollPane scroll = new JScrollPane(settings);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(270, 450));
        if (JOptionPane.showConfirmDialog(panel, scroll, "Soulrend settings",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION && valid()) {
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
                    { update(descriptor); }
                    @Override public JComponent component() { return content; }
                    @Override public void update(EventDescriptor event) {
                        content.removeAll();
                        CompanionCatalogResponse.Detail detail = current == null ? null : current.details.get(event.key());
                        boolean websiteRegistration = detail != null && detail.allowsWebsiteRegistration(event);
                        if (detail != null) {
                            DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                                .withZone(ZoneId.systemDefault());
                            if (detail.budget != null) renderBudget(content, detail.budget, format);
                        }
                        if (event.allows(EventDescriptor.Capability.VIEW_BOARD))
                            content.add(visuals.button("Open bingo controls", () -> actions.open(event.key())));
                        content.add(visuals.button(websiteRegistration ? "Register on Soulrend" : "View event on website",
                            () -> openWebsite(event.key(), websiteRegistration)));
                        content.revalidate(); content.repaint();
                    }
                    @Override public void onVisibilityChanged(boolean visible) { }
                    @Override public void dispose() { content.removeAll(); }
                };
            }
        };
    }

    private void renderBudget(JPanel content, CompanionCatalogResponse.BudgetDetail budget, DateTimeFormatter format) {
        content.add(Box.createVerticalStrut(8));
        content.add(visuals.heading("Challenge"));
        content.add(visuals.body("Boss: " + (budget.boss == null ? "Revealed at kickoff" : budget.boss.replace('_', ' '))));
        content.add(visuals.body("Personal window: " + budget.challengeMinutes + " minutes"));
        content.add(visuals.body("Attempts: " + (budget.used == null ? "Not available" : budget.used + " used")
            + " / " + (budget.maxAttempts == null ? "Unlimited" : budget.maxAttempts)));
        if (budget.used != null && budget.maxAttempts != null)
            content.add(visuals.progress((int)Math.min(100, 100.0 * budget.used / budget.maxAttempts)));
        if (budget.deadline != null)
            content.add(visuals.body("Personal deadline: " + format.format(Instant.ofEpochSecond(budget.deadline))));
        content.add(Box.createVerticalStrut(8));
        content.add(visuals.message("Recording unavailable", "Live competition recording and rankings are disabled pending verification.", VisualComponents.State.WARNING));
        content.add(Box.createVerticalStrut(8));
        content.add(visuals.heading("Recent attempts"));
        if (budget.attempts.isEmpty()) content.add(visuals.body("No authorized attempt history available."));
        for (var attempt : budget.attempts) {
            String state = "invalid".equals(attempt.status) ? "Invalidated"
                : "capturing".equals(attempt.status) ? "Server reports an open attempt"
                : "verified".equals(attempt.verification) ? "Reviewed · verified"
                : "pending".equals(attempt.verification) ? "Awaiting staff review"
                : "rejected".equals(attempt.verification) ? "Rejected" : "Ended without a recorded kill";
            content.add(visuals.message("Attempt " + attempt.number, state + "\n" + format.format(Instant.ofEpochSecond(attempt.started)),
                "verified".equals(attempt.verification) ? VisualComponents.State.SUCCESS :
                "invalid".equals(attempt.status) || "rejected".equals(attempt.verification)
                ? VisualComponents.State.ERROR : VisualComponents.State.NEUTRAL));
        }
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
        if (route != null) LinkBrowser.browse(BingoApiClient.STAGING_SITE + route);
    }

    static String websitePath(EventKey key, boolean registration) {
        if (EventKey.CLASSIC_BINGO.equals(key.type())) {
            return "/events/" + key.id() + (registration ? "/signup/" : "/");
        }
        if (EventKey.LOWER_THE_BETTER.equals(key.type())) {
            return "/events/lower-the-better/" + key.id() + "/" + (registration ? "#registration" : "");
        }
        return null;
    }

    @Override public void open(EventKey key) {
        if (valid() && EventKey.CLASSIC_BINGO.equals(key.type()) && key.id() <= Integer.MAX_VALUE
                && catalog.allows(key, EventDescriptor.Capability.VIEW_BOARD))
            owner.openLegacyFromCompanion((int) key.id(), false);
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
        JTextArea message = new JTextArea("Request a place in " + name + "?\n"
            + (detail.outsideClan ? "Outside-clan players may be considered." : "Soulrend clan members only.")
            + "\nBuy-in: " + (detail.buyIn.isBlank() ? "Free entry" : detail.buyIn)
            + "\nAn organizer must approve and assign you. This does not pay your buy-in.");
        message.setEditable(false); message.setLineWrap(true); message.setWrapStyleWord(true); message.setColumns(24);
        if (JOptionPane.showConfirmDialog(panel, message, "Request bingo registration",
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            callback.accept(Outcome.UNAVAILABLE); refresh(true); return;
        }
        if (!valid() || reading || writing || current == null || current.details.get(key) != detail
                || !catalog.allows(key, EventDescriptor.Capability.REQUEST_REGISTRATION)) {
            callback.accept(Outcome.UNAVAILABLE); return;
        }
        writing = true;
        try {
            owner.interactive().execute(() -> {
                int status = catalog.allows(key, EventDescriptor.Capability.REQUEST_REGISTRATION)
                    && api.trackerIdentityMatches(token, character) ? api.registrationRequest((int) key.id(), token, character) : 0;
                SwingUtilities.invokeLater(() -> {
                    if (!valid()) return;
                    writing = false;
                    callback.accept(status == 200 ? Outcome.SUCCESS : status == 401 || status == 403
                        ? Outcome.UNAUTHORIZED : status == 429 ? Outcome.RATE_LIMITED : status == 0
                        ? Outcome.OFFLINE : Outcome.UNAVAILABLE);
                    readAgain = false;
                    refresh(true);
                });
            });
        } catch (RuntimeException unavailable) {
            writing = false; callback.accept(Outcome.OFFLINE); refresh(true);
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true; catalog.invalidate(); current = null; lastSync = null;
        activity.dispose(); profile.dispose(); panel.dispose();
    }
}

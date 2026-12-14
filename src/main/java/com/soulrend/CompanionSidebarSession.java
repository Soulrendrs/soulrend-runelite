package com.soulrend;

import com.soulrend.overhaul.*;
import com.soulrend.overhaul.navigation.CompanionPanel;
import com.soulrend.overhaul.notifications.ActivityPanel;
import com.soulrend.overhaul.notifications.EventActivity;
import com.soulrend.overhaul.profile.PlayerExperience;
import com.soulrend.overhaul.visual.VisualComponents;
import com.soulrend.overhaul.visual.VisualTheme;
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
    private final ActivityPanel activity = new ActivityPanel();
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
        visuals = new VisualComponents(VisualTheme.OBSIDIAN,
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
        }, () -> { if (valid()) { owner.chooseEvidenceConsent(); refresh(true); } }, () -> refresh(true));
        panel = new CompanionPanel(this, new EventRendererRegistry(List.of(
            factory(EventKey.CLASSIC_BINGO), factory(EventKey.LOWER_THE_BETTER))),
            activity, profileView(), () -> refresh(true),
            () -> owner.openLegacyFromCompanion(0, true), this::settings,
            () -> owner.openLegacyFromCompanion(0, false));
        panel.updateAccount(character, null, null, "Checking connection", 0);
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
        JScrollPane scroll = new JScrollPane(profile.settingsPanel());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(270, 450));
        JOptionPane.showMessageDialog(panel, scroll, "Soulrend settings", JOptionPane.PLAIN_MESSAGE);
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
                        if (detail != null) {
                            if (!detail.description.isBlank()) content.add(visuals.body(detail.description));
                            DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                                .withZone(ZoneId.systemDefault());
                            if (detail.start != null) content.add(visuals.body("Starts: " + format.format(Instant.ofEpochSecond(detail.start))));
                            if (detail.end != null) content.add(visuals.body("Ends: " + format.format(Instant.ofEpochSecond(detail.end))));
                            if ("website".equals(detail.registrationChannel)
                                    && event.registration() == EventDescriptor.Registration.OPEN)
                                content.add(visuals.body("Complete registration and rules acknowledgement on Soulrend."));
                        }
                        if (event.allows(EventDescriptor.Capability.VIEW_BOARD))
                            content.add(visuals.button("Open bingo controls", () -> actions.open(event.key())));
                        content.add(visuals.button("View event on website", () -> openWebsite(event.key())));
                        content.revalidate(); content.repaint();
                    }
                    @Override public void onVisibilityChanged(boolean visible) { }
                    @Override public void dispose() { content.removeAll(); }
                };
            }
        };
    }

    private void openWebsite(EventKey key) {
        if (!valid() || !catalog.allows(key, EventDescriptor.Capability.VIEW_DETAILS)) return;
        String route = EventKey.CLASSIC_BINGO.equals(key.type()) ? "/events/"
            : EventKey.LOWER_THE_BETTER.equals(key.type()) ? "/events/lower-the-better/" : null;
        if (route != null) LinkBrowser.browse(BingoApiClient.STAGING_SITE + route + key.id() + "/");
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

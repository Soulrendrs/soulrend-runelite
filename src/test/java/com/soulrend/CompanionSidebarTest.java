package com.soulrend;

import com.google.gson.Gson;
import java.awt.Component;
import java.awt.Container;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import net.runelite.api.Client;
import net.runelite.client.account.SessionManager;
import net.runelite.client.config.ConfigClient;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ProfileManager;
import net.runelite.client.eventbus.EventBus;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

import static org.junit.Assert.*;

public class CompanionSidebarTest {
    private static final String LEGACY = "{\"events\":[{\"id\":7,\"name\":\"Classic fixture\",\"status\":\"active\"}]}";
    private static final String READY = "{\"companion_schema\":1,\"companion_state\":\"no_available_events\","
        + "\"companion_truncated\":false,\"companion_activity\":[],\"companion_events\":[]}";

    @Test public void withoutAnEventListTheBoardStillOpensInTheSameSidebar() throws Exception {
        verifyWithoutEventList(LEGACY);
    }

    @Test public void withAnUnsupportedEventListTheBoardStillOpensInTheSameSidebar() throws Exception {
        verifyWithoutEventList("{\"companion_schema\":2}");
    }

    @Test public void malformedExpiredAndOfflineResponsesDoNotOpenLegacyBoard() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.assertCompanionFailure(200, "Something went wrong");
            fixture.assertCompanionFailure(401, "Please connect again");
            fixture.assertCompanionFailure(503, "Can't reach Soulrend");
            assertEquals(3, fixture.requests.size());
            for (Request request : fixture.requests) {
                assertEquals("1", request.url().queryParameter("companion_schema"));
            }
        }
    }

    @Test public void aReplyForThePreviousCharacterIsDropped() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = LEGACY;
            SwingUtilities.invokeAndWait(() -> {
                fixture.sidebar.refresh(true);
                fixture.work.remove().run();
                fixture.api.setCurrentRsn("Different Player");
            });
            SwingUtilities.invokeAndWait(() ->
                assertFalse(hasText(fixture.sidebar.getWrappedPanel(), "Event list unavailable")));
            assertTrue(fixture.work.isEmpty());
            assertEquals(1, fixture.requests.size());
        }
    }

    @Test public void scopedLiveInvalidationBypassesOnlyHealthyPollingCooldown() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = READY;
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                fixture.sidebar.refresh(false);
                assertTrue(fixture.work.isEmpty());
                fixture.scopedRefresh("different-token", "Fixture Player");
                assertTrue(fixture.work.isEmpty());
                fixture.scopedRefresh("fixture-token", "Fixture Player");
                assertEquals(1, fixture.work.size());
                assertEquals("a push can be about a new message", 1, fixture.countReads);
            });
            fixture.completeRead();
            assertEquals(2, fixture.requests.size());
            fixture.assertCompanionFailure(503, "Can't reach Soulrend");
            SwingUtilities.invokeAndWait(() -> fixture.scopedRefresh("fixture-token", "Fixture Player"));
            assertTrue(fixture.work.isEmpty());
            assertEquals(3, fixture.requests.size());
        }
    }

    @Test public void scopedLiveInvalidationDiscardsSupersededReadAndCoalesces() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = READY;
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            fixture.companionBody = LEGACY;
            SwingUtilities.invokeAndWait(() -> {
                fixture.sidebar.refresh(true);
                fixture.work.remove().run();
                fixture.scopedRefresh("fixture-token", "Fixture Player");
                fixture.scopedRefresh("fixture-token", "Fixture Player");
                fixture.companionBody = READY;
            });
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(fixture.sidebar.companionSession);
                assertEquals(1, fixture.work.size());
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(fixture.sidebar.companionSession);
                assertTrue(hasText(fixture.sidebar.getWrappedPanel(), "No events yet"));
            });
            assertEquals(3, fixture.requests.size());
            assertTrue(fixture.work.isEmpty());
        }
    }

    @Test public void lowerTheBetterStatusUpdatesWithoutConfusingSameIdClassicBoard() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = budgetCatalog("pending", "registration_pending");
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                Container panel = fixture.sidebar.getWrappedPanel();
                clickTooltip(panel, "View Budget fixture");
                assertTrue(hasText(panel, "You can play once staff have accepted it."));
                assertTrue(hasText(panel, "Attempts:"));
                assertFalse(hasText(panel, "Open bingo board"));
            });

            fixture.companionBody = budgetCatalog("accepted", "kickoff_delayed");
            SwingUtilities.invokeAndWait(() -> fixture.scopedRefresh("fixture-token", "Fixture Player"));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                Container panel = fixture.sidebar.getWrappedPanel();
                assertTrue(hasText(panel, "Starting soon"));
                assertTrue(hasText(panel, "View event on website"));
                clickTooltip(panel, "Back to event list");
                clickTooltip(panel, "View Classic fixture");
                assertTrue(hasText(panel, "Open bingo board"));
                assertFalse(hasText(panel, "Starting soon"));
            });
            assertEquals(2, fixture.requests.size());
            assertTrue(fixture.work.isEmpty());
        }
    }

    @Test public void anEventTheCharacterIsNotSignedUpForIsNotListed() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = budgetCatalog("open", "registration_required");
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                Container panel = fixture.sidebar.getWrappedPanel();
                assertTrue(hasText(panel, "Classic fixture"));
                assertFalse(hasText(panel, "Budget fixture"));
            });
        }
    }

    @Test public void aLiveCompetitionRecordsByItselfOnceTheServerIsReady() throws Exception {
        try (Fixture fixture = new Fixture()) {
            var plugin = new SoulrendPlugin();
            plugin.budgetPilot = new BudgetPilotController(fixture.api, Runnable::run);
            fixture.sidebar.data.setPlugin(plugin);
            fixture.companionBody = liveBudgetCatalog("capture_disabled");
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                Container panel = fixture.sidebar.getWrappedPanel();
                clickTooltip(panel, "View Budget fixture");
                assertTrue(hasText(panel, "Recording is off for now"));
                assertFalse(hasText(panel, "Start attempt"));
                assertTrue(hasText(panel, "#2 · 388,500 GP"));
                assertTrue(hasText(panel, "Prize: 50,000,000 GP"));
                assertTrue(hasText(panel, "Boss: Abyssal Sire"));
            });
            fixture.companionBody = liveBudgetCatalog("recording_ready");
            SwingUtilities.invokeAndWait(() -> fixture.scopedRefresh("fixture-token", "Fixture Player"));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                Container panel = fixture.sidebar.getWrappedPanel();
                assertTrue(hasText(panel, "Ready to play"));
                assertFalse("nothing to press", hasText(panel, "Start attempt"));
                assertTrue(hasText(panel, "Waiting for a staff check"));
                fixture.sidebar.data.setPlugin(null);
            });
        }
    }

    @Test public void boardInboxAndBackStayInsideTheOneSidebar() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = budgetCatalog("accepted", "kickoff_delayed");
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            Container panel = fixture.sidebar.getWrappedPanel();
            var session = fixture.sidebar.companionSession;
            SwingUtilities.invokeAndWait(() -> {
                clickTooltip(panel, "View Classic fixture");
                clickText(panel, "Open bingo board");
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertSame(session, fixture.sidebar.companionSession);
                assertTrue(hasText(panel, "Captain: Fixture Captain"));
                assertTrue("the header stays", hasText(panel, "Account"));
                assertFalse("no second header", visibleText(panel, "Connect to Soulrend"));
                // A push reads the open board, not the event list behind it.
                fixture.scopedRefresh("fixture-token", "Fixture Player");
            });
            int before = fixture.requests.size();
            fixture.completeRead();
            assertNull(fixture.requests.get(before).url().queryParameter("companion_schema"));

            SwingUtilities.invokeAndWait(() -> clickTooltip(panel, "Notifications"));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertSame(session, fixture.sidebar.companionSession);
                assertTrue(hasText(panel, "No notifications yet."));
                assertFalse(hasText(panel, "Captain: Fixture Captain"));
                clickTooltip(panel, "Back to events");
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertTrue("back on the event it was opened from", hasText(panel, "Open bingo board"));
                clickTooltip(panel, "Back to event list");
                assertTrue(hasText(panel, "Budget fixture"));
            });
            assertTrue(fixture.work.isEmpty());
        }
    }

    @Test public void aBoardPageShowsOnlyTheEventItWasOpenedFor() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = budgetCatalog("accepted", "kickoff_delayed");
            fixture.legacyBody = "{\"events\":[{\"id\":8,\"name\":\"Another bingo\",\"status\":\"active\"}]}";
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            Container panel = fixture.sidebar.getWrappedPanel();
            SwingUtilities.invokeAndWait(() -> {
                clickTooltip(panel, "View Classic fixture");
                clickText(panel, "Open bingo board");
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(hasText(panel, "This bingo is no longer available"));
                assertFalse(hasText(panel, "Another bingo"));
            });
        }
    }

    @Test public void signingInAndOutOfTheGameKeepsTheSameSidebar() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = READY;
            fixture.api.setCurrentRsn(null);
            Container panel = fixture.sidebar.getWrappedPanel();
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(fixture.sidebar.companionSession.lobby);
                assertTrue(hasText(panel, "Log in to the game to see your events."));
                assertTrue("who is connected stays in sight", visibleText(panel, "Not in the game"));
                assertEquals("no box inside the box", 0, scrollPanesWithBorder(panel));
                assertFalse("no account or tabs yet", visibleText(panel, "Activity"));
                assertEquals("only the connection is checked", 1, fixture.work.size());
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertTrue("the account is named once it is known", hasText(panel, "Soulrend: Fixture account"));
                fixture.api.setCurrentRsn("Fixture Player");
                fixture.sidebar.refresh(false);
                assertFalse(fixture.sidebar.companionSession.lobby);
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(hasText(panel, "No events yet"));
                assertTrue(visibleText(panel, "Activity"));
                fixture.api.configure("");
                fixture.sidebar.refresh(false);
            });
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(fixture.sidebar.companionSession.lobby);
                assertTrue(visibleText(panel, "Connect to Soulrend"));
                assertFalse("no account to manage", visibleText(panel, "Account"));
            });
            assertEquals(2, fixture.requests.size());
        }
    }

    @Test public void aWebsiteThatDoesNotAnswerSaysSoAndOffersToTryAgain() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.api.setCurrentRsn(null);
            fixture.meStatus = 503;
            Container panel = fixture.sidebar.getWrappedPanel();
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(visibleText(panel, "Can't reach Soulrend"));
                fixture.meStatus = 200;
                clickText(panel, "Try again");
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> assertTrue(visibleText(panel, "You're connected")));
        }
    }

    private static String liveBudgetCatalog(String gameplay) {
        return budgetCatalog("accepted", gameplay).replace("\"phase\":\"upcoming\"", "\"phase\":\"active\"")
            .replace("\"runelite_required\":true", "\"runelite_required\":true,\"boss_key\":\"abyssal_sire\",\"prize\":\"50,000,000 GP\"")
            .replace("\"ranking_enabled\":false", "\"ranking_enabled\":false,\"progress\":{\"attempts_used\":2,\"max_attempts\":3,"
                + "\"recent_attempts\":[{\"number\":2,\"status\":\"sealed\",\"verification\":\"pending\","
                + "\"started_at_epoch\":1798343948,\"ended_at_epoch\":1798344248,\"scored_gp\":388500}]}");
    }

    private static String budgetCatalog(String registration, String gameplay) {
        return "{\"companion_schema\":1,\"companion_state\":\"available\",\"companion_truncated\":false,"
            + "\"username\":\"Fixture account\",\"companion_activity\":[],\"companion_events\":["
            + "{\"type\":\"classic_bingo\",\"id\":7,\"name\":\"Classic fixture\",\"description\":\"Classic event\","
            + "\"phase\":\"active\",\"registration\":\"accepted\",\"eligibility\":\"eligible\","
            + "\"requirements\":{},"
            + "\"capabilities\":[\"view_details\",\"view_board\"]},"
            + "{\"type\":\"lower_the_better\",\"id\":7,\"name\":\"Budget fixture\",\"description\":\"Budget event\","
            + "\"phase\":\"upcoming\",\"registration\":\"" + registration + "\",\"eligibility\":\"eligible\","
            + "\"ranking_enabled\":false,"
            + "\"requirements\":{\"runelite_required\":true,\"challenge_minutes\":120,\"max_attempts\":3,"
            + "\"gameplay_state\":\"" + gameplay + "\"},\"capabilities\":[\"view_details\"]}]}";
    }

    private static void clickTooltip(Container panel, String tooltip) {
        JButton button = findTooltip(panel, tooltip);
        assertNotNull("Missing button " + tooltip, button);
        button.doClick(0);
    }

    private static JButton findTooltip(Container panel, String tooltip) {
        for (Component c : panel.getComponents()) {
            if (c instanceof JButton && tooltip.equals(((JButton) c).getToolTipText())) return (JButton) c;
            if (c instanceof Container) {
                JButton child = findTooltip((Container) c, tooltip);
                if (child != null) return child;
            }
        }
        return null;
    }

    private static void clickText(Container panel, String text) {
        for (Component c : panel.getComponents()) {
            if (c instanceof JButton && text.equals(((JButton) c).getText())) { ((JButton) c).doClick(0); return; }
            if (c instanceof Container && hasText(c, text)) { clickText((Container) c, text); return; }
        }
        fail("Missing button " + text);
    }

    private static void verifyWithoutEventList(String body) throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = body;
            Container panel = fixture.sidebar.getWrappedPanel();
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.refresh(true));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(hasText(panel, "Event list unavailable"));
                clickText(panel, "Open bingo board");
            });
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(fixture.sidebar.companionSession);
                assertTrue(hasText(panel, "Classic fixture"));
                assertTrue(hasText(panel, "Captain: Fixture Captain"));
            });
            assertEquals(3, fixture.requests.size());
            assertEquals("1", fixture.requests.get(0).url().queryParameter("companion_schema"));
            assertNull(fixture.requests.get(1).url().queryParameter("companion_schema"));
            assertEquals("/api/runelite/v1/events/7/board", fixture.requests.get(2).url().encodedPath());
            assertEquals("planning", fixture.requests.get(2).url().queryParameter("view"));

            fixture.companionBody = READY;
            SwingUtilities.invokeAndWait(() -> clickTooltip(panel, "Back to events"));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(hasText(panel, "Classic fixture"));
                assertTrue(hasText(panel, "No events yet"));
            });
            assertEquals(4, fixture.requests.size());
            assertTrue(fixture.work.isEmpty());
        }
    }

    private static int scrollPanesWithBorder(Component component) {
        int count = component instanceof javax.swing.JScrollPane && ((javax.swing.JScrollPane) component).getBorder() != null
            && !(((javax.swing.JScrollPane) component).getBorder() instanceof javax.swing.border.EmptyBorder) ? 1 : 0;
        if (component instanceof Container) for (Component child : ((Container) component).getComponents()) count += scrollPanesWithBorder(child);
        return count;
    }

    /** Like hasText, but ignores anything inside a hidden container. */
    private static boolean visibleText(Component component, String text) {
        if (!component.isVisible()) return false;
        if (!(component instanceof Container) || ((Container) component).getComponentCount() == 0) return hasText(component, text);
        for (Component child : ((Container) component).getComponents()) if (visibleText(child, text)) return true;
        return false;
    }

    private static boolean hasText(Component component, String text) {
        if (component instanceof JButton) {
            String label = ((JButton) component).getText();
            if (label != null && label.contains(text)) return true;
        }
        if (component instanceof JLabel) {
            String label = ((JLabel) component).getText();
            if (label != null && label.contains(text)) return true;
        }
        if (component instanceof JTextComponent && ((JTextComponent) component).getText().contains(text)) return true;
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (hasText(child, text)) return true;
            }
        }
        return false;
    }

    private static final class Fixture implements AutoCloseable {
        private final ScheduledExecutorService configExecutor = Executors.newSingleThreadScheduledExecutor();
        private final Queue<Runnable> work = new ConcurrentLinkedQueue<>();
        private final List<Request> requests = new ArrayList<>();
        private final BingoApiClient api;
        private SoulrendSidebarPanel sidebar;
        private String companionBody, legacyBody = LEGACY;
        private int status = 200, meStatus = 200, countReads;

        private Fixture() throws Exception {
            var gson = new Gson();
            var client = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request request = chain.request();
                requests.add(request);
                assertEquals(SoulrendBuild.SITE_HOST, request.url().host());
                assertEquals("GET", request.method());
                assertEquals("Bearer fixture-token", request.header("Authorization"));
                if (request.url().encodedPath().endsWith("/me"))
                    return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(meStatus).message("Fixture response")
                        .body(ResponseBody.create(MediaType.parse("application/json"), "{\"username\":\"Fixture account\"}")).build();
                boolean inbox = request.url().encodedPath().contains("notifications");
                if (!inbox) assertEquals("Fixture Player", request.url().queryParameter("character"));
                boolean negotiated = request.url().queryParameter("companion_schema") != null;
                String body = legacyBody;
                if (inbox) body = "{\"unread_count\":0,\"items\":[]}";
                else if (negotiated) {
                    body = companionBody;
                } else if (request.url().encodedPath().endsWith("/board")) {
                    body = "{\"captain\":\"Fixture Captain\",\"tiles\":[]}";
                }
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(negotiated ? status : 200).message("Fixture response")
                    .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
            }).build();
            api = new BingoApiClient(gson, client);
            api.configure("fixture-token");
            api.setCurrentRsn("Fixture Player");
            var data = new SoulrendSidebarDataSource(api) {
                @Override String myRsn() { return api.getCurrentRsn(); }
            };
            try {
                var config = isolatedConfig(gson);
                SwingUtilities.invokeAndWait(() -> {
                    sidebar = new SoulrendSidebarPanel(data, api, config, null, null, null, null) {
                        @Override Executor interactive() { return work::add; }
                        // Counted, not read: these tests follow the event list and board reads.
                        @Override void refreshNotificationCountIfDue() { if (nextNotificationCountAt == 0) countReads++; }
                    };
                    sidebar.onScreen = true;
                });
            } catch (Exception failure) {
                configExecutor.shutdownNow();
                throw failure;
            }
        }

        private ConfigManager isolatedConfig(Gson gson) throws Exception {
            // Instantiate only the config reader, without loading RuneLite's active profile or session.
            var constructor = ConfigManager.class.getDeclaredConstructor(String.class, ScheduledExecutorService.class,
                EventBus.class, Client.class, Gson.class, ConfigClient.class, ProfileManager.class, SessionManager.class);
            constructor.setAccessible(true);
            var config = constructor.newInstance(null, configExecutor, null, null, gson, null, null, null);
            var profile = ConfigManager.class.getDeclaredField("configProfile");
            profile.setAccessible(true);
            var dataConstructor = profile.getType().getDeclaredConstructor(File.class);
            dataConstructor.setAccessible(true);
            var settings = Files.createTempFile("soulrend-sidebar-test-", ".properties");
            try {
                profile.set(config, dataConstructor.newInstance(settings.toFile()));
            } finally {
                Files.delete(settings);
            }
            return config;
        }

        private void scopedRefresh(String token, String character) {
            sidebar.queueScopedBingoRefresh(token, character);
            sidebar.runScopedRefresh();
        }

        private void completeRead() throws Exception {
            work.remove().run();
            SwingUtilities.invokeAndWait(() -> { });
        }

        private void assertCompanionFailure(int status, String label) throws Exception {
            this.status = status;
            companionBody = "not-json";
            SwingUtilities.invokeAndWait(() -> sidebar.refresh(true));
            completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(sidebar.companionSession);
                assertTrue(hasText(sidebar.getWrappedPanel(), label));
            });
            assertTrue(work.isEmpty());
        }

        @Override public void close() throws Exception {
            configExecutor.shutdownNow();
            SwingUtilities.invokeAndWait(sidebar::onDeactivate);
        }
    }
}

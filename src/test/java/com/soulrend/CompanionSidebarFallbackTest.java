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
import static org.junit.Assume.assumeTrue;

public class CompanionSidebarFallbackTest {
    private static final String LEGACY = "{\"events\":[{\"id\":7,\"name\":\"Classic fixture\",\"status\":\"active\"}]}";
    private static final String READY = "{\"companion_schema\":1,\"companion_state\":\"no_available_events\","
        + "\"companion_truncated\":false,\"companion_activity\":[],\"companion_events\":[]}";

    @Test public void legacyOnlyResponseOpensClassicBoardAndCanRetryCompanion() throws Exception {
        verifyFallback(LEGACY);
    }

    @Test public void unsupportedSchemaOpensClassicBoardAndCanRetryCompanion() throws Exception {
        verifyFallback("{\"companion_schema\":2}");
    }

    @Test public void malformedExpiredAndOfflineResponsesDoNotOpenLegacyBoard() throws Exception {
        assumeTrue(SoulrendBuild.STAGING_ONLY);
        try (Fixture fixture = new Fixture()) {
            fixture.assertCompanionFailure(200, "Invalid event response");
            fixture.assertCompanionFailure(401, "Session expired");
            fixture.assertCompanionFailure(503, "Server unavailable");
            assertEquals(3, fixture.requests.size());
            for (Request request : fixture.requests) {
                assertEquals("1", request.url().queryParameter("companion_schema"));
            }
        }
    }

    @Test public void incompatibleReplyCannotOpenLegacyBoardAfterCharacterSwitch() throws Exception {
        assumeTrue(SoulrendBuild.STAGING_ONLY);
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = LEGACY;
            SwingUtilities.invokeAndWait(() -> {
                fixture.sidebar.refresh(true);
                fixture.work.remove().run();
                fixture.api.setCurrentRsn("Different Player");
            });
            SwingUtilities.invokeAndWait(() -> assertFalse(fixture.sidebar.companionBack.isVisible()));
            assertTrue(fixture.work.isEmpty());
            assertEquals(1, fixture.requests.size());
        }
    }

    private static void verifyFallback(String body) throws Exception {
        assumeTrue(SoulrendBuild.STAGING_ONLY);
        try (Fixture fixture = new Fixture()) {
            fixture.companionBody = body;
            SwingUtilities.invokeAndWait(() -> {
                fixture.sidebar.refresh(true);
                assertNotNull(fixture.sidebar.companionSession);
            });
            fixture.completeRead();
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertNull(fixture.sidebar.companionSession);
                assertTrue(fixture.sidebar.companionBack.isVisible());
                assertEquals("Retry companion", fixture.sidebar.companionBack.getText());
                assertTrue(hasText(fixture.sidebar.getWrappedPanel(), "Classic fixture"));
                assertTrue(hasText(fixture.sidebar.getWrappedPanel(), "Captain: Fixture Captain"));
            });
            assertEquals(3, fixture.requests.size());
            assertEquals("1", fixture.requests.get(0).url().queryParameter("companion_schema"));
            assertNull(fixture.requests.get(1).url().queryParameter("companion_schema"));
            assertEquals("/api/runelite/v1/events/7/board", fixture.requests.get(2).url().encodedPath());
            assertEquals("planning", fixture.requests.get(2).url().queryParameter("view"));

            fixture.companionBody = READY;
            SwingUtilities.invokeAndWait(() -> fixture.sidebar.companionBack.doClick(0));
            fixture.completeRead();
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(fixture.sidebar.companionSession);
                assertFalse(fixture.sidebar.companionBack.isVisible());
                assertFalse(hasText(fixture.sidebar.getWrappedPanel(), "Classic fixture"));
                assertTrue(hasText(fixture.sidebar.getWrappedPanel(), "No events available"));
            });
            assertEquals(4, fixture.requests.size());
            assertTrue(fixture.work.isEmpty());
        }
    }

    private static boolean hasText(Component component, String text) {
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
        private String companionBody;
        private int status = 200;

        private Fixture() throws Exception {
            var gson = new Gson();
            var client = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request request = chain.request();
                requests.add(request);
                assertEquals("staging.soulrend.events", request.url().host());
                assertEquals("GET", request.method());
                assertEquals("Bearer fixture-token", request.header("Authorization"));
                assertEquals("Fixture Player", request.url().queryParameter("character"));
                boolean negotiated = request.url().queryParameter("companion_schema") != null;
                String body = LEGACY;
                if (negotiated) {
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
                Files.writeString(settings, SoulrendBuild.CONFIG_GROUP + ".companionPreview=true\n");
                profile.set(config, dataConstructor.newInstance(settings.toFile()));
            } finally {
                Files.delete(settings);
            }
            return config;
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
                assertFalse(sidebar.companionBack.isVisible());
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

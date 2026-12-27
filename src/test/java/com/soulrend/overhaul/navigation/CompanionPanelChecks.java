package com.soulrend.overhaul.navigation;

import com.soulrend.overhaul.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.swing.*;

/** Offline fixtures only. Also runnable without JUnit or a RuneLite client. */
public final class CompanionPanelChecks {
    private static final EventKey CLASSIC = new EventKey(EventKey.CLASSIC_BINGO, 7);
    private static final EventKey BUDGET = new EventKey(EventKey.LOWER_THE_BETTER, 7);
    private static final EventKey FUTURE = new EventKey("future_event", 7);
    private static final class Actions implements EventActions {
        int calls; EventKey key; Consumer<Outcome> callback;
        public void open(EventKey key) { throw new AssertionError("Unexpected delegated navigation"); }
        public void requestRegistration(EventKey key, Consumer<Outcome> callback) { calls++; this.key = key; this.callback = callback; }
    }
    private static final class Renderer implements EventRenderer, EventRenderer.Factory {
        int creates, updates, disposes, hides; final JPanel component = new JPanel();
        public String eventType() { return EventKey.CLASSIC_BINGO; }
        public EventRenderer create(EventDescriptor row, EventActions actions) { creates++; return this; }
        public JComponent component() { return component; }
        public void update(EventDescriptor row) { updates++; }
        public void onVisibilityChanged(boolean visible) { if (!visible) hides++; }
        public void dispose() { disposes++; }
    }
    private static EventDescriptor row(EventKey key, String name, EventDescriptor.Phase phase, EventDescriptor.Registration registration) {
        return new EventDescriptor(key, name, phase, registration, EventDescriptor.Eligibility.ELIGIBLE,
            Set.of(EventDescriptor.Capability.VIEW_DETAILS, EventDescriptor.Capability.REQUEST_REGISTRATION));
    }
    private static List<EventDescriptor> fixture() {
        return List.of(row(CLASSIC, "Trial by Bingo", EventDescriptor.Phase.ACTIVE, EventDescriptor.Registration.ACCEPTED),
            row(BUDGET, "Lower the Better — Abyssal Sire", EventDescriptor.Phase.UPCOMING, EventDescriptor.Registration.OPEN),
            new EventDescriptor(FUTURE, "Future event", EventDescriptor.Phase.UPCOMING,
                EventDescriptor.Registration.OPEN, EventDescriptor.Eligibility.ELIGIBLE,
                Set.of(EventDescriptor.Capability.REQUEST_REGISTRATION), "Future format details", 1797638400L, 1797811200L),
            row(new EventKey(EventKey.CLASSIC_BINGO, 9), "Previous bingo", EventDescriptor.Phase.COMPLETED, EventDescriptor.Registration.CLOSED));
    }
    private static CompanionPanel panel(Actions actions, Renderer renderer) {
        CompanionPanel p = new CompanionPanel(actions, new EventRendererRegistry(List.of(renderer)), new JLabel("Activity fixture"), new JLabel("Profile fixture"), () -> {}, () -> {}, () -> {}, () -> {});
        p.updateAccount("Example Iron", null, "Example account", "Connected", 2); return p;
    }
    private static JButton find(Container parent, String text, boolean tooltip) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JButton) { JButton b = (JButton) component; if (text.equals(tooltip ? b.getToolTipText() : b.getText())) return b; }
            if (component instanceof Container) { JButton b = find((Container) component, text, tooltip); if (b != null) return b; }
        }
        return null;
    }
    private static boolean contains(Container parent, String text) {
        for (Component c : parent.getComponents()) {
            if (c instanceof JLabel && ((JLabel)c).getText().contains(text)) return true;
            if (c instanceof JTextArea && ((JTextArea)c).getText().contains(text)) return true;
            if (c instanceof Container && contains((Container)c, text)) return true;
        }
        return false;
    }
    private static void click(Container p, String text) { JButton b = find(p, text, false); check(b != null, "Missing button " + text); b.doClick(0); }
    private static void open(Container p, String name) { JButton b = find(p, "View " + name, true); check(b != null, "Missing event " + name); b.doClick(0); }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void verify() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Actions a = new Actions(); Renderer r = new Renderer(); CompanionPanel p = panel(a, r);
            List<EventDescriptor> rows = fixture(); p.showSnapshot(CompanionPanel.State.READY, rows);
            check(contains(p, "Active events") && contains(p, "Upcoming events"), "Groups missing");
            check(!contains(p, "Previous bingo"), "Completed should be collapsed");
            check(contains(p, "You're in") && contains(p, "Registration open"), "Participation line missing");
            check("Starts in 2d 3h".equals(CompanionPanel.timing(new EventDescriptor(CLASSIC, "x", EventDescriptor.Phase.UPCOMING,
                EventDescriptor.Registration.OPEN, EventDescriptor.Eligibility.ELIGIBLE, Set.of(), "", 1_000_000L, null), 1_000_000L - 183_600L)), "Countdown text");
            click(p, "+ Completed events (1)"); check(contains(p, "Previous bingo"), "Completed expand");
            open(p, "Trial by Bingo"); check(r.creates == 1, "Classic renderer not used");
            p.showSnapshot(CompanionPanel.State.READY, fixture()); check(r.updates == 1 && r.disposes == 0, "Refresh recreated renderer");
            p.setCompanionVisible(false); check(r.hides == 1, "Hidden renderer not notified");
            click(p, "‹ Events"); check(r.disposes == 1, "Renderer not disposed");
            open(p, "Future event");
            check(contains(p, "Future format details") && contains(p, "Starts:") && contains(p, "Ends:"),
                "Generic event details missing");
            check(find(p, "Request registration", false) == null, "Unknown event offered registration");
            click(p, "‹ Events"); open(p, "Lower the Better — Abyssal Sire");
            JButton old = find(p, "Request registration", false); old.doClick(0); old.doClick(0);
            check(a.calls == 1 && BUDGET.equals(a.key), "Duplicate or wrong typed registration");
            check(!find(p, "Request registration", false).isEnabled(), "Pending should be disabled");
            a.callback.accept(EventActions.Outcome.OFFLINE); check(!find(p, "Request registration", false).isEnabled(), "Retry must wait for fresh state");
            p.showSnapshot(CompanionPanel.State.READY, rows); click(p, "Request registration"); check(a.calls == 2, "Refresh did not permit retry");
            Consumer<EventActions.Outcome> first = a.callback;
            p.showSnapshot(CompanionPanel.State.READY, List.of(rows.get(0)));
            p.showSnapshot(CompanionPanel.State.READY, rows); open(p, "Lower the Better — Abyssal Sire");
            check(!find(p, "Request registration", false).isEnabled(), "Disappearing row forgot in-flight write");
            first.accept(EventActions.Outcome.OFFLINE); p.showSnapshot(CompanionPanel.State.READY, rows);
            click(p, "Request registration"); check(a.calls == 3, "New attempt not dispatched");
            first.accept(EventActions.Outcome.SUCCESS);
            check(!contains(p, "Request received"), "Old callback mutated newer attempt");
            a.callback.accept(EventActions.Outcome.SUCCESS);
            p.showSnapshot(CompanionPanel.State.READY, rows);
            check(!find(p, "Request registration", false).isEnabled(), "Confirmed submission repeated on stale OPEN status");
            p.showSnapshot(CompanionPanel.State.READY, List.of(row(BUDGET, "Lower the Better — Abyssal Sire", EventDescriptor.Phase.UPCOMING, EventDescriptor.Registration.PENDING)));
            check(find(p, "Request registration", false) == null && !contains(p, "Request received"), "Server status not reconciled");
            p.showSnapshot(CompanionPanel.State.READY, rows); click(p, "Request registration");
            Consumer<EventActions.Outcome> late = a.callback; p.clearIdentity(); late.accept(EventActions.Outcome.SUCCESS);
            check(!contains(p, "Example Iron") && !contains(p, "Request received"), "Identity leak");
            p.showSnapshot(CompanionPanel.State.OFFLINE, rows); check(contains(p, "Server unavailable") && !contains(p, "Trial by Bingo"), "Failure represented as data");
            p.showSnapshot(CompanionPanel.State.READY, List.of(rows.get(0), rows.get(0))); check(contains(p, "Invalid event response"), "Duplicate typed keys accepted");
            p.showSnapshot(CompanionPanel.State.READY, List.of()); check(contains(p, "No events available"), "Empty state missing");
            p.showSnapshot(CompanionPanel.State.READY, rows); click(p, "Profile"); check(contains(p, "Profile fixture"), "Profile navigation");
            click(p, "Events"); check(contains(p, "Trial by Bingo"), "Return navigation");
            // Use identical numeric IDs to exercise the real typed selection boundary.
            open(p, "Lower the Better — Abyssal Sire");
            JButton staleRegistration = find(p, "Request registration", false);
            check(staleRegistration != null, "Missing fixture registration control");
            int before = a.calls;
            click(p, "‹ Events"); open(p, "Trial by Bingo");
            staleRegistration.doClick(0);
            check(a.calls == before, "Detached registration button dispatched to a different typed event");
            int disposedBefore = r.disposes;
            EventDescriptor revoked = new EventDescriptor(CLASSIC, "Trial by Bingo",
                EventDescriptor.Phase.ACTIVE, EventDescriptor.Registration.ACCEPTED,
                EventDescriptor.Eligibility.INELIGIBLE, Set.of());
            p.showSnapshot(CompanionPanel.State.READY, List.of(revoked, rows.get(1)));
            check(r.disposes == disposedBefore + 1, "Revoked detail renderer remained mounted");
            p.showSnapshot(CompanionPanel.State.OFFLINE, rows);
            staleRegistration.doClick(0);
            check(a.calls == before, "Detached registration button dispatched after catalog failure");
            p.dispose(); check(p.getComponentCount() == 0, "Dispose not cleared");
        });
    }
    public static void main(String[] args) throws Exception {
        verify(); System.out.println("CompanionPanelChecks passed");
        if (args.length == 0) return;
        SwingUtilities.invokeAndWait(() -> {
            try {
                CompanionPanel p = panel(new Actions(), new Renderer()); p.showSnapshot(CompanionPanel.State.READY, fixture());
                JFrame f = new JFrame(); f.setUndecorated(true); f.setContentPane(p);
                for (int width : new int[]{200, 225, 260, 320}) {
                    f.setSize(width, 780); f.setVisible(true); f.validate();
                    BufferedImage image = new BufferedImage(width, 780, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = image.createGraphics(); p.printAll(g); g.dispose();
                    ImageIO.write(image, "png", new File(args[0], "sidebar-" + width + ".png"));
                }
                f.dispose(); p.dispose();
            } catch (Exception e) { throw new RuntimeException(e); }
        });
    }
}

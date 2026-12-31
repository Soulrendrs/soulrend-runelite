package com.soulrend.overhaul.visual;

import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.Objects;
import java.util.function.DoubleConsumer;
import java.util.function.LongSupplier;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** One finite transition per visible surface; all operations are EDT-owned. */
public final class VisualMotion implements AutoCloseable {
    public enum Profile {
        ENHANCED(33, 200, 12), BALANCED(40, 160, 6), PERFORMANCE(40, 0, 0);
        public final int frameMillis, durationMillis, particles;
        Profile(int frameMillis, int durationMillis, int particles) {
            this.frameMillis = frameMillis;
            this.durationMillis = durationMillis;
            this.particles = particles;
        }
        @Override public String toString() { return durationMillis == 0 ? "Off" : name().charAt(0) + name().substring(1).toLowerCase(java.util.Locale.ROOT); }
    }

    private final JComponent surface;
    private final Timer timer;
    private final HierarchyListener visibility;
    private final LongSupplier clock;
    private Profile profile;
    private boolean reduced, closed;
    private long started;
    private DoubleConsumer update;

    public VisualMotion(JComponent surface, Profile profile, boolean reduced) {
        this(surface, profile, reduced, System::nanoTime);
    }
    VisualMotion(JComponent surface, Profile profile, boolean reduced, LongSupplier clock) {
        requireEdt();
        this.surface = Objects.requireNonNull(surface);
        this.profile = Objects.requireNonNull(profile);
        this.reduced = reduced;
        this.clock = Objects.requireNonNull(clock);
        timer = new Timer(profile.frameMillis, e -> tick());
        timer.setCoalesce(true);
        visibility = e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !surface.isShowing()) finish();
        };
        surface.addHierarchyListener(visibility);
    }
    public void configure(Profile profile, boolean reduced) {
        requireEdt();
        ensureOpen();
        Objects.requireNonNull(profile);
        finish();
        ensureOpen();
        this.profile = profile;
        this.reduced = reduced;
        timer.setDelay(profile.frameMillis);
        timer.setInitialDelay(profile.frameMillis);
    }
    public void play(DoubleConsumer frame) {
        requireEdt();
        ensureOpen();
        Objects.requireNonNull(frame);
        finish();
        ensureOpen();
        if (reduced || profile.durationMillis == 0 || !surface.isShowing()) {
            frame.accept(1);
            return;
        }
        started = clock.getAsLong();
        update = frame;
        try {
            frame.accept(0);
            if (update == frame && !closed) timer.start();
        } catch (RuntimeException | Error failure) {
            timer.stop();
            update = null;
            throw failure;
        }
    }
    void tick() {
        requireEdt();
        if (update == null) return;
        if (!surface.isShowing()) { finish(); return; }
        double t = Math.max(0, (clock.getAsLong() - started) / (profile.durationMillis * 1_000_000.0));
        if (t >= 1) finish();
        else try {
            update.accept(1 - Math.pow(1 - t, 3));
        } catch (RuntimeException | Error failure) {
            timer.stop();
            update = null;
            throw failure;
        }
    }
    public void finish() {
        requireEdt();
        timer.stop();
        DoubleConsumer frame = update;
        update = null;
        if (frame != null) frame.accept(1);
    }
    public boolean running() { requireEdt(); return timer.isRunning(); }
    public int particleLimit() { requireEdt(); return reduced ? 0 : profile.particles; }
    @Override public void close() {
        requireEdt();
        if (closed) return;
        closed = true;
        timer.stop();
        update = null;
        surface.removeHierarchyListener(visibility);
    }
    private void ensureOpen() { if (closed) throw new IllegalStateException("Motion disposed"); }
    static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Swing EDT required");
    }
}

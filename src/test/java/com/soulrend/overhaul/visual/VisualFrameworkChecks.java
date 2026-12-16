package com.soulrend.overhaul.visual;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import javax.swing.*;

/** Standalone offline checks; no game client, no HTTP. */
public final class VisualFrameworkChecks {
    private static int assertions;
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        assertions++;
    }
    public static void main(String[] args) throws Exception {
        assertions = 0;
        SwingUtilities.invokeAndWait(VisualFrameworkChecks::swing);
        artwork();
        System.out.println("PASS: " + assertions + " visual framework assertions");
    }
    private static void swing() {
        Font f = new Font(Font.DIALOG, Font.PLAIN, 12);
        VisualTheme.Fonts fonts = new VisualTheme.Fonts(f, f, f.deriveFont(Font.BOLD));
        for (VisualTheme theme : VisualTheme.values()) {
            for (Color c : new Color[]{theme.text, theme.muted, theme.gold, theme.purple, theme.success, theme.warning, theme.error})
                check(VisualTheme.contrast(c, theme.raised) >= 4.5, "contrast " + theme + " " + c);
            VisualComponents ui = new VisualComponents(theme, fonts);
            JPanel card = ui.eventCard("Trial by Bingo", "An offline example event", "Upcoming", VisualComponents.State.NEUTRAL, null);
            for (int width : new int[]{200, 225, 260, 320}) {
                card.setSize(width, 180);
                card.doLayout();
                BufferedImage img = new BufferedImage(width * 2, 360, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = img.createGraphics();
                try { g.scale(2, 2); card.printAll(g); }
                finally { g.dispose(); }
                check(card.getWidth() == width, "width");
            }
            check(ui.countdown(Duration.ofHours(48)).getText().equals("48:00:00"), "countdown");
            check(ui.countdown(Duration.ofSeconds(-5)).getText().equals("00:00:00"), "negative countdown");
            check(ui.label("<html>plain", f, theme.text).getClientProperty("html") == null, "literal label");
            JProgressBar bar = ui.progress(110);
            check(bar.getValue() == 100, "clamped progress");
            check(ui.sprite(null, "Item").getPreferredSize().equals(new Dimension(36, 32)), "sprite size");
            VisualComponents.Disclosure disclosure = ui.animatedExpandable("Details", ui.body("Contents"), VisualMotion.Profile.PERFORMANCE, false);
            disclosure.setExpanded(true);
            disclosure.setExpanded(false);
            disclosure.close();
            check(ui.iconButton(null, "Details", () -> {}).getAccessibleContext().getAccessibleName().equals("Details"), "accessible");
        }
        AtomicLong clock = new AtomicLong();
        JPanel surface = new JPanel() { @Override public boolean isShowing() { return true; } };
        int listeners = surface.getHierarchyListeners().length;
        for (int i = 0; i < 50; i++) {
            VisualMotion motion = new VisualMotion(surface, VisualMotion.Profile.BALANCED, false, clock::get);
            double[] frame = {-1};
            motion.play(t -> frame[0] = t);
            check(motion.running() && frame[0] == 0, "started");
            clock.addAndGet(80_000_000);
            motion.tick();
            check(frame[0] > 0 && frame[0] < 1, "elapsed");
            motion.configure(VisualMotion.Profile.ENHANCED, true);
            check(!motion.running() && frame[0] == 1 && motion.particleLimit() == 0, "reduced");
            motion.play(t -> frame[0] = t);
            check(!motion.running() && frame[0] == 1, "instant");
            motion.close();
            check(surface.getHierarchyListeners().length == listeners, "listener removed");
        }
        VisualMotion hidden = new VisualMotion(new JPanel(), VisualMotion.Profile.ENHANCED, false);
        hidden.play(t -> check(t == 1, "hidden final"));
        check(!hidden.running(), "hidden timer");
        hidden.close();
        VisualMotion staticMotion = new VisualMotion(surface, VisualMotion.Profile.PERFORMANCE, false);
        JProgressBar progress = new JProgressBar(0, 100);
        AnimatedValues.progress(staticMotion, progress, 87);
        check(progress.getValue() == 87 && !staticMotion.running(), "instant progress");
        JLabel number = new JLabel();
        AnimatedValues.number(staticMotion, number, 0, Long.MAX_VALUE);
        check(number.getText().equals(Long.toString(Long.MAX_VALUE)), "exact numeric endpoint");
        staticMotion.close();
        VisualMotion failed = new VisualMotion(surface, VisualMotion.Profile.ENHANCED, false, clock::get);
        try { failed.play(t -> { throw new IllegalStateException("fixture"); }); throw new AssertionError("callback not thrown"); }
        catch (IllegalStateException expected) { check(!failed.running(), "failed callback stopped"); }
        failed.close();
        RevealPanel reveal = new RevealPanel(new JLabel("Content"), RevealPanel.Transition.EXPAND, VisualMotion.Profile.PERFORMANCE, false, false);
        check(!reveal.isVisible() && reveal.getPreferredSize().height == 0, "collapsed");
        reveal.showContent(true);
        check(reveal.isVisible() && reveal.getPreferredSize().height > 0 && !reveal.running(), "expanded static");
        reveal.showContent(false);
        check(!reveal.isVisible() && !reveal.running(), "collapsed static");
        reveal.close();
    }
    private static void artwork() throws Exception {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        byte[] png = out.toByteArray();
        ArtworkCache cache = new ArtworkCache(2, 2 * 64 * 64 * 4);
        long g = cache.generation();
        check(cache.decodeAndPut(g, "a", png) != null, "decode");
        cache.decodeAndPut(g, "b", png);
        cache.get("a");
        cache.decodeAndPut(g, "c", png);
        check(cache.get("b") == null && cache.get("a") != null && cache.size() == 2, "LRU");
        check(cache.bytes() <= 2 * 64 * 64 * 4, "bytes");
        check(cache.decodeAndPut(g, "bad", new byte[]{1,2}) == null, "bad bytes");
        check(cache.decodeAndPut(g, "failed-fetch", null) == null, "failed fetch");
        BufferedImage large = new BufferedImage(1024, 512, BufferedImage.TYPE_INT_RGB);
        out.reset(); ImageIO.write(large, "png", out);
        BufferedImage scaled = cache.decodeAndPut(g, "large", out.toByteArray());
        check(scaled != null && scaled.getWidth() == 512 && scaled.getHeight() == 256, "downscale");
        check(cache.get("large") == null && cache.size() == 2, "image exceeds cache budget");
        out.reset(); ImageIO.write(new BufferedImage(2049, 1, BufferedImage.TYPE_INT_RGB), "png", out);
        check(cache.decodeAndPut(g, "wide", out.toByteArray()) == null, "dimension bound");
        check(cache.decodeAndPut(g, "oversize", new byte[ArtworkCache.MAX_INPUT_BYTES + 1]) == null, "oversize");
        cache.clear();
        check(cache.size() == 0 && cache.bytes() == 0, "clear");
        check(cache.decodeAndPut(g, "stale", png) == null, "stale");
        cache.close();
        check(cache.decodeAndPut(cache.generation(), "closed", png) == null, "closed");
    }
}

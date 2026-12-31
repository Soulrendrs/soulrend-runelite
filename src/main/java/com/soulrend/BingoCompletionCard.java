package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Point;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.ImageUtil;

/** Lightweight native-font cards, and the footer of a bingo screenshot. */
final class BingoCompletionCard {
    static final int WIDTH = 320;
    /** Cards with more text or a row of pictures grow. */
    static final int HEIGHT = 96;
    static final int MAX_PICTURES = 6;
    private static final int PLATE = 72, PLATE_AT = 11, TEXT_X = 95, TEXT_WIDTH = WIDTH - TEXT_X - 14, NAME_LINES = 2, PICTURE = 34, BADGE = 20;
    private static final long FADE_MS = 250, POP_MS = 380, SHINE_FROM = 300, SHINE_MS = 650, BURST_MS = 1100;
    static final int EVIDENCE_STRIP_HEIGHT = 64;
    private static final Color GOLD = new Color(0xf0ca79);
    private static final Color PURPLE = new Color(0xb59af4);
    private static final Color BLUE = new Color(0x92c5f5);
    private static final Color MINT = new Color(0xa0e7bc);
    private static final Color PARCHMENT = new Color(0xfff7e9);
    private static final Color LAVENDER = new Color(0xd7caeb);
    private static final Color RED = new Color(0xff8f86);
    private static final Color TRACK = new Color(0x43354f);
    private static final Color EVIDENCE = new Color(0xb6aebf);

    private static final Map<String, Icon> EVENT_PICTURES = new ConcurrentHashMap<>();
    private static final Map<Icon, Rectangle> VISIBLE = new WeakHashMap<>();

    private BingoCompletionCard() {}

    static Color accent(BingoBannerQueue.Card card) {
        return card.warning ? RED : card.teamFinished() || card.milestone() ? MINT
            : card.completed ? GOLD : card.self ? PURPLE : BLUE;
    }

    static String heading(BingoBannerQueue.Card card) {
        return card.heading != null ? card.heading : card.teamFinished() ? "BINGOOOOO!" : card.unlocked() ? unlockHeading(card.stage, card.pictures.size() > 1)
            : card.started() ? "The event has started!" : card.ended() ? "The bingo has ended"
            : who(card) + (card.completed ? " finished it!" : card.self ? " got closer!" : " made progress!");
    }

    private static String who(BingoBannerQueue.Card card) {
        return card.self ? "You" : card.contributor == null || card.contributor.isBlank() ? "Your team" : card.contributor;
    }

    private static String unlockHeading(int stage, boolean several) {
        switch (stage) {
            case BingoApiClient.UnlockedTile.SECRET: return several ? "Secret tiles unlocked!" : "Secret tile unlocked!";
            case BingoApiClient.UnlockedTile.FINAL: return "Final tile unlocked!";
            case BingoApiClient.UnlockedTile.MISSION: return several ? "New missions!" : "New mission!";
            default: return several ? "New tiles unlocked!" : "New tile unlocked!";
        }
    }

    static String progressLabel(BingoBannerQueue.Card card) {
        if (!card.hasProgress()) return "";
        return String.format(Locale.ROOT, "%,d / %,d%s", card.value, card.target,
            "requirements".equals(card.unit) ? "" : BingoApiClient.unitSuffix(card.unit));
    }

    /** One line of text on its place. */
    private static final class Text {
        final String value;
        final Font font;
        final int y;
        final Color color;

        Text(String value, Font font, int y, Color color) {
            this.value = value;
            this.font = font;
            this.y = y;
            this.color = color;
        }
    }

    /** Where everything goes: the text, then the bar, then the pictures. */
    private static final class Layout {
        final List<Text> texts = new ArrayList<>();
        final List<Point> badges = new ArrayList<>();
        int y = 9, barY, picturesY, height;

        void add(Graphics2D g, String value, Font wanted, Color color, int maxLines) {
            if (value == null || value.isBlank()) return;
            var font = Ui.fit(wanted, value);
            var metrics = g.getFontMetrics(font);
            for (String part : BingoClogBannerOverlay.wrap(value, metrics, TEXT_WIDTH, maxLines)) {
                texts.add(new Text(part, font, y, color));
                y += metrics.getAscent() + 2;
            }
        }
    }

    private static Layout layout(Graphics2D g, BingoBannerQueue.Card card) {
        var small = FontManager.getRunescapeSmallFont();
        var bold = FontManager.getRunescapeBoldFont();
        var at = new Layout();
        at.add(g, card.source().toUpperCase(Locale.ROOT), small, EVIDENCE, 1);
        at.y += 1;
        at.add(g, heading(card), bold, accent(card), 1);
        at.y += 3;
        // The game's font only stays sharp at exact multiples of its own size.
        var large = bold.deriveFont(bold.getSize2D() * 2);
        boolean fits = card.objective != null && large.canDisplayUpTo(card.objective) < 0
            && g.getFontMetrics(large).stringWidth(card.objective) <= TEXT_WIDTH;
        at.add(g, card.objective, fits ? large : bold, PARCHMENT, 2);
        at.y += 3;
        if (showsBar(card)) {
            at.barY = at.y + 15;
            at.y += 27;
        }
        at.add(g, card.detail, small, LAVENDER, 3);
        if (card.pictures.size() <= MAX_PICTURES) at.add(g, fitNames(g, card.names, small), small, LAVENDER, NAME_LINES);
        if (!card.badges.isEmpty()) {
            int x = 0;
            at.y += 3;
            for (var badge : card.badges) {
                int width = badgeWidth(g, badge);
                if (x > 0 && x + width > TEXT_WIDTH) {
                    x = 0;
                    at.y += BADGE + 4;
                }
                at.badges.add(new Point(TEXT_X + x, at.y));
                x += width + 4;
            }
            at.y += BADGE + 1;
        }
        if (!card.pictures.isEmpty()) {
            at.picturesY = at.y + 1;
            at.y += PICTURE + 2;
        }
        at.height = Math.max(HEIGHT, at.y + 10);
        return at;
    }

    /** "Whip, Bow +3 more": the last names go when they need too many lines. */
    private static String fitNames(Graphics2D g, List<String> names, Font wanted) {
        String text = "";
        for (int shown = names.size(); shown > 0; shown--) {
            text = String.join(", ", names.subList(0, shown)) + (shown < names.size() ? " +" + (names.size() - shown) + " more" : "");
            if (BingoClogBannerOverlay.wrap(text, g.getFontMetrics(Ui.fit(wanted, text)), TEXT_WIDTH, Integer.MAX_VALUE).size() <= NAME_LINES) break;
        }
        return text;
    }

    /** "1 / 1" says nothing that the heading doesn't. */
    private static boolean showsBar(BingoBannerQueue.Card card) { return card.hasProgress() && card.target > 1; }

    static int height(Graphics2D g, BingoBannerQueue.Card card) { return layout(g, card).height; }

    static void paint(Graphics2D graphics, BingoBannerQueue.Card card, long elapsed) {
        paint(graphics, card, elapsed, true);
    }

    static void paint(Graphics2D graphics, BingoBannerQueue.Card card, long elapsed, boolean animations) {
        var g = (Graphics2D) graphics.create();
        try {
            var layout = layout(g, card);
            int height = layout.height;
            var accent = accent(card);
            boolean big = card.completed || card.milestone();
            if (animations) {
                float opening = clamp((elapsed + 30) / 180f), closing = clamp((card.holdMs() - elapsed) / (float) FADE_MS);
                g.setComposite(AlphaComposite.SrcOver.derive(Math.min(opening, closing)));
                g.translate(0, Math.round(-10 * (1 - opening)));
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            var inside = new RoundRectangle2D.Float(1, 1, WIDTH - 3, height - 4, 14, 14);
            g.setColor(new Color(0x100b16));
            g.fillRoundRect(2, 3, WIDTH - 2, height - 3, 14, 14);
            g.setPaint(new GradientPaint(0, 0, new Color(card.teamFinished() ? 0x1d3f30 : 0x2f2442), 0, height, new Color(0x15101c)));
            g.fill(inside);
            var shape = g.getClip();
            g.clip(inside);
            int middle = PLATE_AT + PLATE / 2;
            g.setPaint(new RadialGradientPaint(middle, middle, 120, new float[]{0, 1},
                new Color[]{fade(accent, big ? 120 : 60), fade(accent, 0)}));
            g.fillRect(0, 0, WIDTH, height);
            if (big) paintRays(g, middle, accent, animations ? elapsed / 9000.0 : 0);
            if (big && animations) paintBurst(g, middle, accent, elapsed);
            if (big && animations && elapsed > SHINE_FROM && elapsed < SHINE_FROM + SHINE_MS) {
                float x = -60 + (WIDTH + 120) * (elapsed - SHINE_FROM) / (float) SHINE_MS;
                g.setPaint(new LinearGradientPaint(x - 30, 0, x + 30, 12, new float[]{0, .5f, 1},
                    new Color[]{fade(Color.WHITE, 0), fade(Color.WHITE, 60), fade(Color.WHITE, 0)}));
                g.fillRect(0, 0, WIDTH, height);
            }
            g.setClip(shape);
            g.setColor(accent);
            g.draw(inside);
            if (big) {
                g.setColor(fade(accent, 90));
                g.drawRoundRect(4, 4, WIDTH - 9, height - 10, 10, 10);
            }

            g.setColor(new Color(0x1c, 0x14, 0x26, 200));
            g.fillRoundRect(PLATE_AT, PLATE_AT, PLATE, PLATE, 12, 12);
            g.setColor(fade(accent, 190));
            g.drawRoundRect(PLATE_AT, PLATE_AT, PLATE, PLATE, 12, 12);
            drawIcon(g, card, PLATE_AT, PLATE, animations ? pop(elapsed) : 1);

            for (var text : layout.texts) draw(g, text.value, text.font, TEXT_X, text.y, text.color);
            if (showsBar(card)) paintBar(g, card, layout.barY, accent, animations ? elapsed : Long.MAX_VALUE);
            for (int i = 0; i < layout.badges.size(); i++)
                paintBadge(g, card.badges.get(i), layout.badges.get(i), animations ? elapsed - 250 - 130L * i : Long.MAX_VALUE);
            paintPictures(g, card, layout.picturesY, animations ? elapsed : 0);
        } finally {
            g.dispose();
        }
    }

    private static float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }

    private static Color fade(Color color, int alpha) { return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha); }

    /** The picture jumps in a little too large and settles. */
    private static double pop(long elapsed) {
        double t = clamp(elapsed / (float) POP_MS) - 1;
        return Math.max(0.05, 1 + 2.70158 * t * t * t + 1.70158 * t * t);
    }

    private static void paintRays(Graphics2D g, int middle, Color accent, double turn) {
        g.setPaint(new RadialGradientPaint(middle, middle, 95, new float[]{0, 1}, new Color[]{fade(accent, 95), fade(accent, 0)}));
        for (int ray = 0; ray < 12; ray++) {
            double angle = 2 * Math.PI * (ray / 12.0 + turn);
            var wedge = new Path2D.Double();
            wedge.moveTo(middle, middle);
            wedge.lineTo(middle + 110 * Math.cos(angle), middle + 110 * Math.sin(angle));
            wedge.lineTo(middle + 110 * Math.cos(angle + .22), middle + 110 * Math.sin(angle + .22));
            wedge.closePath();
            g.fill(wedge);
        }
    }

    /** Sparks fly out from behind the picture, once. */
    private static void paintBurst(Graphics2D g, int middle, Color accent, long elapsed) {
        double t = elapsed / (double) BURST_MS;
        if (t < 0 || t >= 1) return;
        double out = 1 - Math.pow(1 - t, 3);
        for (int i = 0; i < 18; i++) {
            double angle = i * 2.399, reach = (45 + i * 37 % 60) * out;
            int x = (int) (middle + Math.cos(angle) * reach * 1.5), y = (int) (middle + Math.sin(angle) * reach + 20 * t * t);
            g.setColor(fade(i % 3 == 0 ? PARCHMENT : accent, (int) (230 * (1 - t))));
            g.fillPolygon(new int[]{x, x + 3, x, x - 3}, new int[]{y - 4, y, y + 4, y}, 4);
        }
    }

    private static void paintBar(Graphics2D g, BingoBannerQueue.Card card, int y, Color accent, long elapsed) {
        var small = FontManager.getRunescapeSmallFont();
        String count = progressLabel(card);
        String gain = !card.completed && card.quantity > 0 ? String.format(Locale.ROOT, "+%,d", card.quantity)
            : "solo".equals(card.scope) ? "Best solo" : "";
        var metrics = g.getFontMetrics(small);
        int width = metrics.stringWidth(count);
        if (metrics.stringWidth(gain) + width + 8 <= TEXT_WIDTH) draw(g, gain, small, TEXT_X, y - 14, accent);
        draw(g, count, small, TEXT_X + TEXT_WIDTH - width, y - 14, PARCHMENT);
        g.setColor(TRACK);
        g.fillRoundRect(TEXT_X, y, TEXT_WIDTH, 8, 8, 8);
        double fraction = card.fraction() * (card.completed ? 1 : 1 - Math.pow(1 - Math.min(1.0, Math.max(0, elapsed) / 500.0), 3));
        int filled = (int) Math.round(TEXT_WIDTH * fraction);
        if (filled <= 0) return;
        g.setPaint(new GradientPaint(0, y, accent.brighter(), 0, y + 8, accent.darker()));
        g.fillRoundRect(TEXT_X, y, filled, 8, 8, 8);
    }

    private static void paintPictures(Graphics2D g, BingoBannerQueue.Card card, int top, long elapsed) {
        int size = PICTURE, count = card.pictures.size();
        for (int i = 0; i < Math.min(MAX_PICTURES, count); i++) {
            int x = TEXT_X + i * (size + 1), y = top;
            g.setColor(new Color(0x1c, 0x14, 0x26, 200));
            g.fillRoundRect(x, y, size - 1, size - 1, 6, 6);
            g.setColor(new Color(0x564462));
            g.drawRoundRect(x, y, size - 1, size - 1, 6, 6);
            if (i == MAX_PICTURES - 1 && count > MAX_PICTURES) {
                paintMore(g, card.pictures.get(i).icon, "+" + (count - i), x, y, elapsed);
                break;
            }
            var icon = card.pictures.get(i).icon;
            drawPicture(g, icon != null ? icon : eventPicture(card.about), x + 2, y + 2, size - 4, 1);
        }
    }

    /** The last box: the next picture shines through behind a large golden number. */
    private static void paintMore(Graphics2D g, Icon behind, String more, int x, int y, long elapsed) {
        int size = PICTURE - 1;
        if (behind != null) drawPicture(g, behind, x + 2, y + 2, size - 3, 1);
        g.setPaint(new GradientPaint(0, y, new Color(0x7a, 0x4f, 0xc8, 175), 0, y + size, new Color(0x2a, 0x16, 0x4a, 235)));
        g.fillRoundRect(x, y, size, size, 6, 6);
        g.setColor(fade(GOLD, 60 + (int) (45 * (1 - Math.cos(elapsed / 300.0)) / 2)));
        g.drawRoundRect(x - 1, y - 1, size + 2, size + 2, 8, 8);
        g.setColor(GOLD);
        g.drawRoundRect(x, y, size, size, 6, 6);
        var bold = FontManager.getRunescapeBoldFont();
        var font = bold.deriveFont(bold.getSize2D() * 2);
        if (g.getFontMetrics(font).stringWidth(more) > size - 2) font = bold;
        var ink = font.createGlyphVector(g.getFontRenderContext(), more).getVisualBounds();
        int left = (int) Math.round(x + (size + 1 - ink.getWidth()) / 2 - ink.getX());
        int baseline = (int) Math.round(y + (size + 1 - ink.getHeight()) / 2 - ink.getY());
        g.setFont(font);
        g.setColor(new Color(0x0a070e));
        g.drawString(more, left + 1, baseline + 1);
        g.setPaint(new GradientPaint(0, (float) (baseline + ink.getY()), PARCHMENT, 0, baseline, GOLD));
        g.drawString(more, left, baseline);
    }

    private static int badgeWidth(Graphics2D g, BingoBannerQueue.Badge badge) {
        return g.getFontMetrics(FontManager.getRunescapeSmallFont()).stringWidth(badge.text) + 24;
    }

    private static void paintBadge(Graphics2D graphics, BingoBannerQueue.Badge badge, Point at, long elapsed) {
        if (elapsed <= 0) return;
        var g = (Graphics2D) graphics.create();
        try {
            int width = badgeWidth(g, badge);
            if (elapsed < POP_MS) {
                double grow = pop(elapsed);
                g.translate(at.x + width / 2.0, at.y + BADGE / 2.0);
                g.scale(grow, grow);
                g.translate(-at.x - width / 2.0, -at.y - BADGE / 2.0);
            }
            var color = badge.kind == BingoBannerQueue.Badge.Kind.POINTS ? GOLD
                : badge.kind == BingoBannerQueue.Badge.Kind.FIRST_TEAM ? PURPLE
                : badge.kind == BingoBannerQueue.Badge.Kind.CHEAPER || badge.kind == BingoBannerQueue.Badge.Kind.MISSION ? MINT
                : badge.kind == BingoBannerQueue.Badge.Kind.TIME ? BLUE : RED;
            g.setColor(new Color(0x14, 0x0e, 0x1c, 220));
            g.fillRoundRect(at.x, at.y, width - 1, BADGE - 1, 10, 10);
            g.setPaint(new GradientPaint(0, at.y, fade(color, 95), 0, at.y + BADGE, fade(color, 20)));
            g.fillRoundRect(at.x, at.y, width - 1, BADGE - 1, 10, 10);
            g.setColor(fade(color, 210));
            g.drawRoundRect(at.x, at.y, width - 1, BADGE - 1, 10, 10);
            int x = at.x + 5, y = at.y + 4;
            g.setColor(color);
            if (badge.kind == BingoBannerQueue.Badge.Kind.POINTS) {
                // A coin.
                g.fillOval(x, y, 11, 11);
                g.setColor(color.darker());
                g.drawOval(x + 2, y + 2, 6, 6);
            } else if (badge.kind == BingoBannerQueue.Badge.Kind.FIRST_TEAM) {
                // A crown.
                g.fillPolygon(new int[]{x, x + 3, x + 5, x + 6, x + 8, x + 11, x + 10, x + 1},
                    new int[]{y + 2, y + 5, y, y, y + 5, y + 2, y + 10, y + 10}, 8);
            } else if (badge.kind == BingoBannerQueue.Badge.Kind.CHEAPER) {
                // An arrow down.
                g.fillRect(x + 4, y, 4, 6);
                g.fillPolygon(new int[]{x, x + 12, x + 6}, new int[]{y + 5, y + 5, y + 11}, 3);
            } else if (badge.kind == BingoBannerQueue.Badge.Kind.MISSION) {
                // A flag.
                g.fillRect(x + 1, y, 2, 12);
                g.fillPolygon(new int[]{x + 3, x + 12, x + 3}, new int[]{y, y + 4, y + 8}, 3);
            } else {
                // A clock.
                g.drawOval(x, y, 10, 10);
                g.drawLine(x + 5, y + 2, x + 5, y + 5);
                g.drawLine(x + 5, y + 5, x + 7, y + 6);
            }
            draw(g, badge.text, FontManager.getRunescapeSmallFont(), at.x + 19, at.y + 4, PARCHMENT);
        } finally {
            g.dispose();
        }
    }

    private static void draw(Graphics2D g, String value, Font font, int x, int y, Color color) {
        if (value.isEmpty()) return;
        g.setFont(font);
        int baseline = y + g.getFontMetrics().getAscent();
        g.setColor(new Color(0x0a070e));
        g.drawString(value, x + 1, baseline + 1);
        g.setColor(color);
        g.drawString(value, x, baseline);
    }

    /** A capture-only footer, deliberately outside the gameplay frame and notification queue. */
    static void paintEvidenceStrip(Graphics2D graphics, BingoBannerQueue.Card card, int width) {
        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(0x18121f));
            g.fillRect(0, 0, width, EVIDENCE_STRIP_HEIGHT);
            g.setColor(EVIDENCE);
            g.drawLine(0, 0, width - 1, 0);
            g.setColor(new Color(0x34283e));
            g.fillRoundRect(14, 14, 43, 43, 8, 8);
            drawIcon(g, card, 14, 43, 1);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            int available = width - 81;
            g.setFont(FontManager.getRunescapeSmallFont());
            line(g, "SOULREND BINGO | " + card.detail, 67, 6, available, EVIDENCE);
            g.setFont(FontManager.getRunescapeBoldFont());
            line(g, card.objective, 67, 21, available, PARCHMENT);
            g.setFont(FontManager.getRunescapeSmallFont());
            line(g, card.team, 67, 42, available, LAVENDER);
        } finally {
            g.dispose();
        }
    }

    /** The part of a picture that isn't empty: game sprites have uneven space around the item. */
    static Rectangle visible(Icon icon) {
        synchronized (VISIBLE) {
            return VISIBLE.computeIfAbsent(icon, picture -> {
                int width = picture.getIconWidth(), height = picture.getIconHeight();
                var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                var g = image.createGraphics();
                picture.paintIcon(null, g, 0, 0);
                g.dispose();
                int left = width, top = height, right = -1, bottom = -1;
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    if (image.getRGB(x, y) >>> 24 < 32) continue;
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                    top = Math.min(top, y);
                    bottom = y;
                }
                return right < 0 ? new Rectangle(width, height) : new Rectangle(left, top, right - left + 1, bottom - top + 1);
            });
        }
    }

    /** The picture in the middle of a square: as large as fits in whole pixels, so game sprites stay sharp. */
    private static void drawPicture(Graphics2D g, Icon icon, int x, int y, int size, double grow) {
        int width = icon.getIconWidth(), height = icon.getIconHeight();
        if (width <= 0 || height <= 0) return;
        var part = visible(icon);
        // Small items keep their size next to large ones.
        double most = Math.max(1, Math.rint(Math.min(size / (double) width, size / (double) height)));
        double scale = Math.min(most, Math.min(size / (double) part.width, size / (double) part.height));
        if (scale >= 1) scale = Math.floor(scale);
        double left = x + (size - part.width * scale * grow) / 2, top = y + (size - part.height * scale * grow) / 2;
        boolean sharp = scale >= 1 && grow == 1;
        scale *= grow;
        var image = (Graphics2D) g.create();
        try {
            image.setRenderingHint(RenderingHints.KEY_INTERPOLATION, sharp
                ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            image.translate(sharp ? Math.floor(left) : left, sharp ? Math.floor(top) : top);
            image.scale(scale, scale);
            icon.paintIcon(null, image, -part.x, -part.y);
        } finally {
            image.dispose();
        }
    }

    /** The website's picture of an event type, or the Soulrend mask. */
    static Icon eventPicture(EventType type) {
        return EVENT_PICTURES.computeIfAbsent(type == null ? "sidebar_icon.png" : "events/" + type.wire + ".png",
            file -> new ImageIcon(ImageUtil.loadImageResource(BingoCompletionCard.class, file)));
    }

    private static void drawIcon(Graphics2D g, BingoBannerQueue.Card card, int at, int size, double grow) {
        boolean own = card.icon != null && card.icon.getIconWidth() > 0 && card.icon.getIconHeight() > 0;
        if (own || !card.teamFinished()) {
            drawPicture(g, own ? card.icon : eventPicture(card.about), at + 1, at + 1, size - 1, grow);
            return;
        }
        // A trophy, drawn for a square of 43.
        var shape = (Graphics2D) g.create();
        try {
            double scale = size / 43.0 * grow, middle = at + size / 2.0;
            shape.translate(middle, middle);
            shape.scale(scale, scale);
            shape.translate(-35, -35);
            shape.setColor(GOLD);
            shape.fillRoundRect(25, 22, 20, 15, 4, 4);
            shape.drawRoundRect(19, 23, 10, 12, 6, 6);
            shape.drawRoundRect(41, 23, 10, 12, 6, 6);
            shape.fillRect(33, 36, 4, 9);
            shape.fillRoundRect(27, 45, 16, 4, 2, 2);
        } finally {
            shape.dispose();
        }
    }

    private static void line(Graphics2D g, String value, int x, int y, int width, Color color) {
        if (value == null || value.isBlank() || width <= 0) return;
        var font = g.getFont();
        try {
            g.setFont(Ui.fit(font, value));
            var metrics = g.getFontMetrics();
            var lines = BingoClogBannerOverlay.wrap(value, metrics, width, 1);
            if (lines.isEmpty()) return;
            g.setColor(color);
            g.drawString(lines.get(0), x, y + metrics.getAscent());
        } finally {
            g.setFont(font);
        }
    }
}

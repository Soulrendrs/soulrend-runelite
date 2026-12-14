package com.soulrend.overhaul.visual;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Per-identity memory cache. No HTTP, disk cache, or credentials. Decode off the EDT. */
public final class ArtworkCache implements AutoCloseable {
    public static final int MAX_INPUT_BYTES = 2 * 1024 * 1024;
    public static final int MAX_DIMENSION = 2048;
    public static final int OUTPUT_DIMENSION = 512;
    private final int entries;
    private final long byteLimit;
    private final Map<String, BufferedImage> images = new LinkedHashMap<>(16, .75f, true);
    private long bytes, generation;
    private boolean closed;

    public ArtworkCache(int entries, long byteLimit) {
        if (entries < 1 || entries > 64 || byteLimit < 4 || byteLimit > 16L * 1024 * 1024)
            throw new IllegalArgumentException("Invalid cache bounds");
        this.entries = entries;
        this.byteLimit = byteLimit;
    }

    public synchronized long generation() { return generation; }
    public synchronized BufferedImage get(String key) { return images.get(Objects.requireNonNull(key)); }
    public synchronized int size() { return images.size(); }
    public synchronized long bytes() { return bytes; }

    /** Caller supplies bytes from the approved scoped transport; null means failure. */
    public BufferedImage decodeAndPut(long scope, String key, byte[] input) {
        Objects.requireNonNull(key);
        if (javax.swing.SwingUtilities.isEventDispatchThread())
            throw new IllegalStateException("Artwork decoding must be off EDT");
        synchronized (this) {
            if (closed || scope != generation) return null;
        }
        BufferedImage image = decode(input);
        if (image == null) return null;
        synchronized (this) {
            if (closed || scope != generation) return null;
            long cost = cost(image);
            if (cost > byteLimit) return image;
            BufferedImage old = images.remove(key);
            if (old != null) bytes -= cost(old);
            images.put(key, image);
            bytes += cost;
            Iterator<BufferedImage> it = images.values().iterator();
            while (images.size() > entries || bytes > byteLimit) {
                bytes -= cost(it.next());
                it.remove();
            }
            return image;
        }
    }
    private static long cost(BufferedImage image) { return 4L * image.getWidth() * image.getHeight(); }

    private static BufferedImage decode(byte[] input) {
        if (input == null || input.length == 0 || input.length > MAX_INPUT_BYTES) return null;
        try (MemoryCacheImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(input))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"png".equalsIgnoreCase(format) && !"jpeg".equalsIgnoreCase(format)) return null;
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || w > MAX_DIMENSION || h > MAX_DIMENSION) return null;
                double ratio = Math.min(1, OUTPUT_DIMENSION / (double) Math.max(w, h));
                BufferedImage decoded = reader.read(0);
                BufferedImage result = new BufferedImage(Math.max(1, (int) (w * ratio)),
                    Math.max(1, (int) (h * ratio)), BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = result.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(decoded, 0, 0, result.getWidth(), result.getHeight(), null);
                } finally { g.dispose(); decoded.flush(); }
                return result;
            } finally { reader.dispose(); }
        } catch (IOException | RuntimeException e) { return null; }
    }

    public synchronized void clear() {
        generation++;
        images.clear();
        bytes = 0;
    }
    @Override public synchronized void close() { closed = true; clear(); }
}

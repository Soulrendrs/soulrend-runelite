package com.soulrend;

import java.awt.image.BufferedImage;
import com.soulrend.PendingSubmissionStore.PendingSubmission;

/** Explicitly unconfirmed metadata on a copy of the captured gameplay frame. */
final class EvidenceCaptureCard {
    private EvidenceCaptureCard() {}

    static BingoBannerQueue.Card forProof(PendingSubmission proof) {
        String kind;
        switch (proof.evidenceKind) {
            case "npc_kill": kind = "NPC kill"; break;
            case "drop": kind = "Item drop"; break;
            case "gain": kind = "Skilling gain"; break;
            case "ca": kind = "Combat achievement"; break;
            case "combat_clear": kind = "Combat clear"; break;
            case "item_pool": case "loot_value": kind = "Loot batch"; break;
            default: kind = "Objective evidence";
        }
        return new BingoBannerQueue.Card(proof.eventId + ":" + proof.tileId,
            (proof.evidenceName == null || proof.evidenceName.isBlank()
                ? kind + " #" + proof.evidenceId : proof.evidenceName.strip()) + " (+" + proof.amount + ")",
            proof.objectiveName == null || proof.objectiveName.isBlank() ? "Bingo objective" : proof.objectiveName.strip(), proof.inferredDuplicate ? "Inferred — staff review required" : "Awaiting server confirmation", false,
            () -> {}, "drop".equals(proof.evidenceKind) || "gain".equals(proof.evidenceKind)
                ? proof.evidenceId : 0, proof.evidenceIconPath, null, true);
    }

    /** Snapshot a loaded local item sprite before handing it to the evidence worker.
     * RuneLite may return a transparent placeholder while the sprite is loading. */
    static javax.swing.Icon snapshotItemIcon(BufferedImage sprite) {
        if (sprite == null) return null;
        int w = sprite.getWidth(), h = sprite.getHeight();
        int[] pixels = sprite.getRGB(0, 0, w, h, null, 0, w);
        boolean visible = false;
        for (int pixel : pixels) {
            if ((pixel >>> 24) != 0) { visible = true; break; }
        }
        if (!visible) return null;
        var copy = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        copy.setRGB(0, 0, w, h, pixels, 0, w);
        return new javax.swing.ImageIcon(copy);
    }

    static BufferedImage annotate(BufferedImage frame, BingoBannerQueue.Card card, PendingSubmission proof) {
        return stamp(annotate(frame, card), proof.timestamp, proof.verificationCodeword, proof.eventId);
    }

    static String verificationText(long timestamp, String codeword, int eventId) {
        String utc = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'", java.util.Locale.ROOT)
            .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(timestamp));
        String word = codeword == null ? "" : codeword.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip();
        if (word.length() > 80) word = word.substring(0, 80);
        return "Event #" + eventId + "  |  " + utc + (word.isEmpty() ? "" : "  |  Codeword: " + word);
    }

    static BufferedImage stamp(BufferedImage frame, long timestamp, String codeword, int eventId) {
        // Always append below the already-redacted image, never cover chat or
        // notifications. Wrap long codewords at actual font measurements.
        String text = verificationText(timestamp, codeword, eventId);
        int width = frame.getWidth();
        int fontSize = Math.max(10, Math.min(24, width / 60));
        java.awt.Font font = new java.awt.Font("SansSerif", java.awt.Font.BOLD, fontSize);
        var metricsGraphics = frame.createGraphics();
        java.util.List<String> lines = new java.util.ArrayList<>();
        int lineHeight;
        try {
            var metrics = metricsGraphics.getFontMetrics(font);
            lineHeight = metrics.getHeight();
            int start = 0;
            while (start < text.length()) {
                int end = start + 1;
                while (end < text.length() && metrics.stringWidth(text.substring(start, end + 1)) <= Math.max(1, width - 12)) end++;
                lines.add(text.substring(start, end));
                start = end;
            }
        } finally { metricsGraphics.dispose(); }
        int height = lines.size() * lineHeight + 8;
        var copy = new BufferedImage(width, frame.getHeight() + height, BufferedImage.TYPE_INT_RGB);
        var g = copy.createGraphics();
        try {
            g.drawImage(frame, 0, 0, null);
            g.setColor(new java.awt.Color(0x18121f));
            g.fillRect(0, frame.getHeight(), width, height);
            g.setFont(font);
            g.setColor(new java.awt.Color(0xf0dfb5));
            int baseline = frame.getHeight() + 4 + g.getFontMetrics().getAscent();
            for (String line : lines) {
                g.drawString(line, 6, baseline);
                baseline += lineHeight;
            }
        } finally { g.dispose(); }
        return copy;
    }

    static BufferedImage annotate(BufferedImage frame, BingoBannerQueue.Card card) {
        // Keep the entire already-redacted gameplay frame, including any native
        // notifications. The proof metadata is painted only in an appended strip.
        double scale = Math.min(2.0, frame.getWidth() / 765.0);
        int height = (int) Math.ceil(BingoCompletionCard.EVIDENCE_STRIP_HEIGHT * scale);
        var copy = new BufferedImage(frame.getWidth(), frame.getHeight() + height, BufferedImage.TYPE_INT_RGB);
        var g = copy.createGraphics();
        try {
            g.drawImage(frame, 0, 0, null);
            g.clipRect(0, frame.getHeight(), frame.getWidth(), height);
            g.setColor(new java.awt.Color(0x18121f));
            g.fillRect(0, frame.getHeight(), frame.getWidth(), height);
            g.translate(0, frame.getHeight());
            g.scale(scale, scale);
            BingoCompletionCard.paintEvidenceStrip(g, card, (int) Math.ceil(frame.getWidth() / scale));
        } finally {
            g.dispose();
        }
        return copy;
    }
}

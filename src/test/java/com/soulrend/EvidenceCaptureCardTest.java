package com.soulrend;

import java.awt.image.BufferedImage;
import org.junit.Test;
import static org.junit.Assert.*;

public class EvidenceCaptureCardTest {
    @Test public void allEvidenceKindsRemainUnconfirmed() {
        for (String kind : new String[]{"npc_kill", "drop", "gain", "ca"}) {
            var proof = new PendingSubmissionStore.PendingSubmission();
            proof.evidenceKind = kind;
            proof.evidenceId = 42;
            proof.eventId = 1;
            proof.tileId = 2;
            proof.amount = 1;
            var card = EvidenceCaptureCard.forProof(proof);
            assertTrue(card.evidence);
            assertFalse(card.completed);
            assertEquals("1:2", card.key);
            assertEquals("Awaiting server confirmation", card.detail);
            assertTrue(card.objective.contains("#42"));
        }
    }

    @Test public void namedNpcEvidenceShowsNameRatherThanId() {
        var proof = new PendingSubmissionStore.PendingSubmission();
        proof.evidenceKind = "npc_kill";
        proof.evidenceId = 2790;
        proof.evidenceName = "Cow (level 2)";
        proof.objectiveName = "Final bonus objective";
        proof.evidenceIconPath = "/runescape-assets/npc-icon/2790/";
        proof.amount = 1;
        var card = EvidenceCaptureCard.forProof(proof);
        assertEquals("Cow (level 2) (+1)", card.objective);
        assertEquals("Final bonus objective", card.team);
        assertEquals("/runescape-assets/npc-icon/2790/", card.iconPath);
        assertFalse(card.completed);
        assertEquals(2790, proof.evidenceId);
    }

    @Test public void annotationDoesNotCoverOrMutateAnyGameplayPixels() {
        for (int width : new int[]{320, 640, 765, 1920, 3840}) {
            var frame = new BufferedImage(width, 120, BufferedImage.TYPE_INT_RGB);
            var g = frame.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, width, frame.getHeight());
            g.setColor(java.awt.Color.BLUE);
            g.fillRect(width / 3, 0, width / 3, 60); // existing native notification
            g.setColor(java.awt.Color.BLACK);
            g.fillRect(0, 70, 120, 25); // already-redacted private message
            g.dispose();
            var proof = new PendingSubmissionStore.PendingSubmission();
            proof.evidenceKind = "npc_kill";
            var copy = EvidenceCaptureCard.annotate(frame, EvidenceCaptureCard.forProof(proof));
            assertNotSame(frame, copy);
            assertEquals(frame.getWidth(), copy.getWidth());
            assertTrue(copy.getHeight() > frame.getHeight());
            assertTrue(copy.getHeight() <= frame.getHeight() + 128);
            assertArrayEquals(frame.getRGB(0, 0, width, frame.getHeight(), null, 0, width),
                copy.getRGB(0, 0, width, frame.getHeight(), null, 0, width));
            assertNotEquals(frame.getRGB(width - 1, 119), copy.getRGB(width - 1, copy.getHeight() - 1));
        }
    }

    @Test public void oldRuleWithoutDisplayMetadataUsesGenericLabel() {
        var proof = new PendingSubmissionStore.PendingSubmission();
        proof.evidenceKind = "npc_kill";
        proof.tileId = 343;
        assertEquals("Bingo objective", EvidenceCaptureCard.forProof(proof).team);
    }

    @Test public void cachedPortraitPaintsIntoCopyOnly() {
        var frame = new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB);
        var proof = new PendingSubmissionStore.PendingSubmission();
        proof.evidenceKind = "npc_kill";
        var card = EvidenceCaptureCard.forProof(proof);
        var portrait = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        var graphics = portrait.createGraphics();
        graphics.setColor(java.awt.Color.RED);
        graphics.fillRect(0, 0, 32, 32);
        graphics.dispose();
        card.icon = new javax.swing.ImageIcon(portrait);
        var copy = EvidenceCaptureCard.annotate(frame, card);
        assertEquals(0xff000000, frame.getRGB(226, 28));
        assertEquals(frame.getRGB(226, 28), copy.getRGB(226, 28));
        boolean portraitInStrip = false;
        for (int y = frame.getHeight(); y < copy.getHeight(); y++) {
            for (int x = 0; x < 60; x++) {
                if (copy.getRGB(x, y) == 0xffff0000) portraitInStrip = true;
            }
        }
        assertTrue(portraitInStrip);
    }

    @Test public void localItemSpriteIsCopiedAndBlankPlaceholdersFallBack() {
        var sprite = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB);
        assertNull(EvidenceCaptureCard.snapshotItemIcon(null));
        assertNull(EvidenceCaptureCard.snapshotItemIcon(sprite));
        sprite.setRGB(12, 12, 0xffffffff);
        var icon = (javax.swing.ImageIcon) EvidenceCaptureCard.snapshotItemIcon(sprite);
        assertNotNull(icon);
        sprite.setRGB(12, 12, 0);
        assertEquals(0xffffffff, ((BufferedImage) icon.getImage()).getRGB(12, 12));
        assertEquals(0, ((BufferedImage) icon.getImage()).getRGB(0, 0));
    }

    @Test public void confirmedPopupImmediatelyReplacesVisibleEvidenceCard() {
        var queue = new BingoBannerQueue();
        var proof = new PendingSubmissionStore.PendingSubmission();
        proof.evidenceKind = "npc_kill";
        var evidence = EvidenceCaptureCard.forProof(proof);
        assertTrue(queue.offer(evidence));
        assertSame(evidence, queue.current(100));
        var complete = new BingoBannerQueue.Card(evidence.key, "Goblin", null, "Confirmed",
            true, () -> {}, 0, null, null);
        assertTrue(queue.offer(complete));
        assertSame(complete, queue.current(200));
    }
}

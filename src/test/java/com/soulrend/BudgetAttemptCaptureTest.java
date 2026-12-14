package com.soulrend;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class BudgetAttemptCaptureTest {
    @Test
    public void combinesBothContainersAndDoesNotMutatePastSamples() {
        BudgetAttemptCapture capture = new BudgetAttemptCapture();
        Map<Integer, Integer> inventory = new HashMap<>(Map.of(1, 5, 2, 1));
        BudgetAttemptCapture.Sample initial = capture.sample(10, inventory, Map.of(1, 2));
        inventory.clear();
        BudgetAttemptCapture.Sample switched = capture.sample(11, Map.of(1, 7), Map.of(2, 1));
        assertEquals(0, initial.sequence);
        assertEquals(1, switched.sequence);
        assertEquals(Map.of(1, 7, 2, 1), initial.holdings);
        assertEquals(initial.holdings, switched.holdings);
        capture.finish();
    }

    @Test
    public void gapsAndDuplicatesInvalidate() {
        for (int tick : new int[]{10, 12}) {
            BudgetAttemptCapture capture = new BudgetAttemptCapture();
            capture.sample(10, Map.of(), Map.of());
            try {
                capture.sample(tick, Map.of(), Map.of());
                fail("Expected continuity rejection");
            } catch (IllegalArgumentException expected) {
                assertTrue(capture.isInvalid());
            }
        }
    }

    @Test
    public void absentContainerIsNotEmptyEquipment() {
        BudgetAttemptCapture capture = new BudgetAttemptCapture();
        try {
            capture.sample(10, null, Map.of());
            fail("Expected missing container rejection");
        } catch (IllegalArgumentException expected) {
            assertTrue(capture.isInvalid());
        }
    }

    @Test
    public void invalidationPreventsFinish() {
        BudgetAttemptCapture capture = new BudgetAttemptCapture();
        capture.sample(10, Map.of(), Map.of());
        capture.invalidate();
        try {
            capture.finish();
            fail("Expected invalid attempt rejection");
        } catch (IllegalStateException expected) {
            assertTrue(capture.isInvalid());
        }
    }
}

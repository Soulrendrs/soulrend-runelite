package com.soulrend;

import com.google.gson.JsonObject;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class BudgetValueTest {
    private BudgetValue calculator() {
        JsonObject payload = new JsonObject(), prices = new JsonObject();
        prices.addProperty("1", 50);
        prices.addProperty("2", 5);
        payload.add("prices", prices);
        return new BudgetValue(payload);
    }

    @Test public void movingAndEatingNeverReduceOrDoubleCharge() {
        BudgetValue value = calculator();
        value.update(Map.of(1,1,2,4), Map.of(1,1), true, id -> null);
        assertEquals(50,value.equipment);
        assertEquals(20,value.inventory);
        value.update(Map.of(1,1,2,2), Map.of(), true, id -> null);
        assertEquals(70,value.total);
        value.update(Map.of(1,1,2,3), Map.of(), true, id -> null);
        assertEquals(5,value.added);
        assertEquals(75,value.total);
        assertEquals(-1,value.leader);
    }

    @Test public void preparationRecalculatesAndRejectsUnknownPrices() {
        BudgetValue value = calculator();
        value.update(Map.of(9,1),Map.of(),false, id -> null);
        assertTrue(value.unknown);
        value.update(Map.of(2,2),Map.of(),false, id -> null);
        assertFalse(value.unknown);
        assertEquals(10,value.total);
    }

    @Test public void snapshotRetainsWornSubset() {
        var sample = new BudgetAttemptCapture().sample(1,Map.of(1,3),Map.of(1,2));
        assertEquals(Map.of(1,5),sample.holdings);
        assertEquals(Map.of(1,2),sample.worn);
    }

    /** The same cases as the website's own tests (tests_lower_the_better_pilot.py), so both always agree. */
    private static final Map<Integer, String> POTIONS = Map.of(1000, "Prayer potion(4)", 1001, "Prayer potion(3)",
        1002, "Prayer potion(2)", 1003, "Prayer potion(1)", 229, "Vial");

    @SafeVarargs private static BudgetValue cost(Map<Integer, Integer>... holdings) {
        JsonObject payload = new JsonObject(), prices = new JsonObject();
        prices.addProperty("1000", 20);
        prices.addProperty("1001", 10);
        payload.add("prices", prices);
        BudgetValue value = new BudgetValue(payload);
        for (var items : holdings) value.update(items, Map.of(), true, POTIONS::get);
        return value;
    }

    @Test public void drinkingIsFreeDownToTheEmptyVial() {
        var value = cost(Map.of(1000, 2), Map.of(1000, 1, 1001, 1), Map.of(1000, 1, 1002, 1),
            Map.of(1000, 1, 1003, 1), Map.of(1000, 1, 229, 1), Map.of(1000, 1, 229, 1));
        assertFalse(value.unknown);
        assertEquals(40, value.total);
        assertEquals(0, value.added);
    }

    @Test public void pickingUpAnotherPotionStillCosts() {
        assertEquals(30, cost(Map.of(1000, 1), Map.of(1001, 1), Map.of(1001, 2)).total);
    }

    @Test public void unpricedItemsAreOnlyFreeWhenADoseWasUsed() {
        assertTrue(cost(Map.of(1002, 1)).unknown);
        assertTrue(cost(Map.of(1000, 1), Map.of(1000, 1, 229, 1)).unknown);
    }
}

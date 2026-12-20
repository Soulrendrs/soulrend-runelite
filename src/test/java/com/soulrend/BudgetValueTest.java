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
        value.update(Map.of(1,1,2,4), Map.of(1,1), true);
        assertEquals(50,value.equipment);
        assertEquals(20,value.inventory);
        value.update(Map.of(1,1,2,2), Map.of(), true);
        assertEquals(70,value.total);
        value.update(Map.of(1,1,2,3), Map.of(), true);
        assertEquals(5,value.added);
        assertEquals(75,value.total);
        assertEquals(-1,value.leader);
    }

    @Test public void preparationRecalculatesAndRejectsUnknownPrices() {
        BudgetValue value = calculator();
        value.update(Map.of(9,1),Map.of(),false);
        assertTrue(value.unknown);
        value.update(Map.of(2,2),Map.of(),false);
        assertFalse(value.unknown);
        assertEquals(10,value.total);
    }

    @Test public void snapshotRetainsWornSubset() {
        var sample = new BudgetAttemptCapture().sample(1,Map.of(1,3),Map.of(1,2));
        assertEquals(Map.of(1,5),sample.holdings);
        assertEquals(Map.of(1,2),sample.worn);
    }
}

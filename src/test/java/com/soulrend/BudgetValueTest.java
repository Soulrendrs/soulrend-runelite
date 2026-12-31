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
        return new BudgetValue(new BudgetValue.Prices(payload), id -> false);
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
    }

    @Test public void preparationRecalculatesAndRejectsUnknownPrices() {
        BudgetValue value = calculator();
        value.update(Map.of(9,1),Map.of(),false, id -> null);
        assertEquals(9, value.refused);
        value.update(Map.of(2,2),Map.of(),false, id -> null);
        assertEquals(0, value.refused);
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
        BudgetValue value = new BudgetValue(new BudgetValue.Prices(payload), id -> false);
        for (var items : holdings) value.update(items, Map.of(), true, POTIONS::get);
        return value;
    }

    @Test public void drinkingIsFreeDownToTheEmptyVial() {
        var value = cost(Map.of(1000, 2), Map.of(1000, 1, 1001, 1), Map.of(1000, 1, 1002, 1),
            Map.of(1000, 1, 1003, 1), Map.of(1000, 1, 229, 1), Map.of(1000, 1, 229, 1));
        assertEquals(0, value.refused);
        assertEquals(40, value.total);
        assertEquals(0, value.added);
    }

    @Test public void pickingUpAnotherPotionStillCosts() {
        assertEquals(30, cost(Map.of(1000, 1), Map.of(1001, 1), Map.of(1001, 2)).total);
    }

    @Test public void ownThingsFromTheGroundAreNotPaidTwice() {
        var prices = new BudgetValue.Prices(new com.google.gson.Gson().fromJson("{\"allowlist\":false,\"prices\":{\"1000\":20,\"1001\":10}}", JsonObject.class));
        // Each: the expected cost, then per tick what is held and what of it came back.
        Object[][] cases = {
            {30L, Map.of(5, 1, 1001, 3), Map.of(), Map.of(1001, 1), Map.of(), Map.of(1001, 3), Map.of(1001, 2)},
            {50L, Map.of(1001, 3), Map.of(), Map.of(1001, 1), Map.of(), Map.of(1001, 3), Map.of()},
            {40L, Map.of(1001, 1), Map.of(), Map.of(1001, 4), Map.of(1001, 3)},
            {20L, Map.of(1000, 1), Map.of(), Map.of(1001, 1), Map.of(), Map.of(), Map.of(), Map.of(1001, 1), Map.of(1001, 1)}};
        for (Object[] row : cases) {
            var value = new BudgetValue(prices, id -> false);
            for (int i = 1; i < row.length; i += 2) value.update(items(row[i]), Map.of(), items(row[i + 1]), true, POTIONS::get);
            assertEquals(row[0], value.total);
        }
    }

    @Test public void usingSomethingUpNeverBuysWhatIsLeftOfIt() {
        var prices = new BudgetValue.Prices(new com.google.gson.Gson().fromJson("{\"allowlist\":false,"
            + "\"prices\":{\"8901\":900,\"8921\":800,\"1993\":5,\"1935\":2,\"385\":80,\"1002\":7,\"1000\":20,\"229\":1},"
            + "\"parts\":{\"8903\":[[8921,1]]},\"leftovers\":{\"8901\":[8921]},\"empties\":[1935]}", JsonObject.class));
        // The expected cost, what is held before and after.
        Object[][] cases = {
            {900L, Map.of(8901, 1), Map.of(8903, 1)}, // The first hit with a full black mask.
            {1700L, Map.of(8901, 1), Map.of(8901, 1, 8921, 1)},
            {15L, Map.of(1993, 3), Map.of(1993, 2, 1935, 1)}, // Wine leaves a jug.
            {7L, Map.of(1993, 1), Map.of(1935, 2)},
            {82L, Map.of(385, 1), Map.of(385, 1, 1935, 1)},
            {14L, Map.of(1002, 2), Map.of(1000, 1, 229, 1)}}; // Two half potions poured together.
        for (Object[] row : cases) {
            var value = new BudgetValue(prices, id -> false);
            value.update(items(row[1]), Map.of(), true, POTIONS::get);
            value.update(items(row[2]), Map.of(), true, POTIONS::get);
            assertEquals(row[1] + " to " + row[2], row[0], value.total);
        }
    }

    @SuppressWarnings("unchecked") private static Map<Integer, Integer> items(Object map) { return (Map<Integer, Integer>) map; }

    @Test public void unpricedItemsAreOnlyFreeWhenADoseWasUsed() {
        assertEquals(1002, cost(Map.of(1002, 1)).refused);
        assertEquals(229, cost(Map.of(1000, 1), Map.of(1000, 1, 229, 1)).refused);
    }

    @Test public void untradeablesAreRefusedWhenTheEventDoesNotAllowThem() {
        String prices = "{\"allowlist\":false,\"prices\":{\"1\":50},\"alch\":{\"5\":60},\"parts\":{\"3\":[[1,1]],\"6\":[[5,1],[1,1]]}";
        for (boolean banned : new boolean[]{true, false}) {
            var event = new BudgetValue.Prices(new com.google.gson.Gson().fromJson(prices + (banned ? ",\"untradeables\":[5]}" : "}"), JsonObject.class));
            // 3 is a charged version of 1; 6 is an ornamented 5. 99 is something nobody has heard of.
            for (int[] row : new int[][]{{1, 0}, {3, 0}, {99, 0}, {5, 5}, {6, 5}}) {
                var value = new BudgetValue(event, id -> true); // Also on a free-to-play world.
                value.update(Map.of(1, 1), Map.of(), true, id -> null);
                value.update(Map.of(1, 2, row[0] == 1 ? 3 : row[0], 1), Map.of(), true, id -> null);
                assertEquals(banned ? row[1] : 0, value.refused);
                assertEquals(banned && row[1] > 0, value.untradeable);
            }
        }
    }

    /** Without a staff list every item has a cost: its price, its parts, its high alchemy value, or nothing. */
    @Test public void everyItemHasACost() {
        var prices = new BudgetValue.Prices(new com.google.gson.Gson().fromJson("{\"allowlist\":false,\"prices\":{\"1\":50,\"2\":5,\"7\":900},"
            + "\"parts\":{\"3\":[[1,1],[2,1]],\"4\":[[2,1000]]},\"alch\":{\"5\":60,\"6\":0}}", JsonObject.class));
        for (long[] row : new long[][]{{1, 50}, {3, 55}, {4, 5000}, {5, 60}, {6, 0}, {99, 0}}) {
            var value = new BudgetValue(prices, id -> false);
            value.update(Map.of((int) row[0], 1), Map.of((int) row[0], 1), true, id -> null);
            assertEquals("item " + row[0], row[1], value.total);
            assertEquals(row[1], value.equipment);
            assertEquals(0, value.refused);
        }
        var free = new BudgetValue(prices, id -> id == 7);
        free.update(Map.of(7, 1, 1, 1), Map.of(), true, id -> null);
        assertEquals("members items cost nothing on a free world", 50, free.total);
        // Taking an ornament kit off, or putting one on, is not a new item.
        var kit = new BudgetValue(prices, id -> false);
        kit.update(Map.of(3, 1), Map.of(), true, id -> null);
        kit.update(Map.of(1, 1, 2, 1), Map.of(), true, id -> null);
        assertEquals(55, kit.total);
        assertEquals(50, kit.charged.get(1)[1]);
    }
}

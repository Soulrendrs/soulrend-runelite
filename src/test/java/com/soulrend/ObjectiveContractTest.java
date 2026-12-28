package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class ObjectiveContractTest {
    @Test
    public void multiNpcRulesKeepTargetIdentitiesAndExactObservedNames() {
        var rule = new Gson().fromJson("{\"kind\":\"npc_kill\",\"strategy\":\"sets\",\"scope\":\"team\",\"quantity\":1,\"npc_id\":3014,\"npc_ids\":[3014,3106,99999],\"npc_targets\":["
            + "{\"npc_id\":3014,\"npc_ids\":[3014,3106],\"npc_name\":\"Goblin\",\"quantity\":2},"
            + "{\"npc_id\":99999,\"npc_ids\":[99999],\"npc_name\":\"Man\",\"quantity\":3}]}", ObjectiveRule.class);
        assertTrue(rule.matchesNpc(3106));
        assertTrue(rule.matchesNpc(99999));
        assertFalse(rule.matchesNpc(3107));
        assertEquals("Goblin", rule.npcNameFor(3106));
        assertEquals("Man", rule.npcNameFor(99999));
        assertEquals("/runescape-assets/npc-icon/99999/", rule.npcArtworkFor(99999));
        rule.npc_targets[1].npc_ids = new int[] {3014, 99999};
        assertFalse(rule.matchesNpc(99999));
        rule.npc_targets[1].npc_ids = new int[] {99999};
        rule.npc_ids = new int[] {3014, 3106, 99999, 12345};
        assertFalse(rule.matchesNpc(3014));
    }

    @Test
    public void sharedContractVectors() throws Exception {
        var gson = new Gson();
        try (var stream = getClass().getResourceAsStream("/runelite_objective_contract_v1.json")) {
            assertNotNull(stream);
            var cases = gson.fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), JsonArray.class);
            for (var entry : cases) {
                var c = entry.getAsJsonObject();
                // Exercise the existing Gson wire subtype, including inherited fields.
                var rule = gson.fromJson(c.get("rule"), AutomaticEvidence.Rule.class);
                int id = c.get("id").getAsInt();
                int quantity = c.get("quantity").getAsInt();
                String source = c.get("source").getAsString();
                boolean accepted;
                switch (c.get("kind").getAsString()) {
                    case "drop":
                        accepted = rule.matchesDrop(Map.of(id, quantity), source);
                        break;
                    case "gain":
                        accepted = rule.matchesGain(source, Map.of(id, quantity));
                        break;
                    case "npc_kill":
                        accepted = quantity == 1 && source.isEmpty() && rule.matchesNpc(id);
                        break;
                    case "ca":
                        accepted = rule.task_id != null && id == rule.task_id
                            && rule.matchesTask(c.get("task").getAsString(), c.get("repeat").getAsBoolean());
                        break;
                    default:
                        accepted = false;
                }
                assertEquals(c.get("label").getAsString(), c.get("accepted").getAsBoolean(), accepted);
            }
        }
    }
}

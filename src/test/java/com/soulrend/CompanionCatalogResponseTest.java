package com.soulrend;

import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompanionCatalogResponseTest {
    private static String row(String type, String id) {
        String budget = "lower_the_better".equals(type)
            ? ",\"runelite_required\":true,\"challenge_minutes\":120,\"max_attempts\":3" : "";
        String ranking = "lower_the_better".equals(type) ? ",\"ranking_enabled\":false" : "";
        return "{\"type\":\""+type+"\",\"id\":"+id+",\"name\":\"Example\","
            +"\"description\":\"Details\",\"phase\":\"upcoming\",\"registration\":\"accepted\","
            +"\"eligibility\":\"eligible\","
            +"\"requirements\":{\"buy_in_amount\":\"8M\",\"allow_outside_clan\":false"+budget+"},"
            +"\"start_at_epoch\":1797638400,\"end_at_epoch\":1797811200,"
            +"\"capabilities\":[\"view_details\",\"record_attempt\",\"submit_evidence\"]"+ranking+"}";
    }
    private static String catalog(String state, String rows) {
        return "{\"companion_schema\":1,\"companion_state\":\""+state+"\",\"companion_truncated\":false,"
            +"\"username\":\"fixture\",\"companion_activity\":[],\"companion_events\":["+rows+"]}";
    }
    @Test public void typedIdentityAndAllowedActions() {
        var result = CompanionCatalogResponse.parse(200, catalog("available",
            row("classic_bingo","7")+","+row("lower_the_better","7")));
        assertEquals(CompanionCatalogResponse.State.READY,result.state);
        assertEquals(2,result.events.size());
        var classic=result.events.get(0);
        var budget=result.events.get(1);
        assertNotEquals(classic.key(),budget.key());
        assertFalse(budget.allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        assertFalse(classic.allows(EventDescriptor.Capability.SUBMIT_EVIDENCE));
        assertTrue(budget.allows(EventDescriptor.Capability.VIEW_DETAILS));
    }
    @Test public void competitionDetailsRespectRevealAndRankingGate() {
        String budget = row("lower_the_better","7");
        var hidden = CompanionCatalogResponse.parse(200, catalog("available",budget));
        var detail = hidden.budgets.get(new EventKey(EventKey.LOWER_THE_BETTER,7));
        assertNull(detail.boss);
        assertEquals(120,detail.challengeMinutes);
        assertEquals(Long.valueOf(3),detail.maxAttempts);
        assertTrue(detail.attempts.isEmpty());
        String revealed = budget.replace("\"challenge_minutes\":120", "\"boss_key\":\"sarachnis\",\"challenge_minutes\":120");
        revealed = revealed.substring(0,revealed.length()-1)
            +",\"progress\":{\"attempts_used\":1,\"max_attempts\":3,\"deadline_at_epoch\":1797700000,"
            +"\"recent_attempts\":[{\"number\":1,\"status\":\"sealed\",\"verification\":\"pending\","
            +"\"started_at_epoch\":1797638400,\"ended_at_epoch\":1797638500}]}}";
        var parsed = CompanionCatalogResponse.parse(200,catalog("available",revealed));
        assertEquals(CompanionCatalogResponse.State.READY,parsed.state);
        detail = parsed.budgets.get(new EventKey(EventKey.LOWER_THE_BETTER,7));
        assertEquals("sarachnis",detail.boss);
        assertEquals(1,detail.attempts.size());
        assertEquals("pending",detail.attempts.get(0).verification);
        assertEquals("an older website only sends the newest",1,detail.best.size());
        String ranked = revealed.replace("\"attempts_used\":1,\"max_attempts\":3,","\"attempts_used\":2,\"max_attempts\":3,\"best_attempts\":["
            +"{\"number\":2,\"status\":\"sealed\",\"verification\":\"verified\",\"started_at_epoch\":1797638400,\"scored_gp\":5},"
            +"{\"number\":1,\"status\":\"sealed\",\"verification\":\"pending\",\"started_at_epoch\":1797638400,\"scored_gp\":9}],");
        detail = CompanionCatalogResponse.parse(200,catalog("available",ranked)).budgets.get(new EventKey(EventKey.LOWER_THE_BETTER,7));
        assertEquals(1,detail.attempts.size());
        assertEquals(2,detail.best.get(0).number);
        assertEquals(1,detail.best.get(1).number);
        assertFalse(parsed.events.get(0).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        assertEquals(CompanionCatalogResponse.State.MALFORMED,CompanionCatalogResponse.parse(200,
            catalog("available",revealed.replace("\"ranking_enabled\":false","\"ranking_enabled\":true"))).state);
        var denied=CompanionCatalogResponse.parse(200,catalog("available",
            revealed.replace("\"eligibility\":\"eligible\"","\"eligibility\":\"ineligible\"")));
        assertTrue(denied.budgets.get(new EventKey(EventKey.LOWER_THE_BETTER,7)).attempts.isEmpty());
    }

    @Test public void gameplayDiagnosticsNeverGrantRecording() {
        String budget = row("lower_the_better","7");
        EventKey key = new EventKey(EventKey.LOWER_THE_BETTER, 7);
        var legacy = CompanionCatalogResponse.parse(200, catalog("available", budget));
        assertEquals(CompanionCatalogResponse.GameplayState.UNKNOWN, legacy.budgets.get(key).gameplay);
        for (String wire : new String[]{"awaiting_kickoff", "kickoff_delayed", "registration_pending",
                "roster_missing", "capture_disabled", "recording_ready", "attempts_finished",
                "participation_suspended", "event_ended", "future_state"}) {
            String withState = budget.replace("\"challenge_minutes\":120", "\"gameplay_state\":\"" + wire + "\",\"challenge_minutes\":120");
            var parsed = CompanionCatalogResponse.parse(200, catalog("available", withState));
            assertEquals(CompanionCatalogResponse.State.READY, parsed.state);
            var expected = "future_state".equals(wire) ? CompanionCatalogResponse.GameplayState.UNKNOWN
                : CompanionCatalogResponse.GameplayState.valueOf(wire.toUpperCase(java.util.Locale.ROOT));
            assertEquals(expected, parsed.budgets.get(key).gameplay);
            assertFalse(parsed.events.get(0).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        }
    }

    @Test public void optionalMalformedGameplayStatusDoesNotBreakClassicCatalog() {
        String budget = row("lower_the_better","7");
        EventKey key = new EventKey(EventKey.LOWER_THE_BETTER, 7);
        for (String invalid : new String[]{"123", "true", "[]", "{}", "null", "\"" + "x".repeat(41) + "\""}) {
            String withState = budget.replace("\"challenge_minutes\":120",
                "\"gameplay_state\":" + invalid + ",\"challenge_minutes\":120");
            var parsed = CompanionCatalogResponse.parse(200, catalog("available",
                row("classic_bingo","7") + "," + withState));
            assertEquals(CompanionCatalogResponse.State.READY, parsed.state);
            assertEquals(2, parsed.events.size());
            assertEquals(CompanionCatalogResponse.GameplayState.UNKNOWN, parsed.budgets.get(key).gameplay);
            assertFalse(parsed.events.get(1).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        }
    }

    @Test public void competitionAttemptHistoryRequiresCurrentDetailGrant() {
        String budget = row("lower_the_better","7")
            .replace("\"challenge_minutes\":120", "\"boss_key\":\"sarachnis\",\"challenge_minutes\":120");
        budget = budget.substring(0,budget.length()-1)
            +",\"progress\":{\"attempts_used\":1,\"max_attempts\":3,\"deadline_at_epoch\":1797700000,"
            +"\"recent_attempts\":[{\"number\":1,\"status\":\"sealed\",\"verification\":\"pending\","
            +"\"started_at_epoch\":1797638400,\"ended_at_epoch\":1797638500}]}}";
        EventKey key = new EventKey(EventKey.LOWER_THE_BETTER,7);
        var allowed = CompanionCatalogResponse.parse(200,catalog("available",budget));
        assertEquals(1,allowed.budgets.get(key).attempts.size());
        assertNull(allowed.budgets.get(key).timeLeft);
        var timed = CompanionCatalogResponse.parse(200,catalog("available",
            budget.replace("\"deadline_at_epoch\"","\"time_left_seconds\":3725,\"deadline_at_epoch\""))).budgets.get(key);
        var time = new CompanionSidebarSession.PlayTime(timed);
        long second = 1_000_000_000L;
        assertEquals("Time left: 1:02:05, paused",time.text(0,false));
        assertEquals("Time left: 1:02:05, paused",time.text(60*second,false));
        assertEquals("Time left: 1:02:03",time.text(62*second,true));
        assertEquals("Your time is up",time.text(4000*second,true));
        for (String denied : new String[]{
                budget.replace("\"view_details\",",""),
                budget.replace("\"phase\":\"upcoming\"","\"phase\":\"future_phase\"")}) {
            var result = CompanionCatalogResponse.parse(200,catalog("available",denied));
            assertEquals(CompanionCatalogResponse.State.READY,result.state);
            assertFalse(result.events.get(0).allows(EventDescriptor.Capability.VIEW_DETAILS));
            assertNull(result.budgets.get(key));
            assertEquals("",result.events.get(0).description());
        }
    }

    @Test public void listsOnlyEventsTheCharacterIsSignedUpFor() {
        for (String type : new String[]{"classic_bingo","lower_the_better","hide_seek","prop_hunt"}) {
            String signedUp = row(type,"7");
            for (String state : new String[]{"accepted","pending","open","not_open","closed","rejected","future_state"}) {
                var result = CompanionCatalogResponse.parse(200,catalog("available",
                    signedUp.replace("\"registration\":\"accepted\"","\"registration\":\""+state+"\"")));
                assertEquals(CompanionCatalogResponse.State.READY,result.state);
                boolean listed = "accepted".equals(state) || "pending".equals(state);
                assertEquals(type+" "+state, listed ? 1 : 0, result.events.size());
                if (!listed) assertTrue(result.budgets.isEmpty());
            }
        }
    }

    @Test public void invalidAndIncompatibleAreNotEmpty() {
        assertEquals(CompanionCatalogResponse.State.INCOMPATIBLE,CompanionCatalogResponse.parse(200,"{\"events\":[]}").state);
        assertEquals(CompanionCatalogResponse.State.INCOMPATIBLE,CompanionCatalogResponse.parse(200,
            catalog("no_available_events","").replace("\"companion_schema\":1","\"companion_schema\":2")).state);
        assertEquals(CompanionCatalogResponse.State.MALFORMED,CompanionCatalogResponse.parse(200,catalog("available","")).state);
        assertEquals(CompanionCatalogResponse.State.MALFORMED,CompanionCatalogResponse.parse(200,"not-json").state);
        assertEquals(CompanionCatalogResponse.State.UNLINKED,CompanionCatalogResponse.parse(200,catalog("character_not_linked","")).state);
        assertEquals(CompanionCatalogResponse.State.READY,CompanionCatalogResponse.parse(200,catalog("no_available_events","")).state);
        assertEquals(CompanionCatalogResponse.State.EXPIRED,CompanionCatalogResponse.parse(401,"{}").state);
        assertEquals(CompanionCatalogResponse.State.RATE_LIMITED,CompanionCatalogResponse.parse(429,"{}").state);
        assertEquals(CompanionCatalogResponse.State.OFFLINE,CompanionCatalogResponse.parse(503,"{}").state);
    }
    @Test public void malformedIdsAndDuplicateKeysRejected() {
        for (String id : new String[]{"0","-1","1.5","1e1","\"7\"","9223372036854775808"}) {
            assertEquals(id,CompanionCatalogResponse.State.MALFORMED,
                CompanionCatalogResponse.parse(200,catalog("available",row("classic_bingo",id))).state);
        }
        String row=row("classic_bingo","7");
        assertEquals(CompanionCatalogResponse.State.MALFORMED,CompanionCatalogResponse.parse(200,catalog("available",row+","+row)).state);
    }
    private static String identity(String row, String value) {
        return row.substring(0, row.length()-1) + ",\"event_key\":" + value + "}";
    }

    @Test public void canonicalIdentityAgreesWithLegacyTypeAndId() {
        String classic = identity(row("classic_bingo","7"), "\"bingo:7\"");
        String budget = identity(row("lower_the_better","7"), "\"lower_the_better:7\"");
        var result = CompanionCatalogResponse.parse(200, catalog("available",classic+","+budget));
        assertEquals(CompanionCatalogResponse.State.READY,result.state);
        assertEquals(new EventKey(EventKey.CLASSIC_BINGO,7),result.events.get(0).key());
        assertEquals("bingo:7",result.events.get(0).key().canonicalKey());
        assertEquals("lower_the_better:7",result.events.get(1).key().canonicalKey());
        assertNotEquals(result.events.get(0).key(),result.events.get(1).key());
        assertFalse(result.events.get(1).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        for (String invalid : new String[]{"\"classic_bingo:7\"", "\"bingo:8\"",
                "\"lower_the_better:7\"", "\"bingo:07\"", "\" bingo:7\"", "null", "7"}) {
            assertEquals(invalid, CompanionCatalogResponse.State.MALFORMED,
                CompanionCatalogResponse.parse(200,catalog("available",
                    identity(row("classic_bingo","7"),invalid))).state);
        }
        assertEquals(CompanionCatalogResponse.State.MALFORMED,
            CompanionCatalogResponse.parse(200,catalog("available",classic+","+row("bingo","7"))).state);
        assertEquals(CompanionCatalogResponse.State.MALFORMED,
            CompanionCatalogResponse.parse(200,catalog("available",classic+","+row("classic_bingo","7"))).state);
        var future = CompanionCatalogResponse.parse(200,catalog("available",
            identity(row("future_event","7"),"\"future_event:7\"")));
        assertEquals(CompanionCatalogResponse.State.READY,future.state);
    }

    @Test public void activityIdentityCannotCrossNamespaces() {
        String classic = row("classic_bingo","7").replace("\"view_details\"", "\"view_details\",\"view_board\"");
        String proof = "{\"type\":\"classic_bingo\",\"id\":7,\"event_key\":\"bingo:7\","
            +"\"kind\":\"evidence_result\",\"status\":\"approved\",\"at_epoch\":1797638400}";
        String payload = catalog("available",classic).replace("\"companion_activity\":[]", "\"companion_activity\":["+proof+"]");
        var parsed = CompanionCatalogResponse.parse(200,payload);
        assertEquals(CompanionCatalogResponse.State.READY,parsed.state);
        assertEquals(1,parsed.activity.size());
        assertEquals("bingo:7",parsed.activity.get(0).key.canonicalKey());
        assertEquals(CompanionCatalogResponse.State.MALFORMED,
            CompanionCatalogResponse.parse(200,payload.replace("bingo:7","lower_the_better:7")).state);
    }

    @Test public void futureTypesFailClosed() {
        var future=CompanionCatalogResponse.parse(200,catalog("available",row("future_event","1")));
        assertEquals(CompanionCatalogResponse.State.READY,future.state);
        var event = future.events.get(0);
        assertEquals("Details", event.description());
        assertEquals(Long.valueOf(1797638400), event.startsAt());
        assertEquals(Long.valueOf(1797811200), event.endsAt());
        for (var capability : EventDescriptor.Capability.values()) {
            assertFalse(event.allows(capability));
        }
        var withoutDetails = CompanionCatalogResponse.parse(200, catalog("available",
            row("future_event","1").replace("\"view_details\",", ""))).events.get(0);
        assertEquals("", withoutDetails.description());
        assertNull(withoutDetails.startsAt());
    }
}

package com.soulrend;

import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompanionCatalogResponseTest {
    private static String row(String type, String id, String channel) {
        String budget = "lower_the_better".equals(type)
            ? ",\"runelite_required\":true,\"challenge_minutes\":120,\"max_attempts\":3" : "";
        String ranking = "lower_the_better".equals(type) ? ",\"ranking_enabled\":false" : "";
        return "{\"type\":\""+type+"\",\"id\":"+id+",\"name\":\"Example\","
            +"\"description\":\"Details\",\"phase\":\"upcoming\",\"registration\":\"open\","
            +"\"eligibility\":\"eligible\",\"registration_channel\":\""+channel+"\",\"registration_open\":true,"
            +"\"requirements\":{\"buy_in_amount\":\"8M\",\"allow_outside_clan\":false,\"rules_acknowledgement_required\":false"+budget+"},"
            +"\"start_at_epoch\":1797638400,\"end_at_epoch\":1797811200,"
            +"\"capabilities\":[\"view_details\",\"request_registration\",\"record_attempt\",\"submit_evidence\"]"+ranking+"}";
    }
    private static String catalog(String state, String rows) {
        return "{\"companion_schema\":1,\"companion_state\":\""+state+"\",\"companion_truncated\":false,"
            +"\"username\":\"fixture\",\"companion_activity\":[],\"companion_events\":["+rows+"]}";
    }
    @Test public void typedIdentityAndAllowedActions() {
        var result = CompanionCatalogResponse.parse(200, catalog("available",
            row("classic_bingo","7","legacy")+","+row("lower_the_better","7","website")));
        assertEquals(CompanionCatalogResponse.State.READY,result.state);
        assertEquals(2,result.events.size());
        var classic=result.events.get(0);
        var budget=result.events.get(1);
        assertNotEquals(classic.key(),budget.key());
        assertTrue(classic.allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
        assertEquals("8M",result.details.get(classic.key()).buyIn);
        assertFalse(budget.allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
        assertFalse(budget.allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        assertFalse(classic.allows(EventDescriptor.Capability.SUBMIT_EVIDENCE));
        assertTrue(budget.allows(EventDescriptor.Capability.VIEW_DETAILS));
    }
    @Test public void competitionDetailsRespectRevealAndRankingGate() {
        String budget = row("lower_the_better","7","website");
        var hidden = CompanionCatalogResponse.parse(200, catalog("available",budget));
        var detail = hidden.details.get(new EventKey(EventKey.LOWER_THE_BETTER,7)).budget;
        assertNull(detail.boss);
        assertEquals(120,detail.challengeMinutes);
        assertEquals(Long.valueOf(3),detail.maxAttempts);
        assertTrue(detail.attempts.isEmpty());
        String revealed = budget.replace("\"challenge_minutes\":120", "\"boss_key\":\"sarachnis\",\"challenge_minutes\":120")
            .replace("\"registration\":\"open\"", "\"registration\":\"accepted\"");
        revealed = revealed.substring(0,revealed.length()-1)
            +",\"progress\":{\"attempts_used\":1,\"max_attempts\":3,\"deadline_at_epoch\":1797700000,"
            +"\"recent_attempts\":[{\"number\":1,\"status\":\"sealed\",\"verification\":\"pending\","
            +"\"started_at_epoch\":1797638400,\"ended_at_epoch\":1797638500}]}}";
        var parsed = CompanionCatalogResponse.parse(200,catalog("available",revealed));
        assertEquals(CompanionCatalogResponse.State.READY,parsed.state);
        detail = parsed.details.get(new EventKey(EventKey.LOWER_THE_BETTER,7)).budget;
        assertEquals("sarachnis",detail.boss);
        assertEquals(1,detail.attempts.size());
        assertEquals("pending",detail.attempts.get(0).verification);
        assertFalse(parsed.events.get(0).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        assertEquals(CompanionCatalogResponse.State.MALFORMED,CompanionCatalogResponse.parse(200,
            catalog("available",revealed.replace("\"ranking_enabled\":false","\"ranking_enabled\":true"))).state);
        var denied=CompanionCatalogResponse.parse(200,catalog("available",
            revealed.replace("\"eligibility\":\"eligible\"","\"eligibility\":\"ineligible\"")));
        assertTrue(denied.details.get(new EventKey(EventKey.LOWER_THE_BETTER,7)).budget.attempts.isEmpty());
    }

    @Test public void gameplayDiagnosticsNeverGrantRecording() {
        String budget = row("lower_the_better", "7", "website");
        EventKey key = new EventKey(EventKey.LOWER_THE_BETTER, 7);
        var legacy = CompanionCatalogResponse.parse(200, catalog("available", budget));
        assertEquals(CompanionCatalogResponse.GameplayState.UNKNOWN, legacy.details.get(key).budget.gameplay);
        for (String wire : new String[]{"awaiting_kickoff", "kickoff_delayed", "registration_pending",
                "registration_rejected", "different_character", "roster_missing", "capture_disabled", "recording_ready", "attempts_finished",
                "registration_required", "registration_closed", "participation_suspended", "event_ended", "future_state"}) {
            String withState = budget.replace("\"challenge_minutes\":120", "\"gameplay_state\":\"" + wire + "\",\"challenge_minutes\":120");
            var parsed = CompanionCatalogResponse.parse(200, catalog("available", withState));
            assertEquals(CompanionCatalogResponse.State.READY, parsed.state);
            var expected = "future_state".equals(wire) ? CompanionCatalogResponse.GameplayState.UNKNOWN
                : CompanionCatalogResponse.GameplayState.valueOf(wire.toUpperCase(java.util.Locale.ROOT));
            assertEquals(expected, parsed.details.get(key).budget.gameplay);
            assertFalse(parsed.events.get(0).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        }
    }

    @Test public void optionalMalformedGameplayStatusDoesNotBreakClassicCatalog() {
        String budget = row("lower_the_better", "7", "website");
        EventKey key = new EventKey(EventKey.LOWER_THE_BETTER, 7);
        for (String invalid : new String[]{"123", "true", "[]", "{}", "null", "\"" + "x".repeat(41) + "\""}) {
            String withState = budget.replace("\"challenge_minutes\":120",
                "\"gameplay_state\":" + invalid + ",\"challenge_minutes\":120");
            var parsed = CompanionCatalogResponse.parse(200, catalog("available",
                row("classic_bingo", "7", "legacy") + "," + withState));
            assertEquals(CompanionCatalogResponse.State.READY, parsed.state);
            assertEquals(2, parsed.events.size());
            assertEquals(CompanionCatalogResponse.GameplayState.UNKNOWN, parsed.details.get(key).budget.gameplay);
            assertFalse(parsed.events.get(1).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        }
    }

    @Test public void competitionAttemptHistoryRequiresCurrentDetailGrant() {
        String budget = row("lower_the_better","7","website")
            .replace("\"registration\":\"open\"", "\"registration\":\"accepted\"")
            .replace("\"challenge_minutes\":120", "\"boss_key\":\"sarachnis\",\"challenge_minutes\":120");
        budget = budget.substring(0,budget.length()-1)
            +",\"progress\":{\"attempts_used\":1,\"max_attempts\":3,\"deadline_at_epoch\":1797700000,"
            +"\"recent_attempts\":[{\"number\":1,\"status\":\"sealed\",\"verification\":\"pending\","
            +"\"started_at_epoch\":1797638400,\"ended_at_epoch\":1797638500}]}}";
        EventKey key = new EventKey(EventKey.LOWER_THE_BETTER,7);
        var allowed = CompanionCatalogResponse.parse(200,catalog("available",budget));
        assertEquals(1,allowed.details.get(key).budget.attempts.size());
        for (String denied : new String[]{
                budget.replace("\"view_details\",",""),
                budget.replace("\"phase\":\"upcoming\"","\"phase\":\"future_phase\"")}) {
            var result = CompanionCatalogResponse.parse(200,catalog("available",denied));
            assertEquals(CompanionCatalogResponse.State.READY,result.state);
            assertFalse(result.events.get(0).allows(EventDescriptor.Capability.VIEW_DETAILS));
            assertNull(result.details.get(key).budget);
            assertEquals("",result.events.get(0).description());
        }
    }

    @Test public void websiteRegistrationRequiresExplicitOpenWindowAndAuthorizedKnownType() {
        for (String type : new String[]{"classic_bingo","lower_the_better"}) {
            String open = row(type,"7","website");
            var available = CompanionCatalogResponse.parse(200,catalog("available",open));
            assertEquals(CompanionCatalogResponse.State.READY,available.state);
            var event = available.events.get(0);
            assertTrue(available.details.get(event.key()).allowsWebsiteRegistration(event));
            assertFalse(event.allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
            for (String denied : new String[]{
                    open.replace("\"registration_open\":true","\"registration_open\":false"),
                    open.replace(",\"registration_open\":true",""),
                    open.replace("\"registration\":\"open\"","\"registration\":\"pending\""),
                    open.replace("\"phase\":\"upcoming\"","\"phase\":\"cancelled\""),
                    open.replace("\"phase\":\"upcoming\"","\"phase\":\"future_phase\""),
                    open.replace("\"view_details\",",""),
                    open.replace("\"registration_channel\":\"website\"","\"registration_channel\":\"unsupported\"")}) {
                var response = CompanionCatalogResponse.parse(200,catalog("available",denied));
                assertEquals(CompanionCatalogResponse.State.READY,response.state);
                var updated = response.events.get(0);
                assertFalse(response.details.get(updated.key()).allowsWebsiteRegistration(updated));
            }
        }
        var future = CompanionCatalogResponse.parse(200,catalog("available",row("future_event","7","website")));
        var event = future.events.get(0);
        assertFalse(future.details.get(event.key()).allowsWebsiteRegistration(event));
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
                CompanionCatalogResponse.parse(200,catalog("available",row("classic_bingo",id,"legacy"))).state);
        }
        String row=row("classic_bingo","7","legacy");
        assertEquals(CompanionCatalogResponse.State.MALFORMED,CompanionCatalogResponse.parse(200,catalog("available",row+","+row)).state);
    }
    private static String identity(String row, String value) {
        return row.substring(0, row.length()-1) + ",\"event_key\":" + value + "}";
    }

    @Test public void canonicalIdentityAgreesWithLegacyTypeAndId() {
        String classic = identity(row("classic_bingo","7","legacy"), "\"bingo:7\"");
        String budget = identity(row("lower_the_better","7","website"), "\"lower_the_better:7\"");
        var result = CompanionCatalogResponse.parse(200, catalog("available",classic+","+budget));
        assertEquals(CompanionCatalogResponse.State.READY,result.state);
        assertEquals(new EventKey(EventKey.CLASSIC_BINGO,7),result.events.get(0).key());
        assertEquals("bingo:7",result.events.get(0).key().canonicalKey());
        assertEquals("lower_the_better:7",result.events.get(1).key().canonicalKey());
        assertNotEquals(result.events.get(0).key(),result.events.get(1).key());
        assertTrue(result.events.get(0).allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
        assertFalse(result.events.get(1).allows(EventDescriptor.Capability.RECORD_ATTEMPT));
        for (String invalid : new String[]{"\"classic_bingo:7\"", "\"bingo:8\"",
                "\"lower_the_better:7\"", "\"bingo:07\"", "\" bingo:7\"", "null", "7"}) {
            assertEquals(invalid, CompanionCatalogResponse.State.MALFORMED,
                CompanionCatalogResponse.parse(200,catalog("available",
                    identity(row("classic_bingo","7","legacy"),invalid))).state);
        }
        assertEquals(CompanionCatalogResponse.State.MALFORMED,
            CompanionCatalogResponse.parse(200,catalog("available",classic+","+row("bingo","7","legacy"))).state);
        assertEquals(CompanionCatalogResponse.State.MALFORMED,
            CompanionCatalogResponse.parse(200,catalog("available",classic+","+row("classic_bingo","7","legacy"))).state);
        var future = CompanionCatalogResponse.parse(200,catalog("available",
            identity(row("future_event","7","legacy"),"\"future_event:7\"")));
        assertEquals(CompanionCatalogResponse.State.READY,future.state);
        assertFalse(future.events.get(0).allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
    }

    @Test public void activityIdentityCannotCrossNamespaces() {
        String classic = row("classic_bingo","7","legacy").replace("\"view_details\"", "\"view_details\",\"view_board\"");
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

    @Test public void websiteRegistrationUsesTheTypedEventRoute() {
        EventKey classic = new EventKey(EventKey.CLASSIC_BINGO, 7);
        EventKey budget = new EventKey(EventKey.LOWER_THE_BETTER, 7);
        EventKey future = new EventKey("future_event", 7);
        assertEquals("/events/7/signup/", CompanionSidebarSession.websitePath(classic, true));
        assertEquals("/events/7/", CompanionSidebarSession.websitePath(classic, false));
        assertEquals("/events/lower-the-better/7/#registration", CompanionSidebarSession.websitePath(budget, true));
        assertEquals("/events/lower-the-better/7/", CompanionSidebarSession.websitePath(budget, false));
        assertNull(CompanionSidebarSession.websitePath(future, true));
        assertNull(CompanionSidebarSession.websitePath(future, false));
    }

    @Test public void futureTypesAndRulesAcknowledgementFailClosed() {
        var future=CompanionCatalogResponse.parse(200,catalog("available",row("future_event","1","legacy")));
        assertEquals(CompanionCatalogResponse.State.READY,future.state);
        var event = future.events.get(0);
        assertEquals("Details", event.description());
        assertEquals(Long.valueOf(1797638400), event.startsAt());
        assertEquals(Long.valueOf(1797811200), event.endsAt());
        for (var capability : EventDescriptor.Capability.values()) {
            assertFalse(event.allows(capability));
        }
        var withoutDetails = CompanionCatalogResponse.parse(200, catalog("available",
            row("future_event", "1", "legacy").replace("\"view_details\",", ""))).events.get(0);
        assertEquals("", withoutDetails.description());
        assertNull(withoutDetails.startsAt());
        var website=CompanionCatalogResponse.parse(200,catalog("available",row("classic_bingo","1","website")));
        assertFalse(website.events.get(0).allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
        var requiresRules=CompanionCatalogResponse.parse(200,catalog("available",row("classic_bingo","1","legacy")
            .replace("\"rules_acknowledgement_required\":false","\"rules_acknowledgement_required\":true")));
        assertFalse(requiresRules.events.get(0).allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
    }
}

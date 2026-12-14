package com.soulrend;

import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompanionCatalogResponseTest {
    private static String row(String type, String id, String channel) {
        return "{\"type\":\""+type+"\",\"id\":"+id+",\"name\":\"Example\","
            +"\"description\":\"Details\",\"phase\":\"upcoming\",\"registration\":\"open\","
            +"\"eligibility\":\"eligible\",\"registration_channel\":\""+channel+"\",\"registration_open\":true,"
            +"\"requirements\":{\"buy_in_amount\":\"8M\",\"allow_outside_clan\":false,\"rules_acknowledgement_required\":false},"
            +"\"start_at_epoch\":1797638400,\"end_at_epoch\":1797811200,"
            +"\"capabilities\":[\"view_details\",\"request_registration\",\"record_attempt\",\"submit_evidence\"]}";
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
    @Test public void futureTypesAndRulesAcknowledgementFailClosed() {
        var future=CompanionCatalogResponse.parse(200,catalog("available",row("future_event","1","legacy")));
        assertEquals(CompanionCatalogResponse.State.READY,future.state);
        assertFalse(future.events.get(0).allows(EventDescriptor.Capability.VIEW_DETAILS));
        var website=CompanionCatalogResponse.parse(200,catalog("available",row("classic_bingo","1","website")));
        assertFalse(website.events.get(0).allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
        var requiresRules=CompanionCatalogResponse.parse(200,catalog("available",row("classic_bingo","1","legacy")
            .replace("\"rules_acknowledgement_required\":false","\"rules_acknowledgement_required\":true")));
        assertFalse(requiresRules.events.get(0).allows(EventDescriptor.Capability.REQUEST_REGISTRATION));
    }
}

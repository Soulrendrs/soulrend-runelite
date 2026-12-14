package com.soulrend.overhaul;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Exact-type lookup; unknown or unsupported types use the shell's generic read-only card. */
public final class EventRendererRegistry {
    private final Map<String, EventRenderer.Factory> factories;

    public EventRendererRegistry(List<EventRenderer.Factory> factories) {
        Map<String, EventRenderer.Factory> byType = new HashMap<>();
        for (EventRenderer.Factory factory : factories) {
            String type = factory.eventType();
            if (!new EventKey(type, 1).knownType() || byType.putIfAbsent(type, factory) != null)
                throw new IllegalArgumentException("Unsupported or duplicate renderer type");
        }
        this.factories = Map.copyOf(byType);
    }

    public Optional<EventRenderer.Factory> find(EventDescriptor event) {
        if (!event.allows(EventDescriptor.Capability.VIEW_DETAILS)) return Optional.empty();
        return Optional.ofNullable(factories.get(event.key().type()));
    }
}

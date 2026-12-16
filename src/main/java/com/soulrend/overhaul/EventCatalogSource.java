package com.soulrend.overhaul;

import java.io.IOException;
import java.util.List;

/** Read-only adapter bound to one identity scope; coordinator invokes off both UI threads. */
@FunctionalInterface
public interface EventCatalogSource {
    List<EventDescriptor> load() throws IOException;
}

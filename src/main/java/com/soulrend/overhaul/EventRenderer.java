package com.soulrend.overhaul;

import javax.swing.JComponent;

/** One event detail view. All methods, including factory creation, run on the EDT. */
public interface EventRenderer {
    JComponent component();
    void update(EventDescriptor descriptor);
    void onVisibilityChanged(boolean visible);
    void dispose();

    interface Factory {
        String eventType();
        EventRenderer create(EventDescriptor descriptor, EventActions actions);
    }
}

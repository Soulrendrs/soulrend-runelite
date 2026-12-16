package com.soulrend;

import com.soulrend.overhaul.EventActions.Outcome;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClassicRegistrationTest {
    @Test public void mapsTransportOutcomes() {
        assertEquals(Outcome.SUCCESS, ClassicRegistration.outcome(200));
        assertEquals(Outcome.UNAUTHORIZED, ClassicRegistration.outcome(401));
        assertEquals(Outcome.UNAUTHORIZED, ClassicRegistration.outcome(403));
        assertEquals(Outcome.RATE_LIMITED, ClassicRegistration.outcome(429));
        assertEquals(Outcome.OFFLINE, ClassicRegistration.outcome(0));
        assertEquals(Outcome.UNAVAILABLE, ClassicRegistration.outcome(409));
    }

    @Test public void rejectedExecutorCompletesOnEdtWithoutDispatch() throws Exception {
        AtomicReference<Outcome> result = new AtomicReference<>();
        ClassicRegistration.dispatch(task -> { throw new RejectedExecutionException(); },
            () -> { throw new AssertionError("Unexpected dispatch"); }, outcome -> {
                assertTrue(SwingUtilities.isEventDispatchThread());
                result.set(outcome);
            });
        SwingUtilities.invokeAndWait(() -> assertEquals(Outcome.OFFLINE, result.get()));
    }
}

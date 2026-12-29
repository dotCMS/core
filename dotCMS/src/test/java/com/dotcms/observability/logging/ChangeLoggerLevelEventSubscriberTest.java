package com.dotcms.observability.logging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.dotcms.rest.api.v1.system.logger.ChangeLoggerLevelEvent;
import com.dotmarketing.util.Logger;
import java.util.List;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Tests {@link ChangeLoggerLevelEventSubscriber}, which applies the deprecated {@link ChangeLoggerLevelEvent} sent by
 * an older node during a rolling upgrade. It hands the names to the engine as a transient layer, which survives the
 * engine's reconciles, and never changes a logger instance directly (research.md R-19).
 */
public class ChangeLoggerLevelEventSubscriberTest {

    /**
     * Given: an event naming two loggers, with spaces and an empty part as older nodes may send.
     * When:  the subscriber is notified.
     * Then:  the engine receives the trimmed names as a transient layer, and {@code Logger.setLevel} is never called.
     */
    @Test
    @SuppressWarnings("deprecation")
    public void notify_appliesATransientLayer_notLoggerSetLevel() {
        final LogLevelEngine engine = mock(LogLevelEngine.class);
        try (MockedStatic<Logger> logger = mockStatic(Logger.class)) {
            new ChangeLoggerLevelEventSubscriber(engine)
                    .notify(new ChangeLoggerLevelEvent("com.dotcms.a, com.dotcms.b,", "DEBUG"));

            verify(engine).applyTransient(List.of("com.dotcms.a", "com.dotcms.b"), "DEBUG");
            logger.verify(() -> Logger.setLevel(anyString(), anyString()), never());
        }
    }

    /**
     * Given: an event with an invalid level, and one with no names.
     * When:  the subscriber is notified.
     * Then:  nothing is applied.
     */
    @Test
    @SuppressWarnings("deprecation")
    public void invalidEvent_appliesNothing() {
        final LogLevelEngine engine = mock(LogLevelEngine.class);
        final ChangeLoggerLevelEventSubscriber subscriber = new ChangeLoggerLevelEventSubscriber(engine);

        subscriber.notify(new ChangeLoggerLevelEvent("com.dotcms.a", "VERBOSE"));
        subscriber.notify(new ChangeLoggerLevelEvent(null, "DEBUG"));
        subscriber.notify(new ChangeLoggerLevelEvent(" , ", "DEBUG"));

        verify(engine, never()).applyTransient(anyCollection(), any());
    }
}

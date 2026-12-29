package com.dotcms.observability.logging;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.rest.api.v1.system.logger.ChangeLoggerLevelEvent;
import com.dotcms.system.event.local.model.EventSubscriber;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Applies the deprecated {@link ChangeLoggerLevelEvent} that an older node sends during a rolling upgrade. The names
 * go to {@link LogLevelEngine#applyTransient} as an in-memory layer, which survives the engine's reconciles and reaches
 * every class below a package; newer nodes never send this event.
 */
@SuppressWarnings("deprecation")
public class ChangeLoggerLevelEventSubscriber implements EventSubscriber<ChangeLoggerLevelEvent> {

    private final Supplier<LogLevelEngine> engine;

    /**
     * The subscriber of this node; the engine is looked up when the first event arrives, so registering it at
     * start-up does not need the CDI container yet.
     */
    public ChangeLoggerLevelEventSubscriber() {
        this.engine = () -> CDIUtils.getBeanThrows(LogLevelEngine.class);
    }

    /**
     * @param engine the engine that holds the transient layer
     */
    public ChangeLoggerLevelEventSubscriber(final LogLevelEngine engine) {
        this.engine = () -> engine;
    }

    /**
     * Applies the event's names at its level, ignoring empty parts; an event with an invalid level or no names applies
     * nothing.
     *
     * @param event the event
     */
    @Override
    public void notify(final ChangeLoggerLevelEvent event) {
        if (event.getName() == null || event.getLevel() == null) {
            return;
        }
        final String level = event.getLevel().trim().toUpperCase(Locale.ROOT);
        final List<String> names = Arrays.stream(event.getName().split(",")).map(String::trim)
                .filter(name -> !name.isEmpty()).collect(Collectors.toList());
        if (names.isEmpty() || !LogLevelEngine.isValidLevel(level)) {
            return;
        }
        engine.get().applyTransient(names, level);
    }

    /**
     * Returns the id this subscriber is registered under.
     *
     * @return the class name
     */
    @Override
    public String getId() {
        return ChangeLoggerLevelEventSubscriber.class.getName();
    }
}

package com.dotcms.observability.logging;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;

/**
 * Builds private Log4j contexts for the engine tests, so no test touches the global context. Each context has a root
 * logger at INFO with a capturing appender attached, and counts its {@code updateLoggers()} calls.
 */
final class TestLog4j {

    private TestLog4j() {
    }

    /** A logger context that counts how often its loggers are updated. */
    static final class CountingLoggerContext extends LoggerContext {

        int updates;
        /** When set, the next {@link #updateLoggers()} throws instead of updating, and the switch clears. */
        boolean failNextUpdate;

        CountingLoggerContext(final String name) {
            super(name);
        }

        @Override
        public void updateLoggers() {
            if (failNextUpdate) {
                failNextUpdate = false;
                throw new IllegalStateException("update failed");
            }
            updates++;
            super.updateLoggers();
        }
    }

    /** An appender that keeps every event it receives. */
    static final class CapturingAppender extends AbstractAppender {

        final List<LogEvent> events = new CopyOnWriteArrayList<>();

        CapturingAppender() {
            super("capture", null, null, true, Property.EMPTY_ARRAY);
            start();
        }

        @Override
        public void append(final LogEvent event) {
            events.add(event.toImmutable());
        }

        boolean received(final String loggerName, final Level level) {
            return events.stream().anyMatch(e -> e.getLoggerName().equals(loggerName) && e.getLevel() == level);
        }
    }

    /**
     * Starts a context whose configuration has a root at INFO and the capturing appender on the root.
     *
     * @param appender the appender to attach to the root
     * @return the started context
     */
    static CountingLoggerContext context(final CapturingAppender appender) {
        final CountingLoggerContext context = new CountingLoggerContext("engine-test-" + System.nanoTime());
        context.start(configuration(appender, Level.INFO));
        return context;
    }

    /**
     * Builds a new configuration, as a replaced configuration file would give, with the appender on its root.
     *
     * @param appender  the appender to attach to the root
     * @param rootLevel the root level of the configuration
     * @return the configuration, initialized but not started
     */
    static Configuration configuration(final CapturingAppender appender, final Level rootLevel) {
        final ConfigurationBuilder<BuiltConfiguration> builder = ConfigurationBuilderFactory.newConfigurationBuilder();
        builder.setConfigurationName("engine-test");
        builder.add(builder.newRootLogger(rootLevel));
        final BuiltConfiguration configuration = builder.build(false);
        // Initialize before attaching: starting an uninitialized configuration rebuilds each logger's appenders from
        // its appender refs, which would drop an appender attached directly.
        configuration.initialize();
        configuration.addAppender(appender);
        configuration.getRootLogger().addAppender(appender, null, null);
        return configuration;
    }

    /**
     * Adds a logger configuration of exactly this name, as a configuration file would declare it.
     *
     * @param context  the context to change
     * @param name     the logger name
     * @param level    its own level, or {@code null} for a configuration with no level of its own
     * @param additive whether its events also go to its parent's appenders
     */
    static void declare(final LoggerContext context, final String name, final Level level, final boolean additive) {
        final Configuration configuration = context.getConfiguration();
        configuration.addLogger(name, new LoggerConfig(name, level, additive));
        context.updateLoggers();
    }
}

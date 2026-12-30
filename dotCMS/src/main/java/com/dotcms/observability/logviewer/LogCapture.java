package com.dotcms.observability.logviewer;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;

/**
 * Keeps the {@link LogCaptureAppender} attached to the logging configuration, so the Log viewer holds every entry
 * the node writes whatever the configuration sends it to.
 *
 * <p>The appender goes on the root {@link LoggerConfig} and on every non-additive one. An event reaches the root's
 * appenders unless a non-additive logger stops it on the way, so each event is seen exactly once. When the
 * configuration is replaced, a listener on the logger context attaches the appender to the new one; the logging
 * reconcile also calls {@link #ensureAttached()} as a backstop, which covers loggers added in place.</p>
 */
public class LogCapture {

    private final LoggerContext context;
    private final LogEntryBuffer buffer;
    private final LogCaptureAppender appender;
    private final PropertyChangeListener configListener = this::configurationChanged;
    private boolean attached;
    private boolean listening;
    private volatile Long capturingSince;

    /**
     * Holds the instance for the server's own logger context, made on first use.
     */
    private static final class Holder {
        private static final LogCapture INSTANCE =
                new LogCapture((LoggerContext) LogManager.getContext(false), LogEntryBuffer.fromConfig());
    }

    /**
     * Makes a capture for the given logger context and buffer. It does nothing until {@link #attach()}.
     *
     * @param context the logger context to capture
     * @param buffer the buffer to hold entries in
     */
    public LogCapture(final LoggerContext context, final LogEntryBuffer buffer) {
        this.context = context;
        this.buffer = buffer;
        this.appender = new LogCaptureAppender(buffer);
    }

    /**
     * Returns the capture of the server's own logging, with the buffer configured by
     * {@link LogEntryBuffer#fromConfig()}.
     *
     * @return the shared instance
     */
    public static LogCapture get() {
        return Holder.INSTANCE;
    }

    /**
     * Returns the buffer the entries are held in.
     *
     * @return the buffer
     */
    public LogEntryBuffer buffer() {
        return buffer;
    }

    /**
     * Returns when this capture first started, so the Log viewer can say how far back entries can go.
     *
     * @return the epoch milliseconds of the first {@link #attach()}, or {@code null} before it
     */
    public Long capturingSince() {
        return capturingSince;
    }

    /**
     * Starts capturing: attaches the appender to the current configuration and listens for it being replaced.
     * Calling it again has no further effect. When it fails part-way, {@link #ensureAttached()} finishes the job.
     */
    public synchronized void attach() {
        if (!attached) {
            attached = true;
            if (capturingSince == null) {
                capturingSince = System.currentTimeMillis();
            }
            appender.start();
        }
        ensureAttached();
    }

    /**
     * Attaches the appender to the root and to every non-additive logger configuration that does not have it yet.
     * Also registers the listener for a replaced configuration if that has not succeeded yet. Does nothing before
     * {@link #attach()} or after {@link #detach()}. Safe to call any number of times.
     */
    public synchronized void ensureAttached() {
        if (!attached) {
            return;
        }
        if (!listening) {
            context.addPropertyChangeListener(configListener);
            listening = true;
        }
        if (!appender.isStarted()) {
            appender.start();
        }
        final Configuration configuration = context.getConfiguration();
        attachTo(configuration.getRootLogger());
        for (final LoggerConfig loggerConfig : configuration.getLoggers().values()) {
            if (!loggerConfig.isAdditive()) {
                attachTo(loggerConfig);
            }
        }
    }

    /**
     * Stops capturing: stops listening and removes the appender from every logger configuration. Entries already
     * held stay in the buffer.
     */
    public synchronized void detach() {
        if (!attached) {
            return;
        }
        attached = false;
        listening = false;
        context.removePropertyChangeListener(configListener);
        final Configuration configuration = context.getConfiguration();
        configuration.getRootLogger().removeAppender(LogCaptureAppender.NAME);
        for (final LoggerConfig loggerConfig : configuration.getLoggers().values()) {
            loggerConfig.removeAppender(LogCaptureAppender.NAME);
        }
        appender.stop();
    }

    /**
     * Re-attaches the appender when the logger context reports a new configuration.
     *
     * @param event the property change raised by the logger context
     */
    private void configurationChanged(final PropertyChangeEvent event) {
        if (LoggerContext.PROPERTY_CONFIG.equals(event.getPropertyName())) {
            ensureAttached();
        }
    }

    /**
     * Adds the appender to one logger configuration unless it is already there.
     *
     * @param loggerConfig the logger configuration
     */
    private void attachTo(final LoggerConfig loggerConfig) {
        if (!loggerConfig.getAppenders().containsKey(LogCaptureAppender.NAME)) {
            loggerConfig.addAppender(appender, null, null);
        }
    }
}

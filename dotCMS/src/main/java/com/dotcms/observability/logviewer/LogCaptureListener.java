package com.dotcms.observability.logviewer;

import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.util.Logger;
import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;

/**
 * Starts the Log viewer's capture when the web application starts, so that start-up output is held, and stops it
 * when the application stops. Registered in {@code web.xml} directly after the CDI listener, for every install, so
 * while the Observability feature is off it does nothing: it attaches no appender and does not create the capture or
 * its buffer.
 *
 * <p>The flag is read with {@link ObservabilityFeature#isEnabledAtStartup()}, which keeps no answer, because the
 * system configuration table cannot be read yet. A node that has the flag only there is started by
 * {@code DotInitScheduler} once the table can be read.</p>
 */
public class LogCaptureListener implements ServletContextListener {

    /**
     * Attaches the capture appender to the server's logging when the feature is on. A failure is logged and never
     * stops start-up.
     *
     * @param event the servlet context event
     */
    @Override
    public void contextInitialized(final ServletContextEvent event) {
        if (!ObservabilityFeature.isEnabledAtStartup()) {
            return;
        }
        try {
            LogCapture.get().attach();
            Logger.info(this, "Log viewer capture attached to the logging configuration");
        } catch (Exception e) {
            Logger.warn(this, "Log viewer capture could not be attached; the Log viewer will show no entries: "
                    + e.getMessage(), e);
        }
    }

    /**
     * Detaches the capture appender from the server's logging. Does nothing while the feature is off.
     *
     * @param event the servlet context event
     */
    @Override
    public void contextDestroyed(final ServletContextEvent event) {
        if (!ObservabilityFeature.isEnabled()) {
            return;
        }
        try {
            LogCapture.get().detach();
        } catch (Exception e) {
            Logger.debug(this, () -> "Log viewer capture could not be detached: " + e.getMessage());
        }
    }
}

package com.dotcms.observability.logviewer;

import com.dotmarketing.util.Logger;
import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;

/**
 * Starts the Log viewer's capture when the web application starts, so that start-up output is held, and stops it
 * when the application stops. Registered in {@code web.xml} directly after the CDI listener.
 */
public class LogCaptureListener implements ServletContextListener {

    /**
     * Attaches the capture appender to the server's logging. A failure is logged and never stops start-up.
     *
     * @param event the servlet context event
     */
    @Override
    public void contextInitialized(final ServletContextEvent event) {
        try {
            LogCapture.get().attach();
            Logger.info(this, "Log viewer capture attached to the logging configuration");
        } catch (Exception e) {
            Logger.warn(this, "Log viewer capture could not be attached; the Log viewer will show no entries: "
                    + e.getMessage(), e);
        }
    }

    /**
     * Detaches the capture appender from the server's logging.
     *
     * @param event the servlet context event
     */
    @Override
    public void contextDestroyed(final ServletContextEvent event) {
        try {
            LogCapture.get().detach();
        } catch (Exception e) {
            Logger.debug(this, () -> "Log viewer capture could not be detached: " + e.getMessage());
        }
    }
}

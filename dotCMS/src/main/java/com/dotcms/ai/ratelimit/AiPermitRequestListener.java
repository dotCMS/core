package com.dotcms.ai.ratelimit;

import javax.servlet.ServletRequestEvent;
import javax.servlet.ServletRequestListener;
import javax.servlet.http.HttpServletRequest;

/**
 * Gives back any dotAI limit slot a request still holds when the request ends.
 *
 * <p>The backstop for every covered endpoint. Resources give their slots back themselves, but a
 * streamed answer the container never writes never runs its own {@code finally}, and without this
 * its slot would stay taken for the life of the node.</p>
 *
 * @author hassandotcms
 */
public class AiPermitRequestListener implements ServletRequestListener {

    /**
     * Nothing to do when a request starts.
     *
     * @param event the request event
     */
    @Override
    public void requestInitialized(final ServletRequestEvent event) {
        // Slots are only taken once a resource knows who the user is.
    }

    /**
     * Gives back what the request still holds, if anything.
     *
     * @param event the request event
     */
    @Override
    public void requestDestroyed(final ServletRequestEvent event) {
        if (event.getServletRequest() instanceof HttpServletRequest) {
            AiRequestLimits.releaseAtRequestEnd((HttpServletRequest) event.getServletRequest());
        }
    }
}

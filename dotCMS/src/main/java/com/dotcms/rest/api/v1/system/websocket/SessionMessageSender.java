package com.dotcms.rest.api.v1.system.websocket;

import com.dotmarketing.util.Logger;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.websocket.SendResult;
import javax.websocket.Session;

/**
 * Writes messages to one WebSocket session one at a time, in the order they were sent.
 *
 * <p>A session can write only one data message at a time. A container refuses a send that starts
 * while the previous one is still being written, and Tomcat reports that refusal only through the
 * result of the send, so two events pushed to one user at the same moment (a job's completion and
 * its notification, for example) used to lose one of them without a trace.</p>
 *
 * <p>Each message waits in a queue and the next one is started from the completion callback of
 * the previous one, so a caller never waits for a write: a slow client delays only its own
 * messages. When a write completes on the calling thread, the loop in {@link #drain()} sends the
 * next message instead of the callback, so a long queue does not grow the stack.</p>
 */
final class SessionMessageSender {

    private final Session session;
    // prune: unbounded per-session queue, never drops (ordering and no-loss are required). Ceiling:
    // a client that stops reading holds its queue until the next ping times out and Tomcat closes
    // the session, about 60 s (dotcms.websocket.millis.pingpong) plus 20 s (Tomcat's blocking send
    // timeout) plus 20 s for each stuck session pinged before it. Setting
    // dotcms.websocket.millis.ping.timeout above 0 also sets the async send timeout, which bounds a
    // stuck write. Events are usually shared between sessions, so a queued message costs a session
    // mostly its queue node; frames measured locally were about 0.5 KB, and an idle page gets none.
    // With dotcms.websocket.usepingpong off and no idle timeout, nothing closes such a session until
    // TCP gives up (15 minutes or more). Revisit if sessions are seen held that long, or if pings
    // are turned off in production.
    private final Queue<Object> pending = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean writing = new AtomicBoolean(false);
    /**
     * Set on a thread while it is in {@link #drain()}, so a callback that thread causes leaves
     * the next send to the loop.
     */
    private final ThreadLocal<Boolean> draining = new ThreadLocal<>();

    /**
     * @param session the session every message of this sender is written to
     */
    SessionMessageSender(final Session session) {
        this.session = session;
    }

    /**
     * Queues a message for the session and starts writing it if nothing is being written.
     *
     * @param message the object to write; the session's encoders turn it into text
     */
    void send(final Object message) {
        pending.add(message);
        drain();
    }

    /**
     * Starts the next queued write if no write is in progress. Returns once a write is in
     * progress or nothing is left to send.
     */
    private void drain() {
        draining.set(Boolean.TRUE);
        try {
            while (writing.compareAndSet(false, true)) {
                final Object next = pending.poll();
                if (null == next) {
                    writing.set(false);
                    if (pending.isEmpty()) {
                        return;
                    }
                    // A message arrived between the poll and the release: take it on this pass.
                    continue;
                }
                write(next);
            }
        } finally {
            draining.remove();
        }
    }

    /**
     * Starts writing one message. A write that cannot start, because the session is closed,
     * counts as finished so the queue keeps moving.
     *
     * @param message the message to write
     */
    private void write(final Object message) {
        try {
            if (!session.isOpen()) {
                finished(new SendResult(new IllegalStateException("The session is closed")));
                return;
            }
            session.getAsyncRemote().sendObject(message, this::finished);
        } catch (final RuntimeException e) {
            finished(new SendResult(e));
        }
    }

    /**
     * Called when a write ends, successfully or not. Records a failed write and starts the next
     * one, unless the thread that started this write is still in {@link #drain()} and will.
     *
     * @param result the outcome of the write
     */
    private void finished(final SendResult result) {
        if (!result.isOK()) {
            // A session that went away mid-write is expected, and the client reads what it
            // missed on its next load, so this is not an error.
            Logger.debug(this, () -> "A message to WebSocket session " + session.getId()
                    + " was not written: " + result.getException());
        }
        writing.set(false);
        if (null == draining.get()) {
            drain();
        }
    }
}

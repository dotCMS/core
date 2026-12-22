package com.dotcms.rest.api.v1.system.websocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.PayloadVerifierFactory;
import com.dotcms.api.system.event.SystemEvent;
import com.dotcms.api.system.event.SystemEventProcessorFactory;
import com.dotcms.api.system.event.SystemEventType;
import com.dotmarketing.util.Config;
import com.liferay.portal.model.User;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.websocket.RemoteEndpoint;
import javax.websocket.SendHandler;
import javax.websocket.SendResult;
import javax.websocket.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for how {@link SystemEventsWebSocketEndPoint} writes events to a connected socket.
 *
 * A socket writes one message at a time. Tomcat refuses a send that starts while the previous one
 * is still being written, and reports the refusal only through the {@code Future} the send
 * returns, so a sender that does not wait loses the second of two events that arrive together.
 * A job completion pushes two at once to the same user (its completion event and the
 * notification), which is how a page could miss a completion it was waiting for.
 */
class SystemEventsWebSocketEndPointTest {

    /** How long the fake socket takes to write one message. */
    private static final long WRITE_MILLIS = 200;

    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor();
    private final List<Object> delivered = new CopyOnWriteArrayList<>();
    /** Holds every write until it opens; open unless a test closes it. */
    private CountDownLatch gate = new CountDownLatch(0);
    private String pingPongBefore;

    @BeforeEach
    void setUp() {
        pingPongBefore = Config.getStringProperty(
                SystemEventsWebSocketEndPoint.DOTCMS_WEBSOCKET_USEPINGPONG, null);
        Config.setProperty(SystemEventsWebSocketEndPoint.DOTCMS_WEBSOCKET_USEPINGPONG, false);
    }

    @AfterEach
    void tearDown() {
        writer.shutdownNow();
        Config.setProperty(SystemEventsWebSocketEndPoint.DOTCMS_WEBSOCKET_USEPINGPONG,
                pingPongBefore);
    }

    /**
     * Two events sent one straight after the other both reach the socket, in order, although the
     * first is still being written when the second is sent.
     */
    @Test
    void sendsEveryEventWhenTheyArriveWhileTheSocketIsWriting() throws Exception {
        final SystemEventsWebSocketEndPoint endPoint = endPointWith(socket("s1"));
        final SystemEvent completion = event(SystemEventType.BULK_FOLDER_DUPLICATE_COMPLETED);
        final SystemEvent notification = event(SystemEventType.NOTIFICATION);

        endPoint.sendSystemEvent(completion);
        endPoint.sendSystemEvent(notification);

        waitForDeliveries(2);
        assertEquals(List.of(completion, notification), delivered,
                "Every event sent to the socket must be written, in order");
    }

    /**
     * Events pushed from two threads at the same moment, as a job's completion and its
     * notification are, all reach the socket.
     */
    @Test
    void sendsEveryEventPushedFromTwoThreadsAtOnce() throws Exception {
        final SystemEventsWebSocketEndPoint endPoint = endPointWith(socket("s1"));
        final SystemEvent completion = event(SystemEventType.BULK_UPLOAD_COMPLETED);
        final SystemEvent notification = event(SystemEventType.NOTIFICATION);

        final Thread first = new Thread(() -> endPoint.sendSystemEvent(completion));
        final Thread second = new Thread(() -> endPoint.sendSystemEvent(notification));
        first.start();
        second.start();
        first.join(TimeUnit.SECONDS.toMillis(10));
        second.join(TimeUnit.SECONDS.toMillis(10));

        waitForDeliveries(2);
        assertEquals(2, delivered.size(),
                "Both events must be written, but the socket received " + delivered);
    }

    /**
     * Sending does not wait for a socket to finish writing, so one slow client cannot hold up
     * the events for everyone else; what it was sent is written once the socket catches up.
     */
    @Test
    void sendingDoesNotWaitForASlowSocket() throws Exception {
        gate = new CountDownLatch(1);
        final SystemEventsWebSocketEndPoint endPoint = endPointWith(socket("slow"));
        final SystemEvent first = event(SystemEventType.BULK_UPLOAD_COMPLETED);
        final SystemEvent second = event(SystemEventType.NOTIFICATION);

        final Thread sender = new Thread(() -> {
            endPoint.sendSystemEvent(first);
            endPoint.sendSystemEvent(second);
        });
        sender.start();
        sender.join(TimeUnit.SECONDS.toMillis(5));

        assertFalse(sender.isAlive(), "Sending must return while the socket is still writing");
        gate.countDown();
        waitForDeliveries(2);
        assertEquals(List.of(first, second), delivered,
                "What a slow socket was sent must still be written, in order");
    }

    /**
     * A session that closes while an event to it is being checked keeps no sender. Tomcat runs the
     * close handler while the session still reports itself open, and only marks it closed after,
     * so a send that was already past its open check must not bring the sender back: nothing
     * would ever remove it again.
     */
    @Test
    void aSessionThatClosesDuringTheSendKeepsNoSender() {
        final AtomicBoolean open = new AtomicBoolean(true);
        final Session session = socket("closing");
        when(session.isOpen()).thenAnswer(invocation -> open.get());

        final PayloadVerifierFactory verifiers = mock(PayloadVerifierFactory.class);
        final SystemEventsWebSocketEndPoint endPoint = endPointWith(session, verifiers);
        // The close handler runs while the end-point checks whether the session may see the
        // event, and the session still reports itself open, as Tomcat's does while closing.
        when(verifiers.getVerifier(any(Payload.class))).thenAnswer(invocation -> {
            endPoint.closedConnection(session);
            return null;
        });

        endPoint.sendSystemEvent(event(SystemEventType.NOTIFICATION));
        open.set(false);

        assertFalse(endPoint.hasSender("closing"),
                "A sender recreated for a closed session is never removed");
    }

    /** An event for a session that was never registered through open() is dropped, not queued. */
    @Test
    void dropsAnEventForASessionNotYetRegistered() throws Exception {
        final Session session = socket("unregistered");
        final SystemEventsWebSocketEndPoint endPoint = new SystemEventsWebSocketEndPoint(
                new ConcurrentLinkedQueue<>(List.of(session)), processors(),
                mock(PayloadVerifierFactory.class));

        endPoint.sendSystemEvent(event(SystemEventType.NOTIFICATION));

        waitForWrites();
        assertFalse(endPoint.hasSender("unregistered"), "Sending must not create a sender");
        verify(session.getAsyncRemote(), never()).sendObject(any(), any(SendHandler.class));
        assertEquals(List.of(), delivered, "Nothing may be written to an unregistered session");
    }

    /**
     * An event for a session whose close handler has run is dropped, not queued, although the
     * session still reports itself open while Tomcat finishes closing it.
     */
    @Test
    void dropsAnEventForASessionThatHasClosed() throws Exception {
        final Session session = socket("closed");
        final SystemEventsWebSocketEndPoint endPoint = endPointWith(session);
        endPoint.closedConnection(session);

        endPoint.sendSystemEvent(event(SystemEventType.NOTIFICATION));

        waitForWrites();
        assertFalse(endPoint.hasSender("closed"), "Sending must not bring the sender back");
        verify(session.getAsyncRemote(), never()).sendObject(any(), any(SendHandler.class));
        assertEquals(List.of(), delivered, "Nothing may be written to a closed session");
    }

    /**
     * When writes complete on the thread that started them, a long queue is still written in full
     * and in order, without the stack growing with the queue.
     */
    @Test
    void sendsALongQueueWhenWritesCompleteAtOnce() {
        final List<Object> written = new ArrayList<>();
        final List<SendHandler> held = new ArrayList<>();
        final RemoteEndpoint.Async remote = mock(RemoteEndpoint.Async.class);
        doAnswer(invocation -> {
            written.add(invocation.getArgument(0));
            final SendHandler handler = invocation.getArgument(1);
            if (held.isEmpty()) {
                // The first write is slow, so the rest queue up behind it.
                held.add(handler);
            } else {
                handler.onResult(new SendResult());
            }
            return null;
        }).when(remote).sendObject(any(), any(SendHandler.class));
        final Session session = mock(Session.class);
        when(session.getId()).thenReturn("inline");
        when(session.isOpen()).thenReturn(true);
        when(session.getAsyncRemote()).thenReturn(remote);

        final SessionMessageSender sender = new SessionMessageSender(session);
        final List<Object> sent = new ArrayList<>();
        for (int i = 0; i < 20000; i++) {
            sent.add(i);
            sender.send(i);
        }
        held.get(0).onResult(new SendResult());

        assertEquals(sent, written, "Every message must be written once, in order");
    }

    /**
     * A session that closes while a write is in progress gets nothing more: the failed write is
     * not retried and the messages behind it are not written.
     */
    @Test
    void stopsWritingToASessionThatClosedMidWrite() {
        final AtomicBoolean open = new AtomicBoolean(true);
        final List<SendHandler> inProgress = new ArrayList<>();
        final RemoteEndpoint.Async remote = mock(RemoteEndpoint.Async.class);
        doAnswer(invocation -> {
            inProgress.add(invocation.getArgument(1));
            return null;
        }).when(remote).sendObject(any(), any(SendHandler.class));
        final Session session = mock(Session.class);
        when(session.getId()).thenReturn("dropped");
        when(session.isOpen()).thenAnswer(invocation -> open.get());
        when(session.getAsyncRemote()).thenReturn(remote);

        final SessionMessageSender sender = new SessionMessageSender(session);
        sender.send("first");
        sender.send("second");
        sender.send("third");

        open.set(false);
        inProgress.get(0).onResult(new SendResult(new IOException("Connection reset")));

        verify(remote, times(1)).sendObject(any(), any(SendHandler.class));
    }

    /** A session that closes, or reports an error, no longer holds a sender. */
    @Test
    void forgetsTheSenderOfASessionThatClosesOrFails() throws Exception {
        final Session closing = socket("closes");
        final Session failing = socket("fails");
        final SystemEventsWebSocketEndPoint endPoint = new SystemEventsWebSocketEndPoint(
                new ConcurrentLinkedQueue<>(), processors(), mock(PayloadVerifierFactory.class));
        endPoint.open(closing);
        endPoint.open(failing);

        endPoint.sendSystemEvent(event(SystemEventType.NOTIFICATION));
        assertTrue(endPoint.hasSender("closes"), "Opening the session creates its sender");
        assertTrue(endPoint.hasSender("fails"), "Opening the session creates its sender");

        endPoint.closedConnection(closing);
        endPoint.error(failing, new IOException("Broken pipe"));

        assertFalse(endPoint.hasSender("closes"), "A closed session must not keep its sender");
        assertFalse(endPoint.hasSender("fails"), "A failed session must not keep its sender");
        waitForWrites();
    }

    /** An end-point with one registered session and no event processors. */
    private SystemEventsWebSocketEndPoint endPointWith(final Session session) {
        return endPointWith(session, mock(PayloadVerifierFactory.class));
    }

    /**
     * An end-point with no event processors and these verifiers, with the session opened on it
     * as Tomcat opens one: through {@link SystemEventsWebSocketEndPoint#open(Session)}.
     */
    private SystemEventsWebSocketEndPoint endPointWith(final Session session,
            final PayloadVerifierFactory verifiers) {
        final SystemEventsWebSocketEndPoint endPoint = new SystemEventsWebSocketEndPoint(
                new ConcurrentLinkedQueue<>(), processors(), verifiers);
        endPoint.open(session);
        return endPoint;
    }

    /** Event processors that leave every event as it is. */
    private SystemEventProcessorFactory processors() {
        final SystemEventProcessorFactory processors = mock(SystemEventProcessorFactory.class);
        when(processors.createProcessor(any())).thenReturn(null);
        return processors;
    }

    /**
     * A session whose asynchronous remote behaves as Tomcat's does: a write takes a while, and a
     * send that starts during it fails through the returned future or the send handler, never by
     * throwing.
     */
    private Session socket(final String id) {
        final AtomicBoolean writing = new AtomicBoolean(false);
        final RemoteEndpoint.Async remote = mock(RemoteEndpoint.Async.class);
        when(remote.sendObject(any())).thenAnswer(invocation -> {
            final CompletableFuture<Void> written = new CompletableFuture<>();
            write(writing, invocation.getArgument(0), result -> {
                if (result.isOK()) {
                    written.complete(null);
                } else {
                    written.completeExceptionally(result.getException());
                }
            });
            return written;
        });
        doAnswer(invocation -> {
            write(writing, invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(remote).sendObject(any(), any(SendHandler.class));

        final Session session = mock(Session.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        when(session.getAsyncRemote()).thenReturn(remote);
        when(session.getUserProperties()).thenReturn(new HashMap<>(Map.of(
                SystemEventsWebSocketEndPoint.USER, mock(User.class),
                SystemEventsWebSocketEndPoint.USER_SESSION_ID, "user-session-" + id)));
        return session;
    }

    /**
     * Writes one message after {@link #WRITE_MILLIS} and once {@link #gate} is open, or refuses
     * it at once if a write is in progress, reporting either outcome to the handler.
     */
    private void write(final AtomicBoolean writing, final Object message,
            final SendHandler handler) {
        if (!writing.compareAndSet(false, true)) {
            handler.onResult(new SendResult(new IllegalStateException(
                    "The remote endpoint was in state [TEXT_FULL_WRITING] "
                            + "which is an invalid state for called method")));
            return;
        }
        final CountDownLatch writeGate = gate;
        writer.schedule(() -> {
            writeGate.await(10, TimeUnit.SECONDS);
            delivered.add(message);
            writing.set(false);
            handler.onResult(new SendResult());
            return null;
        }, WRITE_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** An event of the given type, visible to everyone. */
    private SystemEvent event(final SystemEventType type) {
        return new SystemEvent(type, new Payload(type.name()));
    }

    /**
     * Waits until the socket has received at least the given number of messages, or ten seconds
     * have passed, so the assertion that follows does not depend on how fast the writer thread runs.
     *
     * @param expected the number of messages the test expects to be written
     * @throws InterruptedException if the wait is interrupted
     */
    private void waitForDeliveries(final int expected) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (delivered.size() < expected && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
    }

    /** Lets any write still in progress finish before the deliveries are read. */
    private void waitForWrites() throws Exception {
        writer.schedule(() -> null, WRITE_MILLIS * 5, TimeUnit.MILLISECONDS).get();
    }
}

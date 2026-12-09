package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.api.system.event.Payload;
import com.dotcms.util.marshal.MarshalFactory;
import com.dotcms.util.marshal.MarshalUtils;
import org.junit.Test;

/**
 * Round-trips {@link LoggingStateChangedEvent} through the marshalling the system events table uses, as
 * {@code docs/backend/SYSTEM_EVENTS.md} requires of every payload class: a payload that cannot be read back is an
 * event no other node ever receives.
 */
public class LoggingStateChangedEventTest {

    /**
     * Given: an event wrapped in a {@link Payload}, as the publisher stores it.
     * When:  it is marshalled to JSON and read back, as the receiving node does.
     * Then:  the payload is a {@link LoggingStateChangedEvent} with the same version and server id.
     */
    @Test
    public void payload_roundTrips() {
        final MarshalUtils marshal = MarshalFactory.getInstance().getMarshalUtils();
        final String json = marshal.marshal(new Payload(new LoggingStateChangedEvent(42L, "server-1")));

        final Payload payload = marshal.unmarshal(json, Payload.class);

        assertTrue(payload.getData() instanceof LoggingStateChangedEvent);
        final LoggingStateChangedEvent event = (LoggingStateChangedEvent) payload.getData();
        assertEquals(42L, event.getVersion());
        assertEquals("server-1", event.getServerId());
    }
}

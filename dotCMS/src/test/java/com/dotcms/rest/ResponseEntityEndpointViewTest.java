package com.dotcms.rest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.dotcms.UnitTestBase;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import org.junit.Test;

/**
 * Tests that a saved endpoint's validation warning reaches the response's {@code messages}, which
 * is where the endpoint create and update calls return it.
 */
public class ResponseEntityEndpointViewTest extends UnitTestBase {

    /** A warning left by validation is returned as the only message, next to the endpoint. */
    @Test
    public void withValidationWarning_carriesWarningInMessages() throws Exception {
        final PublishingEndPoint endpoint = endpointWarning("AWS rejected the access key (InvalidAccessKeyId).");
        endpoint.validatePublishingEndPoint();

        final ResponseEntityEndpointView view = ResponseEntityEndpointView.withValidationWarning(endpoint);

        assertSame(endpoint, view.getEntity());
        assertEquals(1, view.getMessages().size());
        assertEquals("AWS rejected the access key (InvalidAccessKeyId).", view.getMessages().get(0).getMessage());
        assertTrue(view.getErrors().isEmpty());
    }

    /** Without a warning the response has no messages, as before. */
    @Test
    public void withValidationWarning_noWarning_noMessages() throws Exception {
        final PublishingEndPoint endpoint = endpointWarning(null);
        endpoint.validatePublishingEndPoint();

        final ResponseEntityEndpointView view = ResponseEntityEndpointView.withValidationWarning(endpoint);

        assertTrue(view.getMessages().isEmpty());
    }

    /** Builds an endpoint whose validation leaves the given warning, or none when it is null. */
    private static PublishingEndPoint endpointWarning(final String warning) {
        return new PublishingEndPoint() {
            @Override
            public Class getPublisher() {
                return null;
            }

            @Override
            public void validatePublishingEndPoint() {
                setValidationWarning(warning);
            }
        };
    }
}

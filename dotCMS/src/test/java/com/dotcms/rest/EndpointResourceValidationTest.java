package com.dotcms.rest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.UnitTestBase;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.rest.exception.BadRequestException;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.liferay.portal.model.User;
import javax.ws.rs.core.Response;
import org.junit.Test;

/**
 * Tests that an endpoint refused by its own validation is answered with a 400 that carries the
 * translated message. The validation exception has no plain message, so left to the generic
 * exception mapper it could not be turned into a response.
 */
public class EndpointResourceValidationTest extends UnitTestBase {

    /** A refused endpoint becomes a 400 whose message is the one translated for the user. */
    @Test
    public void validate_refusedEndpoint_isBadRequestWithTranslatedMessage() throws Exception {
        final User user = mock(User.class);
        final PublishingEndPointValidationException refusal = mock(PublishingEndPointValidationException.class);
        when(refusal.getMessage(user)).thenReturn("The static publish folder is not writable");
        final PublishingEndPoint endpoint = mock(PublishingEndPoint.class);
        doThrow(refusal).when(endpoint).validatePublishingEndPoint();

        final BadRequestException error = assertThrows(BadRequestException.class,
                () -> EndpointResource.validate(endpoint, user));

        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), error.getResponse().getStatus());
        assertEquals("The static publish folder is not writable",
                error.getResponse().getHeaderString("error-message"));
        assertSame(refusal, error.getCause());
    }

    /** An endpoint that passes its validation is left alone. */
    @Test
    public void validate_acceptedEndpoint_doesNotThrow() throws Exception {
        final PublishingEndPoint endpoint = mock(PublishingEndPoint.class);

        EndpointResource.validate(endpoint, mock(User.class));
    }
}

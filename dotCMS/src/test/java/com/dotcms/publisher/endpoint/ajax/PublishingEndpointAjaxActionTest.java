package com.dotcms.publisher.endpoint.ajax;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.UnitTestBase;
import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessage;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.liferay.portal.model.User;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

/**
 * Tests that the legacy endpoint screen still tells the admin when a saved endpoint's connection
 * check failed, since that screen only shows system messages and not the REST response.
 */
public class PublishingEndpointAjaxActionTest extends UnitTestBase {

    /** A validation warning is pushed as a warning system message to the user who saved. */
    @Test
    public void notifyValidationWarning_pushesWarningToSavingUser() throws Exception {
        final SystemMessageEventUtil messageEvents = mock(SystemMessageEventUtil.class);

        PublishingEndpointAjaxAction.notifyValidationWarning(
                endpointWarning("AWS rejected the access key (InvalidAccessKeyId)."), user("admin-1"), messageEvents);

        final ArgumentCaptor<SystemMessage> message = ArgumentCaptor.forClass(SystemMessage.class);
        final ArgumentCaptor<List<String>> users = ArgumentCaptor.forClass(List.class);
        verify(messageEvents).pushMessage(message.capture(), users.capture());
        assertEquals("AWS rejected the access key (InvalidAccessKeyId).", message.getValue().getMessage());
        assertEquals(MessageSeverity.WARNING, message.getValue().getSeverity());
        assertEquals(List.of("admin-1"), users.getValue());
    }

    /** Without a warning nothing is pushed. */
    @Test
    public void notifyValidationWarning_noWarning_pushesNothing() throws Exception {
        final SystemMessageEventUtil messageEvents = mock(SystemMessageEventUtil.class);

        PublishingEndpointAjaxAction.notifyValidationWarning(endpointWarning(null), user("admin-1"), messageEvents);

        verify(messageEvents, never()).pushMessage(any(SystemMessage.class), anyList());
    }

    /** Builds an endpoint whose validation has run and left the given warning, or none when null. */
    private static PublishingEndPoint endpointWarning(final String warning) throws Exception {
        final PublishingEndPoint endpoint = new PublishingEndPoint() {
            @Override
            public Class getPublisher() {
                return null;
            }

            @Override
            public void validatePublishingEndPoint() {
                setValidationWarning(warning);
            }
        };
        endpoint.validatePublishingEndPoint();
        return endpoint;
    }

    private static User user(final String userId) {
        final User user = mock(User.class);
        when(user.getUserId()).thenReturn(userId);
        return user;
    }
}

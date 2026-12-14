package com.dotmarketing.portlets.contentlet.business;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotmarketing.business.APILocator;
import com.liferay.portal.model.User;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for the post-hooks {@link ContentletAPIInterceptor#esSearch} notifies (#38914).
 */
public class ContentletAPIInterceptorEsSearchHookTest {

    /**
     * Method to test: {@link ContentletAPIInterceptor#esSearch(String, boolean, User, boolean)}.
     * Given Scenario: a registered post-hook and a delegate {@link ContentletAPI} that answers the
     *          search.
     * ExpectedResult: the post-hook is notified through {@code esSearch}, once, with the same
     *          arguments, and never through {@code esSearchRaw}, which belongs to the raw search.
     */
    @Test
    public void testEsSearch_WhenPostHookRegistered_ShouldNotifyEsSearchNotEsSearchRaw() throws Exception {
        final ContentletAPI delegate = mock(ContentletAPI.class);
        final ContentletAPIPostHook post = mock(ContentletAPIPostHook.class);
        final User user = mock(User.class);

        try (MockedStatic<APILocator> locator = mockStatic(APILocator.class)) {
            locator.when(APILocator::getContentletAPIImpl).thenReturn(delegate);
            final ContentletAPIInterceptor interceptor = new ContentletAPIInterceptor();
            interceptor.addPostHook(post);

            interceptor.esSearch("{}", true, user, false);
        }

        verify(post, times(1)).esSearch("{}", true, user, false);
        verify(post, never()).esSearchRaw(anyString(), anyBoolean(), any(User.class), anyBoolean());
    }
}

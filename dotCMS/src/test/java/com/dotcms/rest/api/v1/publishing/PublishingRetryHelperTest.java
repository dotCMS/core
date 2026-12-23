package com.dotcms.rest.api.v1.publishing;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublisherAPI;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.business.EnvironmentAPI;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.exception.DotDataException;
import com.liferay.portal.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Recording who retried a bundle must never block the retry itself: the legacy retry path
 * ({@code RemotePublishAjaxAction}) only logs a warning when it cannot record it.
 */
class PublishingRetryHelperTest {

    private static final String BUNDLE_ID = "01ABCDEFGHJKMNPQRSTVWXYZ00";

    private BundleAPI bundleAPI;
    private PublishingRetryHelper helper;
    private User user;

    @BeforeEach
    void setUp() {
        bundleAPI = mock(BundleAPI.class);
        helper = new PublishingRetryHelper(mock(PublisherAPI.class), mock(PublishAuditAPI.class), bundleAPI,
                mock(EnvironmentAPI.class), mock(PublishingEndPointAPI.class), mock(PermissionAPI.class));
        user = mock(User.class);
        when(user.getUserId()).thenReturn("dotcms.org.1");
    }

    /**
     * Given: a bundle whose row cannot be saved
     * When:  the retrying user is recorded as who pushed it
     * Should: not throw, so the retry goes on.
     */
    @Test
    void recordPusher_whenTheBundleCannotBeSaved_doesNotThrow() throws Exception {
        final Bundle bundle = new Bundle();
        bundle.setId(BUNDLE_ID);
        when(bundleAPI.getBundleById(BUNDLE_ID)).thenReturn(bundle);
        doThrow(new DotDataException("database down")).when(bundleAPI).updateBundle(any(Bundle.class));

        assertDoesNotThrow(() -> helper.recordPusher(BUNDLE_ID, user));
    }

    /**
     * Given: a bundle that cannot be read
     * When:  the retrying user is recorded as who pushed it
     * Should: not throw, so the retry goes on.
     */
    @Test
    void recordPusher_whenTheBundleCannotBeRead_doesNotThrow() throws Exception {
        when(bundleAPI.getBundleById(BUNDLE_ID)).thenThrow(new DotDataException("database down"));

        assertDoesNotThrow(() -> helper.recordPusher(BUNDLE_ID, user));
    }

    /**
     * Given: a bundle that can be saved
     * When:  the retrying user is recorded as who pushed it
     * Should: save the bundle with that user as who pushed it.
     */
    @Test
    void recordPusher_savesTheRetryingUserAsWhoPushedIt() throws Exception {
        final Bundle bundle = new Bundle();
        bundle.setId(BUNDLE_ID);
        when(bundleAPI.getBundleById(BUNDLE_ID)).thenReturn(bundle);

        helper.recordPusher(BUNDLE_ID, user);

        verify(bundleAPI).updateBundle(bundle);
        assertEquals("dotcms.org.1", bundle.getPushedBy());
    }
}

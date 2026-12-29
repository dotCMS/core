package com.dotcms.publisher.bundle.business;

import com.dotcms.IntegrationTestBase;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.BundleDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.integritycheckers.FolderIntegrityChecker;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publishing.GenerateBundlePublisher;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import org.junit.Before;
import org.junit.Test;

import java.util.Date;
import java.util.List;
import java.util.UUID;

import static com.dotcms.util.CollectionsUtils.list;
import static com.dotcms.util.CollectionsUtils.set;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BundleFactoryImplTest extends IntegrationTestBase {

    BundleFactoryImpl bundleFactoryimpl;

    @Before
    public void setup() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Method to test: {@link BundleFactoryImpl#findUnsendBundles(String, int, int)}
     * Given Scenario: Admin should be able to view all the bundles regardless of the user who create it
     * ExpectedResult: Admin Role should be able to view/edit all the bundles.
     *
     */
    @Test
    public void test_findUnsendBundles_adminShouldBeAbleToSeeAllBundles() throws DotDataException, DotSecurityException {
        bundleFactoryimpl = new BundleFactoryImpl();

        //create an admin user and a user with limited permissions
        final User user = mockAdminUser();
        final User limitedUser = TestUserUtils.getChrisPublisherUser();

        //create the unsend bundle
        final String bundleIdAdmin = insertPublishingBundle(limitedUser.getUserId(),null);

        //Call the method to test
        //The admin user should be able to see all bundles
        final List<Bundle> data = bundleFactoryimpl.findUnsendBundles(user.getUserId(), 100, 0);

        //Assert that the bundle is returned
        assertNotNull(data);
        assertTrue(data.stream().anyMatch(bundle -> bundle.getId().equals(bundleIdAdmin)));
    }

    /**
     * Method to test: {@link BundleFactoryImpl#saveBundle(Bundle)} and {@link BundleFactoryImpl#getBundleById(String)}
     * Given Scenario: a bundle saved with the id of the user who pushed it
     * ExpectedResult: reading it back gives the same pusher (#38074).
     */
    @Test
    public void test_saveBundle_persistsPushedBy() throws DotDataException, DotSecurityException {
        bundleFactoryimpl = new BundleFactoryImpl();
        final User pusher = TestUserUtils.getChrisPublisherUser();
        final Bundle bundle = newBundle(TestUserUtils.getAdminUser().getUserId());
        bundle.setPushedBy(pusher.getUserId());

        bundleFactoryimpl.saveBundle(bundle);
        try {
            assertEquals(pusher.getUserId(), bundleFactoryimpl.getBundleById(bundle.getId()).getPushedBy());
        } finally {
            bundleFactoryimpl.deleteBundle(bundle.getId());
        }
    }

    /**
     * Method to test: {@link BundleFactoryImpl#updateBundle(Bundle)}
     * Given Scenario: a bundle pushed by one user, then retried by another
     * ExpectedResult: the update replaces the pusher with the second user.
     */
    @Test
    public void test_updateBundle_replacesPushedBy() throws DotDataException, DotSecurityException {
        bundleFactoryimpl = new BundleFactoryImpl();
        final Bundle bundle = newBundle(TestUserUtils.getAdminUser().getUserId());
        bundle.setPushedBy(TestUserUtils.getAdminUser().getUserId());
        bundleFactoryimpl.saveBundle(bundle);
        try {
            final String retrier = TestUserUtils.getChrisPublisherUser().getUserId();
            bundle.setPushedBy(retrier);

            bundleFactoryimpl.updateBundle(bundle);

            assertEquals(retrier, bundleFactoryimpl.getBundleById(bundle.getId()).getPushedBy());
        } finally {
            bundleFactoryimpl.deleteBundle(bundle.getId());
        }
    }

    /**
     * Method to test: {@link BundleFactoryImpl#updateBundle(Bundle)}
     * Given Scenario: a bundle pushed by one user, then updated by code that does not set a pusher
     * ExpectedResult: the stored pusher is kept, not cleared.
     */
    @Test
    public void test_updateBundle_withoutPushedBy_keepsTheStoredPusher() throws DotDataException, DotSecurityException {
        bundleFactoryimpl = new BundleFactoryImpl();
        final String pusher = TestUserUtils.getChrisPublisherUser().getUserId();
        final Bundle bundle = newBundle(TestUserUtils.getAdminUser().getUserId());
        bundle.setPushedBy(pusher);
        bundleFactoryimpl.saveBundle(bundle);
        try {
            bundle.setPushedBy(null);
            bundle.setName(bundle.getName() + "-renamed");

            bundleFactoryimpl.updateBundle(bundle);

            final Bundle stored = bundleFactoryimpl.getBundleById(bundle.getId());
            assertEquals(bundle.getName(), stored.getName());
            assertEquals(pusher, stored.getPushedBy());
        } finally {
            bundleFactoryimpl.deleteBundle(bundle.getId());
        }
    }

    /**
     * Method to test: {@link BundleFactoryImpl#getBundleById(String)}
     * Given Scenario: a bundle row with no pusher, as every bundle saved before #38074 has
     * ExpectedResult: the bundle reads back with a null pusher.
     */
    @Test
    public void test_getBundleById_withoutPushedBy_isNull() throws DotDataException {
        bundleFactoryimpl = new BundleFactoryImpl();
        final String id = insertPublishingBundle(TestUserUtils.getAdminUser().getUserId(), null);
        try {
            assertNull(bundleFactoryimpl.getBundleById(id).getPushedBy());
        } finally {
            bundleFactoryimpl.deleteBundle(id);
        }
    }

    /**
     * A new unsent bundle, not saved yet.
     *
     * @param ownerId the user who created it
     * @return the bundle
     */
    private static Bundle newBundle(final String ownerId) {
        final Bundle bundle = new Bundle();
        bundle.setId(UUIDGenerator.generateUuid());
        bundle.setName("pushedByBundle" + System.nanoTime());
        bundle.setForcePush(false);
        bundle.setOwner(ownerId);
        return bundle;
    }

    private String insertPublishingBundle(final String userId, final Date publishDate)
            throws DotDataException {
        final String uuid = UUIDGenerator.generateUuid();
        final Bundle bundle = new Bundle();
        bundle.setId(uuid);
        bundle.setName("testBundle"+System.currentTimeMillis());
        bundle.setForcePush(false);
        bundle.setOwner(userId);
        bundle.setPublishDate(publishDate);
        APILocator.getBundleAPI().saveBundle(bundle);
        return uuid;
    }
    private User mockAdminUser() {
        final User adminUser = mock(User.class);
        when(adminUser.getUserId()).thenReturn("dotcms.org.1");
        when(adminUser.getEmailAddress()).thenReturn("admin@dotcms.com");
        when(adminUser.getFirstName()).thenReturn("Admin");
        when(adminUser.getLastName()).thenReturn("User");
        when(adminUser.isAdmin()).thenReturn(true);
        return adminUser;
    }
}

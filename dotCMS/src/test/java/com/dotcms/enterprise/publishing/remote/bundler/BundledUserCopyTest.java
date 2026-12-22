package com.dotcms.enterprise.publishing.remote.bundler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.liferay.portal.model.User;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UserBundler#copyForBundle(User)}: the copy of a user that goes into a bundle
 * file. The field-by-field behaviour of the copy is tested in {@code UserCopiesTest}.
 */
class BundledUserCopyTest {

    /**
     * Given: a user with a stored password, a password-reset token and a remember-me token
     * When: the copy for the bundle is made
     * Should: return another instance of the same user with none of those values.
     */
    @Test
    void copyForBundle_returnsACopyWithoutCredentials() {
        final User user = new User("user-for-copy");
        user.setCompanyId("dotcms.org");
        user.setLanguageId("en_US");
        user.setTimeZoneId("UTC");
        user.setPassword("stored-value");
        user.setIcqId("reset-value");
        user.setRememberMeToken("remember-me-value");

        final User copy = UserBundler.copyForBundle(user);

        assertNotSame(user, copy, "the copy must be a new instance");
        assertEquals(user.getUserId(), copy.getUserId());
        assertNull(copy.getPassword(), "the bundled copy must hold no password");
        assertNull(copy.getIcqId(), "the bundled copy must hold no password-reset token");
        assertNull(copy.getRememberMeToken(), "the bundled copy must hold no remember-me token");
    }
}

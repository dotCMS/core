package com.dotcms.enterprise.publishing.remote.bundler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.liferay.portal.model.User;
import java.util.Date;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UserBundler#copyForBundle(User)}: the copy of a user that goes into a bundle
 * file.
 */
class BundledUserCopyTest {

    private static final String STORED_PASSWORD = "stored-password-value";
    private static final String RESET_TOKEN = "reset-token-value";
    private static final String REMEMBER_ME_TOKEN = "remember-me-token-value";

    /**
     * Given: a user with a stored password
     * When: the copy for the bundle is made
     * Should: carry no password.
     */
    @Test
    void copyForBundle_leavesThePasswordOut() {
        final User copy = UserBundler.copyForBundle(storedUser());

        assertNull(copy.getPassword(), "the bundled copy must carry no password");
    }

    /**
     * Given: a user with a pending password-reset token and a remember-me token
     * When: the copy for the bundle is made
     * Should: carry neither token.
     */
    @Test
    void copyForBundle_leavesTheLoginTokensOut() {
        final User copy = UserBundler.copyForBundle(storedUser());

        assertNull(copy.getIcqId(), "the bundled copy must carry no password-reset token");
        assertNull(copy.getRememberMeToken(), "the bundled copy must carry no remember-me token");
    }

    /**
     * Given: a user with every field the receiver uses set
     * When: the copy for the bundle is made
     * Should: carry the same values for all of them.
     */
    @Test
    void copyForBundle_keepsTheOtherFields() {
        final User user = storedUser();

        final User copy = UserBundler.copyForBundle(user);

        assertEquals(user.getUserId(), copy.getUserId());
        assertEquals(user.getCompanyId(), copy.getCompanyId());
        assertEquals(user.getEmailAddress(), copy.getEmailAddress());
        assertEquals(user.getFirstName(), copy.getFirstName());
        assertEquals(user.getLastName(), copy.getLastName());
        assertEquals(user.getLanguageId(), copy.getLanguageId());
        assertEquals(user.getTimeZoneId(), copy.getTimeZoneId());
        assertEquals(user.getActive(), copy.getActive());
        assertEquals(user.getPasswordEncrypted(), copy.getPasswordEncrypted());
        assertEquals(user.getCreateDate(), copy.getCreateDate());
        assertEquals(user.getModificationDate(), copy.getModificationDate());
    }

    /**
     * Given: a user with a stored password
     * When: the copy for the bundle is made
     * Should: return another instance and leave the given user, and its password, as they were.
     */
    @Test
    void copyForBundle_leavesTheGivenUserUnchanged() {
        final User user = storedUser();

        final User copy = UserBundler.copyForBundle(user);

        assertNotSame(user, copy, "the copy must be a new instance");
        assertEquals(STORED_PASSWORD, user.getPassword(),
                "the given user must keep its password");
        assertEquals(RESET_TOKEN, user.getIcqId(), "the given user must keep its reset token");
        assertEquals(REMEMBER_ME_TOKEN, user.getRememberMeToken(),
                "the given user must keep its remember-me token");
    }

    private static User storedUser() {
        final User user = new User("user-for-copy");
        user.setCompanyId("dotcms.org");
        user.setPassword(STORED_PASSWORD);
        user.setPasswordEncrypted(true);
        user.setIcqId(RESET_TOKEN);
        user.setRememberMeToken(REMEMBER_ME_TOKEN);
        user.setEmailAddress("copy@example.com");
        user.setFirstName("First");
        user.setLastName("Last");
        user.setLanguageId("en_US");
        user.setTimeZoneId("UTC");
        user.setActive(true);
        user.setCreateDate(new Date(1_000_000L));
        user.setModificationDate(new Date(2_000_000L));
        return user;
    }
}

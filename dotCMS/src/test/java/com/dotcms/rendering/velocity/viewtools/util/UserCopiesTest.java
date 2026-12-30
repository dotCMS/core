package com.dotcms.rendering.velocity.viewtools.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.liferay.portal.model.User;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UserCopies#withoutCredentials(User)}: the detached copy of a user that leaves
 * the credential fields out.
 */
class UserCopiesTest {

    private static final String STORED_VALUE = "stored-value";
    private static final String RESET_VALUE = "reset-value";
    private static final String REMEMBER_ME_VALUE = "remember-me-value";

    /**
     * Given: no user
     * When: the copy is made
     * Should: return null.
     */
    @Test
    void withoutCredentials_returnsNullForNoUser() {
        assertNull(UserCopies.withoutCredentials(null));
    }

    /**
     * Given: a user with a stored password
     * When: the copy is made
     * Should: leave the password out of the copy.
     */
    @Test
    void withoutCredentials_leavesThePasswordOut() {
        final User copy = UserCopies.withoutCredentials(userWithCredentials());

        assertNull(copy.getPassword(), "the copy must hold no password");
    }

    /**
     * Given: a user with a pending password-reset token and a remember-me token
     * When: the copy is made
     * Should: leave both tokens out of the copy.
     */
    @Test
    void withoutCredentials_leavesTheLoginTokensOut() {
        final User copy = UserCopies.withoutCredentials(userWithCredentials());

        assertNull(copy.getIcqId(), "the copy must hold no password-reset token");
        assertNull(copy.getRememberMeToken(), "the copy must hold no remember-me token");
        assertNull(copy.getSkinId(), "the copy must hold no remember-me token");
    }

    /**
     * Given: a user with its profile fields set
     * When: the copy is made
     * Should: keep the same values for all of them.
     */
    @Test
    void withoutCredentials_keepsTheProfileFields() {
        final User user = userWithCredentials();

        final User copy = UserCopies.withoutCredentials(user);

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
    }

    /**
     * Given: a user with a modification date
     * When: the copy is made
     * Should: keep that date, which the user's own clone leaves out.
     */
    @Test
    void withoutCredentials_keepsTheModificationDate() {
        final User user = userWithCredentials();

        final User copy = UserCopies.withoutCredentials(user);

        assertEquals(user.getModificationDate(), copy.getModificationDate());
    }

    /**
     * Given: a user with additional info
     * When: the copy is made
     * Should: give the copy its own map with the same entries, so a change to one does not reach
     * the other.
     */
    @Test
    void withoutCredentials_copiesTheAdditionalInfoAsItsOwnMap() {
        final User user = userWithCredentials();

        final User copy = UserCopies.withoutCredentials(user);

        assertEquals(user.getAdditionalInfo(), copy.getAdditionalInfo());
        assertNotSame(user.getAdditionalInfo(), copy.getAdditionalInfo(),
                "the copy must have its own additional info map");
        copy.getAdditionalInfo().put("added-to-copy", "value");
        assertNull(user.getAdditionalInfo().get("added-to-copy"),
                "a change to the copy's map must not reach the given user");
    }

    /**
     * Given: a user with no additional info
     * When: the copy is made
     * Should: give the copy no additional info either.
     */
    @Test
    void withoutCredentials_keepsNoAdditionalInfoAsNone() {
        final User user = userWithCredentials();
        user.setAdditionalInfo(null);

        final User copy = UserCopies.withoutCredentials(user);

        assertNull(copy.getAdditionalInfo());
    }

    /**
     * Given: a user with credentials
     * When: the copy is made
     * Should: return another instance and leave the given user, and its credentials, as they
     * were.
     */
    @Test
    void withoutCredentials_leavesTheGivenUserUnchanged() {
        final User user = userWithCredentials();

        final User copy = UserCopies.withoutCredentials(user);

        assertNotSame(user, copy, "the copy must be a new instance");
        assertEquals(STORED_VALUE, user.getPassword(), "the given user must keep its password");
        assertEquals(RESET_VALUE, user.getIcqId(), "the given user must keep its reset token");
        assertEquals(REMEMBER_ME_VALUE, user.getRememberMeToken(),
                "the given user must keep its remember-me token");
    }

    private static User userWithCredentials() {
        final User user = new User("user-for-copy");
        user.setCompanyId("dotcms.org");
        user.setPassword(STORED_VALUE);
        user.setPasswordEncrypted(true);
        user.setIcqId(RESET_VALUE);
        user.setRememberMeToken(REMEMBER_ME_VALUE);
        user.setEmailAddress("copy@example.com");
        user.setFirstName("First");
        user.setLastName("Last");
        user.setLanguageId("en_US");
        user.setTimeZoneId("UTC");
        user.setActive(true);
        user.setCreateDate(new Date(1_000_000L));
        user.setModificationDate(new Date(2_000_000L));
        final Map<String, Object> additionalInfo = new HashMap<>();
        additionalInfo.put("department", "Marketing");
        user.setAdditionalInfo(additionalInfo);
        return user;
    }
}

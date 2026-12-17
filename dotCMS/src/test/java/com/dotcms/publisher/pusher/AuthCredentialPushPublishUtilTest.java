package com.dotcms.publisher.pusher;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.bean.impl.PushPublishingEndPoint;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.Test;

/**
 * Unit tests for {@link AuthCredentialPushPublishUtil}.
 */
public class AuthCredentialPushPublishUtilTest {

    private static final String ENDPOINT_KEY = "c2VjcmV0LWtleS1kaWdlc3QtdmFsdWU=";

    /**
     * Given: the key sent in the request is the same as the endpoint key
     * Expected: the keys match
     */
    @Test
    public void test_keyMatches_sameKey_returnsTrue() {
        assertTrue(AuthCredentialPushPublishUtil.keyMatches(ENDPOINT_KEY, ENDPOINT_KEY));
    }

    /**
     * Given: a key with the same length as the endpoint key but different content
     * Expected: the keys don't match
     */
    @Test
    public void test_keyMatches_differentKeySameLength_returnsFalse() {
        final String otherKey = "X" + ENDPOINT_KEY.substring(1);
        assertFalse(AuthCredentialPushPublishUtil.keyMatches(otherKey, ENDPOINT_KEY));
    }

    /**
     * Given: a key that only shares a prefix with the endpoint key
     * Expected: the keys don't match
     */
    @Test
    public void test_keyMatches_prefixOfKey_returnsFalse() {
        final String prefix = ENDPOINT_KEY.substring(0, ENDPOINT_KEY.length() - 4);
        assertFalse(AuthCredentialPushPublishUtil.keyMatches(prefix, ENDPOINT_KEY));
    }

    /**
     * Given: a key that differs from the endpoint key only in letter case
     * Expected: the keys don't match
     */
    @Test
    public void test_keyMatches_differentCase_returnsFalse() {
        assertFalse(AuthCredentialPushPublishUtil.keyMatches(ENDPOINT_KEY.toLowerCase(), ENDPOINT_KEY));
    }

    /**
     * Given: the request has no key (no Authorization header)
     * Expected: the keys don't match
     */
    @Test
    public void test_keyMatches_emptyKey_returnsFalse() {
        assertFalse(AuthCredentialPushPublishUtil.keyMatches("", ENDPOINT_KEY));
    }

    /**
     * Given: a null key on either side
     * Expected: the keys don't match and no exception is thrown
     */
    @Test
    public void test_keyMatches_nullKey_returnsFalse() {
        assertFalse(AuthCredentialPushPublishUtil.keyMatches(null, ENDPOINT_KEY));
        assertFalse(AuthCredentialPushPublishUtil.keyMatches(ENDPOINT_KEY, null));
    }

    @After
    public void resetJwtSwitch() {
        Config.setProperty("USE_JWT_TOKEN_IN_PUSH_PUBLISH", true);
    }

    private static PublishingEndPoint endpointWithKey(final String key) {
        final PublishingEndPoint endpoint = new PushPublishingEndPoint();
        endpoint.setId("endpoint-without-usable-key");
        endpoint.setAuthKey(key);
        return endpoint;
    }

    private static void assertNoRequestToken(final String key) {
        for (final boolean useJwt : new boolean[] {true, false}) {
            Config.setProperty("USE_JWT_TOKEN_IN_PUSH_PUBLISH", useJwt);
            assertFalse("no token expected for key '" + key + "' with JWT=" + useJwt,
                    AuthCredentialPushPublishUtil.INSTANCE.getRequestToken(endpointWithKey(key)).isPresent());
        }
    }

    /**
     * Given: an endpoint whose key is empty
     * Expected: no request token, with the JWT path on or off, and no exception thrown
     */
    @Test
    public void test_getRequestToken_emptyKey_returnsEmpty() {
        assertNoRequestToken("");
    }

    /**
     * Given: an endpoint whose key is made only of spaces
     * Expected: no request token, with the JWT path on or off, and no exception thrown
     */
    @Test
    public void test_getRequestToken_blankKey_returnsEmpty() {
        assertNoRequestToken("   ");
    }

    /**
     * Given: an endpoint whose key was replaced by the expired or invalid marker after the
     * receiver refused it
     * Expected: no request token, with the JWT path on or off, and no exception thrown
     */
    @Test
    public void test_getRequestToken_expiredOrInvalidMarkerKey_returnsEmpty() {
        assertNoRequestToken(AuthCredentialPushPublishUtil.EXPIRED_TOKEN_ERROR_KEY);
        assertNoRequestToken(AuthCredentialPushPublishUtil.INVALID_TOKEN_ERROR_KEY);
    }
}

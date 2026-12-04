package com.dotcms.saml.utils;

import com.dotcms.saml.IdentityProviderConfiguration;
import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Proxy;

/**
 * The id at the end of the assertion consumer and logout URLs, for each combination of the
 * {@code dotcms.saml.use.idp.config.id} flag and the {@code idp.config.identifier} property.
 */
public class TestIdpConfigIdentifier {

    private static final String HOST_ID = "8a7d5e23-da1e-420a-b4f0-471e7da8ea2d";
    private static final String CONFIG_IDENTIFIER = "f3c2a6de-7b1e-4c55-a0d4-6e2f9b1c8a77";

    /** C8: flag on and identifier set → the identifier, as the ACS URL has always used. */
    @Test
    public void configIdentifierIsUsedWhenTheFlagIsOnAndThePropertyIsSet() {

        Assert.assertEquals(CONFIG_IDENTIFIER, IdpConfigIdentifier.of(idp(CONFIG_IDENTIFIER), () -> true));
    }

    /** C8: flag on, no identifier → the host id. */
    @Test
    public void hostIdIsUsedWhenTheFlagIsOnButNoPropertyIsSet() {

        Assert.assertEquals(HOST_ID, IdpConfigIdentifier.of(idp(null), () -> true));
    }

    /** C8: flag off → the host id, even when an identifier is set. */
    @Test
    public void hostIdIsUsedWhenTheFlagIsOffEvenIfThePropertyIsSet() {

        Assert.assertEquals(HOST_ID, IdpConfigIdentifier.of(idp(CONFIG_IDENTIFIER), () -> false));
    }

    /** C8: flag off, no identifier → the host id. */
    @Test
    public void hostIdIsUsedWhenTheFlagIsOffAndNoPropertyIsSet() {

        Assert.assertEquals(HOST_ID, IdpConfigIdentifier.of(idp(null), () -> false));
    }

    /** C8: configurations without an identifier never read the flag (so never touch {@code Config}). */
    @Test
    public void flagIsNotReadWhenNoPropertyIsSet() {

        Assert.assertEquals(HOST_ID, IdpConfigIdentifier.of(idp(null), () -> {
            throw new AssertionError("the flag must not be read");
        }));
    }

    /** C11: a blank identifier counts as not set, so the URL never ends in an empty segment. */
    @Test
    public void hostIdIsUsedWhenTheConfigIdentifierIsBlank() {

        Assert.assertEquals(HOST_ID, IdpConfigIdentifier.of(idp(""), () -> true));
        Assert.assertEquals(HOST_ID, IdpConfigIdentifier.of(idp("   "), () -> true));
    }

    /** A configuration for {@link #HOST_ID}, with an optional {@code idp.config.identifier}. */
    private static IdentityProviderConfiguration idp(final String configIdentifier) {

        return (IdentityProviderConfiguration) Proxy.newProxyInstance(TestIdpConfigIdentifier.class.getClassLoader(),
                new Class<?>[]{IdentityProviderConfiguration.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getId":
                            return HOST_ID;
                        case "containsOptionalProperty":
                            return null != configIdentifier && IdpConfigIdentifier.IDP_CONFIG_IDENTIFIER.equals(args[0]);
                        case "getOptionalProperty":
                            return IdpConfigIdentifier.IDP_CONFIG_IDENTIFIER.equals(args[0]) ? configIdentifier : null;
                        default:
                            return null;
                    }
                });
    }
}

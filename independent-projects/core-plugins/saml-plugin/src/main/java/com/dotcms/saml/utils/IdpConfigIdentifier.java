package com.dotcms.saml.utils;

import com.dotcms.saml.IdentityProviderConfiguration;
import com.dotmarketing.util.Config;
import org.apache.commons.lang.StringUtils;

import java.util.function.BooleanSupplier;

/**
 * The id that names an IdP configuration in the URLs the IdP calls back: the last path segment of the
 * assertion consumer and logout URLs ({@code /dotsaml/login/{id}}, {@code /dotsaml/logout/{id}}).
 *
 * It is the identifier of the host the configuration was built for, unless {@code dotcms.saml.use.idp.config.id}
 * is on and the configuration sets {@code idp.config.identifier}: then it is that identifier. Anything that has to
 * recognize the configuration on the IdP's return, such as the request-binding cookie, must use this id, because
 * the configuration found from the return URL may belong to a different host than the one the login started on.
 *
 * @author dotCMS
 */
public final class IdpConfigIdentifier {

    public static final String USE_IDP_CONFIG_ID = "dotcms.saml.use.idp.config.id";
    public static final String IDP_CONFIG_IDENTIFIER = "idp.config.identifier";

    /** Reads {@code dotcms.saml.use.idp.config.id}, off by default. */
    static final BooleanSupplier USE_IDP_CONFIG_ID_FROM_CONFIG =
            () -> Config.getBooleanProperty(USE_IDP_CONFIG_ID, false);

    private IdpConfigIdentifier() {
        // utility class
    }

    /**
     * Returns the id the IdP's return URLs carry for this configuration.
     *
     * @param identityProviderConfiguration {@link IdentityProviderConfiguration}
     * @return the configured {@code idp.config.identifier} when it is in use, otherwise the configuration's host id
     */
    public static String of(final IdentityProviderConfiguration identityProviderConfiguration) {

        return of(identityProviderConfiguration, USE_IDP_CONFIG_ID_FROM_CONFIG);
    }

    /**
     * Returns the id the IdP's return URLs carry for this configuration, with the flag supplied by the caller.
     * The flag is only read when the configuration sets {@code idp.config.identifier}. A blank identifier counts
     * as not set, so it can't produce an empty {@code /dotsaml/login/} URL.
     *
     * @param identityProviderConfiguration {@link IdentityProviderConfiguration}
     * @param useIdpConfigId                whether {@code dotcms.saml.use.idp.config.id} is on
     * @return the configured {@code idp.config.identifier} when it is in use, otherwise the configuration's host id
     */
    static String of(final IdentityProviderConfiguration identityProviderConfiguration,
                     final BooleanSupplier useIdpConfigId) {

        if (identityProviderConfiguration.containsOptionalProperty(IDP_CONFIG_IDENTIFIER)) {

            final Object identifier = identityProviderConfiguration.getOptionalProperty(IDP_CONFIG_IDENTIFIER);
            if (null != identifier && StringUtils.isNotBlank(identifier.toString()) && useIdpConfigId.getAsBoolean()) {

                return identifier.toString();
            }
        }

        return identityProviderConfiguration.getId();
    }
}

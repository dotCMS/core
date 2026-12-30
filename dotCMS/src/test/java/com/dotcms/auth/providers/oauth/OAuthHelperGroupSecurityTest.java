package com.dotcms.auth.providers.oauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.auth.providers.oauth.provider.OAuthProvider;
import com.dotcms.auth.providers.oauth.provider.OIDCProvider;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.Type;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;
import com.liferay.portal.model.User;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Pins the default-closed group→role security model in
 * {@code OAuthHelper.applyProviderGroups}: only IdP groups with an explicit
 * groupMappings entry resolve to dotCMS roles by default. Passthrough of unmapped
 * group names (which would let an IdP group literally named "CMS Administrator"
 * grant the admin role) requires the explicit {@code allowUnmappedGroups=true}
 * opt-in, and the optional {@code groupFilterPattern} regex allow-list constrains
 * the final role key — failing closed on an unparseable pattern.
 */
class OAuthHelperGroupSecurityTest {

    private static final String ROLE_STRATEGY_PROP = "OAUTH_BUILD_ROLES_STRATEGY";

    /** Role key of the dotCMS administrator — a group named this must not auto-grant. */
    private static final String ADMIN_ROLE_KEY = "CMS Administrator";

    // ---------- tests ----------

    @Test
    void unmappedGroupNamedLikeAdminRole_skippedByDefault() throws Exception {
        final Role adminRole = role(ADMIN_ROLE_KEY);
        final Role mappedRole = role("CMS-Mapped-Admin");
        final RoleApiMocks roles = roleApiMocks(adminRole, mappedRole);
        // "CMS Administrator" has NO mapping entry; "mapped-admins" does.
        final OAuthAppConfig config = ssoConfig(Map.of(
                "buildRolesStrategy", "ALL",
                "groupMappings", "[{\"idpGroup\":\"mapped-admins\",\"dotcmsRole\":\"CMS-Mapped-Admin\"}]"));

        runExchange(roles, config,
                Set.of(ADMIN_ROLE_KEY, "mapped-admins", "unmapped-editors"));

        // The mapped group resolves to its role...
        verify(roles.api).addRoleToUser(eq(mappedRole), any(User.class));
        // ...while the unmapped groups — including one named after the admin role key —
        // never even reach role lookup.
        verify(roles.api, never()).loadRoleByKey(ADMIN_ROLE_KEY);
        verify(roles.api, never()).loadRoleByKey("unmapped-editors");
        verify(roles.api, never()).addRoleToUser(eq(adminRole), any(User.class));
    }

    @Test
    void allowUnmappedGroupsOptIn_passesUnmappedGroupNamesThrough() throws Exception {
        final Role adminRole = role(ADMIN_ROLE_KEY);
        final RoleApiMocks roles = roleApiMocks(adminRole, role("CMS-Mapped-Admin"));
        final OAuthAppConfig config = ssoConfig(Map.of(
                "buildRolesStrategy", "ALL",
                "allowUnmappedGroups", "true",
                "groupMappings", "[{\"idpGroup\":\"mapped-admins\",\"dotcmsRole\":\"CMS-Mapped-Admin\"}]"));

        runExchange(roles, config, Set.of(ADMIN_ROLE_KEY, "mapped-admins"));

        // Explicit opt-in: the unmapped group name IS tried as a role key and grants the
        // role it happens to match. This is the documented trust trade-off of the flag.
        verify(roles.api).loadRoleByKey(ADMIN_ROLE_KEY);
        verify(roles.api).addRoleToUser(eq(adminRole), any(User.class));
    }

    @Test
    void groupFilterPattern_appliedToFinalRoleKey_afterMapping() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final Role contribRole = role("dotcms-contrib");
        final RoleApiMocks roles = roleApiMocks(editorRole, contribRole);
        final OAuthAppConfig config = ssoConfig(Map.of(
                "buildRolesStrategy", "ALL",
                "allowUnmappedGroups", "true",
                "groupFilterPattern", "^dotcms-",
                "groupMappings", "[{\"idpGroup\":\"any-idp-group\",\"dotcmsRole\":\"dotcms-editor\"}]"));

        runExchange(roles, config, Set.of("any-idp-group", "dotcms-contrib", ADMIN_ROLE_KEY));

        // Mapped role key matches the pattern; unmapped "dotcms-contrib" matches too...
        verify(roles.api).addRoleToUser(eq(editorRole), any(User.class));
        verify(roles.api).addRoleToUser(eq(contribRole), any(User.class));
        // ...but "CMS Administrator" fails the allow-list even with passthrough on.
        verify(roles.api, never()).loadRoleByKey(ADMIN_ROLE_KEY);
    }

    @Test
    void invalidGroupFilterPattern_failsClosed() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final RoleApiMocks roles = roleApiMocks(editorRole);
        final OAuthAppConfig config = ssoConfig(Map.of(
                "buildRolesStrategy", "ALL",
                // Disable the backend baseline role so the blanket never()-assertions below
                // observe ONLY group-derived role assignments.
                "enableBackend", "false",
                // Unparseable regex — must not degrade into "allow everything".
                "groupFilterPattern", "[",
                "groupMappings", "[{\"idpGroup\":\"any-idp-group\",\"dotcmsRole\":\"dotcms-editor\"}]"));

        runExchange(roles, config, Set.of("any-idp-group"));

        // Even the MAPPED group is skipped: an invalid allow-list blocks all
        // group-derived roles until the pattern is fixed.
        verify(roles.api, never()).loadRoleByKey(anyString());
        verify(roles.api, never()).addRoleToUser(any(Role.class), any(User.class));
    }

    @Test
    void groupsFetchContext_carriesResolvedEmail_notLiteralEmailClaim() throws Exception {
        final RoleApiMocks roles = roleApiMocks(role("dotcms-editor"));
        // Entra-style tenant: email comes from upn; the IdP emits no "email" claim at all.
        final OAuthAppConfig config = ssoConfig(Map.of(
                "buildRolesStrategy", "ALL",
                "emailClaim", "upn"));
        final Map<String, Object> userInfo = Map.of("sub", "subject-1", "upn", "jane@corp.example");

        final OAuthProvider provider = runExchange(roles, config, Set.of(), userInfo, "jane@corp.example");

        // The {email} placeholder in groupsUrl reads the "email" key of the map handed to
        // getGroups, so the helper must populate it with the address it resolved for the user.
        final ArgumentCaptor<Map<String, Object>> context = ArgumentCaptor.forClass(Map.class);
        verify(provider).getGroups(eq("access-token"), context.capture());
        assertEquals("jane@corp.example", context.getValue().get("email"));
        assertEquals("subject-1", context.getValue().get("sub"), "original claims must be preserved");
    }

    /** AD FS sends only the subject from userinfo; its groups arrive in the ID token. */
    @Test
    void groupsFromIdToken_mapToRoles_whenUserInfoHasOnlySubject() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final Role adminRole = role(ADMIN_ROLE_KEY);
        final RoleApiMocks roles = roleApiMocks(editorRole, adminRole);

        runOidcLogin(roles, Map.of(), Map.of("sub", "subject-1"),
                Map.of("sub", "subject-1", "groups", List.of("editors", ADMIN_ROLE_KEY)));

        verify(roles.api).addRoleToUser(eq(editorRole), any(User.class));
        // The mapping rules are the same as for userinfo: an unmapped group grants nothing.
        verify(roles.api, never()).loadRoleByKey(ADMIN_ROLE_KEY);
    }

    /** The role key filter also applies to groups that came from the ID token. */
    @Test
    void groupsFromIdToken_areSubjectToGroupFilterPattern() throws Exception {
        final RoleApiMocks roles = roleApiMocks(role("dotcms-editor"));

        runOidcLogin(roles, Map.of("groupFilterPattern", "^other-"), Map.of("sub", "subject-1"),
                Map.of("sub", "subject-1", "groups", List.of("editors")));

        verify(roles.api, never()).loadRoleByKey(anyString());
    }

    /** A configured groups claim name is used for the ID token too. */
    @Test
    void groupsFromIdToken_useConfiguredClaimName() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final RoleApiMocks roles = roleApiMocks(editorRole);

        runOidcLogin(roles, Map.of("groupsClaim", "memberOf"), Map.of("sub", "subject-1"),
                Map.of("sub", "subject-1", "memberOf", List.of("editors")));

        verify(roles.api).addRoleToUser(eq(editorRole), any(User.class));
    }

    /** An empty userinfo claim means "no groups", so the ID token must not add any. */
    @Test
    void groupsFromUserInfo_winOverIdToken_evenWhenEmpty() throws Exception {
        final RoleApiMocks roles = roleApiMocks(role("dotcms-editor"));

        runOidcLogin(roles, Map.of(), Map.of("sub", "subject-1", "groups", List.of()),
                Map.of("sub", "subject-1", "groups", List.of("editors")));

        verify(roles.api, never()).loadRoleByKey(anyString());
    }

    /** AD FS sends a user's only group as a plain string instead of a list. */
    @Test
    void singleStringGroupFromIdToken_mapsToRole() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final RoleApiMocks roles = roleApiMocks(editorRole);

        runOidcLogin(roles, Map.of(), Map.of("sub", "subject-1"),
                Map.of("sub", "subject-1", "groups", "editors"));

        verify(roles.api).addRoleToUser(eq(editorRole), any(User.class));
    }

    /** A plain string from userinfo is one group too, and it is not split on separators. */
    @Test
    void singleStringGroupFromUserInfo_mapsToRole_withoutSplitting() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final RoleApiMocks roles = roleApiMocks(editorRole);
        final Map<String, Object> idToken = Map.of("sub", "subject-1");

        runOidcLogin(roles, Map.of(), Map.of("sub", "subject-1", "groups", "editors"), idToken);
        verify(roles.api).addRoleToUser(eq(editorRole), any(User.class));

        final RoleApiMocks unsplit = roleApiMocks(editorRole);
        runOidcLogin(unsplit, Map.of(), Map.of("sub", "subject-1", "groups", "editors,authors"), idToken);
        verify(unsplit.api, never()).loadRoleByKey(anyString());
    }

    /** A blank string names no group, even when unmapped group names are allowed through. */
    @Test
    void blankStringGroup_mapsToNothing() throws Exception {
        final RoleApiMocks roles = roleApiMocks(role("dotcms-editor"));

        runOidcLogin(roles, Map.of("allowUnmappedGroups", "true"), Map.of("sub", "subject-1"),
                Map.of("sub", "subject-1", "groups", "  "));

        verify(roles.api, never()).loadRoleByKey(anyString());
    }

    /** An explicit null in userinfo counts as a missing claim, so the ID token groups are used. */
    @Test
    void nullGroupsInUserInfo_fallBackToIdToken() throws Exception {
        final Role editorRole = role("dotcms-editor");
        final RoleApiMocks roles = roleApiMocks(editorRole);
        final Map<String, Object> userInfo = new HashMap<>(Map.of("sub", "subject-1"));
        userInfo.put("groups", null);

        runOidcLogin(roles, Map.of(), userInfo,
                Map.of("sub", "subject-1", "groups", List.of("editors")));

        verify(roles.api).addRoleToUser(eq(editorRole), any(User.class));
    }

    /**
     * A configured groups URL is used ahead of the ID token groups. The URL asks for an email the
     * user does not have, so taking the URL path shows up as that error without a network call.
     * The literal address keeps the config's host check from needing DNS.
     */
    @Test
    void groupsUrl_isUsedAheadOfIdTokenGroups() throws Exception {
        final RoleApiMocks roles = roleApiMocks(role("dotcms-editor"));

        final DotRuntimeException thrown = assertThrows(DotRuntimeException.class, () ->
                runOidcLogin(roles, Map.of("groupsUrl", "https://203.0.113.10/groups?user={email}"),
                        Map.of("sub", "subject-1"),
                        Map.of("sub", "subject-1", "groups", List.of("editors"))));

        assertTrue(thrown.getMessage().contains("groupsUrl contains {email}"), thrown.getMessage());
        verify(roles.api, never()).loadRoleByKey(anyString());
    }

    // ---------- harness ----------

    /**
     * Logs in through the real {@link OIDCProvider#getGroups}, with "editors" mapped to the
     * dotcms-editor role. {@code overrides} adds to or replaces the default configuration.
     */
    private static void runOidcLogin(final RoleApiMocks roles,
                                     final Map<String, String> overrides,
                                     final Map<String, Object> userInfo,
                                     final Map<String, Object> verifiedClaims) throws Exception {
        final Map<String, String> values = new HashMap<>(Map.of(
                "buildRolesStrategy", "ALL",
                "groupsClaim", "groups",
                "groupMappings", "[{\"idpGroup\":\"editors\",\"dotcmsRole\":\"dotcms-editor\"}]"));
        values.putAll(overrides);
        final OAuthAppConfig config = ssoConfig(values);

        // The constructor fetches the discovery document, so set only the fields getGroups needs.
        final OIDCProvider provider = mock(OIDCProvider.class);
        setField(provider, "groupsClaim", config.groupsClaim);
        setField(provider, "groupsUrl", config.groupsUrl);
        when(provider.getGroups(any(), any())).thenCallRealMethod();

        login(roles, config, provider, userInfo, verifiedClaims, null);
    }

    private static void setField(final OIDCProvider provider, final String name, final String value)
            throws Exception {
        final Field field = OIDCProvider.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(provider, value);
    }

    private static final class RoleApiMocks {
        final RoleAPI api;
        RoleApiMocks(final RoleAPI api) { this.api = api; }
    }

    private static Role role(final String key) {
        final Role role = mock(Role.class);
        when(role.getName()).thenReturn(key);
        return role;
    }

    private static RoleApiMocks roleApiMocks(final Role... knownRoles) throws Exception {
        final RoleAPI roleAPI = mock(RoleAPI.class);
        for (final Role role : knownRoles) {
            when(roleAPI.loadRoleByKey(role.getName())).thenReturn(role);
        }
        // applySystemRoles baseline (enableBackend defaults true on the SSO config)
        when(roleAPI.loadBackEndUserRole()).thenReturn(mock(Role.class));
        return new RoleApiMocks(roleAPI);
    }

    /**
     * Drive {@code resolveOrProvisionUser} through the full ALL-strategy path with the
     * given provider groups, against the given config.
     */
    private static void runExchange(final RoleApiMocks roles,
                                    final OAuthAppConfig config,
                                    final Collection<String> providerGroups) throws Exception {
        runExchange(roles, config, providerGroups,
                Map.of("sub", "subject-1", "email", "user@example.com", "email_verified", true),
                null);
    }

    /** Returns the provider mock so callers can inspect what the helper handed to it. */
    private static OAuthProvider runExchange(final RoleApiMocks roles,
                                             final OAuthAppConfig config,
                                             final Collection<String> providerGroups,
                                             final Map<String, Object> userInfo,
                                             final String resolvedUserEmail) throws Exception {
        final OAuthProvider provider = mock(OAuthProvider.class);
        when(provider.getGroups(any(), any())).thenReturn(new LinkedHashSet<>(providerGroups));
        login(roles, config, provider, userInfo, null, resolvedUserEmail);
        return provider;
    }

    /** Logs in an existing user through the given provider, mocking only users, roles and config. */
    private static void login(final RoleApiMocks roles,
                              final OAuthAppConfig config,
                              final OAuthProvider provider,
                              final Map<String, Object> userInfo,
                              final Map<String, Object> verifiedClaims,
                              final String resolvedUserEmail) throws Exception {
        final OAuthHelper helper = new OAuthHelper();
        when(provider.getProviderType()).thenReturn("OIDC");

        final UserAPI userAPI = mock(UserAPI.class);
        final User systemUser = mock(User.class);
        final User user = mock(User.class);
        when(user.getUserId()).thenReturn("subject-user");
        when(user.isActive()).thenReturn(true);
        when(user.getEmailAddress()).thenReturn(resolvedUserEmail);
        when(userAPI.loadByUserByEmail(anyString(), any(User.class), anyBoolean())).thenReturn(null);
        when(userAPI.loadUserById(anyString())).thenReturn(user);
        when(userAPI.loadUserById(anyString(), any(User.class), anyBoolean())).thenReturn(user);

        try (MockedStatic<APILocator> api = Mockito.mockStatic(APILocator.class);
             MockedStatic<Config> cfg = Mockito.mockStatic(Config.class)) {
            api.when(APILocator::getUserAPI).thenReturn(userAPI);
            api.when(APILocator::systemUser).thenReturn(systemUser);
            api.when(APILocator::getRoleAPI).thenReturn(roles.api);
            cfg.when(() -> Config.getIntProperty("dotcms.user.id.maxlength", 100)).thenReturn(100);
            cfg.when(() -> Config.getStringProperty(ROLE_STRATEGY_PROP, "ALL")).thenReturn("ALL");

            final User resolved = helper.resolveOrProvisionUser(
                    provider, "access-token", userInfo, verifiedClaims, config, true);
            assertSame(user, resolved);
        }
    }

    /** Build a real SSO {@link OAuthAppConfig} via its private secrets constructor. */
    private static OAuthAppConfig ssoConfig(final Map<String, String> values) throws Exception {
        final Map<String, Secret> secrets = new HashMap<>();
        values.forEach((k, v) -> secrets.put(k,
                Secret.builder().withValue(v).withType(Type.STRING).build()));
        final Constructor<OAuthAppConfig> ctor =
                OAuthAppConfig.class.getDeclaredConstructor(Map.class);
        ctor.setAccessible(true);
        return ctor.newInstance(secrets);
    }
}

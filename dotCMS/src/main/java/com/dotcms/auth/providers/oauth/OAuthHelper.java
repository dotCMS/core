package com.dotcms.auth.providers.oauth;

import com.dotcms.auth.providers.oauth.provider.OAuthProvider;
import com.dotcms.enterprise.PasswordFactoryProxy;
import com.dotcms.enterprise.de.qaware.heimdall.PasswordException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.SecurityUtils;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import com.liferay.util.Encryptor;
import io.vavr.control.Try;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

/**
 * Resolves and authenticates a dotCMS {@link User} from an OAuth/OIDC userinfo payload.
 * Follows the same contract as {@code SAMLHelper}: lookup → create if missing → role mapping →
 * {@code LoginServiceAPI.doCookieLogin()}.
 */
public class OAuthHelper {

    private static final String[] EMAIL_CLAIMS      = {"email", "email_address", "emailaddress", "userPrincipalName"};
    private static final String[] FIRST_NAME_CLAIMS = {"first_name", "firstname", "given_name", "givenname"};
    private static final String[] LAST_NAME_CLAIMS  = {"last_name", "lastname", "family_name", "familyname", "surname"};

    /**
     * Per-user intrinsic locks that guard the role-wipe + re-apply block in
     * {@link #applyBuildRolesStrategy}. Without a lock, two concurrent logins for
     * the same user (SPA opening two tabs on session expiry, simultaneous
     * requests through {@code /oauth/exchange}) can both step into the
     * "removed all, not yet reapplied" window and see the user with zero roles.
     *
     * <p>Per-JVM only — this does not coordinate across cluster nodes. Two nodes
     * racing on the same user each apply the full role set independently; worst
     * case is a redundant reapply of the same roles, which is idempotent. That
     * is an accepted cost versus the complexity of a distributed lock.
     */
    private static final Cache<String, Object> ROLE_SYNC_LOCKS =
            CacheBuilder.newBuilder().maximumSize(10_000).build();

    /**
     * Per-login role-sync strategy, mirroring {@code SAMLHelper}'s {@code build.roles}
     * configuration. Controlled per dotAuth OAuth config by {@code buildRolesStrategy},
     * with {@code OAUTH_BUILD_ROLES_STRATEGY} kept as a fallback for configs saved
     * before the option existed. Defaults to {@link BuildRolesStrategy#ALL} so an OAuth
     * user's dotCMS roles strictly reflect their current IdP group memberships on every login.
     *
     * <p>Same semantics as SAMLHelper — any strategy other than {@code STATICADD} or
     * {@code NONE} wipes all existing roles from the user before reapplying. This is
     * what lets IdP-side group removal actually take effect in dotCMS.
     *
     * <p><b>Behavior change vs. pre-dotAuth OAuth:</b> the earlier OAuth interceptor
     * was purely additive — {@code applySystemRole} + {@code applyExtraRoles} +
     * {@code applyProviderGroups} with no wipe — so any roles an admin assigned
     * through the back-end UI stuck across logins. Under the new default, those
     * admin-assigned roles are cleared on the user's next OAuth login unless they
     * happen to also be emitted by the IdP as a group. Deployments that relied on
     * admin-side role curation should set {@code OAUTH_BUILD_ROLES_STRATEGY=STATICADD}
     * (additive, legacy behavior) or {@code NONE} (leaves roles untouched). The
     * new {@code ALL} default is the right contract for IdP-driven access control,
     * but the switch needs to be called out explicitly in release notes so operators
     * know which knob to turn if their flow breaks.
     */
    public enum BuildRolesStrategy {
        /** Remove all roles, then apply system role + extraRoles + provider groups. */
        ALL,
        /** Remove all roles, then apply provider groups only. No baseline user role. */
        IDP,
        /** Remove all roles, then apply system role + extraRoles only (ignore groups). */
        STATICONLY,
        /** Additive — do NOT remove existing roles, then apply the full role set. */
        STATICADD,
        /** Do nothing with roles. Roles must be managed outside the OAuth flow. */
        NONE;

        static BuildRolesStrategy resolve() {
            final String configured = Config.getStringProperty("OAUTH_BUILD_ROLES_STRATEGY", ALL.name());
            return resolve(configured);
        }

        static BuildRolesStrategy resolve(final String configured) {
            return Try.of(() -> BuildRolesStrategy.valueOf(configured.trim().toUpperCase()))
                    .getOrElse(ALL);
        }
    }

    /**
     * Resolve (or create) a dotCMS user from the userinfo payload and log them in via cookie.
     * Returns the authenticated user.
     */
    public User authenticate(final HttpServletRequest request,
                             final HttpServletResponse response,
                             final OAuthProvider provider,
                             final String accessToken,
                             final Map<String, Object> userInfo,
                             final OAuthAppConfig config,
                             final boolean frontEndLogin) throws DotDataException {

        final User user = resolveOrProvisionUser(provider, accessToken, userInfo, config, frontEndLogin);

        return login(request, response, provider, accessToken, user);
    }

    /**
     * Issue the dotCMS login cookie for an already resolved OAuth user.
     */
    public User login(final HttpServletRequest request,
                      final HttpServletResponse response,
                      final OAuthProvider provider,
                      final String accessToken,
                      final User user) {
        final boolean loggedIn = APILocator.getLoginServiceAPI().doCookieLogin(
                PublicEncryptionFactory.encryptString(user.getUserId()), request, response);

        if (loggedIn) {
            Try.run(() -> request.changeSessionId())
                    .onFailure(e -> Logger.debug(OAuthHelper.class,
                            () -> "changeSessionId() unsupported or failed: " + e.getMessage()));
            final HttpSession session = request.getSession(false);
            if (session != null) {
                session.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
                session.setAttribute(com.liferay.portal.util.WebKeys.USER,    user);
                session.setAttribute(OAuthConstants.SESSION_ACCESS_TOKEN,     accessToken);
                session.setAttribute(OAuthConstants.SESSION_PROVIDER_TYPE,    provider.getProviderType());
            }
            SecurityLogger.logInfo(OAuthHelper.class,
                    new Date() + ": Successful OAuth login for " + user.getEmailAddress()
                    + " via " + provider.getProviderType() + " from " + request.getRemoteAddr());
        } else {
            throw new DotRuntimeException("doCookieLogin failed for OAuth user " + user.getEmailAddress());
        }

        return user;
    }

    /**
     * Resolve (or JIT-provision) a dotCMS {@link User} from an OAuth/OIDC userinfo
     * payload, applying system + extra + provider-sourced roles. Does not touch the
     * HTTP session or issue any cookie — it is reusable from both the browser
     * callback flow (which then wraps it with {@code doCookieLogin}) and the
     * stateless SPA token-exchange endpoint (which then issues a dotCMS JWT).
     *
     * @throws DotRuntimeException when the payload is empty / missing required
     *         claims or the resolved user is not active.
     */
    public User resolveOrProvisionUser(final OAuthProvider provider,
                                       final String accessToken,
                                       final Map<String, Object> userInfo,
                                       final OAuthAppConfig config,
                                       final boolean frontEndLogin) throws DotDataException {
        return resolveOrProvisionUser(provider, accessToken, userInfo, null, config, frontEndLogin);
    }

    /**
     * Variant that also accepts the verified id_token claim set (OIDC). Those claims, not
     * the unsigned userinfo response, decide whether an IdP with no subject-style claim can
     * fall back to a verified email as the user's stable identity. Browser-flow callers must
     * enforce that the userinfo subject equals the id_token subject before calling this; the
     * exchange flow passes the verified claims as {@code userInfo}. Existing accounts are
     * matched the way SAML matches them; see {@link #resolveUser}.
     *
     * <p>The email, first name and last name are read from userinfo, and from the verified
     * claims when userinfo leaves them out. AD FS, for example, returns only {@code sub} from
     * userinfo and puts the rest in the id_token. Groups are read from the userinfo claim, then
     * the groups URL if one is configured, then the id_token claim.
     *
     * @param verifiedClaims the validated id_token claims, or {@code null} for plain OAuth 2.0
     */
    public User resolveOrProvisionUser(final OAuthProvider provider,
                                       final String accessToken,
                                       final Map<String, Object> userInfo,
                                       final Map<String, Object> verifiedClaims,
                                       final OAuthAppConfig config,
                                       final boolean frontEndLogin) throws DotDataException {

        if (userInfo == null || userInfo.isEmpty()) {
            throw new DotRuntimeException("OAuth userinfo response was empty — cannot authenticate");
        }

        final String email   = getEmail(userInfo, verifiedClaims, config);
        final String subject = resolveSubject(userInfo);

        if (!UtilMethods.isSet(email) && !UtilMethods.isSet(subject)) {
            throw new DotRuntimeException("OAuth userinfo response contained neither a usable email nor a subject claim");
        }

        // The external id must be DETERMINISTIC across logins — a per-login value would
        // make the externalId lookup miss every time and re-attempt createUser with the
        // same email (DuplicateUserException on the second login). When the IdP exposes
        // no subject-style claim at all, a verified email is the only stable identity we
        // can key on; an unverified email is not safe to trust, so we refuse instead.
        final Boolean emailVerifiedClaim = emailVerifiedClaim(userInfo, verifiedClaims);
        final String effectiveSubject;
        if (UtilMethods.isSet(subject)) {
            effectiveSubject = subject;
        } else if (Boolean.TRUE.equals(emailVerifiedClaim)) {
            effectiveSubject = "email:" + email.toLowerCase();
        } else {
            throw new DotRuntimeException(
                    "OAuth userinfo response did not contain a subject-style claim (tried: "
                            + String.join(", ", SUBJECT_CLAIM_FALLBACKS)
                            + ") and the email is not verified — refusing to authenticate because no"
                            + " stable user identity can be established");
        }

        // Namespace the IdP subject with provider type + verified issuer so two
        // trusted IdPs that emit the same "sub" can never collide on one user row.
        // The iss claim is authoritative for the exchange flow (verified id_token);
        // for the browser SSO flow the userinfo endpoint typically omits iss, so we
        // fall back to the configured issuerUrl.
        final boolean hashUserId = config == null || config.hashUserId;
        final String issuer = str(userInfo, "iss");
        final String effectiveIssuer = UtilMethods.isSet(issuer) ? issuer
                : (config != null ? config.issuerUrl : null);
        final String externalId = namespacedSubject(provider, effectiveSubject, effectiveIssuer, hashUserId);

        User user = resolveUser(email, externalId, provider, effectiveSubject, effectiveIssuer,
                emailVerifiedClaim, config);

        if (user == null) {
            if (config != null && !config.autoProvision) {
                throw new DotRuntimeException(
                        "Auto-provisioning is disabled and no matching dotCMS user was found for this OAuth identity");
            }
            user = createUser(externalId, email, userInfo, verifiedClaims, config);
        } else {
            updateUserProfileFromClaims(user, userInfo, verifiedClaims, config);
        }

        if (!user.isActive()) {
            throw new DotRuntimeException("OAuth user " + user.getEmailAddress() + " is not active");
        }

        applyBuildRolesStrategy(user, provider, accessToken, userInfo, verifiedClaims, config, frontEndLogin);

        // Reload the user so the caller sees the roles just assigned by
        // applyBuildRolesStrategy. Without this, isBackendUser()/isFrontendUser() may
        // read stale role state immediately after login.
        final String userId = user.getUserId();
        return Try.of(() -> APILocator.getUserAPI()
                .loadUserById(userId, APILocator.systemUser(), false))
                .getOrElse(user);
    }

    /**
     * Finds the dotCMS user for an OAuth/OIDC identity in the same order SAML uses
     * ({@code SAMLHelper.resolveUser}): the issuer-namespaced subject first, then the email
     * claim. Whether the email may be used depends on what the IdP says about it:
     *
     * <ul>
     *   <li>{@code email_verified} true: the email links, with no configuration.</li>
     *   <li>{@code email_verified} absent: the email links only when
     *       {@link OAuthAppConfig#trustEmailWithoutVerifiedClaim} is on. Some IdPs, such as
     *       Okta custom authorization servers, never send the claim (#37691), so an
     *       administrator can opt in to trusting their email the way SAML trusts the email in a
     *       signed assertion. That is only safe when users cannot set their own email address
     *       at the IdP, which is why it defaults to off.</li>
     *   <li>{@code email_verified} false: the email never links.</li>
     * </ul>
     *
     * <p>A refused link is not an error here: the lookup returns {@code null} as for any miss,
     * so the caller provisions or rejects as it normally would. Both a link and a refusal are
     * recorded in the security log.</p>
     *
     * @param emailVerifiedClaim the {@code email_verified} claim: {@code null} when absent
     * @param config             the provider config, or {@code null} for the defaults
     * @return the matching user, or {@code null} when neither the subject nor an allowed email match
     */
    private User resolveUser(final String email,
                             final String externalId,
                             final OAuthProvider provider,
                             final String subject,
                             final String issuer,
                             final Boolean emailVerifiedClaim,
                             final OAuthAppConfig config) {
        if (UtilMethods.isSet(externalId)) {
            for (final String candidate : externalIdCandidates(externalId, provider, subject, issuer)) {
                final User u = Try.of(() -> APILocator.getUserAPI().loadUserById(candidate)).getOrNull();
                if (u != null) {
                    return u;
                }
            }
        }
        if (UtilMethods.isSet(email)) {
            final User u = Try.of(() -> APILocator.getUserAPI().loadByUserByEmail(email, APILocator.systemUser(), false))
                    .getOrNull();
            if (u != null) {
                final boolean trustUnflagged = config != null && config.trustEmailWithoutVerifiedClaim;
                if (Boolean.TRUE.equals(emailVerifiedClaim) || (emailVerifiedClaim == null && trustUnflagged)) {
                    SecurityLogger.logInfo(OAuthHelper.class, "OAuth identity from issuer '"
                            + SecurityUtils.sanitizeForLogging(issuer)
                            + "' linked to existing user " + u.getUserId() + " by email");
                    return u;
                }
                SecurityLogger.logWarn(OAuthHelper.class, "OAuth identity from issuer '"
                        + SecurityUtils.sanitizeForLogging(issuer)
                        + "' matched existing user " + u.getUserId() + " by email but was NOT linked: "
                        + (emailVerifiedClaim == null
                        ? "the IdP sent no email_verified claim and "
                                + OAuthAppConfig.KEY_TRUST_EMAIL_WITHOUT_VERIFIED_CLAIM + " is off"
                        : "the IdP reported email_verified=false"));
            }
        }
        return null;
    }

    /**
     * Claims tried, in order, to establish the IdP-side user identity. OIDC providers
     * always send {@code sub}; plain OAuth2 providers commonly expose {@code id}
     * (Facebook, GitHub), {@code user_id}, or {@code oid} (Azure AD Graph) instead.
     */
    private static final List<String> SUBJECT_CLAIM_FALLBACKS = List.of("sub", "id", "user_id", "oid");

    private static String resolveSubject(final Map<String, Object> userInfo) {
        for (final String claim : SUBJECT_CLAIM_FALLBACKS) {
            final String value = str(userInfo, claim);
            if (UtilMethods.isSet(value)) {
                return value;
            }
        }
        return null;
    }

    /**
     * Namespace the IdP subject with provider type AND verified issuer so two
     * trusted IdPs that emit the same {@code sub} can never collide. The issuer
     * is sanitized to keep the raw id free of {@code :} and {@code /}. When
     * {@code hashUserId} is true (default) the full string is SHA-256 hashed.
     * The subject must be set — callers guarantee a deterministic identity key.
     */
    private static String namespacedSubject(final OAuthProvider provider,
                                            final String subject,
                                            final String issuer,
                                            final boolean hashUserId) {
        if (!UtilMethods.isSet(subject)) {
            throw new DotRuntimeException("Cannot build an OAuth external id without a subject");
        }
        final String providerType = provider == null || provider.getProviderType() == null
                ? "unknown" : provider.getProviderType();
        final String issuerSegment = UtilMethods.isSet(issuer)
                ? "_" + sanitizeForId(issuer) : "";
        final String raw = "oauth_" + providerType + issuerSegment + "_" + subject;
        return hashUserId ? hashIt(raw) : raw;
    }

    private static String sanitizeForId(final String issuer) {
        return issuer.replaceAll("^https?://", "")
                     .replaceAll("[^a-zA-Z0-9._-]", "_")
                     .replaceAll("_+$", "");
    }

    /**
     * Build the list of external-id forms to try for an existing-user lookup. The first
     * element is the primary id (issuer-namespaced); the rest include the pre-issuer
     * legacy forms so existing users aren't stranded after the namespace change.
     */
    private static List<String> externalIdCandidates(final String primary,
                                                     final OAuthProvider provider,
                                                     final String subject,
                                                     final String issuer) {
        if (!UtilMethods.isSet(subject)) {
            return Collections.singletonList(primary);
        }
        final String providerType = provider == null || provider.getProviderType() == null
                ? "unknown" : provider.getProviderType();
        final LinkedHashSet<String> ordered = new LinkedHashSet<>();
        ordered.add(primary);

        // Current format with issuer (hashed and unhashed)
        if (UtilMethods.isSet(issuer)) {
            final String withIssuer = "oauth_" + providerType + "_" + sanitizeForId(issuer) + "_" + subject;
            ordered.add(withIssuer);
            ordered.add(hashIt(withIssuer));
        }

        // Legacy formats (without issuer) for backward compatibility
        final String underscore = "oauth_" + providerType + "_" + subject;
        ordered.add(underscore);
        ordered.add(hashIt(underscore));
        final String colon = "oauth:" + providerType + ":" + subject;
        ordered.add(colon);
        return new ArrayList<>(ordered);
    }

    private static String hashIt(final String token) {
        try {
            final String hashed = Encryptor.Hashing.sha256()
                    .append(token.getBytes(StandardCharsets.UTF_8))
                    .buildUnixHash();
            return org.apache.commons.lang3.StringUtils.abbreviate(
                    hashed, Config.getIntProperty("dotcms.user.id.maxlength", 100));
        } catch (final NoSuchAlgorithmException e) {
            // SHA-256 is mandated by the JCA spec; if it's missing the JVM is broken and
            // there is no sensible fallback for the auth layer.
            throw new DotRuntimeException("SHA-256 unavailable for OAuth user id hashing", e);
        }
    }

    /**
     * Orchestrate per-login role sync: wipe existing roles (for strategies that call
     * for it), then reapply the layers configured by the resolved strategy. Mirrors
     * {@code SAMLHelper.addRoles} so OAuth/OIDC users behave the same way SAML users
     * do on repeat logins — IdP-side group removal actually takes effect in dotCMS.
     */
    private void applyBuildRolesStrategy(final User user,
                                         final OAuthProvider provider,
                                         final String accessToken,
                                         final Map<String, Object> userInfo,
                                         final Map<String, Object> verifiedClaims,
                                         final OAuthAppConfig config,
                                         final boolean frontEndLogin) {
        final BuildRolesStrategy strategy = BuildRolesStrategy.resolve(
                config == null ? null : config.buildRolesStrategy);

        if (strategy == BuildRolesStrategy.NONE) {
            Logger.debug(this, () -> "OAUTH_BUILD_ROLES_STRATEGY=NONE — leaving user roles untouched");
            return;
        }

        // Fetch provider groups BEFORE wiping the existing roles: a groups-endpoint outage
        // must abort the login with the user's roles untouched — not wipe first, swallow the
        // failure into an empty refill, and still report a successful login.
        final Collection<String> providerGroups;
        if (strategy == BuildRolesStrategy.ALL || strategy == BuildRolesStrategy.IDP) {
            try {
                providerGroups = provider.getGroups(accessToken,
                        groupsContext(userInfo, verifiedClaims, user, config));
            } catch (final Exception e) {
                throw new DotRuntimeException("Failed fetching groups from the OAuth provider for user "
                        + user.getEmailAddress() + " — aborting login so existing roles are preserved: "
                        + e.getMessage(), e);
            }
        } else {
            providerGroups = java.util.Collections.emptyList();
        }

        // Serialize the remove + reapply block per user so concurrent logins for the
        // same user never observe the "wiped but not yet reapplied" intermediate state.
        // Intrinsic-monitor lock on a per-user sentinel is enough — the block runs
        // DB-bound work for well under a second and we hold nothing else inside it.
        final Object userLock;
        try {
            userLock = ROLE_SYNC_LOCKS.get(user.getUserId(), Object::new);
        } catch (final ExecutionException e) {
            throw new DotRuntimeException("Failed to acquire role sync lock", e);
        }
        synchronized (userLock) {
            // Remove all existing roles before reapplying, unless the strategy is STATICADD
            // (additive / legacy behavior). Matches SAMLHelper.addRoles exactly.
            if (strategy != BuildRolesStrategy.STATICADD) {
                Try.run(() -> APILocator.getRoleAPI().removeAllRolesFromUser(user))
                        .onFailure(e -> Logger.warn(this,
                                "Could not remove existing roles from OAuth user " + user.getUserId()
                                        + " before reapplying: " + e.getMessage()));
            }

            switch (strategy) {
                case ALL:
                    applySystemRoles(user, config, frontEndLogin);
                    applyExtraRoles(user, config);
                    applyProviderGroups(user, providerGroups, config);
                    break;
                case IDP:
                    // IdP-only: skip the logged-in / back-end baseline, add provider groups only.
                    applyProviderGroups(user, providerGroups, config);
                    break;
                case STATICADD:
                    // Additive per the SAML docs' staticadd contract: keep existing roles,
                    // add system + extra roles, and IGNORE roles from the IdP. Matches
                    // SAMLHelper.addRoles.
                case STATICONLY:
                    // Static-only: system + extra roles, ignore whatever groups the IdP claims.
                    applySystemRoles(user, config, frontEndLogin);
                    applyExtraRoles(user, config);
                    break;
                default:
                    break;
            }
        }
    }

    /**
     * Creates an active dotCMS {@link User} for an identity that matched no existing one, with a
     * random password. A name that neither userinfo nor the id_token carries becomes "unknown".
     */
    private User createUser(final String externalId, final String email,
                            final Map<String, Object> userInfo, final Map<String, Object> verifiedClaims,
                            final OAuthAppConfig config)
            throws DotDataException {
        final String userId    = UtilMethods.isSet(externalId) ? externalId : UUIDGenerator.generateUuid();
        final String firstName = claimValue(userInfo, verifiedClaims, config == null ? null : config.firstNameClaim, FIRST_NAME_CLAIMS, "unknown");
        final String lastName  = claimValue(userInfo, verifiedClaims, config == null ? null : config.lastNameClaim,  LAST_NAME_CLAIMS,  "unknown");

        try {
            final User user = APILocator.getUserAPI().createUser(userId, email);
            user.setNickName(firstName);
            user.setFirstName(firstName);
            user.setLastName(lastName);
            user.setActive(true);
            user.setCreateDate(new Date());
            user.setPassword(PasswordFactoryProxy.generateHash(
                    UUIDGenerator.generateUuid() + "/" + UUIDGenerator.generateUuid()));
            user.setPasswordEncrypted(true);
            APILocator.getUserAPI().save(user, APILocator.systemUser(), false);
            Logger.info(this, "Created OAuth user: " + email + " (" + userId + ")");
            return user;
        } catch (final DotSecurityException | PasswordException e) {
            throw new DotDataException("Failed creating OAuth user " + email + ": " + e.getMessage(), e);
        }
    }

    /**
     * Updates an existing user's first and last name when the IdP sends different ones. A name
     * that neither userinfo nor the id_token carries is left as it is.
     */
    private void updateUserProfileFromClaims(final User user, final Map<String, Object> userInfo,
                                              final Map<String, Object> verifiedClaims,
                                              final OAuthAppConfig config) throws DotDataException {
        boolean changed = false;
        final String firstName = claimValue(userInfo, verifiedClaims, config == null ? null : config.firstNameClaim, FIRST_NAME_CLAIMS, null);
        if (UtilMethods.isSet(firstName) && !firstName.equals(user.getFirstName())) {
            user.setFirstName(firstName);
            user.setNickName(firstName);
            changed = true;
        }
        final String lastName = claimValue(userInfo, verifiedClaims, config == null ? null : config.lastNameClaim, LAST_NAME_CLAIMS, null);
        if (UtilMethods.isSet(lastName) && !lastName.equals(user.getLastName())) {
            user.setLastName(lastName);
            changed = true;
        }
        if (!changed) {
            return;
        }
        try {
            APILocator.getUserAPI().save(user, APILocator.systemUser(), false);
        } catch (final DotSecurityException e) {
            throw new DotDataException("Failed updating OAuth user profile "
                    + user.getUserId() + ": " + e.getMessage(), e);
        }
    }

    private void applySystemRoles(final User user, final OAuthAppConfig config, final boolean frontEndLogin) {
        final boolean addBackend  = config != null && config.enableBackend;
        final boolean addFrontend = config != null && config.enableFrontend;

        if (addBackend) {
            addRoleIfPresent(user, Try.of(() -> APILocator.getRoleAPI().loadBackEndUserRole()).getOrNull());
        }
        if (addFrontend) {
            addRoleIfPresent(user, Try.of(() -> APILocator.getRoleAPI().loadLoggedinSiteRole()).getOrNull());
        }
        if (!addBackend && !addFrontend) {
            final Role fallback = frontEndLogin
                    ? Try.of(() -> APILocator.getRoleAPI().loadLoggedinSiteRole()).getOrNull()
                    : Try.of(() -> APILocator.getRoleAPI().loadBackEndUserRole()).getOrNull();
            addRoleIfPresent(user, fallback);
        }
    }

    private void addRoleIfPresent(final User user, final Role role) {
        if (role == null) return;
        Try.run(() -> APILocator.getRoleAPI().addRoleToUser(role, user))
                .onFailure(e -> Logger.warn(this, "Could not assign system role: " + e.getMessage()));
    }

    private void applyExtraRoles(final User user, final OAuthAppConfig config) {
        if (config == null || config.extraRoles == null) {
            return;
        }
        for (final String roleKey : config.extraRoles) {
            addRoleByKey(user, roleKey);
        }
    }

    /**
     * Resolve IdP groups to dotCMS roles under a default-closed security model:
     * <ol>
     *   <li>An IdP group with an explicit {@code groupMappings} entry resolves to the
     *       mapped dotCMS role key.</li>
     *   <li>Unmapped groups are used directly as dotCMS role keys ONLY when
     *       {@code allowUnmappedGroups=true}. Default is {@code false}: the IdP's group
     *       namespace is not implicitly trusted as the dotCMS role namespace, because role
     *       keys like {@code CMS Administrator} or {@code DOTCMS_BACK_END_USER} carry real
     *       privilege — an IdP group named after one of them must not grant it.</li>
     *   <li>The optional {@code groupFilterPattern} regex allow-list (SAML
     *       {@code rolePatterns} semantics — substring {@code find()}, not full match) is
     *       applied to the FINAL dotCMS role key, i.e. after mapping. A bad pattern fails
     *       closed: no provider groups resolve to roles until the pattern is fixed.</li>
     * </ol>
     */
    private void applyProviderGroups(final User user,
                                     final Collection<String> groups,
                                     final OAuthAppConfig config) {
        if (groups.isEmpty()) {
            Logger.info(this, "OAuth provider returned no groups for " + user.getEmailAddress()
                    + " — check the dotAuth App's groupsClaim and that the IdP actually emits it in the id_token / userinfo");
            return;
        }
        Logger.debug(this, () -> "OAuth provider returned groups for " + user.getEmailAddress() + ": " + groups);
        final Map<String, String> mappings = parseGroupMappings(config);

        java.util.regex.Pattern filter = null;
        boolean filterFailClosed = false;
        if (config != null && UtilMethods.isSet(config.groupFilterPattern)) {
            try {
                filter = java.util.regex.Pattern.compile(config.groupFilterPattern);
            } catch (final java.util.regex.PatternSyntaxException e) {
                // Fail closed: an unparseable allow-list must not degrade into "allow all".
                filterFailClosed = true;
                Logger.error(this, "OAuth groupFilterPattern '" + config.groupFilterPattern
                        + "' is not a valid regex — no provider groups will resolve to roles"
                        + " for " + user.getEmailAddress() + " until the pattern is fixed: " + e.getMessage());
            }
        }

        for (final String group : groups) {
            final String roleKey;
            if (mappings.containsKey(group)) {
                roleKey = mappings.get(group);
            } else if (config != null && config.allowUnmappedGroups) {
                // Explicit opt-in to passthrough of unmapped group names as role keys.
                roleKey = group;
            } else {
                Logger.debug(this, () -> "OAuth group '" + group + "' for " + user.getEmailAddress()
                        + " has no explicit groupMappings entry and allowUnmappedGroups=false — skipped."
                        + " Add a groupMappings entry or set allowUnmappedGroups=true to honor it.");
                continue;
            }
            if (filterFailClosed || (filter != null && !filter.matcher(roleKey).find())) {
                Logger.debug(this, "OAuth role key '" + roleKey + "' for " + user.getEmailAddress()
                        + " does not match groupFilterPattern"
                        + (filterFailClosed ? " (pattern invalid — failing closed)" : "")
                        + " — skipped");
                continue;
            }
            addRoleByKey(user, roleKey);
        }
    }

    /**
     * Builds the claims handed to {@link OAuthProvider#getGroups}: the userinfo claims, plus two
     * adjustments.
     *
     * <p>The id_token's groups claim is added only when userinfo has none and no groups URL is
     * configured. That keeps the order userinfo claim, groups URL, id_token claim: a site that
     * already fetches groups from a URL may also receive a groups claim in its id_token with
     * different values (ids instead of names, for example), and must keep using the URL. An
     * explicit null in userinfo counts as absent, as it does for the email and names.
     *
     * <p>The groups endpoint's {@code {email}} placeholder must resolve to the address dotCMS
     * actually assigned the user — via {@code emailClaim} and the {@code EMAIL_CLAIMS}
     * fallbacks — not the literal {@code email} claim. Tenants mapping email from
     * {@code upn}/{@code preferred_username} often have no {@code email} claim at all, and a
     * missing placeholder value fails the login by design.
     */
    private static Map<String, Object> groupsContext(final Map<String, Object> userInfo,
                                                     final Map<String, Object> verifiedClaims,
                                                     final User user,
                                                     final OAuthAppConfig config) {
        final Map<String, Object> context = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (userInfo != null) {
            context.putAll(userInfo);
        }
        if (verifiedClaims != null && config != null
                && UtilMethods.isSet(config.groupsClaim) && !UtilMethods.isSet(config.groupsUrl)) {
            context.putIfAbsent(config.groupsClaim, verifiedClaims.get(config.groupsClaim));
        }
        if (UtilMethods.isSet(user.getEmailAddress())) {
            context.put("email", user.getEmailAddress());
        }
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> parseGroupMappings(final OAuthAppConfig config) {
        if (config == null || !UtilMethods.isSet(config.groupMappingsJson)) {
            return java.util.Collections.emptyMap();
        }
        try {
            final List<Map<String, String>> list = com.dotcms.rest.api.v1.DotObjectMapperProvider
                    .getInstance().getDefaultObjectMapper()
                    .readValue(config.groupMappingsJson, List.class);
            final Map<String, String> result = new java.util.HashMap<>();
            for (final Map<String, String> entry : list) {
                final String idpGroup = entry.get("idpGroup");
                final String dotcmsRole = entry.get("dotcmsRole");
                if (UtilMethods.isSet(idpGroup) && UtilMethods.isSet(dotcmsRole)) {
                    result.put(idpGroup, dotcmsRole);
                }
            }
            return result;
        } catch (final Exception e) {
            Logger.warn(OAuthHelper.class, "Failed to parse groupMappings config: " + e.getMessage());
            return java.util.Collections.emptyMap();
        }
    }

    private void addRoleByKey(final User user, final String roleKey) {
        if (!UtilMethods.isSet(roleKey)) {
            return;
        }
        try {
            final Role role = APILocator.getRoleAPI().loadRoleByKey(roleKey);
            if (role == null) {
                Logger.debug(this, () -> "OAuth group '" + roleKey + "' has no matching dotCMS role (case-sensitive lookup) — skipping for " + user.getEmailAddress());
                return;
            }
            if (!APILocator.getRoleAPI().doesUserHaveRole(user, role)) {
                APILocator.getRoleAPI().addRoleToUser(role, user);
            }
        } catch (final DotDataException e) {
            Logger.warn(this, "Could not assign role '" + roleKey + "' to " + user.getEmailAddress() + ": " + e.getMessage());
        }
    }

    /**
     * Finds the user's email in userinfo, or in the id_token when userinfo has none, and
     * normalizes it the way dotCMS stores it.
     *
     * @return the email, or {@code null} when it is missing or fails dotCMS email validation
     */
    private static String getEmail(final Map<String, Object> userInfo,
                                   final Map<String, Object> verifiedClaims,
                                   final OAuthAppConfig config) {
        final String raw = claimValue(userInfo, verifiedClaims, config == null ? null : config.emailClaim, EMAIL_CLAIMS, null);
        // dotCMS stores emails trimmed and lowercased (Liferay normalizes on create and
        // update) but looks them up by exact match, so normalize the IdP's value the same
        // way or a mixed-case or padded address misses its own account (#37691).
        final String email = raw == null ? null : raw.trim().toLowerCase(Locale.ROOT);
        if (UtilMethods.isSet(email) && !UtilMethods.isValidEmail(email)) {
            // The regex caps TLDs at 4 chars (pre-2012 gTLDs), so real addresses like
            // user@corp.systems get dropped here — the user is then provisioned with a
            // synthetic @fakedotcms.com address and email-based matching never works.
            // Silent was worse: at least tell the operator which address was rejected.
            Logger.warn(OAuthHelper.class, "IdP-asserted email '" + email
                    + "' failed dotCMS email validation and was DROPPED — the user will be"
                    + " provisioned with a synthetic address and cannot be matched by email");
            return null;
        }
        return UtilMethods.isSet(email) ? email : null;
    }

    /**
     * What the IdP says about {@code email_verified}, looking at both the verified id_token
     * claims and the userinfo response: {@code TRUE} when it asserts the address is verified,
     * {@code FALSE} when the claim is present with any other value, {@code null} when neither
     * source carries the claim. If the sources disagree, {@code FALSE} wins so a contradiction
     * never makes an address look verified.
     */
    private static Boolean emailVerifiedClaim(final Map<String, Object> userInfo,
                                              final Map<String, Object> verifiedClaims) {
        final Boolean fromToken = emailVerifiedIn(verifiedClaims);
        final Boolean fromUserInfo = emailVerifiedIn(userInfo);
        if (fromToken == null) {
            return fromUserInfo;
        }
        return fromUserInfo == null ? fromToken : fromToken && fromUserInfo;
    }

    private static Boolean emailVerifiedIn(final Map<String, Object> claims) {
        final Object value = claims == null ? null : claims.get("email_verified");
        if (value == null) {
            return null;
        }
        return value instanceof Boolean ? (Boolean) value : "true".equalsIgnoreCase(value.toString());
    }

    /**
     * Reads a profile claim from userinfo, or from the verified id_token claims when userinfo has
     * it under none of its names. All names are tried in userinfo first, so an id_token claim
     * never replaces a userinfo value, even one sent under a different name.
     *
     * @param verifiedClaims the validated id_token claims, or {@code null} for plain OAuth 2.0
     */
    private static String claimValue(final Map<String, Object> userInfo,
                                     final Map<String, Object> verifiedClaims,
                                     final String configuredClaim,
                                     final String[] fallbackKeys,
                                     final String defaultValue) {
        final String fromUserInfo = claimValue(userInfo, configuredClaim, fallbackKeys);
        if (fromUserInfo != null) {
            return fromUserInfo;
        }
        final String fromIdToken = verifiedClaims == null
                ? null : claimValue(verifiedClaims, configuredClaim, fallbackKeys);
        return fromIdToken == null ? defaultValue : fromIdToken;
    }

    /** Reads a claim by its configured name, then by the default names; {@code null} when none is set. */
    private static String claimValue(final Map<String, Object> claims,
                                     final String configuredClaim,
                                     final String[] fallbackKeys) {
        if (UtilMethods.isSet(configuredClaim)) {
            final String v = str(claims, configuredClaim);
            if (UtilMethods.isSet(v)) {
                return v;
            }
        }
        for (final String key : fallbackKeys) {
            final String v = str(claims, key);
            if (UtilMethods.isSet(v)) {
                return v;
            }
        }
        return null;
    }

    private static String str(final Map<String, Object> userInfo, final String key) {
        final Object v = userInfo.get(key);
        return v == null ? null : v.toString();
    }
}

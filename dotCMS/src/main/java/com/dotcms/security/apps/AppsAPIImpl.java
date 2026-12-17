package com.dotcms.security.apps;

import static com.dotcms.security.apps.AppDescriptorHelper.getUserAppsDescriptorDirectory;
import static com.dotcms.security.apps.AppsUtil.exportSecret;
import static com.dotcms.security.apps.AppsUtil.importSecrets;
import static com.dotcms.security.apps.AppsUtil.internalKey;
import static com.dotcms.security.apps.AppsUtil.mapForValidation;
import static com.dotcms.security.apps.AppsUtil.readJson;
import static com.dotcms.security.apps.AppsUtil.toJsonAsChars;
import static com.dotcms.security.apps.AppsUtil.validateForSave;
import static com.dotmarketing.util.UtilMethods.isNotSet;
import static com.dotmarketing.util.UtilMethods.isSet;
import static java.util.Collections.emptyMap;

import com.dotcms.exception.ExceptionUtil;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.rest.api.v1.apps.view.SecretView.SecretViewSerializer;
import com.dotcms.system.event.local.business.LocalSystemEventsAPI;
import com.dotcms.util.LicenseValiditySupplier;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.LayoutAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.exception.AlreadyExistException;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.InvalidLicenseException;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMap.Builder;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.Key;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * This API serves as the bridge between the secrets safe repository
 * and the structure of the APP defined via YML file descriptor.
 */
public class AppsAPIImpl implements AppsAPI {

    /**
     * Keys of apps that dotCMS no longer ships. Settings saved for one of them stay in the secrets
     * store and in exports taken before the app was removed; see {@link #isRetiredApp(String)}.
     * {@code dotema-config} is Edit Mode Anywhere.
     */
    private static final Set<String> RETIRED_APP_KEYS = Set.of("dotema-config");

    private final LayoutAPI layoutAPI;
    private final HostAPI hostAPI;
    private final SecretsStore secretsStore;
    private final AppsCache appsCache;
    private final LocalSystemEventsAPI localSystemEventsAPI;
    private final LicenseValiditySupplier licenseValiditySupplier;
    private final AppDescriptorHelper appDescriptorHelper;

    /**
     * Caller classes already logged as relying on
     * {@link FeatureFlagName#FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION}.
     */
    private static final Set<String> delegatedCallersLogged = ConcurrentHashMap.newKeySet();

    @VisibleForTesting
    public AppsAPIImpl(final LayoutAPI layoutAPI, final HostAPI hostAPI,
            final SecretsStore secretsRepository, final AppsCache appsCache,
            final LocalSystemEventsAPI localSystemEventsAPI,
            final AppDescriptorHelper appDescriptorHelper,
            final LicenseValiditySupplier licenseValiditySupplier) {
        this.layoutAPI = layoutAPI;
        this.hostAPI = hostAPI;
        this.secretsStore = secretsRepository;
        this.appsCache = appsCache;
        this.localSystemEventsAPI = localSystemEventsAPI;
        this.appDescriptorHelper = appDescriptorHelper;
        this.licenseValiditySupplier = licenseValiditySupplier;
    }

    /**
     * default constructor
     */
    public AppsAPIImpl() {
        this(
                APILocator.getLayoutAPI(),
                APILocator.getHostAPI(),
                SecretsStore.INSTANCE.get(),
                CacheLocator.getAppsCache(),
                APILocator.getLocalSystemEventsAPI(),
                new AppDescriptorHelper(),
                new LicenseValiditySupplier() {});
    }

    private boolean userDoesNotHaveAccess(final User user) throws DotDataException {
        return !user.isAdmin() && !layoutAPI
                .doesUserHaveAccessToPortlet(APPS_PORTLET_ID, user);
    }

    /**
     * Apps configuration is an administrator setting, like Maintenance and other instance-level
     * settings: changing an app's secrets (save or delete), reading their values, uploading an app
     * descriptor and removing an app require a CMS administrator or the system user. Listing app
     * keys and descriptors keeps the {@link #userDoesNotHaveAccess(User)} rule, administrator or
     * Apps portlet, so the Apps portlet can still show which sites are configured.
     * <p>
     * When {@link FeatureFlagName#FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION} is {@code true},
     * users with the Apps portlet are
     * also allowed, and each caller class that relies on it is logged once at WARN. Otherwise a
     * refusal is logged at WARN with the app key and the user id.
     *
     * @param user   the acting user
     * @param appKey the app whose configuration is being accessed, used only for logging
     * @param change {@code true} for a save, delete, descriptor upload or app removal,
     *               {@code false} for a read of values
     * @return {@code true} when the user may not perform the operation
     */
    private boolean userCannotManageAppConfiguration(final User user, final String appKey,
            final boolean change) throws DotDataException {
        if (user.isAdmin() || UserAPI.SYSTEM_USER_ID.equals(user.getUserId())) {
            return false;
        }
        if (Config.getBooleanProperty(
                FeatureFlagName.FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION, false)) {
            if (userDoesNotHaveAccess(user)) {
                return true;
            }
            final String caller = StackWalker.getInstance()
                    .walk(frames -> frames.map(StackWalker.StackFrame::getClassName)
                            .filter(name -> !name.equals(AppsAPIImpl.class.getName()))
                            .findFirst())
                    .orElse(StringPool.BLANK);
            if (delegatedCallersLogged.add(change + StringPool.COLON + caller)) {
                Logger.warn(AppsAPIImpl.class, String.format(
                        "Apps configuration %s by a non-administrator allowed by %s; this setting is deprecated and will be removed (caller %s)",
                        change ? "change" : "read",
                        FeatureFlagName.FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION, caller));
            }
            return false;
        }
        Logger.warn(AppsAPIImpl.class, String.format(
                "Apps configuration for app '%s' can only be %s by an administrator (user %s)",
                appKey, change ? "changed" : "read", user.getUserId()));
        return true;
    }

    @Override
    public List<String> listAppKeys(final Host host, final User user)
            throws DotDataException, DotSecurityException {
        if (userDoesNotHaveAccess(user)) {
            throw new DotSecurityException(String.format(
                    "Invalid attempt to get all App keys performed by user with id `%s` and host `%s` ",
                    user.getUserId(), host.getIdentifier())
            );
        }
        final Set<String> keys = secretsStore.listKeys().stream()
                .filter(s -> s.startsWith(host.getIdentifier()))
                .map(s -> s.replace(host.getIdentifier() + HOST_SECRET_KEY_SEPARATOR,
                        StringPool.BLANK))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // Include apps provisioned solely from env vars (no stored blob) for this site.
        final String hostName = host.getHostname();
        for (final String appKey : getAppDescriptorMap().keySet()) {
            if (hasEnvBackedSecretsForHostName(appKey, hostName)) {
                keys.add(appKey);
            }
        }
        return new ArrayList<>(keys);
    }

    /**
     * {@inheritDoc}
     * @return
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Override
    public Map<String, Set<String>> appKeysByHost() throws DotSecurityException, DotDataException{
      return appKeysByHost(true);
    }

    /**
     * Valid sites are those which are in working state and not marked as deleted (meaning archived)
     * @return
     * @throws DotSecurityException
     * @throws DotDataException
     */
    private Set<String> getValidSites() throws DotSecurityException, DotDataException {
        return Stream.concat(
                Stream.of(APILocator.systemHost()),
                hostAPI.findAllFromCache(APILocator.systemUser(), false).stream()
        ).filter(host -> Try.of(() -> !host.isArchived()).getOrElse(false)).map(Host::getIdentifier)
                .map(String::toLowerCase).collect(Collectors.toSet());
    }

    /**
     * This private version basically adds the possibility to filter sites that exist in our db
     * This becomes handy when people has secrets associated to a site and then for some reason decides to remove the site.
     * @param filterNonExisting
     * @return
     * @throws DotSecurityException
     * @throws DotDataException
     */
    private Map<String, Set<String>> appKeysByHost(final boolean filterNonExisting)
            throws DotSecurityException, DotDataException {
        final Set<String> validSites = getValidSites();
        Stream<String[]> stream = secretsStore.listKeys().stream()
                .filter(s -> s.contains(HOST_SECRET_KEY_SEPARATOR))
                .map(s -> s.split(HOST_SECRET_KEY_SEPARATOR))
                .filter(strings -> strings.length == 2);
        if (filterNonExisting) {
            stream = stream.filter(strings -> validSites.contains(strings[0]));
        }
        final Map<String, Set<String>> result = stream.collect(Collectors.groupingBy(
                strings -> strings[0],
                Collectors.mapping(strings -> strings[1], Collectors.toCollection(HashSet::new))));
        // Include apps provisioned from env vars. Global tiers (System Host / legacy) are
        // host-independent, so compute them once and apply to every site; only the host-specific
        // tier-1 is evaluated per site.
        final Set<String> registeredAppKeys = getAppDescriptorMap().keySet();
        final Set<String> globalEnvApps = registeredAppKeys.stream()
                .filter(this::hasGlobalEnvBackedSecrets)
                .collect(Collectors.toCollection(HashSet::new));
        for (final String siteId : validSites) {
            for (final String appKey : globalEnvApps) {
                result.computeIfAbsent(siteId, k -> new HashSet<>()).add(appKey);
            }
            final String hostName = resolveHostName(siteId); // resolve once per site, not per app
            for (final String appKey : registeredAppKeys) {
                if (hasHostEnvBackedSecrets(appKey, hostName)) {
                    result.computeIfAbsent(siteId, k -> new HashSet<>()).add(appKey);
                }
            }
        }
        return result;
    }
    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<AppSecrets> getSecrets(final String key,
            final Host host, final User user) throws DotDataException, DotSecurityException {
            return getSecrets(key, false, host, user);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<AppSecrets> getSecrets(final String key,
            final boolean fallbackOnSystemHost,
            final Host host, final User user) throws DotDataException, DotSecurityException {

        if(!licenseValiditySupplier.hasValidLicense()){
            throw new InvalidLicenseException("Apps requires of an enterprise level license.");
        }
        if (userCannotManageAppConfiguration(user, key, false)) {
            throw new DotSecurityException(String.format(
                    "Invalid secret access attempt on `%s` performed by user with id `%s` and host `%s` ",
                    key, user.getUserId(), host.getIdentifier()));
        }
        return resolveSecrets(key, fallbackOnSystemHost, host);
    }

    /**
     * Reads an app's current secrets for a write that has already passed
     * {@link #throwIfUserCannotWrite(String, String, User)}, so the user rule is not evaluated a
     * second time as a read.
     *
     * @param key                  the app key
     * @param fallbackOnSystemHost whether the System Host tiers participate
     * @param host                 the site being resolved
     * @return the merged {@link AppSecrets}, or {@link Optional#empty()} when nothing resolves
     */
    private Optional<AppSecrets> readSecretsAfterWriteCheck(final String key,
            final boolean fallbackOnSystemHost, final Host host) throws DotDataException {
        if(!licenseValiditySupplier.hasValidLicense()){
            throw new InvalidLicenseException("Apps requires of an enterprise level license.");
        }
        return resolveSecrets(key, fallbackOnSystemHost, host);
    }

    /**
     * Resolves an app's secrets for a site by walking the 5-tier, specificity-first precedence model
     * independently for each declared/stored param. Env vars (tiers 1, 3, 4) and stored values
     * (tiers 2, 5) are merged per-param so an app can be fully provisioned from the environment with
     * no stored blob, while a deliberate per-host stored value still wins over a global env var.
     * <p>
     * Precedence (highest to lowest):
     * <ol>
     *   <li>host-specific env — {@code DOT_{APP_KEY}_{HOSTNAME}_{APP_VALUE_KEY}} (locks the UI field)</li>
     *   <li>host-specific stored / UI value</li>
     *   <li>System Host env — {@code DOT_{APP_KEY}_SYSTEM_HOST_{APP_VALUE_KEY}}</li>
     *   <li>legacy global env — {@code APP_{APP_KEY}_PARAM_{APP_VALUE_KEY}} (deprecation warning)</li>
     *   <li>System Host stored value</li>
     * </ol>
     * Without fallback, ordinary sites skip tiers 3 and 5. The System Host still resolves its own
     * environment values at tier 3 and its own stored values at tier 2.
     * Env tiers are only consulted for registered apps (a deployed {@link AppDescriptor} is required
     * to enumerate the param names used for construct-and-lookup).
     *
     * @param key                  the app key (matches {@link AppDescriptor#getKey()})
     * @param fallbackOnSystemHost whether the System Host tiers participate
     * @param host                 the site being resolved
     * @return the merged {@link AppSecrets}, or {@link Optional#empty()} when nothing resolves
     */
    private Optional<AppSecrets> resolveSecrets(final String key,
            final boolean fallbackOnSystemHost, final Host host) throws DotDataException {

        // Stored tiers (tier-2 host, tier-5 System Host) — raw, without the legacy env overlay so the
        // env tiers can be applied explicitly at the correct precedence below.
        final Map<String, Secret> hostStored = readStoredSecrets(internalKey(key, host));
        final Map<String, Secret> systemStored = fallbackOnSystemHost
                ? readStoredSecrets(internalKey(key, APILocator.systemHost()))
                : Map.of();

        // Descriptor params drive env construct-and-lookup; env provisioning requires registration.
        // Key may be null/blank (e.g. the global service); only env tiers need a descriptor.
        final AppDescriptor appDescriptor =
                isSet(key) ? getAppDescriptorMap().get(key.toLowerCase()) : null;
        final Map<String, ParamDescriptor> params =
                null != appDescriptor ? appDescriptor.getParams() : Map.of();
        // host may be null (e.g. GoogleTranslationService falls back to a null host when the site
        // lookup misses). A null host has no hostname, so tier-1 host-specific env is simply skipped
        // while the System Host / legacy / stored tiers still resolve.
        final String hostName = null != host ? host.getHostname() : null;
        final boolean envEligible = null != appDescriptor && isSet(hostName);
        final boolean includeSystemHostEnv = fallbackOnSystemHost
                || (host != null && Host.SYSTEM_HOST.equals(host.getIdentifier()));

        final Set<String> paramNames = new LinkedHashSet<>(params.keySet());
        paramNames.addAll(hostStored.keySet());
        if (fallbackOnSystemHost) {
            paramNames.addAll(systemStored.keySet());
        }

        final AppSecrets.Builder builder = AppSecrets.builder().withKey(key);
        boolean anyResolved = false;
        for (final String paramName : paramNames) {
            final ParamDescriptor describedParam = params.get(paramName);
            Optional<Secret> resolved = Optional.empty();

            // Tier 1 — host-specific env (locks the field).
            if (envEligible) {
                resolved = AppsUtil.hostEnvSecret(key, hostName, paramName, describedParam);
            }
            // Tier 2 — host-specific stored value.
            if (resolved.isEmpty()) {
                resolved = Optional.ofNullable(hostStored.get(paramName));
            }
            // Tier 3 — System Host env, local to the System Host and inherited only on request.
            if (resolved.isEmpty() && includeSystemHostEnv && null != appDescriptor) {
                resolved = AppsUtil.systemHostEnvSecret(key, paramName, describedParam);
            }
            // Tier 4 — legacy global env (deprecation warning).
            if (resolved.isEmpty() && null != appDescriptor) {
                resolved = AppsUtil.legacyEnvSecret(key, paramName, describedParam);
            }
            // Tier 5 — System Host stored value (suppressed when fallbackOnSystemHost is false).
            if (resolved.isEmpty() && fallbackOnSystemHost) {
                resolved = Optional.ofNullable(systemStored.get(paramName));
            }

            if (resolved.isPresent()) {
                builder.withSecret(paramName, resolved.get());
                anyResolved = true;
            }
        }
        return anyResolved ? Optional.of(builder.build()) : Optional.empty();
    }

    /**
     * Reads and deserializes a stored secrets blob by internal key, without applying the legacy env
     * overlay (the tier-aware resolver applies env tiers explicitly). Secret values are intentionally
     * not cached. Returns an empty map when no blob exists.
     */
    private Map<String, Secret> readStoredSecrets(final String internalKey) throws DotDataException {
        final Optional<char[]> optionalChars = secretsStore.getValue(internalKey);
        if (optionalChars.isEmpty()) {
            return Map.of();
        }
        return readJson(optionalChars.get(), false).getSecrets();
    }

    /**
     * In s similar fashion as `getSecrets` does this method hits the secrets repo but it does not deal or convert the entry into a json object
     * This only tells you if the service-key exists for a specific host.
     * @param serviceKey
     * @param hostIdentifier
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    private boolean hasAnySecrets(final String serviceKey,
            final String hostIdentifier, final User user) throws DotDataException, DotSecurityException {
        if (userDoesNotHaveAccess(user)) {
            throw new DotSecurityException(String.format(
                    "Invalid secret access attempt on `%s` performed by user with id `%s` and host `%s` ",
                    serviceKey, user.getUserId(), hostIdentifier));
        }
        return secretsStore.containsKey(internalKey(serviceKey, hostIdentifier))
                || hasEnvBackedSecrets(serviceKey, hostIdentifier);
    }

    /**
     * Lazily detects whether any environment variable backs the given app on the given site, so an
     * app provisioned solely from env vars (no stored blob) is still reported as configured by the
     * listing/presence methods. Env detection requires a registered {@link AppDescriptor} (its params
     * drive construct-and-lookup). For each declared param the host-specific (tier-1), System Host
     * (tier-3) and legacy global (tier-4) env vars are checked; the System Host and legacy tiers are
     * global, so they make every site report as configured (mirroring the stored System Host cascade).
     * <p>
     * No startup index is built: lookups go through {@link Config} which holds env vars in memory
     * after startup, so this stays correct for sites created at runtime.
     *
     * @param serviceKey     the app key
     * @param hostIdentifier the site identifier
     * @return {@code true} when at least one declared param resolves from an env var
     */
    private boolean hasEnvBackedSecrets(final String serviceKey, final String hostIdentifier) {
        return hasEnvBackedSecretsForHostName(serviceKey, resolveHostName(hostIdentifier));
    }

    /**
     * Resolves a site's hostname from its identifier, or {@code null} if it cannot be resolved.
     */
    private String resolveHostName(final String hostIdentifier) {
        return Try.of(() -> hostAPI.find(hostIdentifier, APILocator.systemUser(), false))
                .map(Host::getHostname)
                .getOrNull();
    }

    /**
     * Same as {@link #hasEnvBackedSecrets(String, String)} but takes an already-resolved hostname so
     * callers iterating many apps for the same site (e.g. {@code appKeysByHost}) resolve the host
     * once instead of per app. Checks both host-specific (tier-1) and global (tier-3/4) env tiers.
     */
    private boolean hasEnvBackedSecretsForHostName(final String serviceKey, final String hostName) {
        return hasHostEnvBackedSecrets(serviceKey, hostName)
                || hasGlobalEnvBackedSecrets(serviceKey);
    }

    /**
     * Whether any declared param of the app resolves from a host-specific (tier-1) env var for the
     * given hostname. Must be evaluated per site.
     */
    private boolean hasHostEnvBackedSecrets(final String serviceKey, final String hostName) {
        if (!isSet(hostName)) {
            return false;
        }
        final AppDescriptor appDescriptor = getAppDescriptorMap().get(serviceKey.toLowerCase());
        if (null == appDescriptor) {
            return false;
        }
        return appDescriptor.getParams().entrySet().stream().anyMatch(param ->
                AppsUtil.hostEnvSecret(serviceKey, hostName, param.getKey(), param.getValue())
                        .isPresent());
    }

    /**
     * Whether any declared param of the app resolves from a global env tier — System Host (tier-3)
     * or legacy (tier-4). These are host-independent, so the result is the same for every site and
     * can be computed once.
     */
    private boolean hasGlobalEnvBackedSecrets(final String serviceKey) {
        final AppDescriptor appDescriptor = getAppDescriptorMap().get(serviceKey.toLowerCase());
        if (null == appDescriptor) {
            return false;
        }
        return appDescriptor.getParams().entrySet().stream().anyMatch(param ->
                AppsUtil.systemHostEnvSecret(serviceKey, param.getKey(), param.getValue()).isPresent()
                        || AppsUtil.legacyEnvSecret(serviceKey, param.getKey(), param.getValue())
                        .isPresent());
    }

    /**
     * {@inheritDoc}
     * @param user
     * @return
     */
    public Set<String> filterSitesForAppKey(final String key, final Collection<String> siteIdentifiers, final User user){
        return siteIdentifiers.stream().filter(id -> {
            try {
                return hasAnySecrets(key, id, user);
            } catch (DotDataException | DotSecurityException e) {
                // Pre-existing behaviour: this method's contract is "if the secrets for this site
                // cannot be determined, treat it as having none".
                Logger.error(AppsAPIImpl.class,
                        String.format("Error getting secret from `%s` ", key), e);
            } catch (DotRuntimeException e) {
                // Since issue #36724 an unreadable store raises instead of silently wiping itself.
                // That must degrade here: request paths reach this method (the Apps listing, the SAML
                // configuration check), so raising turns an unreadable store into a 500 for them.
                //
                // Matched on the CAUSE CHAIN rather than the thrown type. SecretsStoreUnreadableException
                // does not survive the journey: there are nine `catch (Exception e) { throw new
                // DotRuntimeException(e); }` re-wraps between where it is raised and here --
                // SecretCachedKeyStoreImpl.containsKey is the one on this path -- so catching the
                // specific type alone never matches in production. Matching the chain is robust to
                // however many layers re-wrap it, and to a tenth being added later.
                if (!ExceptionUtil.causedBy(e, SecretsStoreUnreadableException.class)) {
                    // A database blip, a cache failure, a programming error. Those stay loud rather
                    // than reading as "0 configurations".
                    throw e;
                }
                // Deliberate consequence: against an unreadable store this method counts 0 for every
                // site, while opening an app's DETAIL raises, because getSecrets() is not swallowed.
                // The count is best-effort, the detail view authoritative.
                //
                // A bare 0 here would read as "your secrets are gone" on the Apps portlet, so the
                // listing does not rely on it alone: AppsHelper.getAvailableDescriptorViewsWithErrors
                // reports the condition explicitly through the endpoint's partial-failure channel
                // (issue #37061, fixed in this PR). Note that guard has to live there rather than
                // here, because appKeysByHost() raises while being evaluated as this method's own
                // argument -- before this catch is ever reached.
                // debug, not error, and deliberately so. This fires once per site per call, and
                // request paths call this method repeatedly. Because the
                // condition persists until an operator fixes it, logging at ERROR here reproduces
                // exactly the flood this PR throttles inside the helper: an actionable message
                // repeated thousands of times stops being actionable.
                //
                // Nothing is lost. SecretsKeyStoreHelper.handleUnrecoverableLoad already logs the
                // one ERROR that carries the diagnosis and the remediation, rate-limited to one per
                // SECRETS_STORE_LOAD_FAILURE_REPORT_INTERVAL_MILLIS. This line only restated that a
                // particular app is being reported as unconfigured, which adds no new information.
                Logger.debug(AppsAPIImpl.class, () -> String.format(
                        "App secrets store is unreadable; reporting no secrets for `%s`: %s",
                        key, e.getMessage()));
            }
            return false;
        }).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void deleteSecret(final String key, final Set<String> propOrSecretName,
            final Host host, final User user)
            throws DotDataException, DotSecurityException {
        throwIfUserCannotWrite(key, host.getIdentifier(), user);
        final Optional<AppSecrets> secretsForService = readSecretsAfterWriteCheck(key, false, host);
        if (secretsForService.isPresent()) {
            final AppSecrets.Builder builder = new AppSecrets.Builder();
            final AppSecrets serviceSecrets = secretsForService.get();
            final Map<String, Secret> secrets = serviceSecrets.getSecrets();

            for (final Entry<String, Secret> entry : secrets.entrySet()) {
                // Drop the secret(s) being deleted; persist the remaining.
                if (propOrSecretName.contains(entry.getKey())) {
                    continue;
                }
                // Never write env-backed values into the stored blob; they stay env-resolved at read.
                if (entry.getValue().isFromEnv()) {
                    continue;
                }
                builder.withSecret(entry.getKey(), entry.getValue());
            }
            writeSecrets(builder.withKey(key).build(), host.getIdentifier(), user);
        } else {
            throw new DotDataException(
                    String.format("Unable to find secret-property named `%s` for service `%s` .",
                            propOrSecretName, key));
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void saveSecret(final String key, final Tuple2<String, Secret> keyAndSecret,
            final Host host, final User user)
            throws DotDataException, DotSecurityException {
        throwIfUserCannotWrite(key, host.getIdentifier(), user);
        final Optional<AppSecrets> secretsForService = readSecretsAfterWriteCheck(key, false, host);
        if (secretsForService.isPresent()) {
            //The secret already exists and wee need to update one specific entry they rest should be copy as they are
            final AppSecrets serviceSecrets = secretsForService.get();
            final Map<String, Secret> secrets = serviceSecrets.getSecrets();
            final AppSecrets.Builder builder = new AppSecrets.Builder();

            for (final Entry<String, Secret> entry : secrets.entrySet()) {
                // Never copy env-backed values into the stored blob; they stay env-resolved at read.
                if (entry.getValue().isFromEnv()) {
                    continue;
                }
                //Replace all existing secret/property that must be copied as it is.
                builder.withSecret(entry.getKey(), entry.getValue());
            }
            //finally override or add the new value.
            builder.withSecret(keyAndSecret._1, keyAndSecret._2);

            writeSecrets(builder.withKey(key).build(), host.getIdentifier(), user);
        } else {
            //The secret is brand new . We need to create a whole new one.
            final AppSecrets.Builder builder = new AppSecrets.Builder();
            builder.withSecret(keyAndSecret._1, keyAndSecret._2);
            writeSecrets(builder.withKey(key).build(), host.getIdentifier(), user);
        }
    }

    @Override
    public void saveSecrets(final AppSecrets secrets, final Host host, final User user)
            throws DotDataException, DotSecurityException {
            saveSecrets(secrets, host.getIdentifier(), user);
    }

    @Override
    public void saveSecrets(final AppSecrets secretsIn, final String hostIdentifier, final User user)
            throws DotDataException, DotSecurityException {
        throwIfUserCannotWrite(secretsIn.getKey(), hostIdentifier, user);
        writeSecrets(secretsIn, hostIdentifier, user);
    }

    /**
     * Stores an app's secrets for a site, keeping hidden values the caller did not change, and
     * broadcasts the save event. Callers must have run
     * {@link #throwIfUserCannotWrite(String, String, User)} first.
     *
     * @param secretsIn      the secrets to store
     * @param hostIdentifier the site the secrets belong to
     * @param user           the acting user, used for the site lookup and the save event
     */
    private void writeSecrets(final AppSecrets secretsIn, final String hostIdentifier,
            final User user) throws DotDataException, DotSecurityException {
        final String internalKey = internalKey(secretsIn.getKey(), hostIdentifier);
        Host host = hostAPI.find(hostIdentifier, user, true);
        Optional<AppSecrets> existingAppSecrets = readSecretsAfterWriteCheck(secretsIn.getKey(), false, host);
        AppSecrets secretsToSave = maintainHiddenValues(secretsIn, existingAppSecrets);
        secretsStore.deleteValue(internalKey);
        if (!secretsToSave.getSecrets().isEmpty()) {
                char[] chars = null;
                try {
                    chars = toJsonAsChars(secretsToSave);
                    secretsStore.saveValue(internalKey, chars);

                } finally {
                    if (null != chars) {
                        Arrays.fill(chars, (char) 0);
                    }
                }
            }
        notifySaveEventAndDestroySecret(secretsToSave, hostIdentifier, user);

    }

    AppSecrets maintainHiddenValues(final AppSecrets secretsToSave, Optional<AppSecrets> existingAppSecrets)
            throws DotDataException, DotSecurityException {

        // Note: we do not early-return when existing is empty — a submitted hidden mask must never be
        // persisted even when there is no existing stored value (e.g. the param is backed only by a
        // tier-3 System Host env var, which this fallbackOnSystemHost=false read does not surface).
        final Map<String, Secret> existingSecrets =
                existingAppSecrets.map(AppSecrets::getSecrets).orElse(Map.of());
        AppSecrets.Builder builder = new AppSecrets.Builder().withKey(secretsToSave.getKey());

        Map<String, Secret> secretsOut = new HashMap<>();
        for (Map.Entry<String, Secret> entry : secretsToSave.getSecrets().entrySet()) {
            final Secret existing = existingSecrets.get(entry.getKey());
            final boolean submittedMask = entry.getValue().isHidden()
                    && SecretViewSerializer.HIDDEN_SECRET_MASK.equals(entry.getValue().getString());
            if (submittedMask) {
                // The submitted value is the unchanged mask ("keep current"). NEVER persist the
                // literal mask. Retain the existing value only when it is a real stored secret;
                // if it is absent or env-backed, drop it so the param stays env-resolved (e.g. a
                // tier-3 System Host env value not present in this fallbackOnSystemHost=false read).
                if (existing != null && !existing.isFromEnv()) {
                    secretsOut.put(entry.getKey(), existing);
                }
                continue;
            }
            // Non-mask submit that exactly matches an env-backed existing value is an unchanged
            // env value re-submitted by the form (the inbound DTO can't carry fromEnv). Don't
            // snapshot it into the stored blob; leave it env-resolved. A genuinely changed value
            // differs and is persisted (a host-specific stored value legitimately wins per
            // specificity precedence).
            if (existing != null && existing.isFromEnv()
                    && entry.getValue().getString().equals(existing.getString())) {
                continue;
            }
            secretsOut.put(entry.getKey(), entry.getValue());
        }
        return builder.withSecrets(secretsOut).build();


    }



    /***
     * This will broadcast an async AppSecretSavedEvent
     * and will also perform a clean-up (destroy) over the secret once all the event subscribers are done consuming the event.
     * @param secrets
     * @param hostIdentifier
     * @param user
     */
    private void notifySaveEventAndDestroySecret(final AppSecrets secrets, final String hostIdentifier, final User user) {
        localSystemEventsAPI.asyncNotify(new AppSecretSavedEvent(secrets, hostIdentifier, user.getUserId()),
            event -> {
                final AppSecretSavedEvent appSecretSavedEvent = (AppSecretSavedEvent) event;
                final AppSecrets appSecrets = appSecretSavedEvent.getAppSecrets();
                if (null != appSecrets) {
                    appSecrets.destroy();
                }
            });
    }


    @Override
    public void deleteSecrets(final String key, final Host host, final User user)
            throws DotDataException, DotSecurityException {
        deleteSecrets(key, host.getIdentifier(), user);
    }

    @Override
    public List<AppDescriptor> getAppDescriptors(final User user)
            throws DotDataException, DotSecurityException {

        if(!licenseValiditySupplier.hasValidLicense()){
            throw new InvalidLicenseException("Apps requires of an enterprise level license.");
        }

        if (userDoesNotHaveAccess(user)) {
            throw new DotSecurityException(String.format(
                    "Invalid attempt to get all available App descriptors performed by user with id `%s`.",
                    user.getUserId()));
        }

        return getAppDescriptorsMeta();
    }

    /**
     * AppDescriptor mapped as alist
     * @return
     */
    private List<AppDescriptor> getAppDescriptorsMeta() {

        synchronized (AppsAPIImpl.class) {
            return appsCache.getAppDescriptorsMeta(() -> {
                try {
                    return appDescriptorHelper.loadAppDescriptors();
                } catch (IOException | URISyntaxException e) {
                    Logger.error(AppsAPIImpl.class,
                            "An error occurred while loading the service descriptor yml files. ",
                            e);
                    throw new DotRuntimeException(e);
                }
            });
        }
    }

    @Override
    public Optional<AppDescriptor> getAppDescriptor(final String key,
            final User user)
            throws DotDataException, DotSecurityException {

        if(!licenseValiditySupplier.hasValidLicense()){
           throw new InvalidLicenseException("Apps requires of an enterprise level license.");
        }

        if (userDoesNotHaveAccess(user)) {
            throw new DotSecurityException(String.format(
                    "Invalid attempt to get all available App descriptors performed by user with id `%s`.",
                    user.getUserId()));
        }

        final String appKeyLC = key.toLowerCase();
        final AppDescriptor appDescriptorMeta = getAppDescriptorMap()
                .get(appKeyLC);
        return null == appDescriptorMeta ? Optional.empty()
                : Optional.of(appDescriptorMeta);
    }

    /**
     * Writes an uploaded app descriptor into the user apps directory. Uploading a descriptor is a
     * change to Apps configuration, so it follows
     * {@link #userCannotManageAppConfiguration(User, String, boolean)} before any file is read.
     */
    @Override
    public AppDescriptor createAppDescriptor(final File file,
            final User user) throws DotDataException, AlreadyExistException, DotSecurityException {
        if (userCannotManageAppConfiguration(user, file.getName(), true)) {
            throw new DotSecurityException(String.format(
                    "Invalid attempt to create an app descriptor performed by user with id `%s`.",
                    user.getUserId()));
        }
        final Path ymlFilesPath = getUserAppsDescriptorDirectory();
        final File basePath = ymlFilesPath.toFile();
        if (!basePath.exists()) {
            basePath.mkdirs();
        }
        Logger.debug(AppsAPIImpl.class, () -> " ymlFiles are set under:  " + ymlFilesPath);

        final AppSchema appSchema = appDescriptorHelper.readAppFile(file.toPath());
        // Now validate the incoming file.. see if we're rewriting an existing file or attempting to re-use an already in use service-key.
        if (appDescriptorHelper.validateAppDescriptor(appSchema)) {
            final File incomingFile = new File(basePath, file.getName());
            if (incomingFile.exists()) {
                throw new AlreadyExistException(
                        String.format(
                                "Invalid attempt to override an existing file named '%s'.",
                                incomingFile.getName()));
            }

            appDescriptorHelper.writeAppFile(incomingFile, appSchema);

            invalidateCache();
        }
        return new AppDescriptorImpl(file.getName(), false, appSchema);

    }


    /**
     * Deletes the app's configuration on every site and, when asked, its descriptor file. Removing
     * an app is a change to Apps configuration, so it follows
     * {@link #userCannotManageAppConfiguration(User, String, boolean)} once, before any lookup, and
     * the per-site deletes below do not evaluate it again.
     */
    @Override
    public void removeApp(final String key, final User user,
            final boolean removeDescriptor)
            throws DotSecurityException, DotDataException {
        if (userCannotManageAppConfiguration(user, key, true)) {
            throw new DotSecurityException(String.format(
                    "Invalid attempt to delete an App descriptor performed by user with id `%s`.",
                    user.getUserId()));
        }
        final String appKeyLC = key.toLowerCase();
        final AppDescriptor appDescriptorMeta = getAppDescriptorMap().get(appKeyLC);
        if (null == appDescriptorMeta) {
            throw new DoesNotExistException(String.format("The requested descriptor `%s` does not exist.",key));
        }else{
            // if we succeed trying to find the descriptor.
            // Lets get all the service-keys and organized by host-id
            final Map<String, Set<String>> appKeysByHost = appKeysByHost(true);
            for (final Entry<String, Set<String>> entry : appKeysByHost.entrySet()) {
                final String hostId = entry.getKey();
                final Set<String> appKeys = entry.getValue();
                //Now we need to verify the service-key has a configuration for this host.
                if(appKeys.contains(appKeyLC)){
                    //And if it does we attempt to delete all the secrets.
                    secretsStore.deleteValue(internalKey(key, hostId));
                }
            }
            if(removeDescriptor) {
                removeDescriptor(appDescriptorMeta);
            }
            invalidateCache();
        }
    }

    private void deleteSecrets(final String key, final String siteIdentifier, final User user)
            throws DotDataException, DotSecurityException {
        throwIfUserCannotWrite(key, siteIdentifier, user);
        secretsStore.deleteValue(internalKey(key, siteIdentifier));
    }

    /**
     * Refuses a secret save or delete unless
     * {@link #userCannotManageAppConfiguration(User, String, boolean)} allows it.
     *
     * @param key            the app key
     * @param hostIdentifier the site the secrets belong to
     * @param user           the acting user
     * @throws DotSecurityException when the user may not write the app's secrets
     */
    private void throwIfUserCannotWrite(final String key, final String hostIdentifier,
            final User user) throws DotDataException, DotSecurityException {
        if (userCannotManageAppConfiguration(user, key, true)) {
            throw new DotSecurityException(String.format(
                    "Invalid secret update attempt on `%s` performed by user with id `%s` and host `%s` ",
                    key, user.getUserId(), hostIdentifier));
        }
    }

    private Map<String, AppDescriptor> getAppDescriptorMap(){
        return appsCache.getAppDescriptorsMap(this::getAppDescriptorsMeta);
    }

    /**
     * Removes the yml file itself.
     * @param descriptor
     * @throws DotDataException
     */
    private void removeDescriptor(final AppDescriptor descriptor)
            throws DotDataException, DotSecurityException {
        final AppDescriptorImpl appDescriptor = (AppDescriptorImpl)descriptor;
        if(appDescriptor.isSystemApp()){
            throw new DotSecurityException(" System app files are not allowed to be removed. ");
        }
        final String fileName = appDescriptor.getFileName();
        //Now we need to remove the file it self.
        final Path ymlFilesPath = getUserAppsDescriptorDirectory();
        final Path file = Paths.get(ymlFilesPath + File.separator + fileName).normalize();
        if (!file.toFile().exists()) {
            throw new DoesNotExistException(
                    String.format(" File with path `%s` does not exist. ", file));
        }
        try {
            Logger.warn(AppsAPIImpl.class, () -> String
                    .format(" Failed attempt to delete file with path `%s` ", file));
            Files.delete(file);
        } catch (IOException e) {
            throw new DotDataException(e);
        }
    }

    /**
     * This gives a Map organized by host id that contains a Map of secrets and their warnings asa list.
     * @param appDescriptor
     * @param sitesWithConfigurations
     * @param user
     * @return A Map organized by host id that contains a Map of secrets and their warnings
     * @throws DotSecurityException
     * @throws DotDataException
     */
    public Map<String, Map<String, List<String>>> computeWarningsBySite(final AppDescriptor appDescriptor,
            final Set<String> sitesWithConfigurations, final User user)
            throws DotSecurityException, DotDataException {
        final Builder<String, Map<String, List<String>>> builder = ImmutableMap.builder();
        for (String siteId : sitesWithConfigurations) {
            //if this is coming directly from the keyStore it's all lowercase.
            siteId = Host.SYSTEM_HOST.equalsIgnoreCase(siteId) ? Host.SYSTEM_HOST : siteId;
            final Host site = hostAPI.find(siteId, user, false);
            if(null != site){
               final Map<String, List<String>> warnings = computeSecretWarnings(appDescriptor, site, user);
               builder.put(site.getIdentifier().toLowerCase(), warnings);
            }
        }
        return builder.build();
    }

    /**
     * The returned list for now will only have one entry. However the structure is a Map of list to allow several warnings in future implementations.
     * @param appDescriptor
     * @param site
     * @param user
     * @return Map of params and a List of warnings.
     * @throws DotSecurityException
     * @throws DotDataException
     */
    public Map<String, List<String>> computeSecretWarnings(final AppDescriptor appDescriptor,
            final Host site, final User user)
            throws DotSecurityException, DotDataException {
        final String appKey = appDescriptor.getKey();
        final boolean hasConfigurations = !filterSitesForAppKey(appKey, List.of(site.getIdentifier()),
                user).isEmpty();
        if (hasConfigurations) {
            // Warnings only name required params that have no value, so they follow the listing
            // rule (checked by filterSitesForAppKey above) rather than the rule for reading values.
            final Optional<AppSecrets> secretsOptional = resolveSecrets(appKey, false, site);
            if (secretsOptional.isPresent()) {
                final Map<String, List<String>> warnings = new HashMap<>();
                final AppSecrets appSecrets = secretsOptional.get();
                for (final Entry<String, ParamDescriptor> entry : appDescriptor.getParams().entrySet()) {
                    final String paramName = entry.getKey();
                    final ParamDescriptor descriptor = entry.getValue();
                    final Secret secret = appSecrets.getSecrets().get(paramName);
                    if (isRequiredWithNoDefaultValue(descriptor, secret)) {
                        warnings.put(paramName, List.of(String
                                .format("`%s` is required. It is missing a value and no default is provided.",
                                        paramName)));
                    }
                }
                return warnings;
            }
        }
        return emptyMap();
    }

    /**
     * Condition check This verifies the descriptor demands the param to be required but.. No default value is provided and the secret neither has a stored value
     * @param descriptor ParamDescriptor
     * @param secret stored secret
     * @return
     */
    private boolean isRequiredWithNoDefaultValue(final ParamDescriptor descriptor, final Secret secret ){
        //Verify we have a param marked required and no default Value
        final boolean isRequiredWithNoDefaultParam = (descriptor.isRequired() && isEmpty(descriptor.getValue()));
        //Verify the secret is empty. An env-locked (tier-1) value lives in envVarValue, not value, so
        // honor hasEnvVarValue() — otherwise an env-provisioned required param is wrongly flagged missing.
        final boolean isSecretWithEmptyValue =
                (null == secret || (!secret.hasEnvVarValue() && isNotSet(secret.getValue())));
        return isRequiredWithNoDefaultParam && isSecretWithEmptyValue;
    }

    /**
     * Verify an object is an empty value
     * @param value
     * @return
     */
    private boolean isEmpty(final Object value){
        if(value == null){
           return true;
        }

        if(value instanceof String){
           return isNotSet((String)value);
        }

        if(value instanceof char[]){
            return isNotSet((char[]) value);
        }

        if(value instanceof List){
           return  ((List)value).isEmpty();
        }

        return false;
    }

    /**
     * Tells whether settings stored under an app key belong to an app dotCMS no longer ships: the
     * key is one of {@link #RETIRED_APP_KEYS} and no descriptor for it is installed. An instance
     * that installs its own app under one of those keys keeps it, and its settings are handled
     * like any other app's.
     *
     * @param appKey the app key, in any case
     * @return {@code true} when the settings are left over from a removed app
     */
    private boolean isRetiredApp(final String appKey) {
        final String appKeyLC = appKey.toLowerCase();
        return RETIRED_APP_KEYS.contains(appKeyLC) && !getAppDescriptorMap().containsKey(appKeyLC);
    }

    private void invalidateCache() {
        appsCache.invalidateDescriptorsCache();
    }

    /**
     * Method meant to to be consumed from a delete site event.
     * @param host
     * @param user
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Override
    public void removeSecretsForSite(final Host host, final User user)
            throws DotDataException, DotSecurityException {
        Logger.info(AppsAPIImpl.class, () -> String.format(" Removing secrets under site `%s` ", host.getName()));
        //This must be called with param filterNonExisting in false since the first thing that delete-site does is clear cache.
        final Map<String, Set<String>> keysByHost = appKeysByHost(false);
        final Set<String> secretKeys = keysByHost.get(host.getIdentifier().toLowerCase());
        if (null != secretKeys) {
            for (final String secretKey : secretKeys) {
                deleteSecrets(secretKey, host.getIdentifier(), user);
                Logger.info(AppsAPIImpl.class, () -> String.format(" Secret with `%s` has been removed. ", secretKey));
            }
        }
    }

    /**
     * On the event of a Key reset. We need to react and handle it as best we can.
     * @param user
     * @throws DotDataException
     */
    @Override
    public void resetSecrets(final User user)
            throws DotDataException, IOException {
       //Since we just regenerated the key Company. Accessing it is near impossible.
       //Best we can do is create a backup and recreate an empty one.
       secretsStore.backupAndRemoveKeyStore();
       //Clear cache forces reloading the yml app descriptors.
       appsCache.clearCache();
    }


    /**
     * {@inheritDoc}
     * @param key
     * @param paramAppKeysBySite
     * @return
     */
    public Path exportSecrets(final Key key, final boolean exportAll,
            final Map<String, Set<String>> paramAppKeysBySite, final User user)
            throws DotDataException, DotSecurityException, IOException {

        if(!user.isAdmin()){
            throw new DotSecurityException("Only Admins are allowed to perform an export operation.");
        }

        if(!licenseValiditySupplier.hasValidLicense()){
            throw new InvalidLicenseException("Apps requires of an enterprise level license.");
        }

        final AppsSecretsImportExport exportedSecrets;
        if (exportAll) {
            exportedSecrets = collectSecretsForExport(appKeysByHost(), user);
        } else {
           if(null == paramAppKeysBySite || paramAppKeysBySite.isEmpty()){
              throw new IllegalArgumentException("No `AppKeysBySite` param was specified.");
           }
           exportedSecrets = collectSecretsForExport(paramAppKeysBySite, user);
        }

        Logger.info(AppsAPIImpl.class," exporting : "+exportedSecrets);

        return exportSecret(exportedSecrets, key);
    }


    /**
     * Collects the stored settings to write into an export file, for each selected app on each
     * selected site. Apps provisioned only from environment variables have nothing stored and are
     * skipped, and so are settings left over from an app dotCMS no longer ships
     * ({@link #isRetiredApp(String)}).
     *
     * @param paramAppKeysBySite the app keys to export, by site identifier
     * @param user               the exporting user, used to look up the sites
     * @return the settings to export, by site identifier
     * @throws DotDataException     if the settings cannot be read
     * @throws DotSecurityException if a site cannot be read
     * @throws IllegalArgumentException if nothing is stored, a site does not exist, or the
     *                                  selection leaves nothing to export
     */
    private AppsSecretsImportExport collectSecretsForExport(final Map<String, Set<String>> paramAppKeysBySite, final User user)
            throws DotDataException, DotSecurityException {
        final Map<String, List<AppSecrets>> exportedSecrets = new HashMap<>();
        final Map<String, Set<String>> keysByHost = appKeysByHost();

        if(keysByHost.isEmpty()){
           throw new IllegalArgumentException("There are no secrets in storage to export. File would be empty. ");
        }

        for (final Entry<String, Set<String>> entry : paramAppKeysBySite.entrySet()) {
            final String siteId = entry.getKey();
            final Host site = Host.SYSTEM_HOST.equalsIgnoreCase(siteId) ? hostAPI.findSystemHost() : hostAPI.find(siteId, user, false);
            if (null != site ) {
                final Set<String> appKeysBySiteId = paramAppKeysBySite.get(siteId);
                if (isSet(appKeysBySiteId)) {
                    for (final String appKey : appKeysBySiteId) {
                        if (isRetiredApp(appKey)) {
                            Logger.info(AppsAPIImpl.class, () -> String.format(
                                    "Leaving settings for `%s` on site `%s` out of the export: dotCMS no longer ships this app.",
                                    appKey, site.getIdentifier()));
                            continue;
                        }
                        // Export persisted secrets only. Read the stored blob directly rather than
                        // through getSecrets(), which (since #35859) overlays env-var tiers onto the
                        // result. Env overrides belong to the target environment, not the export, and a
                        // locked (tier-1) env value masks the stored value with a null, which would
                        // corrupt the round-trip. Reading the raw blob preserves the real stored value.
                        final Map<String, Secret> stored = readStoredSecrets(internalKey(appKey, site));
                        if (stored.isEmpty()) {
                            // Nothing persisted for this app on this site — it's provisioned purely from
                            // env vars (appKeysByHost() lists env-backed apps too). There is nothing to
                            // export; skip it. If every selection is skipped the empty-result guard below
                            // raises a clear error.
                            Logger.debug(AppsAPIImpl.class, () -> String.format(
                                    "No stored secrets for app `%s` on site `%s`; skipping export (env-only).",
                                    appKey, site.getIdentifier()));
                            continue;
                        }
                        final AppSecrets.Builder builder = AppSecrets.builder().withKey(appKey);
                        stored.forEach(builder::withSecret);
                        exportedSecrets
                                .computeIfAbsent(siteId, list -> new LinkedList<>())
                                .add(builder.build());
                    }
                }
            } else {
                throw new IllegalArgumentException(String.format("Unable to find site `%s` ", siteId));
            }
        }
        if(exportedSecrets.isEmpty()){
            throw new IllegalArgumentException("Unable to collect any secrets for the given params. The result would be an empty file.");
        }
        return new AppsSecretsImportExport(exportedSecrets);
    }



    /**
     * {@inheritDoc}
     * <p>Settings for an app dotCMS no longer ships (see {@link #isRetiredApp(String)}) are skipped
     * with a warning. Any other entry that cannot be imported (an unknown site, an app with no local
     * descriptor, empty or invalid settings) stops the import, unless
     * {@code APPS_IMPORT_FAIL_SILENTLY} is on, in which case it is skipped too.</p>
     *
     * @param incomingFile the encrypted export file
     * @param key          the key the file was encrypted with
     * @param user         the importing user, who must be an administrator
     * @return the number of app settings saved
     * @throws DotDataException     if the settings cannot be read or saved
     * @throws DotSecurityException if the user is not an administrator
     * @throws IOException          if the file cannot be read
     */
    public int importSecretsAndSave(final Path incomingFile, final Key key, final User user)
            throws DotDataException, DotSecurityException, IOException {

        if(!user.isAdmin()){
            throw new DotSecurityException("Only Admins are allowed to perform an export operation.");
        }

        if(!licenseValiditySupplier.hasValidLicense()){
            throw new InvalidLicenseException("Apps requires of an enterprise level license.");
        }

        final String failSilentlyMessage = "These exceptions can be ignored by setting the property `APPS_IMPORT_FAIL_SILENTLY` to true.";
        final boolean failSilently = Config.getBooleanProperty(APPS_IMPORT_FAIL_SILENTLY, false);
        int count = 0;
        final Map<String, List<AppSecrets>> importedSecretsBySiteId = importSecrets(incomingFile, key);
        Logger.info(AppsAPIImpl.class,
                "Number of secrets found: " + importedSecretsBySiteId.size());
        for (final Entry<String, List<AppSecrets>> importEntry : importedSecretsBySiteId
                .entrySet()) {
            final String siteId = importEntry.getKey();
            final Host site = Host.SYSTEM_HOST.equalsIgnoreCase(siteId) ? hostAPI.findSystemHost() : hostAPI.find(siteId, user, false);
            if (null == site) {
                if (failSilently) {
                    Logger.warn(AppsAPIImpl.class, () -> String
                            .format("No site identified by `%s` was found locally.", siteId));
                    continue;
                }
                throw new IllegalArgumentException(
                        String.format("No site identified by `%s` was found locally.%n %s", siteId,
                                failSilentlyMessage));
            }

            for (final AppSecrets appSecrets : importEntry.getValue()) {
                final Optional<AppDescriptor> appDescriptor = getAppDescriptor(appSecrets.getKey(),
                        user);
                if (appDescriptor.isEmpty()) {
                    if (isRetiredApp(appSecrets.getKey())) {
                        Logger.warn(AppsAPIImpl.class, () -> String.format(
                                "Skipping settings for `%s` on site `%s`: dotCMS no longer ships this app.",
                                appSecrets.getKey(), siteId));
                        continue;
                    }
                    if (failSilently) {
                        Logger.warn(AppsAPIImpl.class, () -> String
                                .format("No App Descriptor `%s` was found locally.",
                                        appSecrets.getKey()));
                        continue;
                    }
                    throw new IllegalArgumentException(
                            String.format("No App Descriptor `%s` was found locally.%n %s",
                                    appSecrets.getKey(), failSilentlyMessage));
                }

                if (appSecrets.getSecrets().isEmpty()) {
                    if (failSilently) {
                        Logger.warn(AppsAPIImpl.class, () -> String
                                .format("Incoming empty secret `%s` will be skipped.",
                                        appSecrets.getKey()));
                        continue;
                    }
                    throw new IllegalArgumentException(
                            String.format("Incoming empty secret `%s` could replace local copy.%n %s ",
                                    appSecrets.getKey(), failSilentlyMessage));
                }
                try {
                    validateForSave(mapForValidation(appSecrets), appDescriptor.get(), Optional.empty());
                } catch (IllegalArgumentException ae) {
                    if (failSilently) {
                        Logger.warn(AppsAPIImpl.class, () -> String
                                .format("Incoming secret `%s` has validation issues with local descriptor will be skipped.",
                                        appSecrets.getKey()));
                        continue;
                    }
                    throw new IllegalArgumentException(
                            String.format(
                                    "Incoming secret `%s` has validation issues with local descriptor.%n %s ",
                                    appSecrets.getKey(), failSilentlyMessage),
                            ae);
                }
                Logger.info(AppsAPIImpl.class, String.format("Imported secret `%s` ", appSecrets));
                saveSecrets(appSecrets, site, user);
                count++;
            }
        }
        if(count >= 1){
          appsCache.flushSecret();
        }
        return count;
    }

}

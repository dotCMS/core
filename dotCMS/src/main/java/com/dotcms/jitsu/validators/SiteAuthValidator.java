package com.dotcms.jitsu.validators;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rest.api.v1.analytics.content.util.ContentAnalyticsUtil;
import com.dotcms.security.apps.AppSecrets;
import com.dotcms.security.apps.Secret;
import com.dotcms.security.apps.SecretsStoreUnreadableException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONObject;
import io.vavr.control.Try;

import javax.servlet.http.HttpServletRequest;
import java.util.Optional;

import static com.dotcms.jitsu.validators.ValidationErrorCode.INVALID_SITE_AUTH;
import static com.liferay.util.StringPool.BLANK;

/**
 * This custom validator verifies that the Site auth being passed down when submitting a Content
 * Analytics Event correctly matches the one set in the {@code Content Analytics} App. If it
 * doesn't, then the Event cannot be trusted, and will be rejected.
 *
 * @author Jose Castro
 * @since Jul 4th, 2025
 */
public class SiteAuthValidator implements AnalyticsValidator {


    private boolean respectSystemHostConfig = Config.getBooleanProperty("CONTENT_ANALYTICS_RESPECT_SYSTEM_HOST_CONFIG", true);



    @Override
    public boolean test(final JSONObject jsonValidatorBody) {
        return jsonValidatorBody.has(CUSTOM_VALIDATOR_ATTRIBUTE) &&
                SiteAuthValidator.class.getSimpleName().equalsIgnoreCase(jsonValidatorBody.get(CUSTOM_VALIDATOR_ATTRIBUTE).toString());
    }

    /** Validates a legacy event using the site from the current HTTP request. */
    @Override
    public void validate(final Object fieldValue) throws AnalyticsValidationException {
        final HttpServletRequest request = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        if (request == null) {
            throw new AnalyticsValidationException("Invalid Site Auth", INVALID_SITE_AUTH);
        }
        validate(fieldValue, ContentAnalyticsUtil.getSiteFromRequest(request));
    }

    /** Validates the Tag ID against the same site the proxy will attribute the event to. */
    public void validate(final Object fieldValue, final Host currentSite) throws AnalyticsValidationException {
        final String siteAuth = Try.of(fieldValue::toString).getOrElse(BLANK);
        try {
            final Optional<AppSecrets> secretsOpt = APILocator.getAppsAPI().getSecrets(
                    ContentAnalyticsUtil.CONTENT_ANALYTICS_APP_KEY, respectSystemHostConfig,
                    currentSite, APILocator.systemUser());
            final Secret tag = secretsOpt.map(AppSecrets::getSecrets)
                    .map(secrets -> secrets.get(ContentAnalyticsUtil.SITE_AUTH_KEY)).orElse(null);
            if (tag != null && UtilMethods.isSet(tag.getString()) && tag.getString().equals(siteAuth)) {
                return;
            }
            // An unreadable secrets store may be wrapped several times. Reject it as invalid
            // credentials, but let unrelated runtime failures propagate.
        } catch (final DotDataException | DotSecurityException | DotRuntimeException e) {

            if (e instanceof DotRuntimeException
                    && !ExceptionUtil.causedBy(e, SecretsStoreUnreadableException.class)) {
                // A database blip, a cache failure, a programming error -- stays loud rather than
                // being reported as an invalid site auth.
                throw (DotRuntimeException) e;
            }
            final String errorMsg = String.format("Site Auth for Site '%s' could not be verified: %s",
                    null != currentSite ? currentSite.getHostname() : BLANK, ExceptionUtil.getErrorMessage(e));
            Logger.warnAndDebug(SiteAuthValidator.class, errorMsg, e);
            throw new AnalyticsValidationException(errorMsg, INVALID_SITE_AUTH);
        }
        throw new AnalyticsValidationException("Invalid Site Auth", INVALID_SITE_AUTH);
    }
}

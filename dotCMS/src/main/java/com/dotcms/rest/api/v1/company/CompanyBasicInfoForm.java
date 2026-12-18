package com.dotcms.rest.api.v1.company;

import com.dotcms.company.CompanyLogoPath;
import com.dotcms.rest.api.Validated;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.dotmarketing.util.UtilMethods;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.validation.constraints.NotNull;
import com.dotcms.rest.exception.BadRequestException;

/**
 * Form for saving company basic information and branding settings.
 * Field names use semantic names that map to the Liferay Company model internally.
 *
 * @author hassandotcms
 */
@Schema(description = "Company basic information and branding settings")
public class CompanyBasicInfoForm extends Validated {

    /**
     * Company table columns are varchar(100).
     */
    static final int MAX_FIELD_LENGTH = 100;

    /**
     * Accepts #RGB, #RGBA, #RRGGBB, #RRGGBBAA.
     */
    private static final Pattern DISPLAYABLE_COLOR_PATTERN = Pattern.compile(
            "#[0-9A-Fa-f]{3,8}"
                    + "|[A-Za-z]+"
                    + "|(?i:rgba?|hsla?)\\(\\s*[0-9.]+%?\\s*(?:,\\s*[0-9.]+%?\\s*){2,3}\\)");
    private static final Pattern HEX_COLOR_PATTERN =
            Pattern.compile("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");

    /**
     * A host name or an http(s) address, with an optional port (1 to 65535) and path:
     * {@code localhost}, {@code demo.dotcms.com:8080}, {@code https://demo.dotcms.com/dotcms}.
     * A bare host is accepted because the server adds {@code https://} when it builds links. The
     * Configuration portlet applies the same rule before Save.
     */
    private static final Pattern PORTAL_URL_PATTERN = Pattern.compile(
            "^(?:https?://)?[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*"
                    + "(?::(?:6553[0-5]|655[0-2]\\d|65[0-4]\\d{2}|6[0-4]\\d{3}"
                    + "|[1-5]\\d{4}|[1-9]\\d{0,3}))?"
                    + "(?:/\\S*)?$",
            Pattern.CASE_INSENSITIVE);

    /**
     * A plain address or a display name with an address in angle brackets, either way with a
     * domain that has at least one dot: {@code admin@dotcms.com},
     * {@code dotCMS Website <website@dotcms.com>}. The Configuration portlet applies the same
     * rule before Save.
     */
    private static final Pattern SENDER_EMAIL_PATTERN = Pattern.compile(
            "^(?:[^<>]*<[^\\s<>@]+@[^\\s<>@.]+(?:\\.[^\\s<>@.]+)+>"
                    + "|[^\\s<>@]+@[^\\s<>@.]+(?:\\.[^\\s<>@.]+)+)$");

    /**
     * Number of the last login background bundled under {@code /html/images/backgrounds/}.
     */
    static final int LAST_BACKGROUND_PRESET = 11;

    /**
     * The bundled login backgrounds, as written in messages and API docs.
     */
    public static final String BACKGROUND_PRESETS_TEXT = "/html/images/backgrounds/bg-1.jpg to bg-"
            + LAST_BACKGROUND_PRESET + ".jpg";

    /**
     * The bundled login backgrounds. Matched exactly.
     */
    private static final Set<String> BACKGROUND_PRESETS = IntStream
            .rangeClosed(1, LAST_BACKGROUND_PRESET)
            .mapToObj(n -> "/html/images/backgrounds/bg-" + n + ".jpg")
            .collect(Collectors.toUnmodifiableSet());

    @JsonProperty("portalURL")
    @Schema(description = "Portal URL for the dotCMS instance: a host name or an http(s) address, "
            + "with an optional port and path (e.g. 'demo.dotcms.com' or "
            + "'https://demo.dotcms.com'). At most 100 characters. "
            + "Ignored on save when ADMIN_SITE_URL is configured.",
            example = "http://localhost:8080",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "portalURL is required")
    private final String portalURL;

    @JsonProperty("emailAddress")
    @Schema(description = "Company email address used as the system sender. "
            + "Accepts plain email (e.g. 'admin@dotcms.com') or display name format "
            + "(e.g. 'dotCMS Website <website@dotcms.com>'). "
            + "The mx domain is derived from this value when mx is not provided.",
            example = "admin@dotcms.com",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "emailAddress is required")
    private final String emailAddress;

    @JsonProperty("mx")
    @Schema(description = "Mail exchange domain (derived from emailAddress if not provided)", example = "dotcms.com")
    private final String mx;

    @JsonProperty("primaryColor")
    @Schema(description = "Primary branding color (hex)", example = "#C336E5",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "primaryColor is required")
    private final String primaryColor;

    @JsonProperty("secondaryColor")
    @Schema(description = "Secondary branding color (hex)", example = "#54428E",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "secondaryColor is required")
    private final String secondaryColor;

    @JsonProperty("backgroundColor")
    @Schema(description = "Background branding color (hex). Cleared if omitted.",
            example = "#3C1361")
    private final String backgroundColor;

    @JsonProperty("backgroundImage")
    @Schema(description = "Login background: a dotAsset path starting with /dA/, one of the "
            + "bundled backgrounds " + BACKGROUND_PRESETS_TEXT + ", or the value already "
            + "stored. Cleared if omitted.",
            example = "/html/images/backgrounds/bg-11.jpg")
    private final String backgroundImage;

    @JsonProperty("loginScreenLogo")
    @Schema(description = "Login screen logo path (dotAsset path starting with /dA). Cleared if omitted.",
            example = "/dA/abc123/logo.png")
    private final String loginScreenLogo;

    @JsonProperty("navBarLogo")
    @Schema(description = "Navigation bar logo path (dotAsset path starting with /dA, Enterprise only). "
            + "Cleared if omitted.",
            example = "/dA/abc123/nav-logo.png")
    private final String navBarLogo;

    @JsonCreator
    public CompanyBasicInfoForm(
            @JsonProperty("portalURL") final String portalURL,
            @JsonProperty("emailAddress") final String emailAddress,
            @JsonProperty("mx") final String mx,
            @JsonProperty("primaryColor") final String primaryColor,
            @JsonProperty("secondaryColor") final String secondaryColor,
            @JsonProperty("backgroundColor") final String backgroundColor,
            @JsonProperty("backgroundImage") final String backgroundImage,
            @JsonProperty("loginScreenLogo") final String loginScreenLogo,
            @JsonProperty("navBarLogo") final String navBarLogo) {
        this.portalURL = portalURL;
        this.emailAddress = emailAddress;
        this.mx = mx;
        this.primaryColor = primaryColor;
        this.secondaryColor = secondaryColor;
        this.backgroundColor = backgroundColor;
        this.backgroundImage = backgroundImage;
        this.loginScreenLogo = loginScreenLogo;
        this.navBarLogo = navBarLogo;
    }

    /**
     * Rejects the form with a {@link BadRequestException} that names the first field that is
     * missing, longer than the column that stores it, or not in the expected format: the portal
     * URL must be a host name or an http(s) address, the system email address needs a domain with
     * a dot, colors must be hex values and logos dotAsset paths.
     */
    @Override
    public void checkValid() {
        super.checkValid();

        // Required field presence
        if (!UtilMethods.isSet(portalURL)) {
            throw new BadRequestException("portalURL is required");
        }
        if (!UtilMethods.isSet(emailAddress)) {
            throw new BadRequestException("emailAddress is required");
        }
        if (!UtilMethods.isSet(primaryColor)) {
            throw new BadRequestException("primaryColor is required");
        }
        if (!UtilMethods.isSet(secondaryColor)) {
            throw new BadRequestException("secondaryColor is required");
        }

        // Length validation — Company table columns are varchar(100)
        validateMaxLength("portalURL", portalURL);
        validateMaxLength("emailAddress", emailAddress);
        validateMaxLength("primaryColor", primaryColor);
        validateMaxLength("secondaryColor", secondaryColor);
        if (UtilMethods.isSet(mx)) {
            validateMaxLength("mx", mx);
        }
        if (UtilMethods.isSet(backgroundColor)) {
            validateMaxLength("backgroundColor", backgroundColor);
        }
        if (UtilMethods.isSet(backgroundImage)) {
            validateMaxLength("backgroundImage", backgroundImage);
        }
        if (UtilMethods.isSet(loginScreenLogo)) {
            validateMaxLength("loginScreenLogo", loginScreenLogo);
        }
        if (UtilMethods.isSet(navBarLogo)) {
            validateMaxLength("navBarLogo", navBarLogo);
        }

        // portalURL must not contain HTML characters (prevents silent data
        // corruption by the Liferay XSS filter in the model layer)
        if (portalURL.indexOf('<') >= 0 || portalURL.indexOf('>') >= 0) {
            throw new BadRequestException(
                    "portalURL contains invalid characters");
        }

        // Reject dangerous URI schemes
        final String portalURLLower = portalURL.trim().toLowerCase();
        if (portalURLLower.startsWith("javascript:")
                || portalURLLower.startsWith("data:")
                || portalURLLower.startsWith("vbscript:")) {
            throw new BadRequestException(
                    "portalURL must not use javascript:, data:, or vbscript: URI schemes");
        }

        if (!PORTAL_URL_PATTERN.matcher(portalURL.trim()).matches()) {
            throw new BadRequestException(
                    "portalURL must be a host name or an http(s) address, like demo.dotcms.com"
                            + " or https://demo.dotcms.com");
        }

        if (!SENDER_EMAIL_PATTERN.matcher(emailAddress.trim()).matches()) {
            throw new BadRequestException(
                    "emailAddress must be an email address with a domain, like admin@dotcms.com"
                            + " or dotCMS Website <website@dotcms.com>");
        }

        // Color format validation
        validateHexColor("primaryColor", primaryColor);
        validateHexColor("secondaryColor", secondaryColor);
        if (UtilMethods.isSet(backgroundColor)) {
            validateHexColor("backgroundColor", backgroundColor);
        }

        // Logo paths must be dotAsset references (matches the read-side filter in
        // CompanyConfigHelper.toView). backgroundImage follows isAcceptedBackgroundImage, applied
        // in CompanyConfigHelper.saveBasicInfo because it also accepts the stored value.
        if (UtilMethods.isSet(loginScreenLogo) && !CompanyLogoPath.isValid(loginScreenLogo)) {
            throw new BadRequestException(
                    "loginScreenLogo must be a dotAsset path starting with /dA/");
        }
        if (UtilMethods.isSet(navBarLogo) && !CompanyLogoPath.isValid(navBarLogo)) {
            throw new BadRequestException(
                    "navBarLogo must be a dotAsset path starting with /dA/");
        }
    }

    /**
     * Whether a login background may be saved without comparing it to the stored value: empty,
     * a dotAsset path ({@link CompanyLogoPath#isValid(String)}), or one of the bundled backgrounds.
     *
     * @param backgroundImage the value sent by the client
     * @return {@code true} if the value is accepted on its own
     */
    public static boolean isAcceptedBackgroundImage(final String backgroundImage) {
        return !UtilMethods.isSet(backgroundImage)
                || CompanyLogoPath.isValid(backgroundImage)
                || BACKGROUND_PRESETS.contains(backgroundImage);
    }

    /**
     * The login background to show to clients and pages: a dotAsset background in its canonical
     * form ({@link CompanyLogoPath#forwardPath(String)}), any other stored background as it is
     * unless it has a dot segment ({@link CompanyLogoPath#hasDotSegment(String)}).
     *
     * @param storedBackground the value stored in {@code company.homeURL}, may be {@code null}
     * @return the background to show, or {@code null} when none is set, the value is the
     *         fresh-install {@code localhost}, a dotAsset path that is not valid, or a path with
     *         a dot segment
     */
    public static String backgroundImageToShow(final String storedBackground) {
        if (!UtilMethods.isSet(storedBackground) || "localhost".equals(storedBackground)) {
            return null;
        }
        if (storedBackground.startsWith("/dA")) {
            return CompanyLogoPath.forwardPath(storedBackground).orElse(null);
        }
        return CompanyLogoPath.hasDotSegment(storedBackground) ? null : storedBackground;
    }

    /**
     * Whether a stored color may be written into a page as it is: a hex color ({@code #} and 3 to 8
     * hex digits), a color name made of letters only, or an {@code rgb()}, {@code rgba()},
     * {@code hsl()} or {@code hsla()} value holding numbers.
     *
     * @param color the stored color, may be {@code null}
     * @return {@code true} if the color may be written as it is
     */
    public static boolean isDisplayableColor(final String color) {
        return UtilMethods.isSet(color) && DISPLAYABLE_COLOR_PATTERN.matcher(color).matches();
    }

    private static void validateMaxLength(final String field, final String value) {
        if (value != null && value.length() > MAX_FIELD_LENGTH) {
            throw new BadRequestException(
                    field + " exceeds maximum length of " + MAX_FIELD_LENGTH);
        }
    }

    /**
     * Tells whether a value is a hex color: {@code #} followed by 3, 4, 6 or 8 hex digits.
     *
     * @param value the value to check, may be {@code null}
     * @return {@code true} if the value is a hex color
     */
    public static boolean isHexColor(final String value) {
        return value != null && HEX_COLOR_PATTERN.matcher(value).matches();
    }

    private static void validateHexColor(final String field, final String value) {
        if (!isHexColor(value)) {
            throw new BadRequestException(
                    field + " must be a valid hex color (e.g. #FF0000)");
        }
    }

    public String getPortalURL() {
        return portalURL;
    }

    public String getEmailAddress() {
        return emailAddress;
    }

    public String getMx() {
        return mx;
    }

    public String getPrimaryColor() {
        return primaryColor;
    }

    public String getSecondaryColor() {
        return secondaryColor;
    }

    public String getBackgroundColor() {
        return backgroundColor;
    }

    public String getBackgroundImage() {
        return backgroundImage;
    }

    public String getLoginScreenLogo() {
        return loginScreenLogo;
    }

    public String getNavBarLogo() {
        return navBarLogo;
    }
}

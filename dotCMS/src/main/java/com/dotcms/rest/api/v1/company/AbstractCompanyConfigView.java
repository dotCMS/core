package com.dotcms.rest.api.v1.company;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.swagger.v3.oas.annotations.media.Schema;
import javax.annotation.Nullable;
import org.immutables.value.Value;

/**
 * Immutable view representing the company configuration for the admin UI.
 * Maps Liferay Company model fields to semantic names.
 *
 * @author hassandotcms
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = CompanyConfigView.class)
@JsonDeserialize(as = CompanyConfigView.class)
@Schema(description = "Company configuration including branding, authentication, and metadata")
public interface AbstractCompanyConfigView {

    @Schema(
            description = "Company identifier",
            example = "dotcms.org",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    String companyId();

    @Schema(
            description = "Company display name",
            example = "dotcms.org",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    String companyName();

    @Schema(
            description = "Stored portal URL. Editable only when adminSiteURL is absent.",
            example = "http://localhost:8080",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    String portalURL();

    /** @return the read-only admin URL, or null when the portal URL is editable */
    @Schema(description = "Admin URL set by ADMIN_SITE_URL, when configured",
            example = "https://admin.example.com", accessMode = Schema.AccessMode.READ_ONLY)
    @Nullable
    String adminSiteURL();

    @Schema(
            description = "Company email address used as the system sender. "
                    + "May be a plain email or display name format "
                    + "(e.g. 'dotCMS Website <website@dotcms.com>')",
            example = "admin@dotcms.com",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    String emailAddress();

    @Schema(
            description = "Mail exchange domain for outgoing email",
            example = "dotcms.com",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    String mx();

    @Schema(
            description = "Primary branding color (hex)",
            example = "#C336E5"
    )
    @Nullable
    String primaryColor();

    @Schema(
            description = "Secondary branding color (hex)",
            example = "#54428E"
    )
    @Nullable
    String secondaryColor();

    @Schema(
            description = "Background branding color (hex)",
            example = "#3C1361"
    )
    @Nullable
    String backgroundColor();

    @Schema(
            description = "Stored login background: a /dA path, a bundled background "
                    + CompanyBasicInfoForm.BACKGROUND_PRESETS_TEXT + ", or a legacy URL; "
                    + "null when none is set",
            example = "/html/images/backgrounds/bg-11.jpg"
    )
    @Nullable
    String backgroundImage();

    @Schema(
            description = "Login screen logo path (dotAsset path starting with /dA)",
            example = "/dA/abc123/logo.png"
    )
    @Nullable
    String loginScreenLogo();

    @Schema(
            description = "Navigation bar logo path (dotAsset path starting with /dA, Enterprise only)",
            example = "/dA/abc123/nav-logo.png"
    )
    @Nullable
    String navBarLogo();

    @Schema(
            description = "Authentication type: 'emailAddress' or 'userId'",
            example = "emailAddress",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    AuthType authType();

    @Schema(
            description = "SHA-256 digest of the company security key (read-only, admin only)"
    )
    @Nullable
    String keyDigest();

    @Schema(
            description = "System default language as a Java locale string",
            example = "en_US"
    )
    @Nullable
    String languageId();

    @Schema(
            description = "System default timezone ID",
            example = "America/New_York"
    )
    @Nullable
    String timeZoneId();
}

import {
    DotCompanyAuthType,
    DotCompanyBrandingForm,
    DotCompanyConfiguration,
    DotCompanyLocaleForm
} from '@dotcms/dotcms-models';

/**
 * The page saves through three independent endpoints. They are listed in the order they are
 * sent: branding first, because it is the largest form and the most likely to be rejected.
 */
export const DotConfigurationSection = {
    BRANDING: 'branding',
    AUTHENTICATION: 'authentication',
    LOCALE: 'locale'
} as const;

export type DotConfigurationSection =
    (typeof DotConfigurationSection)[keyof typeof DotConfigurationSection];

export const SECTION_SAVE_ORDER: readonly DotConfigurationSection[] = [
    DotConfigurationSection.BRANDING,
    DotConfigurationSection.AUTHENTICATION,
    DotConfigurationSection.LOCALE
];

/** Fields saved through `PUT /branding`: the Branding and Outbound Communication cards. */
export interface DotConfigurationBranding {
    portalURL: string;
    emailAddress: string;
    primaryColor: string;
    secondaryColor: string;
    backgroundColor: string;
    backgroundImage: string;
    loginScreenLogo: string;
    navBarLogo: string;
}

export interface DotConfigurationLocale {
    languageId: string;
    timeZoneId: string;
}

/** What the page edits. Empty strings stand for values the server returns as `null`. */
export interface DotConfigurationDraft {
    branding: DotConfigurationBranding;
    authType: DotCompanyAuthType;
    locale: DotConfigurationLocale;
}

export type DotConfigurationField =
    | keyof DotConfigurationBranding
    | keyof DotConfigurationLocale
    | 'authType';

/**
 * The section each field is saved with. Save only checks the sections being sent: a stored value
 * the form rejects (e.g. a login logo that is not a `/dA/...` path) must not keep the user from
 * saving a time zone, which goes through its own endpoint and never sends the logo.
 */
export const FIELD_SECTION: Record<DotConfigurationField, DotConfigurationSection> = {
    portalURL: DotConfigurationSection.BRANDING,
    emailAddress: DotConfigurationSection.BRANDING,
    primaryColor: DotConfigurationSection.BRANDING,
    secondaryColor: DotConfigurationSection.BRANDING,
    backgroundColor: DotConfigurationSection.BRANDING,
    backgroundImage: DotConfigurationSection.BRANDING,
    loginScreenLogo: DotConfigurationSection.BRANDING,
    navBarLogo: DotConfigurationSection.BRANDING,
    authType: DotConfigurationSection.AUTHENTICATION,
    languageId: DotConfigurationSection.LOCALE,
    timeZoneId: DotConfigurationSection.LOCALE
};

/** Field name → i18n key of the message explaining why the value is rejected. */
export type DotConfigurationErrors = Partial<Record<DotConfigurationField, string>>;

/**
 * Colors and login background Restore Defaults puts back in the form: the ones dotCMS ships in
 * its starter data. The logos are restored separately, since the stock login logo is an asset
 * looked up on the server (see the store's `restoreDefaults`).
 */
export const DOT_CONFIGURATION_DEFAULTS: Pick<
    DotConfigurationBranding,
    'primaryColor' | 'secondaryColor' | 'backgroundColor' | 'backgroundImage'
> = {
    primaryColor: '#576be8',
    secondaryColor: '#2f3e6c',
    backgroundColor: '#1b3359',
    backgroundImage: '/html/images/backgrounds/bg-11.jpg'
};

/**
 * Portal URL and system email address Restore Defaults puts back in the form: the ones the
 * starter data ships, empty starter included.
 */
export const DOT_CONFIGURATION_OUTBOUND_DEFAULTS: Pick<
    DotConfigurationBranding,
    'portalURL' | 'emailAddress'
> = {
    portalURL: 'localhost',
    emailAddress: 'dotCMS Website <website@dotcms.com>'
};

/**
 * Language, time zone and sign-in method Restore Defaults puts back in the form: the ones the
 * starter data ships, empty starter included.
 */
export const DOT_CONFIGURATION_LOCALE_DEFAULTS: DotConfigurationLocale = {
    languageId: 'en_US',
    timeZoneId: 'UTC'
};

export const DOT_CONFIGURATION_AUTH_TYPE_DEFAULT = DotCompanyAuthType.EMAIL_ADDRESS;

/** The login backgrounds dotCMS ships, in the order the gallery shows them. */
export const BUNDLED_BACKGROUNDS: readonly string[] = Array.from(
    { length: 11 },
    (_, index) => `/html/images/backgrounds/bg-${index + 1}.jpg`
);

/**
 * Thumbnail shipped next to a bundled background (`bg-3.jpg` → `bg-3-sm.jpg`).
 *
 * @param path - Bundled background path.
 * @returns Path of its small version.
 */
export function backgroundThumbnail(path: string): string {
    return path.replace(/\.jpg$/, '-sm.jpg');
}

const HEX_COLOR = /^#([0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})$/i;

// Either `Name <address>` or a bare address, whose domain has at least one dot. Written without
// nested quantifiers so it runs in linear time; the server's own parser is the final word.
const SENDER_EMAIL =
    /^(?:[^<>]*<[^\s<>@]+@[^\s<>@.]+(?:\.[^\s<>@.]+)+>|[^\s<>@]+@[^\s<>@.]+(?:\.[^\s<>@.]+)+)$/;

// A host name or IPv4 address, optionally with an http(s) scheme, a port and a path. The server
// adds https:// to a portal URL without a scheme, so `localhost` and `demo.dotcms.com` are valid.
const PORTAL_URL =
    /^(?:https?:\/\/)?[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*(?::(?:6553[0-5]|655[0-2]\d|65[0-4]\d{2}|6[0-4]\d{3}|[1-5]\d{4}|[1-9]\d{0,3}))?(?:\/\S*)?$/i;

/** Longest portal URL or sender the server stores: the Company columns are varchar(100). */
const MAX_COMPANY_FIELD_LENGTH = 100;

const ASSET_PATH = /^\/dA\//;

const BUNDLED_BACKGROUND = /^\/html\/images\/backgrounds\/bg-(?:[1-9]|1[01])\.jpg$/;

/**
 * Checks a sender written as `Name <address>` or as a bare address.
 *
 * @param value - Sender as typed.
 * @returns Whether it has that shape. The server parses it again before using it.
 */
export function isValidSender(value: string): boolean {
    return SENDER_EMAIL.test(value.trim());
}

/**
 * Builds the editable draft from the configuration the server returned.
 *
 * @param view - Configuration as returned by the API.
 * @returns The draft, with `null` values turned into empty strings.
 */
export function toDraft(view: DotCompanyConfiguration): DotConfigurationDraft {
    return {
        branding: {
            portalURL: view.portalURL ?? '',
            emailAddress: view.emailAddress ?? '',
            primaryColor: view.primaryColor ?? '',
            secondaryColor: view.secondaryColor ?? '',
            backgroundColor: view.backgroundColor ?? '',
            backgroundImage: view.backgroundImage ?? '',
            loginScreenLogo: view.loginScreenLogo ?? '',
            navBarLogo: view.navBarLogo ?? ''
        },
        authType: view.authType,
        locale: {
            languageId: view.languageId ?? '',
            timeZoneId: view.timeZoneId ?? ''
        }
    };
}

/**
 * Builds the body of `PUT /branding`. The endpoint clears whatever is left out, so every field is
 * sent, including the background color the page does not show. `mx` is the exception: left out,
 * the server derives it from the sender's domain, so it follows the system email address.
 *
 * @param branding - Branding values from the draft.
 * @returns The request body; empty optional values are omitted so the server stores them blank.
 */
export function toBrandingForm(branding: DotConfigurationBranding): DotCompanyBrandingForm {
    const optional = (value: string) => (value ? value : undefined);

    return {
        portalURL: branding.portalURL,
        emailAddress: branding.emailAddress,
        primaryColor: branding.primaryColor,
        secondaryColor: branding.secondaryColor,
        backgroundColor: optional(branding.backgroundColor),
        backgroundImage: optional(branding.backgroundImage),
        loginScreenLogo: optional(branding.loginScreenLogo),
        navBarLogo: optional(branding.navBarLogo)
    };
}

/**
 * Builds the body of `PUT /locale`.
 *
 * @param locale - Locale values from the draft.
 * @returns The request body.
 */
export function toLocaleForm(locale: DotConfigurationLocale): DotCompanyLocaleForm {
    return { languageId: locale.languageId, timeZoneId: locale.timeZoneId };
}

/**
 * Tells which sections of the draft differ from what the server last stored.
 *
 * @param original - Values last stored on the server.
 * @param draft - Values currently in the form.
 * @returns One flag per section.
 */
export function dirtySections(
    original: DotConfigurationDraft,
    draft: DotConfigurationDraft
): Record<DotConfigurationSection, boolean> {
    return {
        branding: !shallowEqual(original.branding, draft.branding),
        authentication: original.authType !== draft.authType,
        locale: !shallowEqual(original.locale, draft.locale)
    };
}

/**
 * Checks every field the page lets the user edit.
 *
 * @param draft - Values currently in the form.
 * @param original - Values last stored on the server. A login background left as stored is
 * accepted whatever its shape, as the server does, so one saved by an older screen does not
 * block saving the rest of the page.
 * @returns The rejected fields, each with the i18n key of its message. Empty when valid.
 */
export function validate(
    draft: DotConfigurationDraft,
    original?: DotConfigurationDraft | null
): DotConfigurationErrors {
    const errors: DotConfigurationErrors = {};
    const { branding, locale } = draft;

    if (!HEX_COLOR.test(branding.primaryColor)) {
        errors.primaryColor = 'configuration.validation.color';
    }

    if (!HEX_COLOR.test(branding.secondaryColor)) {
        errors.secondaryColor = 'configuration.validation.color';
    }

    const portalURL = branding.portalURL.trim();
    if (!portalURL) {
        errors.portalURL = 'configuration.validation.required';
    } else if (/[<>]/.test(portalURL)) {
        errors.portalURL = 'configuration.validation.portal-url';
    } else if (portalURL.length > MAX_COMPANY_FIELD_LENGTH) {
        errors.portalURL = 'configuration.validation.max-length';
    } else if (!PORTAL_URL.test(portalURL)) {
        errors.portalURL = 'configuration.validation.portal-url-format';
    }

    const emailAddress = branding.emailAddress.trim();
    if (!emailAddress) {
        errors.emailAddress = 'configuration.validation.required';
    } else if (emailAddress.length > MAX_COMPANY_FIELD_LENGTH) {
        errors.emailAddress = 'configuration.validation.max-length';
    } else if (!isValidSender(emailAddress)) {
        errors.emailAddress = 'configuration.validation.email';
    }

    if (!branding.loginScreenLogo) {
        errors.loginScreenLogo = 'configuration.validation.required';
    } else if (!ASSET_PATH.test(branding.loginScreenLogo)) {
        errors.loginScreenLogo = 'configuration.validation.asset-path';
    }

    if (
        branding.backgroundImage &&
        branding.backgroundImage !== original?.branding.backgroundImage &&
        !ASSET_PATH.test(branding.backgroundImage) &&
        !BUNDLED_BACKGROUND.test(branding.backgroundImage)
    ) {
        errors.backgroundImage = 'configuration.validation.asset-path';
    }

    if (branding.navBarLogo && !ASSET_PATH.test(branding.navBarLogo)) {
        errors.navBarLogo = 'configuration.validation.asset-path';
    }

    if (!locale.languageId) {
        errors.languageId = 'configuration.validation.required';
    }

    if (!locale.timeZoneId) {
        errors.timeZoneId = 'configuration.validation.required';
    }

    return errors;
}

/**
 * Name of the file an image setting points at, shown under its preview.
 *
 * @param path - `/dA/<identifier>/asset/<file>` or a bundled background path.
 * @returns The last path segment, or an empty string when nothing is set.
 */
export function assetFileName(path: string): string {
    return path.split('/').filter(Boolean).pop() ?? '';
}

function shallowEqual<T extends object>(a: T, b: T): boolean {
    const keys = Object.keys(a) as (keyof T)[];

    return keys.every((key) => a[key] === b[key]);
}

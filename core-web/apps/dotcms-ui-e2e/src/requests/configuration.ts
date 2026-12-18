import { APIRequestContext, APIResponse, expect } from '@playwright/test';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';

const CONFIGURATION_URL = '/api/v1/configuration';

const headers = () => ({
    Authorization: generateBase64Credentials(admin1.username, admin1.password)
});

/**
 * The company configuration as `GET /api/v1/configuration/branding` returns it. Besides branding
 * and outbound email it carries the sign-in method and the default user's language and time zone,
 * which have no GET endpoint of their own.
 */
export interface CompanyConfiguration {
    portalURL: string;
    emailAddress: string;
    mx: string;
    primaryColor: string | null;
    secondaryColor: string | null;
    backgroundColor: string | null;
    backgroundImage: string | null;
    loginScreenLogo: string | null;
    navBarLogo: string | null;
    authType: string;
    languageId: string | null;
    timeZoneId: string | null;
}

/** Body of `PUT /api/v1/configuration/branding`. The endpoint replaces every field. */
export interface BrandingForm {
    portalURL: string;
    emailAddress: string;
    mx: string;
    primaryColor: string;
    secondaryColor: string;
    backgroundColor: string;
    backgroundImage: string;
    loginScreenLogo: string;
    navBarLogo: string;
}

/** The branding fields a snapshot is compared on after a restore. */
const BRANDING_FIELDS = [
    'portalURL',
    'emailAddress',
    'mx',
    'primaryColor',
    'secondaryColor',
    'backgroundColor',
    'backgroundImage',
    'loginScreenLogo',
    'navBarLogo'
] as const;

/**
 * Reads the company configuration as the admin.
 *
 *   GET /api/v1/configuration/branding -> 200, entity
 */
export async function getBranding(request: APIRequestContext): Promise<CompanyConfiguration> {
    const response = await request.get(`${CONFIGURATION_URL}/branding`, { headers: headers() });
    expect(response.status(), await response.text()).toBe(200);

    return (await response.json()).entity;
}

/**
 * Turns a configuration read from the server into the full branding form, so a save carries back
 * every value it does not mean to change (the endpoint clears an omitted field).
 */
export function toBrandingForm(configuration: CompanyConfiguration): BrandingForm {
    return {
        portalURL: configuration.portalURL ?? '',
        emailAddress: configuration.emailAddress ?? '',
        mx: configuration.mx ?? '',
        primaryColor: configuration.primaryColor ?? '',
        secondaryColor: configuration.secondaryColor ?? '',
        backgroundColor: configuration.backgroundColor ?? '',
        backgroundImage: configuration.backgroundImage ?? '',
        loginScreenLogo: configuration.loginScreenLogo ?? '',
        navBarLogo: configuration.navBarLogo ?? ''
    };
}

/**
 * Saves the whole branding form as the admin.
 *
 *   PUT /api/v1/configuration/branding   { portalURL, emailAddress, mx, ... } -> 200, entity
 *
 * @returns The configuration as the server stored it.
 */
export async function saveBranding(
    request: APIRequestContext,
    form: BrandingForm
): Promise<CompanyConfiguration> {
    const response = await request.put(`${CONFIGURATION_URL}/branding`, {
        headers: headers(),
        data: form
    });
    expect(response.status(), await response.text()).toBe(200);

    return (await response.json()).entity;
}

/**
 * Writes a snapshot taken with {@link getBranding} back in full, then reads the configuration
 * again and checks every branding field is back.
 */
export async function restoreBranding(
    request: APIRequestContext,
    snapshot: CompanyConfiguration
): Promise<void> {
    await saveBranding(request, toBrandingForm(snapshot));

    const restored = await getBranding(request);
    for (const field of BRANDING_FIELDS) {
        expect(restored[field] ?? '', `${field} was not restored`).toBe(snapshot[field] ?? '');
    }
}

/** The default user's language and time zone, as `PUT /api/v1/configuration/locale` takes them. */
export interface LocaleSnapshot {
    languageId: string;
    timeZoneId: string;
}

/**
 * Reads the default user's language and time zone. There is no GET for the locale; the branding
 * read carries it.
 *
 *   GET /api/v1/configuration/branding -> entity.languageId, entity.timeZoneId
 */
export async function getLocale(request: APIRequestContext): Promise<LocaleSnapshot> {
    const { languageId, timeZoneId } = await getBranding(request);

    return { languageId: languageId ?? '', timeZoneId: timeZoneId ?? '' };
}

/**
 * Writes the language and time zone back.
 *
 *   PUT /api/v1/configuration/locale   { languageId, timeZoneId } -> 200
 */
export async function restoreLocale(
    request: APIRequestContext,
    snapshot: LocaleSnapshot
): Promise<void> {
    const response = await request.put(`${CONFIGURATION_URL}/locale`, {
        headers: headers(),
        data: snapshot
    });
    expect(response.status(), await response.text()).toBe(200);
}

/**
 * Reads how users identify themselves on the login form. There is no GET for it; the branding
 * read carries it.
 *
 *   GET /api/v1/configuration/branding -> entity.authType
 */
export async function getAuthType(request: APIRequestContext): Promise<string> {
    return (await getBranding(request)).authType;
}

/**
 * Writes the sign-in method back.
 *
 *   PUT /api/v1/configuration/authentication   { authType } -> 200
 */
export async function restoreAuthType(request: APIRequestContext, authType: string): Promise<void> {
    const response = await request.put(`${CONFIGURATION_URL}/authentication`, {
        headers: headers(),
        data: { authType }
    });
    expect(response.status(), await response.text()).toBe(200);
}

/**
 * Asks whether the instance has the stock dotCMS login logo.
 *
 *   GET /api/v1/configuration/dotcmsLogo -> 200 entity (a /dA/... path) | 404
 *
 * @returns The status and, on 200, the logo's path.
 */
export async function getDotcmsLogoStatus(
    request: APIRequestContext
): Promise<{ status: number; path: string | null }> {
    const response = await request.get(`${CONFIGURATION_URL}/dotcmsLogo`, { headers: headers() });
    const status = response.status();
    expect([200, 404], `unexpected dotcmsLogo answer: ${await response.text()}`).toContain(status);

    return { status, path: status === 200 ? (await response.json()).entity : null };
}

/**
 * Reads the branding with the given credentials, or with none, so a spec can check how the server
 * answers a user who fails its gate. The context passed in must not carry the admin's cookies.
 *
 *   GET /api/v1/configuration/branding
 */
export async function getBrandingAs(
    request: APIRequestContext,
    credentials?: { username: string; password: string }
): Promise<APIResponse> {
    return request.get(`${CONFIGURATION_URL}/branding`, {
        headers: credentials
            ? {
                  Authorization: generateBase64Credentials(
                      credentials.username,
                      credentials.password
                  )
              }
            : {}
    });
}

/**
 * Tries to save the branding with the given credentials. The context passed in must not carry the
 * admin's cookies.
 *
 *   PUT /api/v1/configuration/branding
 */
export async function saveBrandingAs(
    request: APIRequestContext,
    credentials: { username: string; password: string },
    form: BrandingForm
): Promise<APIResponse> {
    return request.put(`${CONFIGURATION_URL}/branding`, {
        headers: {
            Authorization: generateBase64Credentials(credentials.username, credentials.password)
        },
        data: form
    });
}

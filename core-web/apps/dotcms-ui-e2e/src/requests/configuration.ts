import { APIRequestContext, expect } from '@playwright/test';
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

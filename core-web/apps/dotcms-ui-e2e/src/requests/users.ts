import { APIRequestContext, expect } from '@playwright/test';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';

export interface TestUser {
    userId: string;
    email: string;
    firstName: string;
    lastName: string;
    /** The password the user was created with, for a test that signs in as them. */
    password: string;
}

const headers = () => ({
    Authorization: generateBase64Credentials(admin1.username, admin1.password)
});

/**
 * A password that meets the users form policy (15 to 64 characters with an uppercase letter, a
 * lowercase letter, a digit and a special character). A test that signs in as the user reads it
 * back from the created user, or passes its own to {@link createUser}.
 */
export const testPassword = () => `E2e-Pass-${Date.now()}x`;

/**
 * Creates a back-end user through the REST API.
 *
 *   POST /api/v1/users   { firstName, lastName, email, password, active, roles } -> 200, entity.userID
 *
 * @param active `false` creates the user deactivated, the way the Status filter's "Inactive" option sees it.
 * @param password optional; set it when the test signs in as the user with a password it chose.
 * @param extraRoleKeys Role keys to give the user besides the back-end user role.
 */
export async function createUser(
    request: APIRequestContext,
    user: { firstName: string; lastName: string; email: string; active: boolean; password?: string },
    extraRoleKeys: string[] = []
): Promise<TestUser> {
    const password = user.password ?? testPassword();
    const response = await request.post('/api/v1/users', {
        headers: headers(),
        data: {
            ...user,
            password,
            roles: ['DOTCMS_BACK_END_USER', ...extraRoleKeys]
        }
    });
    expect(response.status(), await response.text()).toBe(200);
    const { entity } = await response.json();

    return {
        userId: entity.userID ?? entity.userId,
        email: user.email,
        firstName: user.firstName,
        lastName: user.lastName,
        password
    };
}

/**
 * Deletes a user through the REST API. Their content is reassigned to the calling admin, the
 * endpoint's default when no replacement user is given.
 *
 *   DELETE /api/v1/users/{userId}
 */
export async function deleteUser(request: APIRequestContext, userId: string): Promise<void> {
    await request.delete(`/api/v1/users/${encodeURIComponent(userId)}`, { headers: headers() });
}

/**
 * Finds a user's id by exact email through the REST API, for users a test created through the UI.
 *
 *   GET /api/v1/users/filter?query=<email>
 *
 * @returns The user id, or `null` when no user has that email.
 */
export async function findUserIdByEmail(
    request: APIRequestContext,
    email: string
): Promise<string | null> {
    const response = await request.get(
        `/api/v1/users/filter?query=${encodeURIComponent(email)}&per_page=10`,
        { headers: headers() }
    );
    expect(response.status(), await response.text()).toBe(200);
    const { entity } = await response.json();
    const user = (entity as { userId: string; emailAddress: string }[]).find(
        (item) => item.emailAddress?.toLowerCase() === email.toLowerCase()
    );

    return user?.userId ?? null;
}

import { APIRequestContext, expect } from '@playwright/test';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';

export interface TestRole {
    id: string;
    name: string;
}

const headers = () => ({
    Authorization: generateBase64Credentials(admin1.username, admin1.password)
});

/**
 * Creates a top-level role through the REST API, so a test can grant a role it owns instead of
 * depending on the roles of the demo data.
 *
 *   POST /api/v1/roles   { roleName, roleKey, description, canEdit* } -> 200, entity.roleId
 *
 * @param options.canEditPermissions Whether permissions can be granted to the role, which a role
 * given site or folder permissions needs.
 * @param options.canEditLayouts Whether tools (layouts) can be granted to the role.
 */
export async function createRole(
    request: APIRequestContext,
    name: string,
    { canEditPermissions = false, canEditLayouts = false } = {}
): Promise<TestRole> {
    const response = await request.post('/api/v1/roles', {
        headers: headers(),
        data: {
            roleName: name,
            roleKey: name,
            description: 'Created by an e2e test',
            canEditUsers: true,
            canEditPermissions,
            canEditLayouts
        }
    });
    expect(response.status(), await response.text()).toBe(200);
    const { entity } = await response.json();

    return { id: entity.roleId ?? entity.id, name };
}

/**
 * Deletes a role through the REST API.
 *
 *   DELETE /api/v1/roles/{roleId}
 */
export async function deleteRole(request: APIRequestContext, roleId: string): Promise<void> {
    await request.delete(`/api/v1/roles/${encodeURIComponent(roleId)}`, { headers: headers() });
}

/**
 * Gives a role tools (layouts), so its users can open the portlets those tools list. The role
 * needs `canEditLayouts`.
 *
 *   POST /api/v1/roles/layouts   { roleId, layoutIds } -> 200
 */
export async function grantRoleLayouts(
    request: APIRequestContext,
    roleId: string,
    layoutIds: string[]
): Promise<void> {
    const response = await request.post('/api/v1/roles/layouts', {
        headers: headers(),
        data: { roleId, layoutIds }
    });
    expect(response.status(), await response.text()).toBe(200);
}

/**
 * Grants a role permissions on a site or folder, by scope. A scope left out keeps what the role
 * has; the asset stops inheriting its permissions if it did. The role needs `canEditPermissions`.
 *
 *   PUT /api/v1/permissions/role/{roleId}/asset/{assetId}   { permissions: { SCOPE: [...] } } -> 200
 *
 * @param permissions By scope, e.g. `{ INDIVIDUAL: ['READ'], FOLDER: ['READ', 'CAN_ADD_CHILDREN'] }`.
 */
export async function grantRolePermissions(
    request: APIRequestContext,
    roleId: string,
    assetId: string,
    permissions: Record<string, string[]>
): Promise<void> {
    const response = await request.put(
        `/api/v1/permissions/role/${encodeURIComponent(roleId)}/asset/${encodeURIComponent(assetId)}`,
        { headers: headers(), data: { permissions } }
    );
    expect(response.status(), await response.text()).toBe(200);
}

/**
 * Gives a role to a user through the REST API.
 *
 *   POST /api/v1/roles/{roleId}/users/{userId}
 */
export async function addUserToRole(
    request: APIRequestContext,
    roleId: string,
    userId: string
): Promise<void> {
    const response = await request.post(
        `/api/v1/roles/${encodeURIComponent(roleId)}/users/${encodeURIComponent(userId)}`,
        { headers: headers() }
    );
    expect(response.status(), await response.text()).toBe(200);
}

/**
 * Gives layouts to a role through the REST API, so the role's users see those layouts' portlets.
 *
 *   POST /api/v1/roles/layouts   { roleId, layoutIds }
 */
export async function giveLayoutsToRole(
    request: APIRequestContext,
    roleId: string,
    layoutIds: string[]
): Promise<void> {
    const response = await request.post('/api/v1/roles/layouts', {
        headers: headers(),
        data: { roleId, layoutIds }
    });
    expect(response.status(), await response.text()).toBe(200);
}

/**
 * Takes layouts away from a role through the REST API.
 *
 *   DELETE /api/v1/roles/layouts   { roleId, layoutIds }
 */
export async function takeLayoutsFromRole(
    request: APIRequestContext,
    roleId: string,
    layoutIds: string[]
): Promise<void> {
    await request.delete('/api/v1/roles/layouts', {
        headers: headers(),
        data: { roleId, layoutIds }
    });
}

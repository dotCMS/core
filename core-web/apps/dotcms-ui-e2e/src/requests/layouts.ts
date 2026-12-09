import { APIRequestContext, expect } from '@playwright/test';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';

const headers = () => ({
    Authorization: generateBase64Credentials(admin1.username, admin1.password)
});

/**
 * Creates a navigation section (layout) holding the given portlets through the REST API.
 *
 *   POST /api/v1/layouts                       { name, icon } -> 200, entity.id
 *   PUT  /api/v1/layouts/{layoutId}/portlets   { portletIds }
 *
 * @returns The layout id.
 */
export async function createLayoutWithPortlets(
    request: APIRequestContext,
    name: string,
    portletIds: string[]
): Promise<string> {
    const created = await request.post('/api/v1/layouts', {
        headers: headers(),
        data: { name, icon: 'settings' }
    });
    expect(created.status(), await created.text()).toBe(200);
    const layoutId: string = (await created.json()).entity.id;

    const portlets = await request.put(`/api/v1/layouts/${encodeURIComponent(layoutId)}/portlets`, {
        headers: headers(),
        data: { portletIds }
    });
    expect(portlets.status(), await portlets.text()).toBe(200);

    return layoutId;
}

/**
 * Deletes a navigation section (layout) through the REST API.
 *
 *   DELETE /api/v1/layouts/{layoutId}
 */
export async function deleteLayout(request: APIRequestContext, layoutId: string): Promise<void> {
    await request.delete(`/api/v1/layouts/${encodeURIComponent(layoutId)}`, { headers: headers() });
}

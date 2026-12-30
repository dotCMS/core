import { DotCMSContentlet, UserPermissions } from '@dotcms/dotcms-models';

/**
 * Where the user's permissions on a content are kept on the contentlet. The endpoint returns
 * them next to the content, not in it, so they get a key of their own that can't clash with a
 * field. Being on the contentlet, they always belong to the content on screen.
 */
export const CONTENT_PERMISSIONS = '__dotPermissions' as const;

/**
 * Keeps the user's permissions on a content with it.
 *
 * @param contentlet The content.
 * @param permissions The `permissions` of the `GET /api/v1/content/{id}` response.
 * @returns A copy of the content with its permissions, or the same content when there are none.
 */
export const attachContentPermissions = (
    contentlet: DotCMSContentlet,
    permissions: string[] | undefined
): DotCMSContentlet =>
    permissions?.length ? { ...contentlet, [CONTENT_PERMISSIONS]: permissions } : contentlet;

/**
 * The user's permissions on a content.
 *
 * @param contentlet A content loaded with `DotEditContentService.getContentById`.
 * @returns The permissions, or null when the content was loaded without them.
 */
export const getContentPermissions = (
    contentlet: DotCMSContentlet | null | undefined
): string[] | null => (contentlet?.[CONTENT_PERMISSIONS] as string[] | undefined) ?? null;

/**
 * Whether the user is known to be unable to edit a content. False when the permissions are not
 * known, so missing data never blocks the form.
 *
 * @param contentlet The content.
 * @returns True when the permissions are known and don't include `WRITE`.
 */
export const lacksWritePermission = (contentlet: DotCMSContentlet | null | undefined): boolean => {
    const permissions = getContentPermissions(contentlet);

    return !!permissions && !permissions.includes(UserPermissions.WRITE);
};

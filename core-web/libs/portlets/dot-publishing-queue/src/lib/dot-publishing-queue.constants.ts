/** Pseudo-status of an unsent bundle. It has no `publish_audit` row, so it has
 * no `PublishAuditStatus`; the table passes this value instead. */
export const NEW_BUNDLE_STATUS = 'NEW';

/** Style class of a menu item that destroys something; the item templates show it in red. */
export const MENU_ITEM_DANGER_CLASS = 'p-menuitem-danger';

/**
 * What the user sees while the sent bundles load: skeleton rows, the current rows with a
 * refreshing mark, or nothing at all (the background poll).
 */
export const DotBundlesLoadMode = {
    VISIBLE: 'visible',
    REFRESH: 'refresh',
    SILENT: 'silent'
} as const;
export type DotBundlesLoadMode = (typeof DotBundlesLoadMode)[keyof typeof DotBundlesLoadMode];

/** The steps of the Set Up dialog. */
export const DotSetupBundleStep = {
    ITEMS: 'items',
    CONFIGURE: 'configure',
    DOWNLOAD: 'download'
} as const;
export type DotSetupBundleStep = (typeof DotSetupBundleStep)[keyof typeof DotSetupBundleStep];

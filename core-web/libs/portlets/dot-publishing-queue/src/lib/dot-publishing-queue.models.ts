import {
    BundleAssetView,
    ComponentStatus,
    PublishAuditStatus,
    PublishingDirection,
    PublishingJobView
} from '@dotcms/dotcms-models';

import { NEW_BUNDLE_STATUS } from './dot-publishing-queue.constants';

/** The status a row of the bundles table shows: its audit status, or New for an unsent bundle. */
export type PublishingRowStatus = PublishAuditStatus | typeof NEW_BUNDLE_STATUS;

/**
 * A row of the bundles table. Rows from `/api/v1/publishing` carry `isNew: false`;
 * unsent bundles from `/api/bundle/getunsendbundles` carry `isNew: true` and only
 * know their id, name and item count, so most other columns are empty.
 */
export interface PublishingQueueRow extends Omit<PublishingJobView, 'assetCount'> {
    /** `null` when the item count is unknown (a New row whose count the server didn't send). */
    assetCount: number | null;
    isNew: boolean;
    /** What the Status column shows; `null` while a sent bundle has no status yet. */
    rowStatus: PublishingRowStatus | null;
}

/** Where a bundle came from, as the publishing list and details report it. */
export interface DotPublishingOrigin {
    pushedBy: string | null;
    createdBy: string | null;
    direction: PublishingDirection | null;
    originHost: string | null;
}

/** `DynamicDialogConfig.data` the shell opens the Set Up Bundle dialog with. */
export interface DotSetupBundleDialogData {
    bundleId: string;
    bundleName: string;
}

/** The items of the bundle the Set Up Bundle dialog lists, and which page of them shows. */
export interface DotSetupBundleAssetsState {
    assets: BundleAssetView[];
    status: ComponentStatus;
    /** Index of the first item on the page shown, as the table's paginator counts it. */
    first: number;
    /** How many items a page shows. */
    rows: number;
}

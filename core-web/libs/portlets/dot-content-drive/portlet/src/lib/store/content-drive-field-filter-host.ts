import { map, Observable } from 'rxjs';

import { inject, Provider } from '@angular/core';

import { DotCMSContentType } from '@dotcms/dotcms-models';
import { DOT_FIELD_FILTER_HOST, DotFieldFilterHost } from '@dotcms/ui';

import { DotContentDriveStore } from './dot-content-drive.store';

import { DOT_CONTENT_TYPE_CHECK_STATUS } from '../shared/models';

type ContentDriveStore = InstanceType<typeof DotContentDriveStore>;

/**
 * Content Drive's {@link DotFieldFilterHost}.
 *
 * A pass-through onto the store methods the field filters already used before they were shared, so
 * nothing about the drive's behaviour changes: the same chips, the same clear-on-content-type-change,
 * and the same `showInListFields` feeding the results table's extra columns (FR-021).
 *
 * The `listed` split is applied here rather than in the shared menu on purpose — "Show In List" is
 * a table concern this portlet owns, and the AssetPicker has no such table.
 *
 * @param store The Content Drive store.
 * @return The field-filter host backed by that store.
 */
export function createContentDriveFieldFilterHost(store: ContentDriveStore): DotFieldFilterHost {
    return {
        $activeFields: store.userSearchableActive,
        $fields: store.userSearchableFields,
        addField: (variable: string): void => store.addUserSearchableField(variable),
        setFields: ({ eligible, all }): void => {
            // The shared menu hands over no field at all when the fetch failed; a type that has
            // fields but none eligible still checks the field filters (FR-008c).
            store.setUserSearchableFields(eligible, all.length > 0);
            store.setShowInListFields(all.filter((field) => field.listed));
        },
        clearFields: (): void => store.clearUserSearchableFilters(),
        // The store's answer for the type, which it asks for once and the toolbar and Export read
        // too (#38089). A type that does not exist has no fields: the store drops it from the
        // filter, so there is nothing to report (FR-008c). One that could not be checked errors
        // like a failed fetch.
        getContentType: (variable: string): Observable<DotCMSContentType> =>
            store.checkContentType(variable).pipe(
                map((check) => {
                    if (check.status === DOT_CONTENT_TYPE_CHECK_STATUS.MISSING) {
                        return { variable, fields: [] } as unknown as DotCMSContentType;
                    }

                    if (check.status === DOT_CONTENT_TYPE_CHECK_STATUS.FAILED) {
                        throw new Error(`Content type ${variable} could not be checked`);
                    }

                    return check.contentType;
                })
            )
    };
}

/**
 * Provides {@link DOT_FIELD_FILTER_HOST} over the Content Drive store.
 *
 * Goes on the component that provides `DotContentDriveStore` — the portlet shell — beside
 * `provideContentDriveFilterFacade`, so the toolbar's "More" menu and its chips resolve the same
 * instance.
 */
export function provideContentDriveFieldFilterHost(): Provider {
    return {
        provide: DOT_FIELD_FILTER_HOST,
        useFactory: () => createContentDriveFieldFilterHost(inject(DotContentDriveStore))
    };
}

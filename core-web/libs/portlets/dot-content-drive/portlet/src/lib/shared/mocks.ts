import { computed, Signal } from '@angular/core';

import {
    DotCMSBaseTypesContentTypes,
    DotCMSContentType,
    DotContentDriveItem,
    DotSite,
    StructureTypeView
} from '@dotcms/dotcms-models';
import { createFakeContentType } from '@dotcms/utils-testing';

import { DotContentDriveFilters, DotContentTypeCheck } from './models';

export const MOCK_ITEMS: DotContentDriveItem[] = [
    { identifier: '123', title: 'Test Content 1', inode: 'inode-123' } as DotContentDriveItem,
    { identifier: '456', title: 'Test Content 2', inode: 'inode-456' } as DotContentDriveItem
];

export const MOCK_SEARCH_RESPONSE = {
    list: MOCK_ITEMS,
    contentTotalCount: 2,
    folderCount: 0,
    contentCount: 2
};

export const MOCK_ROUTE = {
    snapshot: {
        queryParams: {
            path: '/test/path',
            filters: 'contentType:Blog;status:published'
        }
    }
};

export const MOCK_SITES: DotSite[] = [
    {
        aliases: 'demo.com,www.demo.com',
        archived: false,
        hostname: 'demo.com',
        identifier: 'site-001'
    },
    {
        aliases: 'marketing.example.com',
        archived: false,
        hostname: 'marketing.example.com',
        identifier: 'site-002'
    },
    {
        aliases: '',
        archived: true,
        hostname: 'archive.example.com',
        identifier: 'site-003'
    },
    {
        aliases: '',
        archived: false,
        hostname: 'SYSTEM_HOST',
        identifier: 'SYSTEM_HOST'
    }
];

export const MOCK_CONTENT_TYPES: DotCMSContentType[] = [
    {
        id: '1',
        name: 'Blog',
        variable: 'blog',
        baseType: DotCMSBaseTypesContentTypes.CONTENT,
        system: false
    },
    {
        id: '2',
        name: 'News',
        variable: 'news',
        baseType: DotCMSBaseTypesContentTypes.CONTENT,
        system: false
    },
    {
        id: '3',
        name: 'Contact Form',
        variable: 'contactForm',
        baseType: DotCMSBaseTypesContentTypes.FORM,
        system: false
    },
    {
        id: '4',
        name: 'System Content',
        variable: 'systemContent',
        baseType: DotCMSBaseTypesContentTypes.CONTENT,
        system: true
    }
].map(createFakeContentType);

export const SELECTED_CONTENT_TYPES: DotCMSContentType[] = [
    MOCK_CONTENT_TYPES[0],
    MOCK_CONTENT_TYPES[1],
    MOCK_CONTENT_TYPES[2],
    MOCK_CONTENT_TYPES[3]
].filter((ct) => ct.baseType !== DotCMSBaseTypesContentTypes.FORM); // Select only content types that are not form

export const MOCK_BASE_TYPES: StructureTypeView[] = [
    { name: 'Content', label: 'Content', types: null },
    { name: 'Widget', label: 'Widget', types: null },
    { name: 'FORM', label: 'FORM', types: null },
    { name: 'FileAsset', label: 'FileAsset', types: null }
];

/**
 * The store's single-content-type signals, derived from a spec's own filters and answers the way
 * the store derives them, for a component spec that mocks the store (#38089).
 *
 * @param filters The spec's filters signal.
 * @param checks The spec's answers for each content type.
 * @returns `$singleContentType` and `$singleContentTypeCheck`, to spread into the store mock.
 */
export function mockSingleContentTypeSignals(
    filters: Signal<DotContentDriveFilters>,
    checks: Signal<Record<string, DotContentTypeCheck>>
) {
    const $singleContentType = computed(() => {
        const contentTypes = filters().contentType;

        return Array.isArray(contentTypes) && contentTypes.length === 1
            ? contentTypes[0]
            : undefined;
    });

    return {
        $singleContentType,
        $singleContentTypeCheck: computed(() => {
            const variable = $singleContentType();

            return variable ? checks()[variable] : undefined;
        })
    };
}

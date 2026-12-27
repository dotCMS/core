import { CurrentUser } from '@dotcms/dotcms-js';
import {
    DotContainer,
    DotDevice,
    DotExperiment,
    DotExperimentStatus,
    EXPERIMENT_RETURN_PARAM
} from '@dotcms/dotcms-models';
import {
    DotCMSPage,
    DotCMSPageAssetContainers,
    DotCMSURLContentMap,
    DotCMSViewAsPersona,
    UVE_MODE
} from '@dotcms/types';

import {
    deleteContentletFromContainer,
    insertContentletInContainer,
    sanitizeURL,
    getPersonalization,
    getFullPageURL,
    getBaseHrefFromPageURI,
    injectBaseTag,
    isPageLockedByOtherUser,
    computeIsPageLocked,
    computeCanEditPage,
    mapContainerStructureToArrayOfContainers,
    mapContainerStructureToDotContainerMap,
    getContentTypeVarRecord,
    areContainersEquals,
    compareUrlPaths,
    createFullURL,
    getDragItemData,
    getLanguageChangePageParams,
    createReorderMenuURL,
    createAddContentletUrl,
    createTranslatePageUrl,
    getRequestHostName,
    getOrientation,
    normalizeQueryParams,
    convertUTCToLocalTime,
    escapeHtmlAttributeValue,
    isSamePageNavigation,
    isAssetPath,
    isNavigableHref,
    isPageSiteHost,
    getPageOwnedParamKeys,
    resolveClickedAnchor,
    scrollIframeToFragment,
    shouldNavigate,
    pageRequestContext
} from '.';

import { DEFAULT_PERSONA, LAYOUT_URL, PERSONA_KEY } from '../shared/consts';
import { CONTAINER_INSERT_ERROR } from '../shared/enums';
import { dotPageContainerStructureMock } from '../shared/mocks';
import {
    ContainerPayload,
    ContentletDragPayload,
    ContentletPayload,
    ContentTypeDragPayload,
    DotPageAssetParams,
    PageContainer
} from '../shared/models';
import { Orientation } from '../store/models';

const generatePageAndUser = ({
    locked,
    lockedBy,
    userId
}: {
    locked: boolean;
    lockedBy: string;
    userId: string;
}) => ({
    page: {
        locked,
        lockedBy
    } as DotCMSPage,
    currentUser: {
        userId
    } as CurrentUser
});

describe('utils functions', () => {
    const countRealBaseTags = (html: string): number => {
        // Mirror runtime behavior: ignore <base> inside comments/CDATA when counting "real" tags
        const withoutCommentsAndCdata = html
            .replace(/<!--[\s\S]*?-->/g, '')
            .replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, '');

        return withoutCommentsAndCdata.match(/<base\b/gi)?.length ?? 0;
    };

    describe('base tag helpers', () => {
        it('should build base href from pageURI', () => {
            expect(getBaseHrefFromPageURI('/golf-outing-fundraiser', 'https://example.com')).toBe(
                'https://example.com/'
            );
            expect(
                getBaseHrefFromPageURI('/dotAdmin/golf-outing-fundraiser', 'https://example.com')
            ).toBe('https://example.com/dotAdmin/');
            expect(
                getBaseHrefFromPageURI(
                    'https://example.com/news/article-1',
                    'https://irrelevant.com'
                )
            ).toBe('https://example.com/news/');
        });

        it('should handle root path "/" as pageURI', () => {
            expect(getBaseHrefFromPageURI('/', 'https://example.com')).toBe('https://example.com/');
        });

        it('should handle empty string pageURI', () => {
            expect(getBaseHrefFromPageURI('', 'https://example.com')).toBe('https://example.com/');
        });

        it('should ignore query parameters when building the base href', () => {
            expect(getBaseHrefFromPageURI('/news/article-1?x=1&y=2', 'https://example.com')).toBe(
                'https://example.com/news/'
            );
        });

        it('should preserve encoded characters in the base href pathname (spaces and unicode)', () => {
            expect(getBaseHrefFromPageURI('/hello world/index', 'https://example.com')).toBe(
                'https://example.com/hello%20world/'
            );
            expect(getBaseHrefFromPageURI('/café/index', 'https://example.com')).toBe(
                'https://example.com/caf%C3%A9/'
            );
        });

        it('should handle pageURI with trailing slashes', () => {
            expect(getBaseHrefFromPageURI('/news/', 'https://example.com')).toBe(
                'https://example.com/news/'
            );
        });

        it('should fall back to origin when pageURI cannot be parsed', () => {
            // Intentionally malformed absolute URL (missing closing bracket in host)
            expect(getBaseHrefFromPageURI('http://[::1', 'https://example.com')).toBe(
                'https://example.com/'
            );
        });

        it('should inject base tag when missing and head exists', () => {
            const html = '<html><head><title>x</title></head><body><a href="a">a</a></body></html>';
            const out = injectBaseTag({
                html,
                url: '/dotAdmin/golf-outing-fundraiser',
                origin: 'https://example.com'
            });

            expect(out).toContain('<base href="https://example.com/dotAdmin/">');
        });

        it('should not inject base tag when base already exists', () => {
            const html =
                '<html><head><base href="https://example.com/"><title>x</title></head><body></body></html>';
            const out = injectBaseTag({
                html,
                url: '/dotAdmin/golf-outing-fundraiser',
                origin: 'https://example.com'
            });

            // still only one base tag
            expect(out.match(/<base\b/gi)?.length).toBe(1);
        });

        it('should inject base tag when "<base>" appears only inside an HTML comment', () => {
            const html =
                '<html><head><!-- <base href="https://evil.example/"> --><title>x</title></head><body></body></html>';
            const out = injectBaseTag({
                html,
                url: '/dotAdmin/golf-outing-fundraiser',
                origin: 'https://example.com'
            });

            expect(out).toContain('<base href="https://example.com/dotAdmin/">');
            expect(countRealBaseTags(out)).toBe(1);
        });

        it('should inject base tag when "<base>" appears only inside a CDATA block', () => {
            const html =
                '<html><head><![CDATA[<base href="https://evil.example/">]]><title>x</title></head><body></body></html>';
            const out = injectBaseTag({
                html,
                url: '/dotAdmin/golf-outing-fundraiser',
                origin: 'https://example.com'
            });

            expect(out).toContain('<base href="https://example.com/dotAdmin/">');
            expect(countRealBaseTags(out)).toBe(1);
        });

        it('should inject base tag for malformed HTML missing closing tags', () => {
            const html = '<head><title>x</title><body><a href="a">a</a>';
            const out = injectBaseTag({
                html,
                url: '/dotAdmin/golf-outing-fundraiser',
                origin: 'https://example.com'
            });

            expect(out).toContain('<base href="https://example.com/dotAdmin/">');
        });

        it('should inject base tag when there is no html/head/body wrapper', () => {
            const html = '<div>hello</div>';
            const out = injectBaseTag({
                html,
                url: '/dotAdmin/golf-outing-fundraiser',
                origin: 'https://example.com'
            });

            expect(out.startsWith('<head><base href="https://example.com/dotAdmin/"></head>')).toBe(
                true
            );
        });

        it('should escape HTML-sensitive characters in attribute values', () => {
            expect(escapeHtmlAttributeValue(`a&b<c>d"e'f`)).toBe('a&amp;b&lt;c&gt;d&quot;e&#39;f');
        });

        it('should be a no-op when pageURI is missing', () => {
            const html = '<html><head><title>x</title></head><body></body></html>';
            expect(
                injectBaseTag({
                    html,
                    url: undefined!,
                    origin: 'https://example.com'
                })
            ).toBe(html);
        });
    });

    describe('getContentTypeVarRecord', () => {
        it('should return empty record for undefined containers', () => {
            expect(getContentTypeVarRecord(undefined)).toEqual({});
        });

        it('should return empty record for null containers', () => {
            expect(getContentTypeVarRecord(null)).toEqual({});
        });

        it('should return empty record when containerStructures is missing or empty', () => {
            const containers = {
                a: { containerStructures: [] },
                b: {}
            } as unknown as DotCMSPageAssetContainers;

            expect(getContentTypeVarRecord(containers)).toEqual({});
        });

        it('should collect unique contentTypeVar values across all containers/structures', () => {
            const containers = {
                a: {
                    containerStructures: [{ contentTypeVar: 'Blog' }, { contentTypeVar: 'Banner' }]
                },
                b: {
                    containerStructures: [
                        { contentTypeVar: 'Blog' }, // duplicate
                        { contentTypeVar: 'News' }
                    ]
                }
            } as unknown as DotCMSPageAssetContainers;

            expect(getContentTypeVarRecord(containers)).toEqual({
                Blog: true,
                Banner: true,
                News: true
            });
        });

        it('should skip non-string and empty string contentTypeVar values', () => {
            const containers = {
                a: {
                    containerStructures: [
                        { contentTypeVar: '' },
                        { contentTypeVar: null },
                        { contentTypeVar: undefined },
                        { contentTypeVar: 123 },
                        { contentTypeVar: 'Valid' }
                    ]
                }
            } as unknown as DotCMSPageAssetContainers;

            expect(getContentTypeVarRecord(containers)).toEqual({ Valid: true });
        });

        it('should not normalize case', () => {
            const containers = {
                a: { containerStructures: [{ contentTypeVar: 'Blog' }] },
                b: { containerStructures: [{ contentTypeVar: 'blog' }] }
            } as unknown as DotCMSPageAssetContainers;

            expect(getContentTypeVarRecord(containers)).toEqual({ Blog: true, blog: true });
        });
    });

    describe('delete contentlet from container', () => {
        it('should delete', () => {
            // Current page

            const result = deleteContentletFromContainer({
                pageId: 'test',
                language_id: 'test',
                container: {
                    identifier: 'test',
                    acceptTypes: 'test',
                    uuid: 'test',
                    maxContentlets: 1,
                    contentletsId: ['test']
                },
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: ['test']
                    },
                    {
                        identifier: 'test-2',
                        uuid: 'test',
                        contentletsId: ['test']
                    }
                ],
                contentlet: {
                    identifier: 'test',
                    inode: 'test',
                    title: 'test',
                    contentType: 'test'
                },
                personaTag: 'test',
                position: 'after'
            });

            expect(result).toEqual({
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: [],
                        personaTag: 'test'
                    },
                    {
                        identifier: 'test-2',
                        uuid: 'test',
                        contentletsId: ['test'],
                        personaTag: 'test' // In the last version this was not being added and it lead to saving content to the default persona and messing up with the pages
                    }
                ],
                contentletsId: []
            });
        });

        it('should not delete if id not found', () => {
            // Current page
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: ['test']
                }
            ];

            // Container where we want to delete the contentlet
            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: ['test'],
                maxContentlets: 1,
                acceptTypes: 'test'
            };

            // Contentlet to delete
            const contentlet = {
                identifier: 'test2',
                inode: 'test',
                title: 'test',
                contentType: 'test'
            };

            const result = deleteContentletFromContainer({
                pageContainers,
                container,
                contentlet,
                pageId: 'test',
                language_id: 'test',
                position: 'after'
            });

            expect(result).toEqual({
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: ['test'],
                        personaTag: undefined
                    }
                ],
                contentletsId: ['test']
            });
        });

        it('should add container to pageContainers if it does not exist - issue #31790', () => {
            // Current page with no containers
            const pageContainers: PageContainer[] = [];

            // Container where we want to delete the contentlet
            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: ['test'],
                maxContentlets: 1,
                acceptTypes: 'test'
            };

            // Contentlet to delete
            const contentlet = {
                identifier: 'test',
                inode: 'test',
                title: 'test',
                contentType: 'test'
            };

            const result = deleteContentletFromContainer({
                pageContainers,
                container,
                contentlet,
                pageId: 'test',
                language_id: 'test',
                personaTag: 'persona-tag'
            });

            expect(result.pageContainers).toEqual([
                {
                    acceptTypes: 'test',
                    maxContentlets: 1,
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: [],
                    personaTag: 'persona-tag'
                }
            ]);
            expect(result.contentletsId).toEqual([]);
        });
    });

    describe('insert contentlet in container', () => {
        it('should insert at the end', () => {
            // Current page
            const pageContainers = [
                {
                    identifier: 'container-identifier-123',
                    uuid: 'container-uui-123',
                    contentletsId: ['contentlet-mark-123']
                }
            ];

            // Container where we want to insert the contentlet
            const container = {
                identifier: 'container-identifier-123',
                acceptTypes: 'test',
                uuid: 'container-uui-123',
                contentletsId: ['contentlet-mark-123'],
                maxContentlets: 2
            };

            // Contentlet position mark
            const contentlet = {
                identifier: 'contentlet-mark-123',
                inode: 'contentlet-mark-inode-123',
                title: 'test',
                contentType: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet,
                pageId: 'page-id-123',
                language_id: '1',
                newContentletId: 'new-contentlet-id-123'
            });

            expect(result).toEqual({
                didInsert: true,
                pageContainers: [
                    {
                        identifier: 'container-identifier-123',
                        uuid: 'container-uui-123',
                        contentletsId: ['contentlet-mark-123', 'new-contentlet-id-123'],
                        personaTag: undefined
                    }
                ]
            });
        });

        it('should insert in specific position', () => {
            // Current page
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: ['test', 'test123', 'test1234']
                }
            ];

            // Container where we want to insert the contentlet
            const container = {
                identifier: 'test',
                acceptTypes: 'test',
                uuid: 'test',
                contentletsId: ['test'],
                maxContentlets: 4
            };

            // Contentlet to insert
            const contentlet = {
                identifier: 'test123',
                inode: 'test',
                title: 'test',
                contentType: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet,
                pageId: 'test',
                language_id: 'test',
                position: 'after',
                newContentletId: '000'
            });

            expect(result).toEqual({
                didInsert: true,
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: ['test', 'test123', '000', 'test1234'],
                        personaTag: undefined
                    }
                ]
            });
        });

        it('should not insert contentlet if already exist', () => {
            // Current Page
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: ['test']
                }
            ];

            // Container where we want to insert the contentlet
            const container = {
                identifier: 'test',
                acceptTypes: 'test',
                uuid: 'test',
                contentletsId: ['test'],
                maxContentlets: 1
            };

            // Contentlet to insert
            const contentlet = {
                identifier: 'test',
                inode: 'test',
                title: 'test',
                contentType: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet,
                newContentletId: 'test',
                language_id: 'test',
                pageId: 'test'
            });

            expect(result).toEqual({
                didInsert: false,
                errorCode: 'DUPLICATE_CONTENT',
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: ['test']
                    }
                ]
            });
        });

        it('should add container to pageContainers if it does not exist - issue #31790', () => {
            // Current page with no containers
            const pageContainers: PageContainer[] = [];

            // Container where we want to insert the contentlet
            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: [],
                maxContentlets: 1,
                acceptTypes: 'test'
            };

            // Contentlet position mark
            const contentlet = {
                identifier: 'contentlet-id',
                inode: 'contentlet-inode',
                title: 'test',
                contentType: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet,
                pageId: 'page-id',
                language_id: '1',
                newContentletId: 'new-contentlet-id',
                personaTag: 'persona-tag'
            });

            expect(result).toEqual({
                didInsert: true,
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: ['new-contentlet-id'],
                        personaTag: 'persona-tag',
                        acceptTypes: 'test',
                        maxContentlets: 1
                    }
                ]
            });
        });

        it('should add container to pageContainers and insert in specific position - issue #31790', () => {
            // Current page with no containers
            const pageContainers: PageContainer[] = [];

            // Container where we want to insert the contentlet
            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: ['test123'],
                maxContentlets: 2,
                acceptTypes: 'test'
            };
            // Contentlet to insert
            const contentlet = {
                identifier: 'test123',
                inode: 'test',
                title: 'test',
                contentType: 'test'
            };
            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet,
                pageId: 'test',
                language_id: 'test',
                position: 'after',
                newContentletId: '000',
                personaTag: 'persona-tag'
            });

            expect(result).toEqual({
                didInsert: true,
                pageContainers: [
                    {
                        identifier: 'test',
                        uuid: 'test',
                        contentletsId: ['test123', '000'],
                        personaTag: 'persona-tag',
                        acceptTypes: 'test',
                        maxContentlets: 2
                    }
                ]
            });
        });

        it('should allow inserting into empty container when limit is 1', () => {
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: [],
                    acceptTypes: 'test',
                    maxContentlets: 1
                }
            ];

            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: [],
                maxContentlets: 1,
                acceptTypes: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet: {
                    identifier: 'contentlet1',
                    inode: 'inode1',
                    title: 'test',
                    contentType: 'test'
                },
                pageId: 'test',
                language_id: 'test',
                newContentletId: 'contentlet1',
                personaTag: 'persona-tag'
            });

            expect(result.didInsert).toBe(true);
            expect(result.pageContainers[0].contentletsId).toEqual(['contentlet1']);
        });

        it('should NOT allow inserting when container with limit 1 already has 1 contentlet', () => {
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: ['contentlet1'],
                    acceptTypes: 'test',
                    maxContentlets: 1
                }
            ];

            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: ['contentlet1'],
                maxContentlets: 1,
                acceptTypes: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet: {
                    identifier: 'contentlet1',
                    inode: 'inode1',
                    title: 'test',
                    contentType: 'test'
                },
                pageId: 'test',
                language_id: 'test',
                newContentletId: 'contentlet2',
                personaTag: 'persona-tag'
            });

            expect(result.didInsert).toBe(false);
            expect(result.errorCode).toBe('CONTAINER_LIMIT_REACHED');
            expect(result.pageContainers[0].contentletsId).toEqual(['contentlet1']);
        });

        it('should allow inserting into container with limit 2 that has 1 contentlet', () => {
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: ['contentlet1'],
                    acceptTypes: 'test',
                    maxContentlets: 2
                }
            ];

            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: ['contentlet1'],
                maxContentlets: 2,
                acceptTypes: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet: {
                    identifier: 'contentlet1',
                    inode: 'inode1',
                    title: 'test',
                    contentType: 'test'
                },
                pageId: 'test',
                language_id: 'test',
                newContentletId: 'contentlet2',
                personaTag: 'persona-tag'
            });

            expect(result.didInsert).toBe(true);
            expect(result.pageContainers[0].contentletsId).toEqual(['contentlet1', 'contentlet2']);
        });

        it('should NOT allow inserting when container with limit 2 already has 2 contentlets', () => {
            const pageContainers = [
                {
                    identifier: 'test',
                    uuid: 'test',
                    contentletsId: ['contentlet1', 'contentlet2'],
                    acceptTypes: 'test',
                    maxContentlets: 2
                }
            ];

            const container = {
                identifier: 'test',
                uuid: 'test',
                contentletsId: ['contentlet1', 'contentlet2'],
                maxContentlets: 2,
                acceptTypes: 'test'
            };

            const result = insertContentletInContainer({
                pageContainers,
                container,
                contentlet: {
                    identifier: 'contentlet1',
                    inode: 'inode1',
                    title: 'test',
                    contentType: 'test'
                },
                pageId: 'test',
                language_id: 'test',
                newContentletId: 'contentlet3',
                personaTag: 'persona-tag'
            });

            expect(result.didInsert).toBe(false);
            expect(result.errorCode).toBe('CONTAINER_LIMIT_REACHED');
            expect(result.pageContainers[0].contentletsId).toEqual(['contentlet1', 'contentlet2']);
        });
    });

    // #38575. A move is a delete from the origin container followed by an insert next to the
    // contentlet the user dropped on (the pivot), the way the canvas places a moved contentlet.
    describe('move a contentlet next to a pivot', () => {
        /** Container A holds c1, c2 and c3; container B holds b1. */
        const containerA = (): ContainerPayload => ({
            identifier: 'container-a',
            uuid: '1',
            acceptTypes: '*',
            maxContentlets: 25,
            contentletsId: ['c1', 'c2', 'c3']
        });

        const containerB = (overrides: Partial<ContainerPayload> = {}): ContainerPayload => ({
            identifier: 'container-b',
            uuid: '1',
            acceptTypes: '*',
            maxContentlets: 25,
            contentletsId: ['b1'],
            ...overrides
        });

        const contentlet = (identifier: string): ContentletPayload => ({
            identifier,
            inode: `${identifier}-inode`,
            title: identifier,
            contentType: 'Banner'
        });

        /** The page's containers, as the store hands them out. */
        const pageContainersOf = (...containers: ContainerPayload[]): PageContainer[] =>
            containers.map(({ identifier, uuid, contentletsId }) => ({
                identifier,
                uuid,
                contentletsId: [...(contentletsId ?? [])]
            }));

        /** Moves `id` out of `from` and drops it `position` the `pivot` in `to`. */
        const move = ({
            id,
            from,
            to,
            pivot,
            position,
            pageContainers
        }: {
            id: string;
            from: ContainerPayload;
            to: ContainerPayload;
            pivot: string;
            position: 'before' | 'after';
            pageContainers: PageContainer[];
        }) => {
            const removed = deleteContentletFromContainer({
                pageContainers,
                container: from,
                contentlet: contentlet(id),
                pageId: 'page-id',
                language_id: '1'
            });

            return insertContentletInContainer({
                pageContainers: removed.pageContainers,
                container: to,
                contentlet: contentlet(pivot),
                position,
                pageId: 'page-id',
                language_id: '1',
                newContentletId: id
            });
        };

        /** The order of the contentlets of a container after a move. */
        const orderOf = (
            pageContainers: PageContainer[],
            identifier: string
        ): string[] | undefined =>
            pageContainers.find((container) => container.identifier === identifier)?.contentletsId;

        it('should not move it to the end of its container when it is dropped next to itself', () => {
            const result = move({
                id: 'c1',
                from: containerA(),
                to: containerA(),
                pivot: 'c1',
                position: 'after',
                pageContainers: pageContainersOf(containerA())
            });

            // The pivot left with the delete. Nothing to place it next to, so nothing is placed.
            expect(result.didInsert).toBe(false);
            expect(orderOf(result.pageContainers, 'container-a')).toEqual(['c2', 'c3']);
        });

        // Review of #38575: say why nothing went in, so the user is not told it was a duplicate.
        it('should report that there is nothing to place it next to when it is dropped next to itself', () => {
            const result = move({
                id: 'c1',
                from: containerA(),
                to: containerA(),
                pivot: 'c1',
                position: 'after',
                pageContainers: pageContainersOf(containerA())
            });

            expect(result.errorCode).toBe(CONTAINER_INSERT_ERROR.PIVOT_NOT_FOUND);
        });

        // PR review of #38575: new content is saved before it is placed, so the block it was
        // dropped next to can be gone by then (removed by someone else while the create dialog
        // was open). It still goes in, at the end, as it did before.
        it('should place new content at the end when the contentlet it was dropped next to is gone', () => {
            const result = insertContentletInContainer({
                pageContainers: pageContainersOf(containerA(), containerB()),
                container: containerB(),
                contentlet: contentlet('missing'),
                position: 'after',
                pageId: 'page-id',
                language_id: '1',
                newContentletId: 'new'
            });

            expect(result.didInsert).toBe(true);
            expect(result.errorCode).toBeUndefined();
            expect(orderOf(result.pageContainers, 'container-b')).toEqual(['b1', 'new']);
        });

        it('should leave the order as it was when it is dropped right after the contentlet above it', () => {
            const result = move({
                id: 'c2',
                from: containerA(),
                to: containerA(),
                pivot: 'c1',
                position: 'after',
                pageContainers: pageContainersOf(containerA())
            });

            expect(orderOf(result.pageContainers, 'container-a')).toEqual(['c1', 'c2', 'c3']);
        });

        it('should leave the order as it was when it is dropped right before the contentlet below it', () => {
            const result = move({
                id: 'c2',
                from: containerA(),
                to: containerA(),
                pivot: 'c3',
                position: 'before',
                pageContainers: pageContainersOf(containerA())
            });

            expect(orderOf(result.pageContainers, 'container-a')).toEqual(['c1', 'c2', 'c3']);
        });

        it.each([
            { id: 'c1', pivot: 'c3', position: 'after' as const, order: ['c2', 'c3', 'c1'] },
            { id: 'c3', pivot: 'c1', position: 'before' as const, order: ['c3', 'c1', 'c2'] }
        ])(
            'should put $id $position $pivot when it is dropped two contentlets away',
            ({ id, pivot, position, order }) => {
                const result = move({
                    id,
                    from: containerA(),
                    to: containerA(),
                    pivot,
                    position,
                    pageContainers: pageContainersOf(containerA())
                });

                expect(result.didInsert).toBe(true);
                expect(orderOf(result.pageContainers, 'container-a')).toEqual(order);
            }
        );

        it('should take it out of its container and put it next to the pivot in another container', () => {
            const result = move({
                id: 'c1',
                from: containerA(),
                to: containerB(),
                pivot: 'b1',
                position: 'after',
                pageContainers: pageContainersOf(containerA(), containerB())
            });

            expect(result.didInsert).toBe(true);
            expect(orderOf(result.pageContainers, 'container-a')).toEqual(['c2', 'c3']);
            expect(orderOf(result.pageContainers, 'container-b')).toEqual(['b1', 'c1']);
        });

        it('should refuse to move it into a container that already holds it', () => {
            const target = containerB({ contentletsId: ['b1', 'c1'] });

            const result = move({
                id: 'c1',
                from: containerA(),
                to: target,
                pivot: 'b1',
                position: 'after',
                pageContainers: pageContainersOf(containerA(), target)
            });

            expect(result.didInsert).toBe(false);
            expect(result.errorCode).toBe(CONTAINER_INSERT_ERROR.DUPLICATE_CONTENT);
            expect(orderOf(result.pageContainers, 'container-b')).toEqual(['b1', 'c1']);
        });

        it('should refuse to move it into a container that is full', () => {
            const target = containerB({ maxContentlets: 1 });

            const result = move({
                id: 'c1',
                from: containerA(),
                to: target,
                pivot: 'b1',
                position: 'after',
                pageContainers: pageContainersOf(containerA(), target)
            });

            expect(result.didInsert).toBe(false);
            expect(result.errorCode).toBe(CONTAINER_INSERT_ERROR.CONTAINER_LIMIT_REACHED);
            expect(orderOf(result.pageContainers, 'container-b')).toEqual(['b1']);
        });

        it('should add it to a container that holds nothing else', () => {
            const target = containerB({ contentletsId: [] });

            const result = move({
                id: 'c1',
                from: containerA(),
                to: target,
                pivot: 'missing',
                position: 'after',
                pageContainers: pageContainersOf(containerA(), target)
            });

            expect(result.didInsert).toBe(true);
            expect(orderOf(result.pageContainers, 'container-b')).toEqual(['c1']);
        });
    });

    describe('url sanitize', () => {
        it('should left the / as /', () => {
            expect(sanitizeURL('/')).toEqual('/');
        });

        it('should clean multiple slashes', () => {
            expect(sanitizeURL('//////')).toEqual('/');
        });

        it('should clean multiple slashes', () => {
            expect(sanitizeURL('//index////')).toEqual('/index/');
        });

        it('should clean query params from the url', () => {
            expect(sanitizeURL('hello-there/general-kenobi?test=1&test2=2')).toEqual(
                'hello-there/general-kenobi'
            );

            expect(sanitizeURL('/hello-there/general-kenobi?test=1&test2=2')).toEqual(
                '/hello-there/general-kenobi'
            );

            expect(sanitizeURL('/hello-there/general-kenobi/?test=1&test2=2')).toEqual(
                '/hello-there/general-kenobi/'
            );
        });

        describe('nested url', () => {
            it('should leave as it is for a nested valid url', () => {
                expect(sanitizeURL('hello-there/general-kenobi/')).toEqual(
                    'hello-there/general-kenobi/'
                );
            });

            it('should clean multiple slashes in a nested url', () => {
                expect(sanitizeURL('hello-there////general-kenobi//////')).toEqual(
                    'hello-there/general-kenobi/'
                );
            });
        });
    });

    describe('personalization', () => {
        it('should return the correct personalization when persona exists', () => {
            const personalization = getPersonalization({
                contentType: 'persona',
                keyTag: 'adminUser'
            } as DotCMSViewAsPersona);

            expect(personalization).toBe('dot:persona:adminUser');
        });

        it('should return the correct personalization when persona does not exist', () => {
            const personalization = getPersonalization({} as DotCMSViewAsPersona);
            expect(personalization).toBe('dot:default');
        });
    });

    describe('getFullPageURL', () => {
        it('should return the correct query params', () => {
            const params = {
                url: 'test',
                variantName: 'test',
                language_id: '20',
                [PERSONA_KEY]: 'the-chosen-one',
                experimentId: '123',
                mode: UVE_MODE.LIVE
            };
            const result = getFullPageURL({ url: 'test', params });
            expect(result).toBe(
                'test?variantName=test&language_id=20&com.dotmarketing.persona.id=the-chosen-one&experimentId=123&mode=LIVE'
            );
        });

        it('should ignore the undefined queryParams', () => {
            const params = {
                url: 'test',
                language_id: '20',
                [PERSONA_KEY]: 'the-chosen-one',
                variantName: 'test',
                experimentId: undefined
            };
            const result = getFullPageURL({ url: 'test', params });
            expect(result).toBe(
                'test?language_id=20&com.dotmarketing.persona.id=the-chosen-one&variantName=test'
            );
        });

        it('should remove the clientHost if it is passed', () => {
            const params = {
                url: 'test',
                language_id: '20',
                [PERSONA_KEY]: 'the-chosen-one',
                variantName: 'test',
                clientHost: 'http://localhost:4200'
            };

            const result = getFullPageURL({ url: 'test', params });
            expect(result).toBe(
                'test?language_id=20&com.dotmarketing.persona.id=the-chosen-one&variantName=test'
            );
        });
    });

    describe('isPageLockedByOtherUser', () => {
        it('should return false when the page is unlocked', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: false,
                lockedBy: '123',
                userId: '123'
            });

            const result = isPageLockedByOtherUser(page, currentUser);

            expect(result).toBe(false);
        });

        it('should return false when the page is locked by the current user', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '123'
            });

            const result = isPageLockedByOtherUser(page, currentUser);

            expect(result).toBe(false);
        });

        it('should return true when the page is locked by another user', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '456'
            });

            const result = isPageLockedByOtherUser(page, currentUser);

            expect(result).toBe(true);
        });
    });

    describe('computeIsPageLocked', () => {
        it('should return false when the page is unlocked', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: false,
                lockedBy: '123',
                userId: '123'
            });

            const result = computeIsPageLocked(page, currentUser);

            expect(result).toBe(false);
        });

        it('should return false when the page is locked by the current user', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '123'
            });

            const result = computeIsPageLocked(page, currentUser);

            expect(result).toBe(false);
        });

        it('should return true when the page is locked by another user', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '456'
            });

            const result = computeIsPageLocked(page, currentUser);

            expect(result).toBe(true);
        });
    });

    describe('computeCanEditPage', () => {
        it('should return true when the page can be edited, is not locked and does not have experiment', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: false,
                lockedBy: '123',
                userId: '123'
            });

            const result = computeCanEditPage({ ...page, canEdit: true }, currentUser);

            expect(result).toBe(true);
        });

        it('should return true when the page can be edited and does have an experiment that is not running or scheduled', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: false,
                lockedBy: '123',
                userId: '123'
            });

            const experiment = {
                status: DotExperimentStatus.DRAFT
            } as DotExperiment;

            const result = computeCanEditPage({ ...page, canEdit: true }, currentUser, experiment);

            expect(result).toBe(true);
        });

        // Reversed by #37308: a live experiment no longer blocks editing. The `experiment`
        // argument is kept precisely so these can prove it is now ignored — this helper has no
        // production caller, so the change is for consistency with the store computeds that do.
        it.each([DotExperimentStatus.RUNNING, DotExperimentStatus.SCHEDULED])(
            'should return true when the page can be edited and its experiment is %s',
            (status) => {
                const { page, currentUser } = generatePageAndUser({
                    locked: false,
                    lockedBy: '123',
                    userId: '123'
                });

                const experiment = { status } as DotExperiment;

                const result = computeCanEditPage(
                    { ...page, canEdit: true },
                    currentUser,
                    experiment
                );

                expect(result).toBe(true);
            }
        );

        it('should still return false for a live experiment on a page locked by another user', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '456'
            });

            const experiment = { status: DotExperimentStatus.RUNNING } as DotExperiment;

            const result = computeCanEditPage({ ...page, canEdit: true }, currentUser, experiment);

            expect(result).toBe(false);
        });

        it('should return false when the page can be edited but is locked', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '456'
            });

            const result = computeCanEditPage({ ...page, canEdit: true }, currentUser);

            expect(result).toBe(false);
        });

        it('should return false when the page cannot be edited', () => {
            const { page, currentUser } = generatePageAndUser({
                locked: true,
                lockedBy: '123',
                userId: '456'
            });

            const result = computeCanEditPage({ ...page, canEdit: false }, currentUser);

            expect(result).toBe(false);
        });
    });

    describe('mapContainerStructureToArrayOfContainers', () => {
        it('should map container structure to array', () => {
            const result = mapContainerStructureToArrayOfContainers(dotPageContainerStructureMock);

            expect(result).toEqual([
                {
                    identifier: '123',
                    uuid: '123',
                    contentletsId: ['123', '456']
                },
                {
                    identifier: '123',
                    uuid: '456',
                    contentletsId: ['123']
                }
            ]);
        });
    });

    describe('mapContainerStructureToDotContainerMap', () => {
        it('should map container structure to dotContainerMap', () => {
            const result = mapContainerStructureToDotContainerMap(dotPageContainerStructureMock);

            expect(result).toEqual({
                '123': dotPageContainerStructureMock['123'].container as unknown as DotContainer
            });
        });
    });

    describe('areContainersEquals', () => {
        it('should return true when the containers are equal', () => {
            expect(
                areContainersEquals(
                    {
                        identifier: '123',
                        uuid: '123',
                        contentletsId: ['123', '456']
                    } as PageContainer,
                    {
                        identifier: '123',
                        uuid: '123',
                        acceptTypes: 'test',
                        maxContentlets: 1
                    } as ContainerPayload
                )
            ).toBe(true);
        });
        it('should return false when the containers dont have the same identifier', () => {
            expect(
                areContainersEquals(
                    {
                        identifier: '123',
                        uuid: '123',
                        contentletsId: ['123', '456']
                    } as PageContainer,
                    {
                        identifier: '456',
                        uuid: '123',
                        acceptTypes: 'test',
                        maxContentlets: 1
                    } as ContainerPayload
                )
            ).toBe(false);
        });
        it('should return false when the containers dont have the same uuid', () => {
            expect(
                areContainersEquals(
                    {
                        identifier: '123',
                        uuid: '123',
                        contentletsId: ['123', '456']
                    } as PageContainer,
                    {
                        identifier: '123',
                        uuid: '456',
                        acceptTypes: 'test',
                        maxContentlets: 1
                    } as ContainerPayload
                )
            ).toBe(false);
        });
    });

    describe('compareUrlPaths', () => {
        it('should return true when the paths are equal', () => {
            expect(compareUrlPaths('/test', '/test')).toBe(true);
        });

        it('should return true when the paths are equal without initial slash', () => {
            expect(compareUrlPaths('/test', 'test')).toBe(true);
            expect(compareUrlPaths('test', '/test')).toBe(true);
        });

        it('should return false when the paths are not equal', () => {
            expect(compareUrlPaths('/test', '/test2')).toBe(false);
        });
    });

    /**
     * Whether a saved contentlet's URL map is somewhere else to go. The REST contentlet carries
     * `URL_MAP_FOR_CONTENT: null` for a type with no detail page (#38303).
     */
    describe('shouldNavigate', () => {
        it('should navigate to a URL other than the current one', () => {
            expect(shouldNavigate('/blog/a-new-slug', '/blog/index')).toBe(true);
        });

        it('should not navigate to the current URL', () => {
            expect(shouldNavigate('/blog/index', 'blog/index')).toBe(false);
        });

        it.each([
            ['undefined', undefined],
            ['null', null],
            ['an empty string', '']
        ])('should not navigate to %s', (_label, url) => {
            expect(shouldNavigate(url, '/blog/index')).toBe(false);
        });
    });

    describe('getLanguageChangePageParams', () => {
        const origin = 'http://localhost:8080';

        it('should return the new URL and language when the referer points at another page', () => {
            expect(
                getLanguageChangePageParams('/new-url-here?com.dotmarketing.htmlpage.language=1', {
                    origin,
                    urlContentMap: undefined,
                    currentUrl: 'index'
                })
            ).toEqual({ url: '/new-url-here', language_id: '1' });
        });

        it('should return only the language when the referer points at the current page', () => {
            expect(
                getLanguageChangePageParams('/test-url?com.dotmarketing.htmlpage.language=2', {
                    origin,
                    urlContentMap: undefined,
                    currentUrl: 'test-url'
                })
            ).toEqual({ language_id: '2' });
        });

        it("should compare against a URL-mapped page's own URL instead of the referer path", () => {
            // The referer of a URL-mapped page is its detail page, not the URL the editor shows.
            const urlContentMap = { URL_MAP_FOR_CONTENT: '/blog/post-1' } as DotCMSURLContentMap;

            expect(
                getLanguageChangePageParams('/blog/detail?com.dotmarketing.htmlpage.language=2', {
                    origin,
                    urlContentMap,
                    currentUrl: '/blog/post-1'
                })
            ).toEqual({ language_id: '2' });
        });

        it('should read the path of an absolute referer', () => {
            expect(
                getLanguageChangePageParams(
                    'http://another-host/new-url?com.dotmarketing.htmlpage.language=3',
                    { origin, urlContentMap: undefined, currentUrl: 'index' }
                )
            ).toEqual({ url: '/new-url', language_id: '3' });
        });

        it('should leave the language unset when the referer carries none', () => {
            expect(
                getLanguageChangePageParams('/test-url', {
                    origin,
                    urlContentMap: undefined,
                    currentUrl: 'test-url'
                }).language_id
            ).toBeUndefined();
        });
    });

    describe('scrollIframeToFragment', () => {
        let doc: Document;
        let win: Window;
        let scrollTo: ReturnType<typeof vi.fn>;

        const addTarget = (attr: 'id' | 'name', value: string, top: number): HTMLElement => {
            const el = doc.createElement('a');
            el.setAttribute(attr, value);
            el.getBoundingClientRect = () => ({ top }) as DOMRect;
            doc.body.appendChild(el);

            return el;
        };

        beforeEach(() => {
            doc = document.implementation.createHTMLDocument();
            scrollTo = vi.fn();
            win = { document: doc, scrollTo, scrollY: 100 } as unknown as Window;
        });

        it('should scroll to the element with that id, relative to the current scroll', () => {
            addTarget('id', 'section', 250);

            scrollIframeToFragment(win, '#section');

            expect(scrollTo).toHaveBeenCalledWith({ top: 350, left: 0 });
        });

        it('should fall back to the first element with that name', () => {
            addTarget('name', 'legacy', 40);

            scrollIframeToFragment(win, '#legacy');

            expect(scrollTo).toHaveBeenCalledWith({ top: 140, left: 0 });
        });

        it('should decode the fragment before looking it up', () => {
            addTarget('id', 'año 2025', 10);

            scrollIframeToFragment(win, '#a%C3%B1o%202025');

            expect(scrollTo).toHaveBeenCalledWith({ top: 110, left: 0 });
        });

        it('should scroll to the top for "#" and "#top"', () => {
            scrollIframeToFragment(win, '#');
            scrollIframeToFragment(win, '#top');

            expect(scrollTo).toHaveBeenNthCalledWith(1, { top: 0, left: 0 });
            expect(scrollTo).toHaveBeenNthCalledWith(2, { top: 0, left: 0 });
        });

        it('should prefer an element with id "top" over the top of the page', () => {
            addTarget('id', 'top', 500);

            scrollIframeToFragment(win, '#top');

            expect(scrollTo).toHaveBeenCalledWith({ top: 600, left: 0 });
        });

        it('should do nothing for a fragment with no matching element', () => {
            scrollIframeToFragment(win, '#missing');

            expect(scrollTo).not.toHaveBeenCalled();
        });

        it('should not throw on a malformed escape or a missing window', () => {
            expect(() => scrollIframeToFragment(win, '#%E0%A4%A')).not.toThrow();
            expect(() => scrollIframeToFragment(null, '#section')).not.toThrow();
        });
    });

    describe('resolveClickedAnchor', () => {
        let doc: Document;

        beforeEach(() => {
            doc = document.implementation.createHTMLDocument();
        });

        it('should return the target itself when it is the anchor', () => {
            const a = doc.createElement('a');
            a.setAttribute('href', '/page');

            expect(resolveClickedAnchor(a)).toBe(a);
        });

        it('should return the closest ancestor anchor when the click lands on a descendant', () => {
            const a = doc.createElement('a');
            a.setAttribute('href', '/page');
            const span = doc.createElement('span');
            a.appendChild(span);

            expect(resolveClickedAnchor(span)).toBe(a);
        });

        it('should fall back to a single descendant anchor with pointer-events: none when no ancestor anchor exists', () => {
            // Mirrors a real pattern (confirmed live): an anchor styled
            // `pointer-events: none` via a stylesheet rule, wrapped in a
            // container a page's own script makes clickable instead.
            // Hit-testing such an anchor always resolves to its wrapper,
            // never the anchor itself, regardless of click precision.
            const wrapper = doc.createElement('div');
            wrapper.className = 'nav-row';
            const a = doc.createElement('a');
            a.setAttribute('href', '/page');
            a.style.pointerEvents = 'none';
            wrapper.appendChild(a);

            expect(resolveClickedAnchor(wrapper)).toBe(a);
        });

        it('should return null when the single descendant anchor is a normal, clickable link', () => {
            // A click resolves to `target` instead of the anchor only when
            // something (pointer-events: none) prevented hit-testing from
            // ever reaching the anchor. Without that, the click genuinely
            // landed elsewhere — e.g. padding inside a large card or section
            // that happens to contain one unrelated link — and must not be
            // treated as a click on that link.
            const wrapper = doc.createElement('div');
            const a = doc.createElement('a');
            a.setAttribute('href', '/page');
            wrapper.appendChild(a);

            expect(resolveClickedAnchor(wrapper)).toBeNull();
        });

        it('should return null when the wrapper contains more than one anchor', () => {
            const wrapper = doc.createElement('div');
            const a1 = doc.createElement('a');
            a1.setAttribute('href', '/page-1');
            a1.style.pointerEvents = 'none';
            const a2 = doc.createElement('a');
            a2.setAttribute('href', '/page-2');
            a2.style.pointerEvents = 'none';
            wrapper.append(a1, a2);

            expect(resolveClickedAnchor(wrapper)).toBeNull();
        });

        it('should return null for a plain element with no anchor anywhere', () => {
            const div = doc.createElement('div');
            div.textContent = 'Not a link';

            expect(resolveClickedAnchor(div)).toBeNull();
        });
    });

    describe('isNavigableHref', () => {
        it('should return true for a relative path', () => {
            expect(isNavigableHref('/some-page')).toBe(true);
        });

        it('should return true for an absolute URL', () => {
            expect(isNavigableHref('https://example.com/page')).toBe(true);
        });

        it('should return false for a hash-only anchor', () => {
            expect(isNavigableHref('#section')).toBe(false);
        });

        it('should return false for a javascript: href, regardless of whitespace or case', () => {
            expect(isNavigableHref('javascript:void(0)')).toBe(false);
            expect(isNavigableHref('  JavaScript:doStuff()')).toBe(false);
        });

        it('should return false for null, undefined or empty href', () => {
            expect(isNavigableHref(null)).toBe(false);
            expect(isNavigableHref(undefined)).toBe(false);
            expect(isNavigableHref('')).toBe(false);
        });
    });

    describe('isSamePageNavigation', () => {
        describe('same pathname (hash and/or query)', () => {
            it('should return true for hash-only link on same page', () => {
                expect(isSamePageNavigation('#sectionA', '/home')).toBe(true);
            });

            it('should return true for hash-only link matching current path', () => {
                expect(isSamePageNavigation('/home#faq', '/home')).toBe(true);
            });

            it('should return true for hash with complex id', () => {
                expect(isSamePageNavigation('#section-123_complex', '/about')).toBe(true);
            });

            it('should return true for query-only change on same page', () => {
                expect(isSamePageNavigation('/home?tab=2', '/home')).toBe(true);
            });

            it('should return true for multiple query params on same page', () => {
                expect(
                    isSamePageNavigation('/search?query=test&sort=date', '/search?query=test')
                ).toBe(true);
            });

            it('should return true for query params with special characters', () => {
                expect(
                    isSamePageNavigation('/page?filter=%7B%22type%22%3A%22test%22%7D', '/page')
                ).toBe(true);
            });

            it('should return true when path matches and only hash vs query differs', () => {
                expect(isSamePageNavigation('/home#section', '/home?tab=1')).toBe(true);
            });

            it('should return true when both hash and query are present on the same path', () => {
                expect(isSamePageNavigation('/home?tab=2#section', '/home')).toBe(true);
            });

            it('should return true when both hash and query change on the same path', () => {
                expect(isSamePageNavigation('/page?filter=value#result', '/page')).toBe(true);
            });
        });

        describe('different page navigation', () => {
            it('should return false when navigating to different page', () => {
                expect(isSamePageNavigation('/other-page', '/home')).toBe(false);
            });

            it('should return false when navigating to different page with hash', () => {
                expect(isSamePageNavigation('/other-page#section', '/home')).toBe(false);
            });

            it('should return false when navigating to different page with query', () => {
                expect(isSamePageNavigation('/other-page?tab=1', '/home')).toBe(false);
            });

            it('should return false when navigating to different page with hash and query', () => {
                expect(isSamePageNavigation('/other-page#section?foo=bar', '/home')).toBe(false);
            });
        });

        describe('edge cases', () => {
            it('should handle root path correctly', () => {
                expect(isSamePageNavigation('/#top', '/')).toBe(true);
            });

            it('should handle path without trailing slash vs with trailing slash', () => {
                expect(isSamePageNavigation('/home#section', '/home/')).toBe(false);
            });

            it('should handle empty strings gracefully', () => {
                expect(isSamePageNavigation('', '/home')).toBe(false);
                expect(isSamePageNavigation('/home', '')).toBe(false);
            });

            it('should handle undefined-like values', () => {
                expect(isSamePageNavigation('#section', undefined as unknown as string)).toBe(
                    false
                );
            });
        });
    });

    describe('isPageSiteHost', () => {
        const ADMIN_HOSTNAME = 'localhost';
        const site = { hostname: 'www.site.com', aliases: 'site.com\nalias.site.com' };

        it('should accept the admin host', () => {
            expect(isPageSiteHost('localhost', site, ADMIN_HOSTNAME)).toBe(true);
        });

        it('should accept the site hostname', () => {
            expect(isPageSiteHost('www.site.com', site, ADMIN_HOSTNAME)).toBe(true);
        });

        it.each(['site.com', 'alias.site.com'])('should accept the site alias %s', (hostname) => {
            expect(isPageSiteHost(hostname, site, ADMIN_HOSTNAME)).toBe(true);
        });

        it('should accept aliases separated by commas', () => {
            const commaSite = { hostname: 'www.site.com', aliases: 'site.com, alias.site.com' };

            expect(isPageSiteHost('alias.site.com', commaSite, ADMIN_HOSTNAME)).toBe(true);
        });

        it('should ignore the case of the hostname', () => {
            expect(isPageSiteHost('WWW.Site.COM', site, ADMIN_HOSTNAME)).toBe(true);
        });

        it('should reject another site', () => {
            expect(isPageSiteHost('other-site.com', site, ADMIN_HOSTNAME)).toBe(false);
        });

        // An empty alias list splits into blanks, and a link with no hostname must not match them.
        it('should reject an empty hostname when the site has no aliases', () => {
            const siteWithoutAliases = { hostname: 'www.site.com', aliases: '' };

            expect(isPageSiteHost('', siteWithoutAliases, ADMIN_HOSTNAME)).toBe(false);
        });

        it('should accept only the admin host when the page has no site', () => {
            expect(isPageSiteHost('localhost', undefined, ADMIN_HOSTNAME)).toBe(true);
            expect(isPageSiteHost('www.site.com', undefined, ADMIN_HOSTNAME)).toBe(false);
        });
    });

    describe('getPageOwnedParamKeys', () => {
        it('should return the params a page link added', () => {
            const pageParams: DotPageAssetParams = {
                url: '/news',
                language_id: '1',
                [PERSONA_KEY]: DEFAULT_PERSONA.identifier,
                anno_pubblicazione: '2025',
                category: 'sports'
            };

            expect(getPageOwnedParamKeys(pageParams)).toEqual(['anno_pubblicazione', 'category']);
        });

        it('should leave out the params the editor owns', () => {
            const pageParams: DotPageAssetParams = {
                url: '/news',
                mode: UVE_MODE.EDIT,
                depth: '1',
                clientHost: 'http://localhost:3000',
                variantName: 'DEFAULT',
                language_id: '1',
                experimentId: 'experiment-1',
                [PERSONA_KEY]: DEFAULT_PERSONA.identifier,
                publishDate: '2025-01-01',
                [EXPERIMENT_RETURN_PARAM]: 'true',
                device: 'mobile',
                orientation: Orientation.PORTRAIT,
                seo: 'facebook'
            };

            expect(getPageOwnedParamKeys(pageParams)).toEqual([]);
        });

        it('should return no keys before the page has params', () => {
            expect(getPageOwnedParamKeys(null)).toEqual([]);
        });
    });

    describe('createFullURL', () => {
        const expectedURL =
            'http://localhost:4200/page?language_id=1&com.dotmarketing.persona.id=persona&variantName=new&experimentId=1&mode=EDIT_MODE&depth=1';
        const params = {
            url: 'page',
            language_id: '1',
            [PERSONA_KEY]: 'persona',
            variantName: 'new',
            experimentId: '1',
            mode: UVE_MODE.EDIT,
            clientHost: 'http://localhost:4200/',
            depth: '1'
        };

        it('should return the correct url', () => {
            const result = createFullURL(params);
            expect(result).toBe(expectedURL);
        });

        it('should leave out params that were cleared to undefined', () => {
            const result = createFullURL({
                ...params,
                anno_pubblicazione: undefined,
                publishDate: undefined
            });

            expect(result).toBe(expectedURL);
        });

        it('should ignore the double slash in the clientHost or path', () => {
            const result = createFullURL({
                ...params,
                clientHost: 'http://localhost:4200//',
                url: '/page'
            });
            expect(result).toBe(expectedURL);
        });

        it('should add the host_id if the side identifier is passed', () => {
            const result = createFullURL(
                {
                    ...params,
                    clientHost: 'http://localhost:4200//',
                    url: '/page'
                },
                '123'
            );
            expect(result).toBe(`${expectedURL}${'&host_id=123'}`);
        });
    });

    describe('getRequestHostName', () => {
        it('should return clientHost when it is provided', () => {
            expect(
                getRequestHostName({
                    url: 'test',
                    language_id: '1',
                    [PERSONA_KEY]: DEFAULT_PERSONA.keyTag,
                    clientHost: 'https://headless.example.com'
                })
            ).toBe('https://headless.example.com');
        });

        it('should build the host from page hostname when clientHost is missing', () => {
            expect(
                getRequestHostName(
                    {
                        url: 'test',
                        language_id: '1',
                        [PERSONA_KEY]: DEFAULT_PERSONA.keyTag
                    },
                    'siteb.example.com'
                )
            ).toBe(`${window.location.protocol}//siteb.example.com`);
        });

        it('should extract origin when page hostname is a full URL', () => {
            expect(
                getRequestHostName(
                    {
                        url: 'test',
                        language_id: '1',
                        [PERSONA_KEY]: DEFAULT_PERSONA.keyTag
                    },
                    'https://siteb.example.com/path'
                )
            ).toBe('https://siteb.example.com');
        });

        it('should strip path and trailing slash from a bare page hostname', () => {
            expect(
                getRequestHostName(
                    {
                        url: 'test',
                        language_id: '1',
                        [PERSONA_KEY]: DEFAULT_PERSONA.keyTag
                    },
                    'siteb.example.com/foo/'
                )
            ).toBe(`${window.location.protocol}//siteb.example.com`);
        });

        it('should prioritize clientHost over page hostname', () => {
            expect(
                getRequestHostName(
                    {
                        url: 'test',
                        language_id: '1',
                        [PERSONA_KEY]: DEFAULT_PERSONA.keyTag,
                        clientHost: 'https://headless.example.com'
                    },
                    'siteb.example.com'
                )
            ).toBe('https://headless.example.com');
        });

        it('should fallback to window origin when neither clientHost nor page hostname is provided', () => {
            expect(
                getRequestHostName({
                    url: 'test',
                    language_id: '1',
                    [PERSONA_KEY]: DEFAULT_PERSONA.keyTag
                })
            ).toBe(window.location.origin);
        });
    });

    describe('getDragItemData', () => {
        it('should return correct data for content-type', () => {
            const dataset = {
                type: 'content-type',
                item: JSON.stringify({
                    contentType: {
                        baseType: 'base-type-1',
                        variable: 'variable-1',
                        name: 'name-1'
                    },
                    move: true
                })
            };

            const result = getDragItemData(dataset);

            expect(result).toEqual({
                baseType: 'base-type-1',
                contentType: 'variable-1',
                draggedPayload: {
                    item: {
                        variable: 'variable-1',
                        name: 'name-1'
                    },
                    type: 'content-type',
                    move: true
                } as ContentTypeDragPayload
            });
        });

        it('should return correct data for contentlet', () => {
            const dataset = {
                type: 'contentlet',
                item: JSON.stringify({
                    contentlet: {
                        baseType: 'base-type-2',
                        contentType: 'content-type-2'
                    },
                    container: {},
                    move: false
                })
            };
            const draggedPayloadExpected: unknown = {
                item: {
                    contentlet: {
                        baseType: 'base-type-2',
                        contentType: 'content-type-2'
                    },
                    container: {}
                },
                type: 'contentlet',
                move: false
            };

            const result = getDragItemData(dataset);

            expect(result).toEqual({
                baseType: 'base-type-2',
                contentType: 'content-type-2',
                draggedPayload: draggedPayloadExpected as ContentletDragPayload
            });
        });

        it('should return null for invalid JSON data', () => {
            const dataset = {
                type: 'contentlet',
                item: 'invalid-json'
            };

            const result = getDragItemData(dataset);

            expect(result).toBeNull();
        });
    });

    describe('createReorderMenuURL', () => {
        it('should create the correct URL', () => {
            const result = createReorderMenuURL({
                startLevel: 1,
                depth: 1,
                pagePath: '123',
                hostId: '456'
            });

            expect(result).toEqual(
                'http://localhost/c/portal/layout?p_l_id=2df9f117-b140-44bf-93d7-5b10a36fb7f9&p_p_id=site-browser&p_p_action=1&p_p_state=maximized&_site_browser_struts_action=%2Fext%2Ffolders%2Forder_menu&startLevel=1&depth=1&pagePath=123&hostId=456'
            );
        });
    });

    describe('getOrientation', () => {
        it('should return PORTRAIT for taller devices', () => {
            const device: DotDevice = {
                cssHeight: '1200',
                cssWidth: '800'
            } as DotDevice;

            const result = getOrientation(device);
            expect(result).toBe(Orientation.PORTRAIT);
        });

        it('should return LANDSCAPE for wider devices', () => {
            const device: DotDevice = {
                cssHeight: '800',
                cssWidth: '1200'
            } as DotDevice;

            const result = getOrientation(device);
            expect(result).toBe(Orientation.LANDSCAPE);
        });
    });

    describe('normalizeQueryParams', () => {
        describe('persona handling', () => {
            it('should remove PERSONA_KEY if it equals DEFAULT_PERSONA.identifier', () => {
                const params = {
                    [PERSONA_KEY]: DEFAULT_PERSONA.identifier,
                    someOtherKey: 'someValue'
                };

                const result = normalizeQueryParams(params);

                expect(result).toEqual({
                    someOtherKey: 'someValue'
                });
            });

            it('should rename PERSONA_KEY to personaId if not default', () => {
                const params = {
                    [PERSONA_KEY]: 'customPersonaId',
                    anotherKey: 'anotherValue'
                };

                const result = normalizeQueryParams(params);

                expect(result).toEqual({
                    personaId: 'customPersonaId',
                    anotherKey: 'anotherValue'
                });
            });
        });

        describe('clientHost handling', () => {
            it('should remove clientHost when it matches baseClientHost exactly', () => {
                const params = {
                    clientHost: 'http://example.com',
                    someKey: 'someValue'
                };

                const result = normalizeQueryParams(params, 'http://example.com');

                expect(result).toEqual({
                    someKey: 'someValue'
                });
            });

            it('should remove clientHost when it matches baseClientHost with trailing slash', () => {
                const params = {
                    clientHost: 'http://example.com/',
                    someKey: 'someValue'
                };

                const result = normalizeQueryParams(params, 'http://example.com');

                expect(result).toEqual({
                    someKey: 'someValue'
                });
            });

            it('should keep clientHost if it differs from baseClientHost', () => {
                const params = {
                    clientHost: 'http://example.com',
                    someKey: 'someValue'
                };

                const result = normalizeQueryParams(params, 'http://different.com');

                expect(result).toEqual({
                    clientHost: 'http://example.com',
                    someKey: 'someValue'
                });
            });

            it('should keep clientHost if baseClientHost is not provided', () => {
                const params = {
                    clientHost: 'http://example.com',
                    someKey: 'someValue'
                };

                const result = normalizeQueryParams(params);

                expect(result).toEqual(params);
            });
        });

        describe('edge cases', () => {
            it('should handle empty params object', () => {
                const params = {};

                const result = normalizeQueryParams(params);

                expect(result).toEqual({});
            });

            it('should handle params with no special keys', () => {
                const params = {
                    someKey: 'someValue',
                    anotherKey: 'anotherValue'
                };

                const result = normalizeQueryParams(params);

                expect(result).toEqual(params);
            });
        });
    });

    describe('convertUTCToLocalTime', () => {
        it('should convert UTC time to local time representation', () => {
            // Create a date representing "2025-11-19T17:13:00.000Z" (5:13 PM UTC)
            const utcDate = new Date('2025-11-19T17:13:00.000Z');

            const result = convertUTCToLocalTime(utcDate);

            // The local time should show 17:13 (5:13 PM) in local timezone
            expect(result.getHours()).toBe(17);
            expect(result.getMinutes()).toBe(13);
            expect(result.getSeconds()).toBe(0);
            expect(result.getFullYear()).toBe(2025);
            expect(result.getMonth()).toBe(10); // November (0-indexed)
            expect(result.getDate()).toBe(19);
        });

        it('should preserve all time components including milliseconds', () => {
            const utcDate = new Date('2025-11-19T14:30:45.123Z');

            const result = convertUTCToLocalTime(utcDate);

            expect(result.getHours()).toBe(14);
            expect(result.getMinutes()).toBe(30);
            expect(result.getSeconds()).toBe(45);
            expect(result.getMilliseconds()).toBe(123);
        });

        it('should handle midnight UTC correctly', () => {
            const utcDate = new Date('2025-11-19T00:00:00.000Z');

            const result = convertUTCToLocalTime(utcDate);

            expect(result.getHours()).toBe(0);
            expect(result.getMinutes()).toBe(0);
            expect(result.getSeconds()).toBe(0);
        });

        it('should handle end of day UTC correctly', () => {
            const utcDate = new Date('2025-11-19T23:59:59.999Z');

            const result = convertUTCToLocalTime(utcDate);

            expect(result.getHours()).toBe(23);
            expect(result.getMinutes()).toBe(59);
            expect(result.getSeconds()).toBe(59);
            expect(result.getMilliseconds()).toBe(999);
        });

        it('should handle leap year dates correctly', () => {
            const utcDate = new Date('2024-02-29T12:00:00.000Z'); // Leap year

            const result = convertUTCToLocalTime(utcDate);

            expect(result.getFullYear()).toBe(2024);
            expect(result.getMonth()).toBe(1); // February (0-indexed)
            expect(result.getDate()).toBe(29);
            expect(result.getHours()).toBe(12);
        });
    });

    describe('isAssetPath', () => {
        it.each([
            '/dA/abc123/asset/report.pdf',
            '/dA/abc123/asset/no-extension',
            '/dotAsset/abc123',
            '/contentAsset/raw-data/abc123/asset',
            '/application/files/report.pdf',
            '/files/quarterly.docx',
            '/media/promo.mp4',
            '/backups/site.tar.gz',
            '/files/REPORT.PDF',
            // `htm` is not a dotCMS page extension: VELOCITY_PAGE_EXTENSION is `html`
            // and `dot` is its legacy fallback, so a `.htm` upload is a file asset.
            '/uploads/legacy-page.htm',
            // `dot` is only the fallback VELOCITY_PAGE_EXTENSION for when the
            // property is unset, which it never is; it is also the Word template
            // extension, so a `.dot` upload is a file asset.
            '/templates/letterhead.dot',
            // Digit-initial extensions are real; only all-digit trailing tokens are slugs.
            '/backups/archive.7z',
            '/media/clip.3gp'
        ])('should treat %s as a file asset', (pathname) => {
            expect(isAssetPath(pathname)).toBe(true);
        });

        it.each([
            '/about-us/index',
            '/about-us/index.html',
            '/blog/',
            '/',
            '/blog/release-v1.2',
            '/news/2024.10'
        ])('should treat %s as a page', (pathname) => {
            expect(isAssetPath(pathname)).toBe(false);
        });

        it('should return false for an empty pathname', () => {
            expect(isAssetPath('')).toBe(false);
        });

        it('should return false for a nullish pathname', () => {
            expect(isAssetPath(undefined as unknown as string)).toBe(false);
        });

        // These pathnames are pages, and the heuristic knowingly reads them as file
        // assets: a dot plus a short alpha token is indistinguishable from a real
        // extension without asking the backend. Pinned deliberately, because the
        // alternative (an extension allowlist) would send uncommon file types to the
        // Page API instead, which is the failure this whole guard exists to prevent.
        // Flipping any of these to `false` means that trade was changed, not fixed.
        it.each(['/store/product.detail', '/pages/about.us', '/docs/getting.started'])(
            'should knowingly misread the page %s as a file asset',
            (pathname) => {
                expect(isAssetPath(pathname)).toBe(true);
            }
        );
    });
});

/**
 * The legacy screens the page editor opens in a side panel (#38303): the URL builders moved out of
 * the page editor's dialog store as pure functions, with the exact query strings it built.
 */
describe('legacy screen URLs', () => {
    const TEST_VARIANT = 'my-test-variant';
    const TEST_SITE_ID = 'test-site-identifier';

    describe('createAddContentletUrl', () => {
        it('should build the content selector URL for a container, its accepted types, language and variant', () => {
            expect(createAddContentletUrl('1234', 'test', '1', TEST_VARIANT)).toBe(
                '/html/ng-contentlet-selector.jsp?ng=true&container_id=1234&add=test&language_id=1&' +
                    new URLSearchParams({ variantName: TEST_VARIANT }).toString()
            );
        });
    });

    describe('createTranslatePageUrl', () => {
        /** The translate screen's params for a page inode, in the order the dialog store set them. */
        const translateParams = (pageInode: string) =>
            new URLSearchParams({
                p_p_id: 'content',
                p_p_action: '1',
                p_p_state: 'maximized',
                angularCurrentPortlet: 'edit-page',
                _content_sibbling: pageInode,
                _content_cmd: 'edit',
                p_p_mode: 'view',
                _content_sibblingStructure: pageInode,
                _content_struts_action: '/ext/contentlet/edit_contentlet',
                inode: '',
                lang: '2',
                populateaccept: 'true',
                reuseLastLang: 'true',
                variantName: TEST_VARIANT
            });

        it('should build the translate screen URL from the page inode, the new language, the variant and the site', () => {
            const page = {
                inode: '123',
                liveInode: '1234',
                stInode: '12345',
                live: true,
                title: 'test'
            } as DotCMSPage;
            const queryParams = translateParams('123');
            queryParams.set('host_id', TEST_SITE_ID);

            expect(createTranslatePageUrl(page, 2, TEST_VARIANT, TEST_SITE_ID)).toBe(
                LAYOUT_URL + '?' + queryParams.toString()
            );
        });

        it('should use the working inode when the page is a working version', () => {
            const page = {
                inode: '123',
                liveInode: '1234',
                stInode: '12345',
                live: true,
                title: 'test',
                working: true,
                workingInode: '56789'
            } as DotCMSPage;
            const queryParams = translateParams('56789');
            queryParams.set('host_id', TEST_SITE_ID);

            expect(createTranslatePageUrl(page, 2, TEST_VARIANT, TEST_SITE_ID)).toBe(
                LAYOUT_URL + '?' + queryParams.toString()
            );
        });

        it('should leave the site out when the page names none', () => {
            const page = { inode: '123', title: 'test' } as DotCMSPage;

            expect(createTranslatePageUrl(page, 2, TEST_VARIANT, undefined)).toBe(
                LAYOUT_URL + '?' + translateParams('123').toString()
            );
        });
    });

    /** The page an editor request is opened from, read from the store in one place (#38303). */
    describe('pageRequestContext', () => {
        const store = (siteId?: string) => ({
            pageVariantId: () => 'variant-1',
            pageAsset: () => (siteId ? { site: { identifier: siteId } } : null),
            pageLanguageId: () => 2
        });

        it('should read the variant, the site and the language from the page editor store', () => {
            expect(pageRequestContext(store('site-1'))).toEqual({
                variantId: 'variant-1',
                siteId: 'site-1',
                languageId: 2
            });
        });

        it('should leave the site unset when the page has none', () => {
            expect(pageRequestContext(store()).siteId).toBeUndefined();
        });
    });
});

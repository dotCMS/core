/* eslint-disable @typescript-eslint/no-explicit-any */
import { vi } from 'vitest';

import { DotCMSBasicContentlet } from '@dotcms/types';

import {
    combineClasses,
    computeScrollIsInBottom,
    findDotCMSElement,
    findDotCMSVTLData,
    getAnalyticsContentletAttributes,
    getColumnPositionClasses,
    getContainersData,
    getContentletsInContainer,
    getDotCMSContentletsBound,
    getDotContainerAttributes,
    getDotContentletAttributes,
    isDotAnalyticsActive,
    readContentletDataset
} from './dom.utils';

import { ANALYTICS_ACTIVE_WINDOW_KEY } from '../../internal/constants';

describe('getDotCMSContentletsBound', () => {
    const createContentlet = ({
        x,
        y,
        width,
        height,
        dataset
    }: {
        x: number;
        y: number;
        width: number;
        height: number;
        dataset: { [key: string]: string };
    }): HTMLDivElement => {
        const contentlet = document.createElement('div');
        const mockGetBoundingClientRect = vi.fn(() => ({
            x,
            y,
            width,
            height
        })) as unknown as () => DOMRect;
        contentlet.getBoundingClientRect = mockGetBoundingClientRect;
        Object.keys(dataset).forEach((key) => {
            contentlet.setAttribute(`data-${key}`, dataset[key]);
        });

        return contentlet;
    };

    const containerRect = {
        x: 0,
        y: 0,
        width: 100,
        height: 100,
        top: 0,
        right: 100,
        bottom: 100,
        left: 0
    } as DOMRect;

    const contentlets: HTMLDivElement[] = [
        createContentlet({
            x: 10,
            y: 20,
            width: 30,
            height: 40,
            dataset: {
                'dot-container': JSON.stringify({ uuid: 'container1' }),
                'dot-identifier': 'contentlet1',
                'dot-title': 'Contentlet 1',
                'dot-inode': 'inode1',
                'dot-type': 'type1'
            }
        }),
        createContentlet({
            x: 50,
            y: 60,
            width: 70,
            height: 80,
            dataset: {
                'dot-container': JSON.stringify({ uuid: 'container1' }),
                'dot-identifier': 'contentlet2',
                'dot-title': 'Contentlet 2',
                'dot-inode': 'inode2',
                'dot-type': 'type2'
            }
        })
    ];

    it('should return an array of contentlets bound from contentlet with data attribute dotContainer ', () => {
        const result = getDotCMSContentletsBound(containerRect, contentlets);

        expect(result).toEqual([
            {
                x: 0,
                y: 20,
                width: 30,
                height: 40,
                payload: JSON.stringify({
                    container: { uuid: 'container1' },
                    contentlet: {
                        identifier: 'contentlet1',
                        title: 'Contentlet 1',
                        inode: 'inode1',
                        contentType: 'type1',
                        canEdit: true
                    }
                })
            },
            {
                x: 0,
                y: 60,
                width: 70,
                height: 80,
                payload: JSON.stringify({
                    container: { uuid: 'container1' },
                    contentlet: {
                        identifier: 'contentlet2',
                        title: 'Contentlet 2',
                        inode: 'inode2',
                        contentType: 'type2',
                        canEdit: true
                    }
                })
            }
        ]);
    });

    it('should return an empty array if contentlets is empty', () => {
        const result = getDotCMSContentletsBound(containerRect, []);

        expect(result).toEqual([]);
    });

    it('should return an array of contentlets with correct properties when dotContainer is not present in dataset', () => {
        const contentletsWithMissingContainer: HTMLDivElement[] = [
            createContentlet({
                x: 10,
                y: 20,
                width: 30,
                height: 40,
                dataset: {
                    'dot-identifier': 'contentlet1',
                    'dot-title': 'Contentlet 1',
                    'dot-inode': 'inode1',
                    'dot-type': 'type1'
                }
            })
        ];

        const container = document.createElement('div');

        container.appendChild(contentletsWithMissingContainer[0]);
        container.setAttribute('data-dot-object', 'container');
        container.setAttribute('data-dot-accept-types', '[Blogs]');
        container.setAttribute('data-dot-identifier', '1');
        container.setAttribute('data-max-contentlets', '1');
        container.setAttribute('data-dot-uuid', '1');
        const result = getDotCMSContentletsBound(containerRect, contentletsWithMissingContainer);

        expect(result).toEqual([
            {
                x: 0,
                y: 20,
                width: 30,
                height: 40,
                payload: JSON.stringify({
                    container: {
                        acceptTypes: '[Blogs]',
                        identifier: '1',
                        maxContentlets: '1',
                        uuid: '1'
                    },
                    contentlet: {
                        identifier: 'contentlet1',
                        title: 'Contentlet 1',
                        inode: 'inode1',
                        contentType: 'type1',
                        canEdit: true
                    }
                })
            }
        ]);
    });
});

describe('scrollIsInBottom', () => {
    it('should return true when scroll position + viewport height equals document height', () => {
        Object.defineProperty(window, 'innerHeight', {
            writable: true,
            configurable: true,
            value: 500
        });
        Object.defineProperty(window, 'scrollY', {
            writable: true,
            configurable: true,
            value: 500
        });
        Object.defineProperty(document.documentElement, 'scrollHeight', {
            writable: true,
            configurable: true,
            value: 1000
        });

        expect(computeScrollIsInBottom()).toBe(true);
    });

    it('should return false when scroll position + viewport height is less than document height', () => {
        Object.defineProperty(window, 'innerHeight', {
            writable: true,
            configurable: true,
            value: 500
        });
        Object.defineProperty(window, 'scrollY', {
            writable: true,
            configurable: true,
            value: 400
        });
        Object.defineProperty(document.documentElement, 'scrollHeight', {
            writable: true,
            configurable: true,
            value: 1000
        });

        expect(computeScrollIsInBottom()).toBe(false);
    });
});

describe('combineClasses', () => {
    it('should combine valid classes', () => {
        expect(combineClasses(['class1', '', 'class2', 'class3'])).toBe('class1 class2 class3');
    });

    it('should return empty string for empty array', () => {
        expect(combineClasses([])).toBe('');
    });
});

describe('getColumnPositionClasses', () => {
    it('should return correct position classes for valid column config', () => {
        const column = { leftOffset: 1, width: 6 } as any;
        const result = getColumnPositionClasses(column);
        expect(result).toEqual({
            startClass: 'col-start-1',
            endClass: 'col-end-7'
        });
    });

    it('should handle edge cases', () => {
        const column = { leftOffset: 12, width: 1 } as any;
        const result = getColumnPositionClasses(column);
        expect(result).toEqual({
            startClass: 'col-start-12',
            endClass: 'col-end-13'
        });
    });
});

describe('getDotContentletAttributes', () => {
    it('should return correct attributes for a contentlet', () => {
        const contentlet = {
            identifier: 'test-id',
            baseType: 'test-base',
            title: 'Test Title',
            inode: 'test-inode',
            contentType: 'test-type',
            onNumberOfPages: '5'
        } as unknown as DotCMSBasicContentlet;
        const container = 'test-container';

        const result = getDotContentletAttributes(contentlet, container);

        expect(result).toEqual({
            'data-dot-identifier': 'test-id',
            'data-dot-basetype': 'test-base',
            'data-dot-title': 'Test Title',
            'data-dot-inode': 'test-inode',
            'data-dot-type': 'test-type',
            'data-dot-container': 'test-container',
            'data-dot-on-number-of-pages': '5',
            'data-dot-can-edit': 'true'
        });
    });

    it('should use widgetTitle if available', () => {
        const contentlet = {
            identifier: 'test-id',
            widgetTitle: 'Widget Title',
            title: 'Regular Title'
        };
        const result = getDotContentletAttributes(contentlet as any, 'container');
        expect(result['data-dot-title']).toBe('Widget Title');
    });

    it('should include data-dot-style-properties when styleProperties exist', () => {
        const styleProperties = {
            'font-size': 20,
            'font-family': 'Arial',
            alignment: 'center'
        };

        const contentlet = {
            identifier: 'test-id',
            baseType: 'test-base',
            title: 'Test Title',
            inode: 'test-inode',
            contentType: 'test-type',
            dotStyleProperties: styleProperties
        } as unknown as DotCMSBasicContentlet;

        const result = getDotContentletAttributes(contentlet, 'test-container');

        expect(result['data-dot-style-properties']).toBe(JSON.stringify(styleProperties));
    });

    it('should not include data-dot-style-properties when styleProperties do not exist', () => {
        const contentlet = {
            identifier: 'test-id',
            baseType: 'test-base',
            title: 'Test Title',
            inode: 'test-inode',
            contentType: 'test-type'
        } as unknown as DotCMSBasicContentlet;

        const result = getDotContentletAttributes(contentlet, 'test-container');

        expect(result['data-dot-style-properties']).toBeUndefined();
    });

    it('should not include data-dot-style-properties when styleProperties is null', () => {
        const contentlet = {
            identifier: 'test-id',
            baseType: 'test-base',
            title: 'Test Title',
            inode: 'test-inode',
            contentType: 'test-type',
            styleProperties: null
        } as unknown as DotCMSBasicContentlet;

        const result = getDotContentletAttributes(contentlet, 'test-container');

        expect(result['data-dot-style-properties']).toBeUndefined();
    });

    it('should stringify styleProperties correctly', () => {
        const styleProperties = {
            'font-size': 20,
            'font-family': 'Arial',
            'text-decoration': {
                underline: true,
                overline: false
            }
        };

        const contentlet = {
            identifier: 'test-id',
            contentType: 'test-type',
            dotStyleProperties: styleProperties
        } as unknown as DotCMSBasicContentlet;

        const result = getDotContentletAttributes(contentlet, 'test-container');

        const stylePropertiesAttr = result['data-dot-style-properties'];
        expect(stylePropertiesAttr).toBe(JSON.stringify(styleProperties));
        if (!stylePropertiesAttr) {
            throw new Error('stylePropertiesAttr should be defined');
        }
        expect(JSON.parse(stylePropertiesAttr)).toEqual(styleProperties);
    });
});

describe('getAnalyticsContentletAttributes', () => {
    it('should return only the minimal attributes Analytics needs', () => {
        const contentlet = {
            identifier: 'test-id',
            baseType: 'test-base',
            title: 'Test Title',
            inode: 'test-inode',
            contentType: 'test-type',
            onNumberOfPages: '5',
            dotStyleProperties: { 'font-size': 20 }
        } as unknown as DotCMSBasicContentlet;

        const result = getAnalyticsContentletAttributes(contentlet);

        expect(result).toEqual({
            'data-dot-identifier': 'test-id',
            'data-dot-inode': 'test-inode',
            'data-dot-title': 'Test Title',
            'data-dot-type': 'test-type',
            'data-dot-basetype': 'test-base'
        });
    });

    it('should not include editor-only attributes (container, on-number-of-pages, style-properties, object)', () => {
        const contentlet = {
            identifier: 'test-id',
            contentType: 'test-type',
            dotStyleProperties: { 'font-size': 20 }
        } as unknown as DotCMSBasicContentlet;

        const result = getAnalyticsContentletAttributes(contentlet) as Record<string, unknown>;

        expect(result['data-dot-container']).toBeUndefined();
        expect(result['data-dot-on-number-of-pages']).toBeUndefined();
        expect(result['data-dot-style-properties']).toBeUndefined();
        expect(result['data-dot-object']).toBeUndefined();
    });

    it('should use widgetTitle if available', () => {
        const contentlet = {
            identifier: 'test-id',
            widgetTitle: 'Widget Title',
            title: 'Regular Title'
        } as unknown as DotCMSBasicContentlet;

        const result = getAnalyticsContentletAttributes(contentlet);

        expect(result['data-dot-title']).toBe('Widget Title');
    });
});

describe('isDotAnalyticsActive', () => {
    afterEach(() => {
        delete (window as unknown as Record<string, unknown>)[ANALYTICS_ACTIVE_WINDOW_KEY];
    });

    it('should return false when the analytics flag is not set', () => {
        expect(isDotAnalyticsActive()).toBe(false);
    });

    it('should return true when the analytics flag is set to true', () => {
        (window as unknown as Record<string, unknown>)[ANALYTICS_ACTIVE_WINDOW_KEY] = true;
        expect(isDotAnalyticsActive()).toBe(true);
    });

    it('should return false when the analytics flag is set to a non-true value', () => {
        (window as unknown as Record<string, unknown>)[ANALYTICS_ACTIVE_WINDOW_KEY] = false;
        expect(isDotAnalyticsActive()).toBe(false);
    });
});

describe('getContainersData', () => {
    it('should return null if container not found', () => {
        const pageAsset = { containers: {} } as any;
        const columnContainer = { identifier: 'not-found', uuid: '123' } as any;
        const result = getContainersData(pageAsset, columnContainer);
        expect(result).toBeNull();
    });

    it('should return formatted container data', () => {
        const pageAsset = {
            containers: {
                'test-container': {
                    containerStructures: [{ contentTypeVar: 'type1' }, { contentTypeVar: 'type2' }],
                    container: {
                        maxContentlets: 5,
                        path: '/test/path'
                    }
                }
            }
        } as any;
        const columnContainer = {
            identifier: 'test-container',
            uuid: '123'
        } as any;

        const result = getContainersData(pageAsset, columnContainer);

        expect(result).toEqual({
            uuid: '123',
            acceptTypes: 'type1,type2',
            maxContentlets: 5,
            identifier: '/test/path'
        });
    });
});

describe('getContentletsInContainer', () => {
    const mockContentlets = [{ id: 1 }, { id: 2 }];

    it('should return contentlets using standard uuid format', () => {
        const pageAsset = {
            containers: {
                'test-container': {
                    contentlets: {
                        'uuid-123': mockContentlets
                    }
                }
            }
        } as any;
        const columnContainer = { identifier: 'test-container', uuid: '123' } as any;

        const result = getContentletsInContainer(pageAsset, columnContainer);
        expect(result).toEqual(mockContentlets);
    });

    it('should return contentlets using dotParser uuid format', () => {
        const pageAsset = {
            containers: {
                'test-container': {
                    contentlets: {
                        'uuid-dotParser_123': mockContentlets
                    }
                }
            }
        } as any;
        const columnContainer = { identifier: 'test-container', uuid: '123' } as any;

        const result = getContentletsInContainer(pageAsset, columnContainer);
        expect(result).toEqual(mockContentlets);
    });
});

describe('getDotContainerAttributes', () => {
    it('should return correct container attributes', () => {
        const containerData = {
            uuid: 'test-uuid',
            identifier: 'test-identifier',
            acceptTypes: 'type1,type2',
            maxContentlets: 5
        };

        const result = getDotContainerAttributes(containerData);

        expect(result).toEqual({
            'data-dot-object': 'container',
            'data-dot-accept-types': 'type1,type2',
            'data-dot-identifier': 'test-identifier',
            'data-max-contentlets': '5',
            'data-dot-uuid': 'test-uuid'
        });
    });
});

describe('findDotCMSElement', () => {
    const createElement = (tagName = 'div'): HTMLElement => {
        return document.createElement(tagName);
    };

    const setDataAttribute = (element: HTMLElement, key: string, value: string): void => {
        element.setAttribute(`data-${key}`, value);
    };

    it('should return null when element is null', () => {
        const result = findDotCMSElement(null);
        expect(result).toBeNull();
    });

    it('should return element when it has data-dot-object="contentlet"', () => {
        const element = createElement();
        setDataAttribute(element, 'dot-object', 'contentlet');

        const result = findDotCMSElement(element);
        expect(result).toBe(element);
    });

    it('should return element when it has data-dot-object="container" and contains empty content', () => {
        const container = createElement();
        const emptyContent = createElement();

        setDataAttribute(container, 'dot-object', 'container');
        setDataAttribute(emptyContent, 'dot-object', 'empty-content');

        container.appendChild(emptyContent);

        const result = findDotCMSElement(container);
        expect(result).toBe(container);
    });

    it('should return element when it has data-dot-object="container" and has no children', () => {
        const container = createElement();
        setDataAttribute(container, 'dot-object', 'container');

        const result = findDotCMSElement(container);
        expect(result).toBe(container);
    });

    it('should not return container when it has children but no empty content', () => {
        const container = createElement();
        const child = createElement();

        setDataAttribute(container, 'dot-object', 'container');
        container.appendChild(child);

        // Mock parentElement to avoid infinite recursion
        Object.defineProperty(container, 'parentElement', {
            value: null,
            writable: true
        });

        const result = findDotCMSElement(container);
        expect(result).toBeNull();
    });

    it('should return null when no element is found', () => {
        const parent = createElement();
        const child = createElement();

        // Neither element has the required data attributes
        parent.appendChild(child);

        Object.defineProperty(child, 'parentElement', {
            value: parent,
            writable: true
        });
        Object.defineProperty(parent, 'parentElement', {
            value: null,
            writable: true
        });

        const result = findDotCMSElement(child);
        expect(result).toBeNull();
    });

    it('should find contentlet in parent when child does not match', () => {
        const parent = createElement();
        const child = createElement();

        setDataAttribute(parent, 'dot-object', 'contentlet');
        parent.appendChild(child);

        Object.defineProperty(child, 'parentElement', {
            value: parent,
            writable: true
        });
        Object.defineProperty(parent, 'parentElement', {
            value: null,
            writable: true
        });

        const result = findDotCMSElement(child);
        expect(result).toBe(parent);
    });

    it('should find container with empty content in parent hierarchy', () => {
        const grandParent = createElement();
        const parent = createElement();
        const child = createElement();
        const emptyContent = createElement();

        setDataAttribute(grandParent, 'dot-object', 'container');
        setDataAttribute(emptyContent, 'dot-object', 'empty-content');

        grandParent.appendChild(emptyContent);
        grandParent.appendChild(parent);
        parent.appendChild(child);

        Object.defineProperty(child, 'parentElement', {
            value: parent,
            writable: true
        });
        Object.defineProperty(parent, 'parentElement', {
            value: grandParent,
            writable: true
        });
        Object.defineProperty(grandParent, 'parentElement', {
            value: null,
            writable: true
        });

        const result = findDotCMSElement(child);
        expect(result).toBe(grandParent);
    });

    it('should find empty container in parent hierarchy', () => {
        const grandParent = createElement();
        const parent = createElement();
        const child = createElement();

        setDataAttribute(grandParent, 'dot-object', 'container');
        // grandParent has no children initially

        // Add parent after setting up the container
        grandParent.appendChild(parent);
        parent.appendChild(child);

        Object.defineProperty(child, 'parentElement', {
            value: parent,
            writable: true
        });
        Object.defineProperty(parent, 'parentElement', {
            value: grandParent,
            writable: true
        });
        Object.defineProperty(grandParent, 'parentElement', {
            value: null,
            writable: true
        });

        // Since grandParent now has children, it won't match the empty container criteria
        // Let's test with an empty container instead
        const emptyContainer = createElement();
        setDataAttribute(emptyContainer, 'dot-object', 'container');

        Object.defineProperty(child, 'parentElement', {
            value: emptyContainer,
            writable: true
        });
        Object.defineProperty(emptyContainer, 'parentElement', {
            value: null,
            writable: true
        });

        const result = findDotCMSElement(child);
        expect(result).toBe(emptyContainer);
    });

    it('should handle complex DOM hierarchy with multiple levels', () => {
        const level4 = createElement(); // contentlet
        const level3 = createElement();
        const level2 = createElement();
        const level1 = createElement();
        const level0 = createElement(); // starting point

        setDataAttribute(level4, 'dot-object', 'contentlet');

        level4.appendChild(level3);
        level3.appendChild(level2);
        level2.appendChild(level1);
        level1.appendChild(level0);

        Object.defineProperty(level0, 'parentElement', { value: level1, writable: true });
        Object.defineProperty(level1, 'parentElement', { value: level2, writable: true });
        Object.defineProperty(level2, 'parentElement', { value: level3, writable: true });
        Object.defineProperty(level3, 'parentElement', { value: level4, writable: true });
        Object.defineProperty(level4, 'parentElement', { value: null, writable: true });

        const result = findDotCMSElement(level0);
        expect(result).toBe(level4);
    });
});

describe('readContentletDataset', () => {
    const createContentletElement = (dataset: Record<string, string> = {}): HTMLElement => {
        const element = document.createElement('div');
        Object.entries(dataset).forEach(([key, value]) => {
            element.dataset[key] = value;
        });

        return element;
    };

    describe('canEdit', () => {
        // The gate must FAIL OPEN. Headless and SDK-rendered pages never emit
        // `data-dot-can-edit`, so anything other than the literal "false" has
        // to resolve to "allowed" — inverting this disables every edit
        // affordance on every headless page.
        it('should be false only when the attribute is exactly "false"', () => {
            const element = createContentletElement({ dotCanEdit: 'false' });

            expect(readContentletDataset(element).canEdit).toBe(false);
        });

        it('should be true when the attribute is "true"', () => {
            const element = createContentletElement({ dotCanEdit: 'true' });

            expect(readContentletDataset(element).canEdit).toBe(true);
        });

        it('should be true when the attribute is absent', () => {
            const element = createContentletElement();

            expect(readContentletDataset(element).canEdit).toBe(true);
        });

        it('should be true when the attribute is an empty string', () => {
            const element = createContentletElement({ dotCanEdit: '' });

            expect(readContentletDataset(element).canEdit).toBe(true);
        });

        it('should be true when the attribute is malformed', () => {
            const element = createContentletElement({ dotCanEdit: 'nope' });

            expect(readContentletDataset(element).canEdit).toBe(true);
        });

        it('should be true when the element has no dataset at all', () => {
            const element = { dataset: undefined } as unknown as HTMLElement;

            expect(readContentletDataset(element).canEdit).toBe(true);
        });
    });

    describe('existing fields', () => {
        // Regression guard: this reader feeds every contentlet interaction in
        // the editor (hover, selection, drag), so adding canEdit must not
        // disturb anything already on the payload.
        it('should keep mapping every previously supported attribute', () => {
            const element = createContentletElement({
                dotIdentifier: 'identifier-123',
                dotTitle: 'Test Contentlet',
                dotInode: 'inode-123',
                dotType: 'test-content-type',
                dotBasetype: 'CONTENT',
                dotWidgetTitle: 'Widget Title',
                dotOnNumberOfPages: '3',
                dotCanEdit: 'false'
            });

            expect(readContentletDataset(element)).toEqual({
                identifier: 'identifier-123',
                title: 'Test Contentlet',
                inode: 'inode-123',
                contentType: 'test-content-type',
                baseType: 'CONTENT',
                widgetTitle: 'Widget Title',
                onNumberOfPages: '3',
                canEdit: false
            });
        });

        it('should still parse dotStyleProperties when present', () => {
            const element = createContentletElement({
                dotIdentifier: 'identifier-123',
                dotStyleProperties: JSON.stringify({ alignment: 'center' })
            });

            const result = readContentletDataset(element);

            expect(result.dotStyleProperties).toEqual({ alignment: 'center' });
            expect(result.canEdit).toBe(true);
        });
    });
});

describe('getDotCMSContentletsBound — edit permission (#37376)', () => {
    // The bounds payload re-anchors the current selection whenever the iframe
    // layout changes (opening or switching the right-hand panel resizes it).
    // If it omits canEdit, the anchor overwrites the selection with a payload
    // that has no permission and every gate silently reopens.
    const containerRect = {
        x: 0,
        y: 0,
        width: 100,
        height: 100,
        top: 0,
        right: 100,
        bottom: 100,
        left: 0
    } as DOMRect;

    const createContentlet = (dataset: Record<string, string>): HTMLDivElement => {
        const contentlet = document.createElement('div');
        contentlet.getBoundingClientRect = vi.fn(() => ({
            x: 0,
            y: 0,
            width: 10,
            height: 10
        })) as unknown as () => DOMRect;
        Object.keys(dataset).forEach((key) => contentlet.setAttribute(`data-${key}`, dataset[key]));

        return contentlet;
    };

    const boundPermissionFor = (canEdit?: string): boolean => {
        const dataset: Record<string, string> = {
            'dot-container': JSON.stringify({ uuid: 'container1' }),
            'dot-identifier': 'contentlet1',
            'dot-title': 'Contentlet 1',
            'dot-inode': 'inode1',
            'dot-type': 'type1'
        };
        if (canEdit !== undefined) {
            dataset['dot-can-edit'] = canEdit;
        }

        const [bound] = getDotCMSContentletsBound(containerRect, [createContentlet(dataset)]);

        return JSON.parse(bound.payload).contentlet.canEdit;
    };

    it('should carry canEdit: false for a contentlet the user cannot edit', () => {
        expect(boundPermissionFor('false')).toBe(false);
    });

    it('should carry canEdit: true when the user can edit', () => {
        expect(boundPermissionFor('true')).toBe(true);
    });

    it('should carry canEdit: true when the attribute is absent', () => {
        expect(boundPermissionFor(undefined)).toBe(true);
    });
});

describe('getDotContentletAttributes — headless edit permission (#37376)', () => {
    // Headless pages build their own contentlet wrappers from the Page API
    // response instead of the Velocity renderer, so this is where the
    // permission has to be stamped for the editor gates to see it there.
    it('should emit data-dot-can-edit="false" when the contentlet cannot be edited', () => {
        const contentlet = {
            identifier: 'id-1',
            canEdit: false
        } as unknown as DotCMSBasicContentlet;

        expect(getDotContentletAttributes(contentlet, 'container-1')['data-dot-can-edit']).toBe(
            'false'
        );
    });

    it('should emit data-dot-can-edit="true" when the contentlet can be edited', () => {
        const contentlet = {
            identifier: 'id-1',
            canEdit: true
        } as unknown as DotCMSBasicContentlet;

        expect(getDotContentletAttributes(contentlet, 'container-1')['data-dot-can-edit']).toBe(
            'true'
        );
    });

    it('should emit data-dot-can-edit="true" when the API did not supply the permission', () => {
        // An older dotCMS release does not return canEdit. Fail open, so the
        // editor behaves exactly as it does today rather than locking up.
        const contentlet = { identifier: 'id-1' } as unknown as DotCMSBasicContentlet;

        expect(getDotContentletAttributes(contentlet, 'container-1')['data-dot-can-edit']).toBe(
            'true'
        );
    });
});

describe('findDotCMSVTLData', () => {
    const contentletWith = (files: string) => {
        const contentlet = document.createElement('div');
        contentlet.innerHTML = files;

        return contentlet;
    };

    const file = (inode: string, name: string, more = '') =>
        `<div data-dot-object="vtl-file" data-dot-inode="${inode}" data-dot-url="${name}" ${more}></div>`;

    it('should list a file that is used many times once', () => {
        const contentlet = contentletWith(
            file('1', 'card.vtl') + file('2', 'item.vtl') + file('2', 'item.vtl')
        );

        expect(findDotCMSVTLData(contentlet)?.map(({ name }) => name)).toEqual([
            'card.vtl',
            'item.vtl'
        ]);
    });

    it('should tell files with the same name apart by their folder', () => {
        const contentlet = contentletWith(
            file('1', 'item.vtl', 'data-dot-path="/lifts/"') +
                file('2', 'item.vtl', 'data-dot-path="/runs/"')
        );

        expect(findDotCMSVTLData(contentlet)?.map(({ folder }) => folder)).toEqual([
            '/lifts/',
            '/runs/'
        ]);
    });

    it('should say which files the user cannot edit', () => {
        const contentlet = contentletWith(
            file('1', 'a.vtl', 'data-dot-can-edit="false"') +
                file('2', 'b.vtl', 'data-dot-can-edit="true"') +
                file('3', 'c.vtl')
        );

        expect(findDotCMSVTLData(contentlet)?.map(({ canEdit }) => canEdit)).toEqual([
            false,
            true,
            true
        ]);
    });

    // Content too small to point at is selected from its place, without a hover to send them
    it('should be sent along with the place of the content', () => {
        const [{ payload }] = getDotCMSContentletsBound({ y: 0 } as DOMRect, [
            contentletWith(file('1', 'line.vtl')) as HTMLDivElement
        ]);

        expect(JSON.parse(payload).vtlFiles).toEqual([
            expect.objectContaining({ inode: '1', name: 'line.vtl' })
        ]);
    });

    it('should return null without files', () => {
        expect(findDotCMSVTLData(contentletWith('<p></p>'))).toBeNull();
    });
});

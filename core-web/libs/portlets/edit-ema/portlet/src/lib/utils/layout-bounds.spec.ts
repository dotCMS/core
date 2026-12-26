import { DotPageAssetLayoutColumn, DotPageAssetLayoutRow } from '@dotcms/types';
import { DotCMSContainerBound } from '@dotcms/types/internal';

import { boundsFromContainers, boundsFromDocument, containerNames } from './layout-bounds';

const column = (...containers: string[]) =>
    ({
        preview: false,
        leftOffset: 1,
        left: 0,
        width: 6,
        widthPercent: 50,
        containers: containers.map((identifier) => ({ identifier, uuid: '1', historyUUIDs: [] }))
    }) satisfies DotPageAssetLayoutColumn;

const row = (...columns: DotPageAssetLayoutColumn[]) =>
    ({ identifier: 1, columns }) as DotPageAssetLayoutRow;

const bound = (identifier: string, x: number, y: number, width: number, height: number) =>
    ({
        x,
        y,
        width,
        height,
        contentlets: [],
        payload: JSON.stringify({ container: { identifier, uuid: '1' } })
    }) as DotCMSContainerBound;

describe('boundsFromContainers (pages rendered by another application)', () => {
    it('should place a column around its containers and a row around its columns', () => {
        const [result] = boundsFromContainers(
            [row(column('a', 'b'), column('c'))],
            [bound('a', 0, 0, 100, 50), bound('b', 0, 60, 100, 40), bound('c', 110, 0, 90, 30)]
        );

        expect(result?.columns).toEqual([
            { x: 0, y: 0, width: 100, height: 100 },
            { x: 110, y: 0, width: 90, height: 100 }
        ]);
        expect(result?.bounds).toEqual({ x: 0, y: 0, width: 200, height: 100 });
    });

    it('should leave out a column without containers instead of guessing its place', () => {
        const [result] = boundsFromContainers(
            [row(column('a'), column())],
            [bound('a', 0, 0, 100, 50)]
        );

        expect(result?.columns).toEqual([{ x: 0, y: 0, width: 100, height: 50 }, null]);
    });

    it('should leave out a row the page reports nothing about', () => {
        expect(boundsFromContainers([row(column('a'))], [])).toEqual([null]);
    });

    it('should tell two instances of the same container apart', () => {
        const second = row(column('a'));
        second.columns[0].containers[0].uuid = '2';
        const secondBound = {
            ...bound('a', 0, 80, 100, 20),
            payload: JSON.stringify({ container: { identifier: 'a', uuid: '2' } })
        };

        const result = boundsFromContainers(
            [row(column('a')), second],
            [bound('a', 0, 0, 100, 50), secondBound]
        );

        expect(result.map((r) => r?.bounds.y)).toEqual([0, 80]);
    });

    it('should show nothing when the page lays its containers out in another order', () => {
        const result = boundsFromContainers(
            [row(column('a')), row(column('b'))],
            [bound('a', 0, 100, 100, 50), bound('b', 0, 0, 100, 50)]
        );

        expect(result).toEqual([null, null]);
    });
});

describe('boundsFromDocument (traditional pages)', () => {
    const container = (id: string) =>
        `<div data-dot-object="container" data-dot-identifier="${id}" data-dot-uuid="1"></div>`;

    /** jsdom has no layout, so each element takes its box from a `box` attribute: x,y,width,height. */
    const page = (html: string) => {
        const doc = document.implementation.createHTMLDocument();
        doc.body.innerHTML = html;
        doc.querySelectorAll('*').forEach((element) => {
            const [x, y, width, height] = (element.getAttribute('box') ?? '0,0,0,0')
                .split(',')
                .map(Number);
            element.getBoundingClientRect = () => ({ x, y, width, height }) as DOMRect;
        });

        return doc;
    };

    it('should follow the elements of the theme, including a column without containers', () => {
        const doc = page(
            `<div box="0,0,300,80"><div box="0,0,200,80">${container('a')}</div><div box="200,0,100,80"></div></div>`
        );

        const [result] = boundsFromDocument(doc, [row(column('a'), column())]);

        expect(result?.bounds).toEqual({ x: 0, y: 0, width: 300, height: 80 });
        expect(result?.columns).toEqual([
            { x: 0, y: 0, width: 200, height: 80 },
            { x: 200, y: 0, width: 100, height: 80 }
        ]);
    });

    it('should use the containers when the theme puts other elements between the columns', () => {
        const at = (id: string, box: string) => container(id).replace('<div', `<div box="${box}"`);
        const doc = page(
            `<div box="0,0,300,80"><div>${at('a', '0,0,140,80')}</div><hr><div>${at('b', '160,0,140,60')}</div></div>`
        );

        const [result] = boundsFromDocument(doc, [row(column('a'), column('b'))]);

        expect(result?.columns).toEqual([
            { x: 0, y: 0, width: 140, height: 80 },
            { x: 160, y: 0, width: 140, height: 80 }
        ]);
    });

    it('should not change the page', () => {
        const doc = page(`<div><div>${container('a')}</div></div>`);
        const before = doc.documentElement.outerHTML;

        boundsFromDocument(doc, [row(column('a'))]);

        expect(doc.documentElement.outerHTML).toBe(before);
    });
});

describe('containerNames', () => {
    it('should give one name to a container called by its identifier or its path', () => {
        const nameOf = containerNames({
            '//site.com/application/containers/default/': {
                container: { identifier: 'abc', path: '//site.com/application/containers/default/' }
            }
        } as unknown as Parameters<typeof containerNames>[0]);

        expect(nameOf('abc')).toBe('abc');
        expect(nameOf('//site.com/application/containers/default/')).toBe('abc');
        expect(nameOf('/application/containers/default/')).toBe('abc');
        expect(nameOf('other')).toBe('other');
    });
});

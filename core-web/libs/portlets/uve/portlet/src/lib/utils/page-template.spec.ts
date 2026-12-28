import { DotLayout } from '@dotcms/dotcms-models';
import { DotCMSPageAssetContainers } from '@dotcms/types';

import { contentWithoutPlace } from './page-template';

const layoutWith = (containers: { identifier: string; uuid: string }[], sidebar = containers) =>
    ({
        body: { rows: [{ columns: [{ containers }] }] },
        sidebar: { containers: sidebar }
    }) as unknown as DotLayout;

const container = (
    contentlets: Record<string, string[]>,
    data: { identifier: string; path?: string }
) => ({
    container: data,
    contentlets: Object.fromEntries(
        Object.entries(contentlets).map(([uuid, titles]) => [
            uuid,
            titles.map((title) => ({ title }))
        ])
    )
});

const CONTAINERS = {
    one: container({ 'uuid-1': ['Banner'], 'uuid-2': ['News', 'Map'] }, { identifier: 'one' }),
    '//site.com/application/containers/two/': container(
        { 'uuid-1': ['Form'] },
        { identifier: 'two', path: '/application/containers/two/' }
    )
} as unknown as DotCMSPageAssetContainers;

describe('contentWithoutPlace', () => {
    it('should name the content whose container or number the template does not have', () => {
        expect(
            contentWithoutPlace(CONTAINERS, layoutWith([{ identifier: 'one', uuid: '1' }]))
        ).toEqual(['News', 'Map', 'Form']);
    });

    it.each(['two', '/application/containers/two/', '//site.com/application/containers/two/'])(
        'should find a file container the template names as %s',
        (identifier) => {
            const layout = layoutWith([
                { identifier: 'one', uuid: '1' },
                { identifier: 'one', uuid: '2' },
                { identifier, uuid: '1' }
            ]);

            expect(contentWithoutPlace(CONTAINERS, layout)).toEqual([]);
        }
    );

    it('should count the containers of the sidebar', () => {
        const layout = layoutWith(
            [{ identifier: 'one', uuid: '1' }],
            [
                { identifier: 'one', uuid: '2' },
                { identifier: 'two', uuid: '1' }
            ]
        );

        expect(contentWithoutPlace(CONTAINERS, layout)).toEqual([]);
    });

    it('should not know for a template made in code, which has no layout', () => {
        expect(contentWithoutPlace(CONTAINERS, null)).toBeNull();
    });
});

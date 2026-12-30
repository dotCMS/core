import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { Listbox } from 'primeng/listbox';
import { Popover } from 'primeng/popover';

import { DotContainersService, DotMessageService } from '@dotcms/data-access';
import { CONTAINER_SOURCE, DotContainer } from '@dotcms/dotcms-models';

import { DotUveContainerSelectComponent } from './dot-uve-container-select.component';

import { UVEStore } from '../../../store/dot-uve.store';

const container = (identifier: string, title: string, hostName: string) =>
    ({ identifier, title, hostName, source: CONTAINER_SOURCE.DB }) as DotContainer;

const CONTAINERS = [
    container('1', 'Banner', 'a.com'),
    container('2', 'Wide', 'site.com'),
    container('3', 'Default', 'site.com')
];

describe('DotUveContainerSelectComponent', () => {
    let spectator: Spectator<DotUveContainerSelectComponent>;
    let chosen: string[];

    const getFiltered = vi.fn();

    const createComponent = createComponentFactory({
        component: DotUveContainerSelectComponent,
        providers: [
            mockProvider(DotContainersService, { getFiltered }),
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) }),
            {
                provide: UVEStore,
                useValue: { pageAsset: signal({ site: { hostname: 'site.com' } }) }
            }
        ]
    });

    const opener = () => spectator.query(byTestId('container-select-open')) as HTMLButtonElement;
    const open = () => {
        spectator.click(opener());
        vi.advanceTimersByTime(50);
        spectator.triggerEventHandler(Popover, 'onShow', undefined as never);
        spectator.detectChanges();
    };
    const listed = () =>
        spectator.component['$sites']()?.map(({ name, containers }) => [
            name,
            ...containers.map(({ title }) => title)
        ]);
    const choose = (value: Partial<DotContainer>) =>
        spectator.triggerEventHandler(Listbox, 'onChange', { value } as never);

    beforeEach(() => {
        vi.useFakeTimers();
        vi.clearAllMocks();
        getFiltered.mockReturnValue(of(CONTAINERS));
        chosen = [];
        spectator = createComponent();
        spectator.output('containerChosen').subscribe((name) => chosen.push(name as string));
    });

    afterEach(() => vi.useRealTimers());

    it('should get the containers only when it opens', () => {
        expect(getFiltered).not.toHaveBeenCalled();

        open();

        expect(getFiltered).toHaveBeenCalledWith('', 100, true);
    });

    it('should keep its name when there is no room for the text', () => {
        expect(opener()).toHaveText('uve.layout.container.add');

        spectator.setInput('iconOnly', true);

        expect(opener()).not.toHaveText('uve.layout.container.add');
        expect(opener()).toHaveAttribute('aria-label', 'uve.layout.container.add');
    });

    it('should give the focus to the search, so that the user can type at once', () => {
        open();
        TestBed.tick();

        expect(document.activeElement?.getAttribute('role')).toBe('searchbox');
    });

    it('should list them by site, with the site of the page first', () => {
        open();

        expect(listed()).toEqual([
            ['site.com', 'Default', 'Wide'],
            ['a.com', 'Banner']
        ]);
    });

    it('should give the containers that every site has a readable name', () => {
        getFiltered.mockReturnValue(of([container('5', 'System', 'SYSTEM_HOST')]));
        open();

        expect(listed()).toEqual([['uve.layout.container.system.host', 'System']]);
    });

    it('should search the server once the user stops typing, and keep what it had', () => {
        open();
        getFiltered.mockClear();
        getFiltered.mockReturnValue(of([container('4', 'News & more', 'a.com'), CONTAINERS[0]]));

        spectator.triggerEventHandler(Listbox, 'onFilter', { filter: 'new' } as never);
        spectator.triggerEventHandler(Listbox, 'onFilter', { filter: 'news &' } as never);
        expect(getFiltered).not.toHaveBeenCalled();
        vi.advanceTimersByTime(300);

        expect(getFiltered).toHaveBeenCalledExactlyOnceWith('news%20%26', 100, true);
        expect(listed()?.[1]).toEqual(['a.com', 'Banner', 'News & more']);
    });

    it('should search again after a search that failed', () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        getFiltered.mockReturnValue(throwError(() => new Error('down')));
        open();
        expect(listed()).toEqual([]);

        getFiltered.mockReturnValue(of(CONTAINERS));
        spectator.component['search']('');

        expect(listed()).toHaveLength(2);
    });

    it('should name a container made in the editor by its identifier, and give the focus back', () => {
        open();
        choose(CONTAINERS[0]);

        expect(chosen).toEqual(['1']);
        expect(document.activeElement).toBe(opener());
    });

    it('should name a container made of files by its path, as layouts do', () => {
        const path = '//site/application/containers/default/';
        open();
        choose({ identifier: 'abc', source: CONTAINER_SOURCE.FILE, path });

        expect(chosen).toEqual([path]);
    });
});

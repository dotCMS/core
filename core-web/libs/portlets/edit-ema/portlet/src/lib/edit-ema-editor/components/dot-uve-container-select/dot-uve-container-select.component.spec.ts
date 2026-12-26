import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { Select } from 'primeng/select';

import { DotContainersService, DotMessageService } from '@dotcms/data-access';
import { CONTAINER_SOURCE, DotContainer } from '@dotcms/dotcms-models';

import { DotUveContainerSelectComponent } from './dot-uve-container-select.component';

const container = (values: Partial<DotContainer>) => values as DotContainer;

describe('DotUveContainerSelectComponent', () => {
    let spectator: Spectator<DotUveContainerSelectComponent>;
    let chosen: string[];

    const createComponent = createComponentFactory({
        component: DotUveContainerSelectComponent,
        providers: [
            mockProvider(DotContainersService, { getFiltered: vi.fn(() => of([])) }),
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    const choose = (value: DotContainer) =>
        spectator.triggerEventHandler(Select, 'onChange', { value, originalEvent: new Event('') });

    beforeEach(() => {
        chosen = [];
        spectator = createComponent();
        spectator.output('containerChosen').subscribe((name) => chosen.push(name as string));
    });

    it('should name a container made in the editor by its identifier', () => {
        choose(container({ identifier: 'abc', source: CONTAINER_SOURCE.DB, path: '' }));

        expect(chosen).toEqual(['abc']);
    });

    it('should name a container made of files by its path, as layouts do', () => {
        const path = '//site/application/containers/default/';
        choose(container({ identifier: 'abc', source: CONTAINER_SOURCE.FILE, path }));

        expect(chosen).toEqual([path]);
    });
});

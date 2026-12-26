import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';

import { DotUveLayoutItemDialogComponent } from './dot-uve-layout-item-dialog.component';

import { UVEStore } from '../../../store/dot-uve.store';
import { DotUveContainerSelectComponent } from '../dot-uve-container-select/dot-uve-container-select.component';

const CONTAINER = { identifier: 'main', uuid: '1', historyUUIDs: ['1'] };

/** A row with one column that takes the left half, and room beside it. */
const ROWS = [
    {
        identifier: 1,
        styleClass: 'wide',
        columns: [
            {
                leftOffset: 1,
                left: 0,
                width: 6,
                widthPercent: 50,
                preview: false,
                styleClass: 'a b',
                containers: [CONTAINER]
            }
        ]
    }
] as unknown as DotPageAssetLayoutRow[];

describe('DotUveLayoutItemDialogComponent', () => {
    let spectator: Spectator<DotUveLayoutItemDialogComponent>;

    const store = {
        pageAsset: signal({
            layout: { body: { rows: ROWS } },
            containers: { main: { container: { title: 'Main' } } }
        }),
        layoutChange: vi.fn(),
        layoutRemove: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutItemDialogComponent,
        overrideComponents: [
            [
                DotUveLayoutItemDialogComponent,
                {
                    remove: { imports: [DotUveContainerSelectComponent] },
                    add: { imports: [MockComponent(DotUveContainerSelectComponent)] }
                }
            ]
        ],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: UVEStore, useValue: store },
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    const open = (target: { row: number; column?: number }) => {
        spectator = createComponent({ props: { target } as object });
        spectator.detectChanges();
    };
    const find = (selector: string) =>
        document.querySelector(selector) as HTMLInputElement & HTMLButtonElement;
    const apply = () => {
        find('[data-testid="layout-item-form"]').dispatchEvent(
            new Event('submit', { cancelable: true })
        );
    };
    const setWidth = (value: number) => {
        spectator.component['$values'].update((values) => ({ ...values, width: value }));
    };

    beforeEach(() => vi.clearAllMocks());

    it('should offer only style classes for a row', () => {
        open({ row: 0 });

        expect(find('#layout-item-classes')).not.toBeNull();
        expect(find('#layout-item-width')).toBeNull();
        expect(spectator.component['$values']().classes).toEqual(['wide']);
    });

    it('should show a column as it is', () => {
        open({ row: 0, column: 0 });

        expect(find('#layout-item-width').value).toBe('6');
        expect(find('#layout-item-space').value).toBe('0');
        expect(find('[data-testid="layout-item-container"]').textContent).toContain('Main');
    });

    it('should save what changed, and close', () => {
        open({ row: 0, column: 0 });
        setWidth(8);
        apply();

        const [[rows]] = store.layoutChange.mock.calls;
        expect(store.layoutChange).toHaveBeenCalledOnce();
        expect(rows[0].columns[0]).toMatchObject({
            width: 8,
            styleClass: 'a b',
            containers: [CONTAINER]
        });
        expect(spectator.component.$target()).toBeNull();
    });

    it('should not save a width that does not fit in the row', () => {
        open({ row: 0, column: 0 });
        setWidth(20);
        apply();

        expect(store.layoutChange).not.toHaveBeenCalled();
    });

    it('should not save when nothing changed', () => {
        open({ row: 0, column: 0 });
        apply();

        expect(store.layoutChange).not.toHaveBeenCalled();
        expect(spectator.component.$target()).toBeNull();
    });

    it('should add a container', () => {
        open({ row: 0, column: 0 });
        spectator.triggerEventHandler(DotUveContainerSelectComponent, 'containerChosen', 'extra');

        const [[rows]] = store.layoutChange.mock.calls;
        expect(rows[0].columns[0].containers).toEqual([
            CONTAINER,
            { identifier: 'extra', uuid: '-1', historyUUIDs: [] }
        ]);
    });

    it('should say which container a removal takes out', () => {
        open({ row: 0, column: 0 });
        spectator.click(find('[data-testid="layout-item-remove-container"] button'));

        const [[rows, removed]] = store.layoutRemove.mock.calls;
        expect(rows[0].columns[0].containers).toEqual([]);
        expect(removed).toEqual([CONTAINER]);
    });

    it('should offer a class the user types, before the ones the site suggests', () => {
        open({ row: 0 });
        spectator.component['suggest']({ query: 'mine', originalEvent: new Event('input') });

        expect(spectator.component['$suggestions']()).toEqual(['mine']);
        expect(spectator.query(byTestId('layout-item-width'))).toBeNull();
    });
});

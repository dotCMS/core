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

import { AutoComplete } from 'primeng/autocomplete';
import { Select } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { DotPageAssetLayoutRow } from '@dotcms/types';

import { DotUveLayoutPropertiesComponent } from './dot-uve-layout-properties.component';

import { UVEStore } from '../../../store/dot-uve.store';
import { LayoutTarget } from '../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../dot-uve-container-select/dot-uve-container-select.component';

const CONTAINER = { identifier: 'main', uuid: '1', historyUUIDs: ['1'] };

/** A row with one column that takes the left half, and room beside it. */
const ROWS = [
    {
        identifier: 1,
        styleClass: 'wide',
        metadata: { name: 'Hero' },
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

describe('DotUveLayoutPropertiesComponent', () => {
    let spectator: Spectator<DotUveLayoutPropertiesComponent>;

    const page = (rows = ROWS) => ({
        page: { identifier: 'page' },
        layout: { body: { rows } },
        containers: { main: { container: { title: 'Main' } } }
    });
    const store = {
        pageAsset: signal(page()),
        $layoutItem: signal<LayoutTarget | null>(null),
        layoutSaveStatus: signal('idle'),
        $layoutIsBusy: (): boolean => store.layoutSaveStatus() === 'saving',
        layoutUndone: signal(0),
        layoutChange: vi.fn(),
        layoutEdit: vi.fn(),
        layoutRemove: vi.fn(),
        layoutSelect: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutPropertiesComponent,
        overrideComponents: [
            [
                DotUveLayoutPropertiesComponent,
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
            mockProvider(DotMessageService, {
                get: vi.fn((key: string, ...args: string[]) => [key, ...args].join(' '))
            })
        ]
    });

    const open = (target: LayoutTarget) => {
        store.$layoutItem.set(target);
        spectator = createComponent();
        spectator.detectChanges();
    };
    const field = (name: string) =>
        spectator.query(`#layout-properties-${name}`) as HTMLInputElement;
    /** What the first row is after the last change. */
    const edited = () => {
        const edit = store.layoutEdit.mock.lastCall?.[0] as (
            rows: DotPageAssetLayoutRow[]
        ) => DotPageAssetLayoutRow[];

        return edit(ROWS)[0];
    };
    const type = (name: string, value: string) => {
        spectator.typeInElement(value, field(name));
    };
    const step = (name: 'width' | 'space', value: number) => {
        spectator.component['$values'].update((values) => ({ ...values, [name]: value }));
        spectator.triggerEventHandler(`[data-testid="layout-properties-${name}"]`, 'onInput', {
            value
        });
    };

    beforeEach(() => {
        vi.useFakeTimers();
        vi.clearAllMocks();
        store.pageAsset.set(page());
        store.layoutUndone.set(0);
    });

    afterEach(() => vi.useRealTimers());

    /** The groups of the form, in their order. */
    const groups = () =>
        spectator
            .queryAll('[data-testid^="layout-properties-group-"]')
            .map((group) => group.getAttribute('data-testid')?.split('-').at(-1));

    it('should group what a row and a column have by what it changes', () => {
        open({ row: 0 });
        expect(groups()).toEqual(['columns', 'position', 'styles']);

        store.$layoutItem.set({ row: 0, column: 0 });
        spectator.detectChanges();
        expect(groups()).toEqual(['containers', 'size', 'position', 'styles']);
    });

    it('should add to a group from its header, without the button in the name of the group', () => {
        const group = (name: string) => byTestId(`layout-properties-group-${name}`);
        const inHeader = (name: string, button: string) =>
            spectator.query(group(name))?.querySelector(`legend [data-testid="${button}"]`);
        const nameOf = (name: string) =>
            spectator.query(group(name))?.querySelector('fieldset')?.getAttribute('aria-label');

        open({ row: 0 });
        expect(
            inHeader('columns', 'layout-properties-add-column')
                ?.querySelector('button')
                ?.getAttribute('aria-label')
        ).toBe('uve.layout.column.add');
        expect(nameOf('columns')).toBe('uve.layout.settings.columns');

        store.$layoutItem.set({ row: 0, column: 0 });
        spectator.detectChanges();
        expect(inHeader('containers', 'layout-properties-add-container')).toBeTruthy();
        expect(nameOf('containers')).toBe('uve.layout.settings.containers');
    });

    describe('the title', () => {
        const title = () => spectator.query(byTestId('layout-properties-current'));
        const rowLink = () => spectator.query('[data-testid="layout-properties-to-row"] button');

        it('should say which row is selected', () => {
            open({ row: 0 });

            expect(title()).toHaveExactTrimmedText('uve.layout.row 1');
            expect(rowLink()).toBeNull();
        });

        it('should go from a column to its row, with the focus', () => {
            store.layoutSelect.mockImplementationOnce((target) => store.$layoutItem.set(target));
            open({ row: 0, column: 0 });
            expect(title()).toHaveExactTrimmedText('uve.layout.column 1');
            expect(rowLink()).toHaveExactTrimmedText('uve.layout.row 1');

            spectator.click(rowLink() as Element);

            expect(store.layoutSelect).toHaveBeenCalledExactlyOnceWith({ row: 0 });
            expect(title()).toHaveExactTrimmedText('uve.layout.row 1');
            expect(document.activeElement).toBe(title());
        });

        it('should not repeat itself in the name', () => {
            open({ row: 0, column: 0 });

            expect(field('name').value).toBe('');
            expect(field('name').placeholder).toBe('optional');
        });
    });

    it('should offer no width for a row', () => {
        open({ row: 0 });

        expect(field('name').value).toBe('Hero');
        expect(field('classes')).not.toBeNull();
        expect(field('width')).toBeNull();
        expect(spectator.component['$values']().classes).toEqual(['wide']);
    });

    it('should show a column as it is', () => {
        open({ row: 0, column: 0 });

        expect(field('width').value).toBe('6 uve.layout.settings.unit 12');
        expect(field('space').value).toBe('0 uve.layout.settings.unit 12');
        expect(spectator.query(byTestId('layout-properties-container'))).toHaveText('Main');
    });

    it('should follow the selection', () => {
        open({ row: 0, column: 0 });
        store.$layoutItem.set({ row: 0 });
        spectator.detectChanges();

        expect(field('width')).toBeNull();
        expect(field('name').value).toBe('Hero');
    });

    it('should save a name when the user leaves the field, and keep the rest', () => {
        open({ row: 0 });
        type('name', 'Banner');
        expect(store.layoutEdit).not.toHaveBeenCalled();

        spectator.blur(field('name'));

        expect(store.layoutEdit).toHaveBeenCalledOnce();
        expect(edited()).toMatchObject({ styleClass: 'wide', metadata: { name: 'Banner' } });
    });

    it('should save a name on the row it was typed for when the user selects another part', () => {
        open({ row: 0 });
        type('name', 'Banner');
        store.$layoutItem.set({ row: 0, column: 0 });
        spectator.detectChanges();

        expect(store.layoutEdit).toHaveBeenCalledOnce();
        expect(edited().metadata).toEqual({ name: 'Banner' });
        expect(field('name').value).toBe('');
    });

    it('should change nothing when the user types what was there', () => {
        open({ row: 0 });
        type('name', 'Hero');
        spectator.blur(field('name'));

        expect(store.layoutEdit.mock.lastCall?.[0](ROWS)).toBe(ROWS);
    });

    it('should not change the next page with a width typed right before leaving', () => {
        open({ row: 0, column: 0 });
        step('width', 7);

        store.pageAsset.set({ ...page(), page: { identifier: 'next' } });
        store.$layoutItem.set(null);
        spectator.detectChanges();
        vi.advanceTimersByTime(1000);

        expect(store.layoutEdit).not.toHaveBeenCalled();
    });

    it('should save the steps of a width once', () => {
        open({ row: 0, column: 0 });
        step('width', 7);
        vi.advanceTimersByTime(300);
        step('width', 8);
        vi.advanceTimersByTime(300);
        expect(store.layoutEdit).not.toHaveBeenCalled();

        vi.advanceTimersByTime(300);

        expect(store.layoutEdit).toHaveBeenCalledOnce();
        expect(edited().columns[0]).toMatchObject({
            width: 8,
            styleClass: 'a b',
            containers: [CONTAINER]
        });
    });

    it('should save a width on the column it was typed for when the user selects another part', () => {
        open({ row: 0, column: 0 });
        step('width', 8);
        store.$layoutItem.set({ row: 0 });
        spectator.detectChanges();
        vi.runAllTimers();

        expect(edited().columns[0].width).toBe(8);
    });

    it('should not lose a width that waits when the panel closes', () => {
        open({ row: 0, column: 0 });
        step('width', 8);
        spectator.fixture.destroy();

        expect(edited().columns[0].width).toBe(8);
    });

    it('should not go past the room in the row', () => {
        open({ row: 0, column: 0 });
        step('width', 20);
        vi.runAllTimers();

        expect(edited().columns[0].width).toBe(12);
    });

    it('should keep what the user types while an earlier change shows', () => {
        open({ row: 0 });
        type('name', 'Banner');
        store.pageAsset.set(page([{ ...ROWS[0], styleClass: 'narrow' }]));
        spectator.detectChanges();

        expect(field('name').value).toBe('Banner');
        expect(spectator.component['$values']().classes).toEqual(['narrow']);
    });

    it('should go back to what the page shows when a change is called off', () => {
        open({ row: 0 });
        type('name', 'Banner');
        store.layoutUndone.set(1);
        spectator.detectChanges();

        expect(field('name').value).toBe('Hero');
    });

    it('should add a container', () => {
        open({ row: 0, column: 0 });
        spectator.triggerEventHandler(DotUveContainerSelectComponent, 'containerChosen', 'extra');

        expect(edited().columns[0].containers).toEqual([
            CONTAINER,
            { identifier: 'extra', uuid: '-1', historyUUIDs: [] }
        ]);
    });

    it('should say which container a removal takes out', () => {
        open({ row: 0, column: 0 });
        spectator.click('[data-testid="layout-properties-remove-container"] button');

        const [[rows, removed]] = store.layoutRemove.mock.calls;
        expect(rows[0].columns[0].containers).toEqual([]);
        expect(removed).toEqual([CONTAINER]);
    });

    describe('the order of the containers', () => {
        const COPY = { identifier: 'main', uuid: '2', historyUUIDs: ['2'] };
        const two = [
            {
                ...ROWS[0],
                columns: [{ ...ROWS[0].columns[0], containers: [CONTAINER, COPY] }]
            }
        ] as unknown as DotPageAssetLayoutRow[];
        const arrows = (way: 'up' | 'down') =>
            spectator.queryAll(byTestId(`layout-properties-container-${way}`));
        const contents = () =>
            spectator
                .queryAll(byTestId('layout-properties-container-content'))
                .map((element) => element.textContent?.trim());
        const reordered = () => store.layoutEdit.mock.lastCall?.[0](two)[0].columns[0].containers;

        beforeEach(() => {
            store.pageAsset.set({
                layout: { body: { rows: two } },
                containers: {
                    main: {
                        container: { title: 'Main' },
                        contentlets: {
                            'uuid-1': [{ title: 'News' }, { title: 'Events' }],
                            'uuid-2': [{ title: 'Offer' }]
                        }
                    }
                }
            } as never);
            open({ row: 0, column: 0 });
        });

        it('should tell copies of the same container apart by their content', () => {
            expect(contents()).toEqual(['News, Events', 'Offer']);
        });

        it('should move a container with its arrows, as the same instance and with the focus', () => {
            spectator.click(arrows('down')[0]);

            expect(reordered()).toEqual([COPY, CONTAINER]);
            expect(contents()).toEqual(['Offer', 'News, Events']);
            expect(document.activeElement).toBe(arrows('down')[1]);
        });

        it('should not move a container past the ends', () => {
            expect(arrows('up')[0]).toHaveAttribute('aria-disabled', 'true');
            spectator.click(arrows('up')[0]);

            expect(store.layoutEdit).not.toHaveBeenCalled();
        });

        it('should show the order of the page again when the change is called off', () => {
            spectator.click(arrows('down')[0]);
            store.layoutUndone.set(1);
            spectator.detectChanges();

            expect(contents()).toEqual(['News, Events', 'Offer']);
        });

        it('should say how much content a container has when there is one of it', () => {
            const count = (contentlets: unknown[]) => {
                store.pageAsset.set({
                    ...page(),
                    containers: {
                        main: {
                            container: { title: 'Main' },
                            contentlets: { 'uuid-1': contentlets }
                        }
                    }
                } as never);
                spectator.detectChanges();

                return contents()[0];
            };

            expect(count([])).toBe('uve.layout.container.items.none 0');
            expect(count([{ title: 'News' }])).toBe('uve.layout.container.items.one 1');
            expect(count([{ title: 'News' }, {}])).toBe('uve.layout.container.items 2');
        });

        it('should offer no arrows for the only container', () => {
            store.pageAsset.set(page());
            spectator.detectChanges();

            expect(arrows('up')).toHaveLength(0);
        });
    });

    describe('moving', () => {
        const column = (id: string, width: number, leftOffset = 1) => ({
            leftOffset,
            width,
            containers: [{ identifier: id, uuid: '1' }]
        });
        const THREE = [
            { columns: [column('a', 6), column('b', 6, 7)] },
            { columns: [column('c', 4)] },
            { columns: [column('d', 12)] }
        ] as unknown as DotPageAssetLayoutRow[];
        const moves = () =>
            spectator.queryAll(
                '[data-testid="layout-properties-move"] button'
            ) as HTMLButtonElement[];
        const saved = () =>
            store.layoutChange.mock.lastCall?.[0].map((row: DotPageAssetLayoutRow) =>
                row.columns.map(({ containers }) => containers[0].identifier)
            );
        const target = () => store.layoutChange.mock.lastCall?.[1];

        beforeEach(() => store.pageAsset.set(page(THREE)));

        it('should move a row up or down, but not past the ends', () => {
            open({ row: 0 });
            expect(moves().map((button) => button.ariaDisabled === 'true')).toEqual([true, false]);
            expect(spectator.query(byTestId('layout-properties-place'))).toHaveText(
                'uve.layout.settings.place 1 3'
            );
            spectator.click(moves()[0]);
            expect(store.layoutChange).not.toHaveBeenCalled();

            spectator.click(moves()[1]);
            expect(saved()).toEqual([['c'], ['a', 'b'], ['d']]);
            expect(target()).toEqual({ row: 1 });
        });

        it('should move a column left or right in its row', () => {
            open({ row: 0, column: 1 });
            expect(moves().map((button) => button.ariaDisabled === 'true')).toEqual([false, true]);

            spectator.click(moves()[0]);
            expect(saved()[0]).toEqual(['b', 'a']);
            expect(target()).toEqual({ row: 0, column: 0 });
        });

        it('should show the columns of a row at their place, and select one', () => {
            store.pageAsset.set(page([{ columns: [column('a', 4), column('b', 6, 7)] }] as never));
            open({ row: 0 });
            const columns = spectator.queryAll<HTMLElement>(byTestId('layout-properties-column'));

            expect(columns.map(({ parentElement }) => parentElement?.style.gridColumn)).toEqual([
                '1 / span 4',
                '7 / span 6'
            ]);

            spectator.click(columns[1]);
            expect(store.layoutSelect).toHaveBeenCalledExactlyOnceWith({ row: 0, column: 1 });
        });

        it('should add a column to a row, which stays selected', () => {
            open({ row: 1 });
            spectator.click('[data-testid="layout-properties-add-column"] button');

            const [rows, selected] = store.layoutChange.mock.lastCall ?? [];
            expect(rows[1].columns).toHaveLength(2);
            expect(selected).toBeUndefined();
        });

        it('should move a column to another row, and say which have no room', () => {
            open({ row: 0, column: 1 });
            expect(spectator.component['$rowOptions']().map(({ isFull }) => isFull)).toEqual([
                false,
                false,
                true
            ]);

            spectator.triggerEventHandler(Select, 'onChange', { value: 1 } as never);
            expect(saved()).toEqual([['a'], ['c', 'b'], ['d']]);
            expect(target()).toEqual({ row: 1, column: 1 });
        });

        it('should follow a column out of a row that is left empty', () => {
            store.pageAsset.set(page([THREE[1], THREE[1]]));
            open({ row: 0, column: 0 });

            spectator.triggerEventHandler(Select, 'onChange', { value: 1 } as never);
            expect(saved()).toEqual([['c', 'c']]);
            expect(target()).toEqual({ row: 0, column: 1 });
        });
    });

    describe('deleting', () => {
        const button = () =>
            spectator.query('[data-testid="layout-properties-delete"] button') as HTMLButtonElement;

        it('should delete the column, whatever its width, and say what it takes away', () => {
            open({ row: 0, column: 0 });
            spectator.click(button());

            expect(store.layoutRemove).toHaveBeenCalledExactlyOnceWith(
                [
                    expect.objectContaining({
                        columns: [expect.objectContaining({ containers: [] })]
                    })
                ],
                [CONTAINER],
                null
            );
        });

        it('should delete the row, but not the last one', () => {
            open({ row: 0 });
            expect(button().disabled).toBe(true);

            store.pageAsset.set(page([...ROWS, { ...ROWS[0], metadata: { name: 'Second' } }]));
            spectator.detectChanges();
            spectator.click(button());

            const [[rows, removed]] = store.layoutRemove.mock.calls;
            expect(rows).toEqual([expect.objectContaining({ metadata: { name: 'Second' } })]);
            expect(removed).toEqual([CONTAINER]);
        });
    });

    it('should save the style classes as the user picks them', () => {
        open({ row: 0 });
        spectator.component['$values'].update((values) => ({
            ...values,
            classes: ['wide', 'dark']
        }));
        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onSelect',
            undefined
        );

        expect(edited()).toMatchObject({ styleClass: 'wide dark', metadata: { name: 'Hero' } });
    });

    it('should save the classes the user typed and left in the field', () => {
        open({ row: 0 });
        const input = field('classes');
        input.value = ' dark  wide ';
        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onBlur',
            undefined
        );

        expect(edited()).toMatchObject({ styleClass: 'wide dark' });
        expect(input.value).toBe('');
    });

    it('should wait for the suggestions to close, as the user may be clicking one', () => {
        open({ row: 0 });
        const classes = spectator.query(AutoComplete) as AutoComplete;
        classes.overlayVisible = true;
        field('classes').value = 'da';
        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onBlur',
            undefined
        );
        expect(store.layoutEdit).not.toHaveBeenCalled();

        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onHide',
            undefined
        );
        expect(edited()).toMatchObject({ styleClass: 'wide da' });
    });

    it('should not save a class while the user is still typing it', () => {
        open({ row: 0 });
        field('classes').value = 'da';
        field('classes').focus();
        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onHide',
            undefined
        );

        expect(store.layoutEdit).not.toHaveBeenCalled();
    });

    it('should save no classes when the user leaves the field empty', () => {
        open({ row: 0 });
        spectator.triggerEventHandler(
            '[data-testid="layout-properties-classes"]',
            'onBlur',
            undefined
        );

        expect(store.layoutEdit).not.toHaveBeenCalled();
    });

    describe('suggested classes', () => {
        const suggest = (query: string) => {
            spectator.component['suggest']({ query, originalEvent: new Event('input') });

            return spectator.component['$suggestions']();
        };

        it('should offer a class the user types, before the ones the site suggests', () => {
            open({ row: 0 });
            field('classes').value = 'mine';

            expect(suggest('mine')).toEqual(['mine']);
        });

        it('should offer nothing once the user left the field', () => {
            open({ row: 0 });

            expect(suggest('mine')).toEqual([]);
        });

        it('should not offer a class that is chosen, and keep showing all of them', () => {
            open({ row: 0 });
            field('classes').value = 'wide';
            expect(suggest('wide')).toEqual([]);

            field('classes').value = 'dark';
            suggest('dark');
            spectator.component['$values'].update((values) => ({
                ...values,
                classes: ['wide', 'dark']
            }));
            spectator.triggerEventHandler(
                '[data-testid="layout-properties-classes"]',
                'onSelect',
                undefined
            );
            spectator.detectChanges();

            expect(
                spectator.queryAll('[data-testid="layout-properties-classes"] .p-chip')
            ).toHaveLength(2);
        });
    });

    it('should give every field a label of its own', () => {
        open({ row: 0, column: 0 });
        const labels = spectator.queryAll<HTMLLabelElement>('form label');

        expect(labels.length).toBeGreaterThan(0);
        labels.forEach(({ htmlFor }) =>
            expect(
                spectator.query(`#${htmlFor}`)?.matches('input, output, [role="combobox"]')
            ).toBe(true)
        );
    });
});

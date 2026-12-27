import { Dispatcher } from '@ngrx/signals/events';
import {
    Spectator,
    SpyObject,
    byTestId,
    createComponentFactory,
    mockProvider
} from '@openng/spectator/vitest';
import { Mock, vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { TEMP_EMPTY_CONTENTLET, TEMP_EMPTY_CONTENTLET_TYPE } from '@dotcms/uve/internal';

import { DotUveContentletToolsComponent } from './dot-uve-contentlet-tools.component';

import {
    ActionPayload,
    ContentletPayload,
    SelectedContentlet,
    VTLFile
} from '../../../shared/models';
import { UVEStore } from '../../../store/dot-uve.store';
import { UVE_EDIT_PANEL_TABS } from '../../../store/features/editor/models';
import { LayoutTarget } from '../../../utils/layout-operations';
import { uveContentEditorEvents } from '../dot-uve-content-editor/dot-uve-content-editor.events';
import { Container, ContentletArea } from '../ema-page-dropzone/types';

const CONTENT = ['first', 'second', 'third'];

/** One of three pieces of content in a container, 100 pixels tall with 20 between them. */
const areaOf = (
    name: string,
    {
        contentlet = {},
        ...payload
    }: { contentlet?: Partial<ContentletPayload> } & Omit<Partial<ActionPayload>, 'contentlet'> = {}
): ContentletArea => ({
    x: 100,
    y: 200 + CONTENT.indexOf(name) * 120,
    width: 400,
    height: 100,
    payload: {
        contentlet: {
            identifier: name,
            inode: `${name}-inode`,
            title: name,
            contentType: `${name}Type`,
            baseType: 'CONTENT',
            ...contentlet
        },
        container: {
            acceptTypes: '*',
            identifier: 'container',
            maxContentlets: 5,
            uuid: '1',
            contentletsId: CONTENT
        },
        language_id: '1',
        pageContainers: [],
        pageId: 'page',
        ...payload
    }
});

const [FIRST, SECOND, THIRD] = CONTENT.map((name) => areaOf(name));

const EMPTY = areaOf('first', {
    contentlet: {
        identifier: TEMP_EMPTY_CONTENTLET,
        contentType: TEMP_EMPTY_CONTENTLET_TYPE
    }
});

const toSelected = ({ payload, ...bounds }: ContentletArea): SelectedContentlet => ({
    bounds,
    payload
});

/** What the page reports, with the payloads as text. */
const reported = (...areas: ContentletArea[]): Container[] => [
    {
        x: 100,
        y: 200,
        width: 400,
        height: 340,
        payload: '',
        contentlets: areas.map((area) => ({
            ...area,
            x: 0,
            y: area.y - 200,
            payload: JSON.stringify(area.payload) as unknown as ActionPayload
        }))
    }
];

const ROWS = [
    { columns: [{ containers: [] }, { containers: [{ identifier: 'container', uuid: '1' }] }] }
];

describe('DotUveContentletToolsComponent', () => {
    let spectator: Spectator<DotUveContentletToolsComponent>;
    let dispatcher: SpyObject<Dispatcher>;
    let deleteContent: Mock;
    let moveContent: Mock;

    const store = {
        editorSelected: signal<SelectedContentlet | null>(null),
        editorBounds: signal<Container[]>([]),
        editorCanEditLayout: signal(true),
        pageAsset: signal<unknown>(null),
        $layoutItem: signal<LayoutTarget | null>(null),
        $iframeLayoutLocked: signal(false),
        $viewFrameSize: signal({ width: 1200, height: 800 }),
        $viewZoomFactor: signal(1),
        getPageSavePayload: vi.fn((payload: ActionPayload) => payload),
        setSelected: vi.fn(),
        setContentletArea: vi.fn(),
        resetContentletArea: vi.fn(),
        setEditPanelOpen: vi.fn(),
        editorSetEditPanelTab: vi.fn(),
        layoutSelect: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveContentletToolsComponent,
        providers: [
            mockProvider(DotMessageService, {
                get: vi.fn((key: string, ...args: string[]) => [key, ...args].join(' '))
            }),
            { provide: UVEStore, useValue: store }
        ],
        componentProviders: [Dispatcher]
    });

    const element = (id: string) => spectator.query(byTestId(id)) as HTMLElement | null;
    const boxOf = (id: string) => {
        const { left, top, width, height } = (element(id) as HTMLElement).style;

        return [left, top, width, height];
    };
    const press = (id: string) =>
        spectator.click(element(id)?.querySelector('button') as HTMLButtonElement);

    /** The content under the pointer. */
    const point = (area: ContentletArea | null) => {
        spectator.setInput('contentletArea', area);
        spectator.detectChanges();
    };

    /** The content a click selects, which the pointer is then also on. */
    const select = (area: ContentletArea) => {
        store.editorSelected.set(toSelected(area));
        point(area);
    };

    /** The entries of the open menu, which is drawn in the body, without the separators. */
    const entries = () =>
        spectator
            .queryAll<HTMLElement>('.p-contextmenu-root-list > .p-contextmenu-item', { root: true })
            .map((item) => ({
                item,
                label: item.querySelector('.p-contextmenu-item-label')?.textContent?.trim(),
                note: item.querySelector('[data-testid="menu-note"]')?.textContent?.trim(),
                reason: item.querySelector('[data-testid="menu-reason"]')?.textContent?.trim(),
                disabled: item.classList.contains('p-disabled')
            }));
    const labels = () => entries().map(({ label }) => label);
    const entry = (label: string) => {
        const found = entries().find((candidate) => candidate.label === label);

        if (!found) {
            throw new Error(`No "${label}" in ${labels().join(', ')}`);
        }

        return found;
    };
    const choose = (label: string) =>
        spectator.click(entry(label).item.querySelector('.p-contextmenu-item-content') as Element);
    const openMenu = () => press('content-more');

    /** The requests sent to the content editor. */
    const requests = () => dispatcher.dispatch.mock.calls.map(([event]) => event);

    beforeEach(() => {
        vi.clearAllMocks();
        store.editorSelected.set(null);
        store.editorBounds.set(reported(FIRST, SECOND, THIRD));
        store.editorCanEditLayout.set(true);
        store.pageAsset.set({ layout: { body: { rows: ROWS } }, containers: {} });
        store.$layoutItem.set(null);
        store.$iframeLayoutLocked.set(false);
        store.$viewZoomFactor.set(1);

        spectator = createComponent();
        dispatcher = spectator.inject(Dispatcher, true);
        vi.spyOn(dispatcher, 'dispatch');
        deleteContent = vi.fn();
        moveContent = vi.fn();
        spectator.output('deleteContent').subscribe(deleteContent);
        spectator.output('moveContent').subscribe(moveContent);
    });

    describe('pointing at content', () => {
        it('should show nothing while the pointer is on no content', () => {
            expect(element('bounds-hover')).toBeNull();
            expect(element('content-bar')).toBeNull();
            expect(element('add-content-before')).toBeNull();
        });

        it('should show its outline and name, and no bar', () => {
            point(SECOND);

            expect(boxOf('bounds-hover')).toEqual(['100px', '320px', '400px', '100px']);
            expect(element('bounds-hover-label')).toHaveText('secondType');
            expect(element('content-bar')).toBeNull();
        });

        it('should follow the zoom of the page', () => {
            store.$viewZoomFactor.set(0.5);
            point(SECOND);

            expect(boxOf('bounds-hover')).toEqual(['50px', '160px', '200px', '50px']);
        });

        it('should leave the selected content to its own tools', () => {
            select(SECOND);

            expect(element('bounds-hover')).toBeNull();
            expect(element('bounds-selected')).not.toBeNull();
        });

        it('should offer to add content to an empty container', () => {
            point(EMPTY);

            expect(element('bounds-hover-label')).toHaveText('uve.no-content-type');
            expect(element('add-content-before')).toBeNull();

            press('add-to-empty-container');
            choose('content');

            expect(requests()).toEqual([
                uveContentEditorEvents.uveAddContentRequested({
                    type: 'content',
                    into: { ...EMPTY.payload, position: 'before' }
                })
            ]);
        });
    });

    describe('adding content', () => {
        it('should show where above and below the content under the pointer', () => {
            point(SECOND);

            expect(element('add-content-before')).toHaveAttribute('data-owner', 'hovered');
            // The whole gap to the next content can be clicked
            expect(boxOf('add-content-before')).toEqual(['100px', '300px', '400px', '20px']);
            expect(boxOf('add-content-after')).toEqual(['100px', '420px', '400px', '20px']);
        });

        it('should keep showing it around the selected content', () => {
            select(SECOND);
            point(null);

            expect(element('add-content-before')).toHaveAttribute('data-owner', 'selected');
            expect(element('add-content-after')).toHaveAttribute('data-owner', 'selected');
        });

        it('should show one button for the gap between the selected and the hovered content', () => {
            select(FIRST);
            point(SECOND);

            const owners = spectator
                .queryAll('[data-owner]')
                .map((insert) => insert.getAttribute('data-owner'));
            expect(owners).toEqual(['selected', 'selected', 'hovered']);
        });

        it.each([
            { id: 'add-content-before', position: 'before', label: 'content', type: 'content' },
            { id: 'add-content-after', position: 'after', label: 'Widget', type: 'widget' },
            { id: 'add-content-after', position: 'after', label: 'form', type: 'form' }
        ] as const)('should add a $type $position the content', ({ id, position, label, type }) => {
            point(SECOND);
            press(id);

            expect(labels()).toEqual(['content', 'Widget', 'form']);
            choose(label);

            expect(requests()).toEqual([
                uveContentEditorEvents.uveAddContentRequested({
                    type,
                    into: { ...SECOND.payload, position }
                })
            ]);
        });
    });

    describe('the bar of the selected content', () => {
        it('should name the content and be over it', () => {
            select(SECOND);

            expect(element('content-name')).toHaveText('secondType');
            expect(element('content-bar-track')?.style.top).toBe('292px');
            expect(spectator.component.$isBarOverPage()).toBe(false);
        });

        it('should stay within reach when the top of the content is not in view', () => {
            select({ ...FIRST, y: -80 });

            expect(element('content-bar-track')?.style.top).toBe('-28px');
            expect(spectator.component.$isBarOverPage()).toBe(true);
        });

        it('should leave the texts out over narrow content', () => {
            select({ ...SECOND, width: 80 });

            expect(element('content-name')).toBeNull();
            expect(element('content-edit')).not.toBeNull();
        });

        it('should hide while the page moves', () => {
            select(SECOND);
            store.$iframeLayoutLocked.set(true);
            spectator.detectChanges();

            expect(element('content-bar')).toBeNull();
        });

        it('should drag the content', () => {
            select(SECOND);
            const { container, contentlet } = SECOND.payload;
            const { dataset, draggable } = element('content-drag') as HTMLElement;

            expect(draggable).toBe(true);
            expect([dataset['type'], dataset['useCustomDragImage']]).toEqual([
                'contentlet',
                'true'
            ]);
            expect(JSON.parse(dataset['item'] as string)).toEqual({
                container,
                contentlet,
                showLabelImage: true,
                move: true
            });
        });

        it('should open the fields of the content in the panel', () => {
            select(SECOND);
            press('content-edit');

            expect(store.setEditPanelOpen).toHaveBeenCalledWith(true);
            expect(store.editorSetEditPanelTab).toHaveBeenCalledWith(
                UVE_EDIT_PANEL_TABS.QUICK_EDIT
            );
        });

        it('should not edit content the user may not edit', () => {
            select(areaOf('second', { contentlet: { canEdit: false } }));

            expect(element('content-edit')?.querySelector('button')).toBeDisabled();

            spectator.component.edit();
            expect(store.setEditPanelOpen).not.toHaveBeenCalled();
        });
    });

    describe('code files', () => {
        const MAIN: VTLFile = { inode: 'main', name: 'main.vtl', folder: '/lifts/' };
        const ITEM: VTLFile = { inode: 'item', name: 'item.vtl', folder: '/lifts/' };
        const OTHER: VTLFile = { inode: 'other', name: 'item.vtl', folder: '/trails/' };

        const selectWith = (...vtlFiles: VTLFile[]) => select(areaOf('second', { vtlFiles }));
        const edited = (file: VTLFile) => [uveContentEditorEvents.uveEditSourceRequested(file)];

        it('should have no button for content that is not made from files', () => {
            selectWith();
            openMenu();

            expect(element('content-code')).toBeNull();
            expect(labels()).not.toContain('uve.contentlet.tools.code');
        });

        it('should open the only file right away, from the bar and from the menu', () => {
            selectWith(MAIN);
            press('content-code');
            expect(requests()).toEqual(edited(MAIN));

            dispatcher.dispatch.mockClear();
            openMenu();
            expect(entry('uve.contentlet.tools.code').note).toBe('main.vtl');
            choose('uve.contentlet.tools.code');
            expect(requests()).toEqual(edited(MAIN));
        });

        it('should list several files, each of them once and with what tells them apart', () => {
            selectWith(MAIN, ITEM, ITEM, OTHER);

            expect(element('content-code')?.textContent).toContain('3');
            press('content-code');

            expect(entries().map(({ label, note }) => [label, note])).toEqual([
                ['main.vtl', undefined],
                ['item.vtl', 'lifts/'],
                ['item.vtl', 'trails/']
            ]);

            choose('main.vtl');
            expect(requests()).toEqual(edited(MAIN));
        });

        it('should say which files can only be viewed, whatever the user may do to the content', () => {
            select(
                areaOf('second', {
                    vtlFiles: [{ ...MAIN, canEdit: false }, ITEM],
                    contentlet: { canEdit: false }
                })
            );
            press('content-code');

            expect(entry('main.vtl').note).toBe('uve.contentlet.tools.view.only');
            expect(entry('item.vtl').note).toBeUndefined();
        });
    });

    describe('the menu', () => {
        it('should list all there is to do', () => {
            spectator.setInput('showStyleEditorOption', true);
            select(SECOND);
            openMenu();

            expect(labels()).toEqual([
                'uve.tooltip.edit.quick',
                'uve.tooltip.edit.style',
                'uve.contentlet.tools.full.editor',
                'uve.contentlet.tools.add.before',
                'uve.contentlet.tools.add.after',
                'uve.layout.move.up',
                'uve.layout.move.down',
                'uve.contentlet.tools.select.column',
                'uve.contentlet.tools.select.row',
                'uve.contentlet.tools.remove'
            ]);
        });

        it('should be the same at the pointer, as a right-click opens it', () => {
            select(SECOND);
            spectator.component.openMenu({ x: 30, y: 40 });
            spectator.detectChanges();

            expect(labels()).toContain('uve.contentlet.tools.remove');
        });

        it('should not open without a selection', () => {
            spectator.component.openMenu({ x: 30, y: 40 });
            spectator.detectChanges();

            expect(entries()).toHaveLength(0);
        });

        it('should open the styles, and the full editor with where the content is', () => {
            spectator.setInput('showStyleEditorOption', true);
            select(SECOND);
            openMenu();
            choose('uve.tooltip.edit.style');
            expect(store.editorSetEditPanelTab).toHaveBeenCalledWith(
                UVE_EDIT_PANEL_TABS.STYLE_EDITOR
            );

            openMenu();
            choose('uve.contentlet.tools.full.editor');
            const { container, contentlet } = SECOND.payload;
            expect(requests()).toEqual([
                uveContentEditorEvents.uveEditContentRequested({
                    contentlet: contentlet as ContentletPayload,
                    forkFrom: container
                })
            ]);
        });

        it('should say why content cannot be edited, and still allow what changes the page', () => {
            select(areaOf('second', { contentlet: { canEdit: false } }));
            openMenu();

            expect(entry('uve.tooltip.edit.quick')).toEqual(
                expect.objectContaining({
                    disabled: true,
                    reason: 'uve.contentlet.no.edit.permission'
                })
            );
            expect(entry('uve.contentlet.tools.full.editor').disabled).toBe(true);
            expect(entry('uve.layout.move.up').disabled).toBe(false);
            expect(entry('uve.contentlet.tools.remove').disabled).toBe(false);
        });

        it('should move the content, but not past the end of its container', () => {
            select(FIRST);
            openMenu();
            expect(entry('uve.layout.move.up').disabled).toBe(true);

            choose('uve.layout.move.down');
            expect(moveContent).toHaveBeenCalledWith({
                payload: FIRST.payload,
                direction: 'down'
            });
        });

        it('should not offer to move the only content of a container', () => {
            const { container } = SECOND.payload;
            select(
                areaOf('second', {
                    container: { ...container, contentletsId: ['second'] } as typeof container
                })
            );
            openMenu();

            expect(labels()).not.toContain('uve.layout.move.up');
        });

        it('should select the column and the row the content is in', () => {
            select(SECOND);
            openMenu();
            choose('uve.contentlet.tools.select.column');
            openMenu();
            choose('uve.contentlet.tools.select.row');

            expect(store.layoutSelect.mock.calls).toEqual([[{ row: 0, column: 1 }], [{ row: 0 }]]);
        });

        it('should not offer them when the layout cannot be edited', () => {
            store.editorCanEditLayout.set(false);
            select(SECOND);
            openMenu();

            expect(labels()).not.toContain('uve.contentlet.tools.select.column');
        });
    });

    describe('removing content', () => {
        const pressDelete = (target: EventTarget = document.body, key = 'Delete') =>
            target.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));

        it('should ask for it from the menu', () => {
            select(SECOND);
            openMenu();
            choose('uve.contentlet.tools.remove');

            expect(deleteContent).toHaveBeenCalledWith(SECOND.payload);
        });

        it.each(['Delete', 'Backspace'])('should ask for it with the %s key', (key) => {
            select(SECOND);
            pressDelete(document.body, key);

            expect(deleteContent).toHaveBeenCalledWith(SECOND.payload);
        });

        it('should leave the key to a field the user types in', () => {
            const field = document.createElement('input');
            document.body.appendChild(field);
            select(SECOND);
            pressDelete(field);
            field.remove();

            expect(deleteContent).not.toHaveBeenCalled();
        });

        it('should say why the last content of a page for a persona stays', () => {
            spectator.setInput('allowContentDelete', false);
            select(SECOND);
            openMenu();
            pressDelete();

            expect(entry('uve.contentlet.tools.remove')).toEqual(
                expect.objectContaining({
                    disabled: true,
                    reason: 'uve.contentlet.tools.remove.last.personalized'
                })
            );
            expect(deleteContent).not.toHaveBeenCalled();
        });
    });

    describe('content too low to point at', () => {
        const LINE = { ...SECOND, height: 2 };

        beforeEach(() => {
            store.editorBounds.set(reported(FIRST, LINE, THIRD));
            spectator.detectChanges();
        });

        it('should get a taller place in the middle of it, and only that content', () => {
            expect(spectator.queryAll(byTestId('small-content'))).toHaveLength(1);
            expect(boxOf('small-content')).toEqual(['100px', '312px', '400px', '18px']);
        });

        it('should be pointed at and selected there', () => {
            const place = element('small-content') as HTMLElement;

            spectator.dispatchFakeEvent(place, 'pointerenter');
            expect(store.setContentletArea).toHaveBeenCalledWith(LINE);

            spectator.dispatchFakeEvent(place, 'pointerleave');
            expect(store.resetContentletArea).toHaveBeenCalled();

            spectator.click(place);
            expect(store.setSelected).toHaveBeenCalledWith(toSelected(LINE));
        });
    });

    describe('while a row or column is selected', () => {
        beforeEach(() => {
            store.$layoutItem.set({ row: 0 });
            point(SECOND);
        });

        it('should look the same as without one, but under the layout controls', () => {
            const shown = () => [
                element('bounds-hover')?.className,
                element('bounds-hover-label')?.className,
                boxOf('bounds-hover'),
                element('bounds-hover-label')?.style.top,
                element('add-content-before')?.outerHTML,
                element('add-content-after')?.outerHTML
            ];
            const withRow = shown();

            expect(element('add-content-before')).not.toBeNull();
            expect(spectator.element).toHaveClass('z-0');

            store.$layoutItem.set(null);
            spectator.detectChanges();

            expect(shown()).toEqual(withRow);
            expect(spectator.element).toHaveClass('z-10');
        });

        it('should keep the buttons off the headers of its columns', () => {
            const top = () =>
                (
                    element('add-content-before')?.querySelector(
                        '[data-testid="add-content-button"]'
                    ) as HTMLElement
                ).style.top;
            const before = top();

            spectator.setInput('openRow', { y: 320, height: 400 });
            spectator.detectChanges();

            expect(before).toBe('19px');
            expect(top()).toBe('33px');
        });

        it('should add content next to the one under the pointer', () => {
            press('add-content-after');
            choose('content');

            expect(requests()).toEqual([
                uveContentEditorEvents.uveAddContentRequested({
                    type: 'content',
                    into: { ...SECOND.payload, position: 'after' }
                })
            ]);
        });

        it('should still offer to add content to an empty container', () => {
            point(EMPTY);

            expect(element('add-to-empty-container')).not.toBeNull();
        });
    });
});

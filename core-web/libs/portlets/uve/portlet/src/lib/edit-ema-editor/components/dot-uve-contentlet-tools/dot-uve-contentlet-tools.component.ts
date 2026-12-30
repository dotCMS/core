import { injectDispatch } from '@ngrx/signals/events';

import { DOCUMENT, JsonPipe } from '@angular/common';
import {
    afterRenderEffect,
    ChangeDetectionStrategy,
    Component,
    computed,
    ElementRef,
    inject,
    input,
    output,
    signal,
    viewChild
} from '@angular/core';

import { MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ContextMenu, ContextMenuModule } from 'primeng/contextmenu';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';
import { TEMP_EMPTY_CONTENTLET, TEMP_EMPTY_CONTENTLET_TYPE } from '@dotcms/uve/internal';

import { ActionPayload, ContentletPayload, PositionPayload } from '../../../shared/models';
import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import { UVE_EDIT_PANEL_TABS } from '../../../store/features/editor/models';
import {
    clientDataOf,
    codeFilesOf,
    columnOf,
    CONTENT_BAR_HEIGHT,
    CONTENT_NAME_HEIGHT,
    ContentInsert,
    isSameContent,
    OpenRow,
    placeContent,
    placeInserts,
    placeName
} from '../../../utils/content-canvas';
import { containerNames, LayoutBox } from '../../../utils/layout-bounds';
import { uveContentEditorEvents } from '../dot-uve-content-editor/dot-uve-content-editor.events';
import { ContentletArea } from '../ema-page-dropzone/types';

/**
 * An entry of the menu. `symbol` names its Material Symbol, `reason` says why it is disabled and
 * `note` tells it from similar entries.
 */
type ContentMenuItem = MenuItem & { symbol?: string; reason?: string; note?: string };

/** What the menu lists: everything for the selected content, its files, or what can be added. */
type ContentMenu = 'actions' | 'files' | 'add';

/** An add button, with the content it adds next to. */
type OwnedInsert = ContentInsert & { owner: 'hovered' | 'selected'; payload: ActionPayload };

/** Asks to move content one place up or down in its container. */
export interface ContentMove {
    payload: ActionPayload;
    direction: 'up' | 'down';
}

/** Content narrower than this, in pixels, gets a bar with icons only. */
const COMPACT_WIDTH = 110;

/** Content lower than this, in pixels of the page, is hard to point at. */
const SMALL_HEIGHT = 12;

/** How tall the place is that stands in for it. */
const SMALL_TARGET = 18;

/** Shared by the buttons of the bar. */
const BAR_BUTTON =
    'flex h-[28px] min-w-[30px] cursor-pointer items-center justify-center gap-1 border-0 bg-transparent py-0 text-inherit hover:bg-primary-700 focus-visible:outline-2 focus-visible:-outline-offset-4 focus-visible:outline-white disabled:cursor-default disabled:opacity-50 disabled:hover:bg-transparent';

/** Where the Delete key has a use of its own. */
const OWN_DELETE =
    'input, textarea, select, [contenteditable]:not([contenteditable="false"]), .p-contextmenu';

/**
 * The tools for the content of the page, which show more the closer the user gets. Pointing at
 * content shows its outline, its name and where content can be added around it. A click selects it
 * and shows a small bar, whose menu has everything that can be done. The same menu opens with a
 * right-click. Pointing at content looks and works the same while a row or column is selected.
 */
@Component({
    selector: 'dot-uve-contentlet-tools',
    imports: [ButtonModule, ContextMenuModule, JsonPipe, TooltipModule, DotMessagePipe],
    templateUrl: './dot-uve-contentlet-tools.component.html',
    host: {
        // Over the layout controls, except while those are in use: then under them
        '[class]': "'block ' + ($isLayoutSelected() ? 'z-0' : 'z-10')",
        '(document:keydown)': 'onKeyDown($event)',
        // A click in the page is not one in this document, but it takes the focus from it
        '(window:blur)': 'closeMenu()'
    },
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotUveContentletToolsComponent {
    readonly #dotMessageService = inject(DotMessageService);
    readonly #store = inject(UVEStore) as UVEStoreInstance;
    readonly #contentEditor = injectDispatch(uveContentEditorEvents);
    readonly #document = inject(DOCUMENT);
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);

    protected readonly BAR_BUTTON = BAR_BUTTON;

    /** The content under the pointer, as the page reports it. */
    readonly contentletArea = input<ContentletArea | null>(null);

    /** Whether content can be removed; the last one of a page shown for a persona cannot. */
    readonly allowContentDelete = input<boolean>(true);

    /** Whether the selected content has styles to edit. */
    readonly showStyleEditorOption = input<boolean>(false);

    /** The row the layout controls are on. What goes around the content stays clear of them. */
    readonly openRow = input<OpenRow | null>(null);

    /** Asks to remove content. The parent confirms it with the user. */
    readonly deleteContent = output<ActionPayload>();

    /** Asks to move content in its container. */
    readonly moveContent = output<ContentMove>();

    protected readonly $menu = viewChild.required<ContextMenu>('menu');
    protected readonly $bar = viewChild<ElementRef<HTMLElement>>('bar');
    protected readonly $name = viewChild<ElementRef<HTMLElement>>('name');

    /** Whether the user works on a row or column, which then has its own controls on the page. */
    protected readonly $isLayoutSelected = computed(
        () => !!this.#store.$layoutItem() && this.#store.editorCanEditLayout()
    );

    /** The selected content, while the page says where it is. */
    readonly #selected = computed(() =>
        this.#store.$iframeLayoutLocked() ? null : this.#store.editorSelected()
    );

    /** The content under the pointer, unless it is the selected one, which has its own tools. */
    readonly #hovered = computed(() => {
        const area = this.contentletArea();

        return area && !isSameContent(area.payload, this.#selected()?.payload) ? area : null;
    });

    protected readonly $hoverPayload = computed(() => this.#hovered()?.payload ?? null);
    protected readonly $hoverBox = computed(() => this.#toScreen(this.#hovered()));
    protected readonly $selectedBox = computed(() => this.#toScreen(this.#selected()?.bounds));

    protected readonly $isEmptyContainer = computed(
        () => this.$hoverPayload()?.contentlet?.identifier === TEMP_EMPTY_CONTENTLET
    );

    protected readonly $hoverName = computed(() => this.#nameOf(this.$hoverPayload()?.contentlet));
    protected readonly $selectedName = computed(() =>
        this.#nameOf(this.#selected()?.payload?.contentlet)
    );

    /**
     * Whether the user can edit the selected content. Only an explicit `false` denies it, because
     * headless pages say nothing about permissions.
     */
    protected readonly $canEdit = computed(
        () => this.#selected()?.payload?.contentlet?.canEdit !== false
    );

    protected readonly $codeFiles = computed(() => codeFilesOf(this.#selected()?.payload.vtlFiles));

    protected readonly $isCompact = computed(
        () => (this.$selectedBox()?.width ?? 0) < COMPACT_WIDTH
    );

    /** How wide the bar and the name are, which depends on the texts in them. */
    readonly #widths = signal(
        { bar: 0, name: 0 },
        { equal: (a, b) => a.bar === b.bar && a.name === b.name }
    );

    /** Where the bar can go: from over the top edge of the content to its bottom, in the frame. */
    protected readonly $barTrack = computed(() => {
        const { y, height } = this.$selectedBox() ?? { y: 0, height: 0 };
        const start = Math.max(y - CONTENT_BAR_HEIGHT, -CONTENT_BAR_HEIGHT);
        const end = Math.min(y + height, this.#store.$viewFrameSize().height);

        return { y: start, height: Math.max(end - start, CONTENT_BAR_HEIGHT) };
    });

    readonly #barBox = computed((): LayoutBox | null => {
        const box = this.$selectedBox();
        const { bar: width } = this.#widths();

        return (
            box && {
                x: Math.max(Math.min(box.x - 2, this.#store.$viewFrameSize().width - width), 0),
                y: this.$barTrack().y,
                width,
                height: CONTENT_BAR_HEIGHT
            }
        );
    });

    /** Whether the bar is, at least in part, over the top edge of the page. */
    readonly $isBarOverPage = computed(() => (this.#barBox()?.y ?? 0) < 0);

    protected readonly $nameBox = computed((): LayoutBox | null => {
        const box = this.$hoverBox();

        return box && placeName(box, this.#widths().name, this.#barBox(), this.openRow());
    });

    /**
     * Where content can be added: around the selected content, and around the one under the pointer.
     * The gap between those two belongs to the selected one.
     */
    protected readonly $inserts = computed((): OwnedInsert[] => {
        const selected = this.#selected();
        const hovered = this.$isEmptyContainer() ? null : this.#hovered();
        const taken = [
            this.#barBox(),
            this.$nameBox() && { ...this.$nameBox(), height: CONTENT_NAME_HEIGHT }
        ].filter((box): box is LayoutBox => !!box);
        const around = (
            owner: OwnedInsert['owner'],
            box: LayoutBox | undefined,
            payload: ActionPayload | undefined
        ): OwnedInsert[] =>
            box && payload
                ? placeInserts(
                      placeContent(box, payload, this.#store.editorBounds()),
                      this.#store.$viewZoomFactor(),
                      this.#store.$viewFrameSize(),
                      taken,
                      this.openRow()
                  ).map((insert) => ({ ...insert, owner, payload }))
                : [];
        const own = around('selected', selected?.bounds, selected?.payload);

        return [
            ...own,
            ...around('hovered', hovered ?? undefined, hovered?.payload).filter(
                ({ key }) => !own.some((insert) => insert.key === key)
            )
        ];
    });

    /** Content too low to point at, with the place that stands in for it. */
    protected readonly $smallContent = computed(() => {
        if (this.#store.$iframeLayoutLocked()) {
            return [];
        }

        return this.#store.editorBounds().flatMap((container) =>
            container.contentlets.flatMap(({ x, y, width, height, payload }) => {
                const data = clientDataOf(payload);

                if (!data || height < 1 || height >= SMALL_HEIGHT) {
                    return [];
                }

                const area: ContentletArea = {
                    x: container.x + x,
                    y: container.y + y,
                    width,
                    height,
                    payload: data as ActionPayload
                };
                const box = this.#toScreen(area) as LayoutBox;
                const target = Math.max(box.height, SMALL_TARGET);

                return [
                    { area, box: { ...box, y: box.y - (target - box.height) / 2, height: target } }
                ];
            })
        );
    });

    protected readonly $dragPayload = computed(() => {
        const { container = null, contentlet = null } = this.#selected()?.payload ?? {};

        return { container, contentlet, showLabelImage: true, move: true };
    });

    /** What the menu lists, and for `add`, where the content goes. */
    readonly #menu = signal<{ type: ContentMenu; into?: ActionPayload }>({ type: 'actions' });

    protected readonly $menuItems = computed((): ContentMenuItem[] => {
        const { type, into } = this.#menu();

        switch (type) {
            case 'files':
                return this.#fileItems();
            case 'add':
                return into ? this.#addItems(into) : [];
            default:
                return this.#actionItems();
        }
    });

    /** What had the focus when the menu opened, and gets it back. */
    #opener: HTMLElement | null = null;

    constructor() {
        afterRenderEffect({
            earlyRead: () => {
                // Read again when what they show changes
                this.$selectedName();
                this.$hoverName();
                this.$isCompact();
                this.$codeFiles();

                return {
                    bar: this.$bar()?.nativeElement.offsetWidth ?? 0,
                    name: this.$name()?.nativeElement.offsetWidth ?? 0
                };
            },
            write: ($size) => this.#widths.set($size())
        });
    }

    /** Opens the properties of the selected content. */
    edit(): void {
        this.#openPanel(UVE_EDIT_PANEL_TABS.QUICK_EDIT);
    }

    /** Asks to remove the selected content. */
    remove(): void {
        const payload = this.#selected()?.payload;

        if (payload && this.allowContentDelete()) {
            this.deleteContent.emit(payload);
        }
    }

    /**
     * Opens the menu of the selected content.
     *
     * @param point where, in this window; without it, at the button of the bar
     */
    openMenu(point?: { x: number; y: number }): void {
        if (!this.#selected()) {
            return;
        }

        const bar = this.$bar()?.nativeElement;
        const button = bar?.querySelector<HTMLElement>('[data-testid="content-more"] button');

        this.#opener = button ?? null;
        this.#showMenu({ type: 'actions' }, point ?? this.#under(button));
    }

    protected openMenuFromBar(event: Event): void {
        // The menu closes on any click that reaches the document
        event.stopPropagation();
        event.preventDefault();
        this.openMenu();
    }

    protected openCode(event: Event): void {
        const files = this.$codeFiles();

        event.stopPropagation();

        if (files.length === 1) {
            this.#contentEditor.uveEditSourceRequested(files[0].file);

            return;
        }

        this.#opener = this.#buttonOf(event);
        this.#showMenu({ type: 'files' }, this.#under(this.#opener));
    }

    protected openAddMenu(
        event: Event,
        payload: ActionPayload | null,
        position: PositionPayload['position']
    ): void {
        event.stopPropagation();

        if (!payload) {
            return;
        }

        const button = this.#buttonOf(event);

        this.#opener = button;
        this.#showMenu(
            { type: 'add', into: { ...payload, position } },
            this.#under(button?.querySelector('[data-testid="add-content-button"]') ?? button)
        );
    }

    /** Gives the focus back, unless the user already moved it, for example into the page. */
    protected onMenuHide(): void {
        const { activeElement, body } = this.#document;

        if (!activeElement || activeElement === body || activeElement.closest('.p-contextmenu')) {
            this.#opener?.focus({ preventScroll: true });
        }
        this.#opener = null;
    }

    protected closeMenu(): void {
        this.$menu().hide();
    }

    protected onKeyDown(event: KeyboardEvent): void {
        const target = event.target as HTMLElement;

        // The Delete key of a Mac is Backspace
        if (
            (event.key === 'Delete' || event.key === 'Backspace') &&
            !target.closest?.(OWN_DELETE) &&
            (target === this.#document.body || this.#host.nativeElement.contains(target))
        ) {
            this.remove();
        }
    }

    protected hover(area: ContentletArea): void {
        this.#store.setContentletArea({
            ...area,
            payload: this.#store.getPageSavePayload(area.payload)
        });
    }

    /** The page does not know that the pointer was here, so it does not say that it left. */
    protected leave(event: PointerEvent): void {
        if (!this.#host.nativeElement.contains(event.relatedTarget as Node | null)) {
            this.#store.resetContentletArea();
        }
    }

    protected select({ x, y, width, height, payload }: ContentletArea): void {
        this.#store.setSelected({
            bounds: { x, y, width, height },
            payload: this.#store.getPageSavePayload(payload)
        });
    }

    #actionItems(): ContentMenuItem[] {
        const payload = this.#selected()?.payload;

        if (!payload) {
            return [];
        }

        const canEdit = this.$canEdit();
        const separator = { separator: true };

        return [
            {
                label: this.#text('uve.tooltip.edit.quick'),
                symbol: 'edit',
                disabled: !canEdit,
                // Once is enough for this one and the next two
                reason: canEdit ? '' : this.#text('uve.contentlet.no.edit.permission'),
                command: () => this.edit()
            },
            ...(this.showStyleEditorOption()
                ? [
                      {
                          label: this.#text('uve.tooltip.edit.style'),
                          symbol: 'palette',
                          disabled: !canEdit,
                          command: () => this.#openPanel(UVE_EDIT_PANEL_TABS.STYLE_EDITOR)
                      }
                  ]
                : []),
            {
                label: this.#text('uve.contentlet.tools.full.editor'),
                symbol: 'open_in_full',
                disabled: !canEdit,
                command: () => this.#openFullEditor(payload)
            },
            ...this.#codeItems(),
            separator,
            {
                label: this.#text('uve.contentlet.tools.add.before'),
                symbol: 'add',
                items: this.#addItems({ ...payload, position: 'before' })
            },
            {
                label: this.#text('uve.contentlet.tools.add.after'),
                symbol: 'add',
                items: this.#addItems({ ...payload, position: 'after' })
            },
            ...this.#moveItems(payload),
            ...this.#layoutItems(payload),
            separator,
            {
                label: this.#text('uve.contentlet.tools.remove'),
                symbol: 'delete',
                disabled: !this.allowContentDelete(),
                reason: this.allowContentDelete()
                    ? ''
                    : this.#text('uve.contentlet.tools.remove.last.personalized'),
                command: () => this.remove()
            }
        ];
    }

    #codeItems(): ContentMenuItem[] {
        const files = this.#fileItems();
        const code = { label: this.#text('uve.contentlet.tools.code'), symbol: 'code' };

        if (files.length === 1) {
            const [{ label, note, command }] = files;

            return [{ ...code, note: [label, note].filter(Boolean).join(', '), command }];
        }

        return files.length ? [{ ...code, items: files }] : [];
    }

    #fileItems(): ContentMenuItem[] {
        return this.$codeFiles().map(({ file, folder }) => ({
            label: file.name,
            note: [folder, file.canEdit === false && this.#text('uve.contentlet.tools.view.only')]
                .filter(Boolean)
                .join(', '),
            command: () => this.#contentEditor.uveEditSourceRequested(file)
        }));
    }

    #addItems(into: ActionPayload): ContentMenuItem[] {
        return (
            [
                ['content', 'content'],
                ['Widget', 'widget'],
                ['form', 'form']
            ] as const
        ).map(([label, type]) => ({
            label: this.#text(label),
            command: () => this.#contentEditor.uveAddContentRequested({ type, into })
        }));
    }

    #moveItems(payload: ActionPayload): ContentMenuItem[] {
        const siblings = payload.container?.contentletsId ?? [];
        const index = siblings.indexOf(payload.contentlet?.identifier ?? '');

        if (siblings.length < 2 || index === -1) {
            return [];
        }

        return [
            { separator: true },
            {
                label: this.#text('uve.layout.move.up'),
                symbol: 'arrow_upward',
                disabled: index === 0,
                command: () => this.moveContent.emit({ payload, direction: 'up' })
            },
            {
                label: this.#text('uve.layout.move.down'),
                symbol: 'arrow_downward',
                disabled: index === siblings.length - 1,
                command: () => this.moveContent.emit({ payload, direction: 'down' })
            }
        ];
    }

    #layoutItems({ container }: ActionPayload): ContentMenuItem[] {
        const { layout, containers } = this.#store.pageAsset() ?? {};
        const place = columnOf(layout?.body?.rows ?? [], container, containerNames(containers));

        if (!place || !this.#store.editorCanEditLayout()) {
            return [];
        }

        return [
            { separator: true },
            {
                label: this.#text('uve.contentlet.tools.select.column'),
                symbol: 'view_column',
                command: () => this.#store.layoutSelect(place)
            },
            {
                label: this.#text('uve.contentlet.tools.select.row'),
                symbol: 'table_rows',
                command: () => this.#store.layoutSelect({ row: place.row })
            }
        ];
    }

    /** Opens the panel on a tab. The menu can be older than the permission, so it checks again. */
    #openPanel(tab: UVE_EDIT_PANEL_TABS): void {
        if (this.$canEdit()) {
            this.#store.setEditPanelOpen(true);
            this.#store.editorSetEditPanelTab(tab);
        }
    }

    /**
     * Asks for the full content editor. Sends the container along, so that content on more than one
     * page is first offered as a copy on this page only.
     */
    #openFullEditor({ contentlet, container }: ActionPayload): void {
        if (contentlet?.inode && this.$canEdit()) {
            this.#contentEditor.uveEditContentRequested({ contentlet, forkFrom: container });
        }
    }

    #showMenu(
        menu: { type: ContentMenu; into?: ActionPayload },
        { x, y }: { x: number; y: number }
    ) {
        this.#menu.set(menu);
        this.$menu().show(new MouseEvent('contextmenu', { clientX: x, clientY: y }));
    }

    #buttonOf({ currentTarget }: Event): HTMLElement | null {
        return (currentTarget as HTMLElement | null)?.querySelector('button') ?? null;
    }

    #under(element: Element | null | undefined): { x: number; y: number } {
        const { left = 0, bottom = 0 } = element?.getBoundingClientRect() ?? {};

        return { x: left, y: bottom + 2 };
    }

    #nameOf(contentlet: ContentletPayload | undefined): string {
        return contentlet?.contentType === TEMP_EMPTY_CONTENTLET_TYPE
            ? this.#text('uve.no-content-type')
            : (contentlet?.contentType ?? '');
    }

    #text(key: string): string {
        return this.#dotMessageService.get(key);
    }

    /** The page reports its own pixels, and the tools are the same size at any zoom. */
    #toScreen(box: LayoutBox | null | undefined): LayoutBox | null {
        const zoom = this.#store.$viewZoomFactor();

        return box
            ? {
                  x: box.x * zoom,
                  y: box.y * zoom,
                  width: box.width * zoom,
                  height: box.height * zoom
              }
            : null;
    }
}

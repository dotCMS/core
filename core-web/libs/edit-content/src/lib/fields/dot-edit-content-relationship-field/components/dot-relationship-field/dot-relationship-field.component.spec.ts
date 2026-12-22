import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { EMPTY, Subject } from 'rxjs';
import { Mock, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { AbstractControl, FormControl, NgControl } from '@angular/forms';

import { DialogService } from 'primeng/dynamicdialog';
import { Menu } from 'primeng/menu';

import { DotHttpErrorManagerService, DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet } from '@dotcms/dotcms-models';
import { DotSidePanelService } from '@dotcms/ui';
import {
    createFakeContentlet,
    createFakeLanguage,
    createFakeRelationshipField
} from '@dotcms/utils-testing';

import { DotRelationshipFieldComponent } from './dot-relationship-field.component';

import { DotOpenContentEvent } from '../../../../models/dot-open-content-event.model';
import { DotEditContentService } from '../../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../../../store/edit-content.store';
import { expectFieldLoading } from '../../../shared/testing/field-loading.testing';
import { TableColumn } from '../../models/relationship.models';
import { RelationshipFieldService } from '../../store/relationship-field.service';
import { RelationshipFieldStore } from '../../store/relationship-field.store';

// Renders as "English (en-us)" via LanguagePipe, the same label the Add Relationships picker shows.
const ENGLISH_LANGUAGE = createFakeLanguage({
    id: 1,
    language: 'English',
    languageCode: 'en',
    isoCode: 'en-us'
});

// A second locale so the by-id lookup is provably keyed on languageId, not just picking the
// first entry.
const SPANISH_LANGUAGE = createFakeLanguage({
    id: 2,
    language: 'Espanol',
    languageCode: 'es',
    isoCode: 'es-es'
});

const LANGUAGE_COLUMN: TableColumn = {
    nameField: 'language',
    header: 'Language',
    type: 'language'
};

const STATUS_COLUMN: TableColumn = {
    nameField: 'status',
    header: 'Status',
    type: 'status'
};

const TITLE_COLUMN: TableColumn = {
    nameField: 'title',
    header: 'Title',
    type: 'title'
};

const FIELD_MOCK = createFakeRelationshipField({
    variable: 'relationshipField'
});

const buildItem = (overrides: Partial<DotCMSContentlet> = {}): DotCMSContentlet =>
    createFakeContentlet({
        title: 'Related item',
        inode: 'inode-1',
        identifier: 'id-1',
        language: ENGLISH_LANGUAGE,
        ...overrides
    });

/**
 * Stands in for the `NgControl` that `formControlName` supplies in production. The field resolves
 * it from its own injector to sync its value and reset the control's dirty state after a
 * programmatic load. Defaults to no control — the same thing `#control()` sees when the field is
 * mounted without a form around it — and tests that need a real (dirty) form assign one.
 */
let ngControlStub: { control: AbstractControl | null };

/**
 * Stands in for the {@link EDIT_CONTENT_HOST} the surrounding chrome provides. The field asks it
 * to open content (`openContent`, #38303) and never decides how itself; `inPlaceNavigation` tells
 * the two chromes apart — `false` for the full-screen route, `true` for a side panel — so tests
 * can show the field asks the same way in both. Defaults to full-screen.
 */
let hostStub: {
    inPlaceNavigation: boolean;
    setContentTitle: Mock;
    addBreadcrumb: Mock;
    goToSavedContent: Mock;
    leaveDeletedContent: Mock;
    goToRestoredVersion: Mock;
    goToRelatedContent: Mock;
    goToCrumb: Mock;
    openContent: Mock;
};

/** Whether anything resolved `DotSidePanelService` while the field was mounted. */
let sidePanelServiceInjected: boolean;

describe('DotRelationshipFieldComponent', () => {
    let spectator: Spectator<DotRelationshipFieldComponent>;

    beforeEach(() => {
        ngControlStub = { control: null };
        hostStub = {
            inPlaceNavigation: false,
            setContentTitle: vi.fn(),
            addBreadcrumb: vi.fn(),
            goToSavedContent: vi.fn(),
            leaveDeletedContent: vi.fn(),
            goToRestoredVersion: vi.fn(),
            goToRelatedContent: vi.fn(),
            goToCrumb: vi.fn(),
            openContent: vi.fn()
        };
    });

    // i18n mock returns the key itself so header/empty-state assertions are deterministic.
    const messageServiceMock = {
        get: vi.fn((key: string) => key)
    };

    const createStoreMock = (overrides: Record<string, unknown> = {}) => {
        const mock = {
            data: vi.fn().mockReturnValue([buildItem()]),
            // Derived from `data` by default so a test that sets one list does not have to remember
            // to set the other; tests about withholding override it explicitly.
            $visibleItems: vi.fn(() => mock.data()),

            showingAll: vi.fn().mockReturnValue(false),
            $canToggleAll: vi.fn().mockReturnValue(false),
            toggleShowAll: vi.fn(),
            columns: vi.fn().mockReturnValue([TITLE_COLUMN, LANGUAGE_COLUMN, STATUS_COLUMN]),
            staticColumns: vi.fn().mockReturnValue(2),

            showThumbnail: vi.fn().mockReturnValue(false),
            isDisabledCreateNewContent: vi.fn().mockReturnValue(false),
            isNewEditorEnabled: vi.fn().mockReturnValue(true),
            selectionMode: vi.fn().mockReturnValue('multiple'),
            // Published by `prepareField` once it has validated the field's raw `relationships`.
            // A loaded store always carries one, which is why the component reads it without
            // guarding.
            relationships: vi.fn().mockReturnValue({ cardinality: 0, isParentField: true }),
            contentType: vi.fn().mockReturnValue({ id: 'ct-1' }),
            formattedRelationship: vi.fn().mockReturnValue('id-1'),
            lastChangeSource: vi.fn().mockReturnValue('load'),
            isLoading: vi.fn().mockReturnValue(false),
            initialize: vi.fn(),
            setData: vi.fn(),
            refreshItem: vi.fn(),
            deleteItem: vi.fn(),
            reorderData: vi.fn(),
            ...overrides
        };

        return mock;
    };

    let storeMock: ReturnType<typeof createStoreMock>;

    /** The side panels this field opened, as the fake service records them. It should open none. */
    let sidePanels: { open: Mock };

    /** What the field last asked its host to open. */
    const openContentEvent = (): DotOpenContentEvent => {
        expect(hostStub.openContent, 'the field asks its host to open content').toHaveBeenCalled();

        return hostStub.openContent.mock.calls.at(-1)?.[0] as DotOpenContentEvent;
    };

    const createComponent = createComponentFactory({
        component: DotRelationshipFieldComponent,
        detectChanges: false,
        // Node-level: this is where the component's own injector looks for NgControl.
        componentProviders: [{ provide: NgControl, useFactory: () => ngControlStub }],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            mockProvider(DotMessageService, messageServiceMock),
            mockProvider(DotEditContentStore, {
                // BaseWrapperField gates required errors on this.
                hasAttemptedSubmit: vi.fn().mockReturnValue(false),
                contentType: vi.fn().mockReturnValue(null),
                currentLocale: vi.fn().mockReturnValue(null),
                isCopyingLocale: vi.fn().mockReturnValue(false),
                contentlet: vi.fn().mockReturnValue(null),
                translationSourceInode: vi.fn().mockReturnValue(null),
                // Every system language, which is what the endpoint behind this slice returns.
                locales: vi.fn().mockReturnValue([ENGLISH_LANGUAGE, SPANISH_LANGUAGE])
            }),
            mockProvider(DialogService, {
                // The component pipes `dialogRef.onClose` straight after open(), so a
                // bare vi.fn() returning undefined made it dereference nothing. An
                // EMPTY onClose keeps the dialog open forever from the component's point
                // of view, which is what "opened and not yet closed" means here.
                open: vi.fn().mockReturnValue({ onClose: EMPTY })
            }),
            { provide: EDIT_CONTENT_HOST, useFactory: () => hostStub },
            // Read per creation, so each test starts with no panels opened. Records whether the
            // field asked for it at all: a field never opens panels itself (#38303).
            {
                provide: DotSidePanelService,
                useFactory: () => {
                    sidePanelServiceInjected = true;

                    return sidePanels;
                }
            }
        ]
    });

    const setup = (storeOverrides: Record<string, unknown> = {}) => {
        sidePanels = { open: vi.fn(() => ({ close: vi.fn() })) };
        sidePanelServiceInjected = false;
        storeMock = createStoreMock(storeOverrides);
        spectator = createComponent({
            providers: [{ provide: RelationshipFieldStore, useValue: storeMock }],
            detectChanges: false
        });
        // The inputs are declared with aliases (`$field` → `field`), so they are set by their
        // public binding name; `createComponent`'s `props` is typed by the class member names.
        spectator.setInput({
            field: FIELD_MOCK,
            contentlet: buildItem(),
            hasError: false,
            isRequired: false
        });
        spectator.detectChanges();
    };

    describe('re-initialisation from the contentlet (R5, #38724)', () => {
        beforeEach(() => {
            setup();
            expect(storeMock.initialize).toHaveBeenCalledTimes(1);
        });

        it('should keep the unsaved relationship edits when only the lock state changes', () => {
            // Lock / Unlock / Release Lock replace the contentlet with the same values plus
            // new lock fields (lock.feature.ts). Re-initialising here would restore the saved
            // relationships over whatever the user added or removed.
            spectator.setInput('contentlet', {
                ...spectator.component.$contentlet(),
                locked: true,
                lockedBy: 'other-user',
                lockedByName: 'Other User',
                lockedOn: '2026-11-25T10:00:00Z'
            });
            spectator.detectChanges();

            expect(storeMock.initialize).toHaveBeenCalledTimes(1);
        });

        it('should re-initialise when another version of the content is loaded', () => {
            spectator.setInput('contentlet', {
                ...spectator.component.$contentlet(),
                inode: 'another-inode'
            });
            spectator.detectChanges();

            expect(storeMock.initialize).toHaveBeenCalledTimes(2);
        });

        it('should re-initialise when the server changed the relationship on the same version', () => {
            spectator.setInput('contentlet', {
                ...spectator.component.$contentlet(),
                [FIELD_MOCK.variable]: [buildItem({ identifier: 'related-by-the-server' })]
            });
            spectator.detectChanges();

            expect(storeMock.initialize).toHaveBeenCalledTimes(2);
        });
    });

    describe('Locales column', () => {
        beforeEach(() => setup());

        /**
         * AC-209 — a relationship's value is the list of related contentlets, so no single control
         * can carry `<label for>`. The widget names itself from the field label instead.
         */
        it('should expose itself as a group named by the field label', () => {
            expect(spectator.element.getAttribute('role')).toBe('group');
            expect(spectator.element.getAttribute('aria-labelledby')).toBe(
                'label-' + FIELD_MOCK.variable
            );
        });

        it('should render the Locales header using the table language key', () => {
            const localeHeader = spectator.query(byTestId('relationship-locale-header'));
            expect(localeHeader).toBeTruthy();
            expect(localeHeader.textContent.trim()).toContain(
                'dot.file.relationship.field.table.language'
            );
        });

        it('should render the locale value as a p-tag, not plain text', () => {
            const localeTag = spectator.query(byTestId('relationship-locale-tag'));
            expect(localeTag).toBeTruthy();
            expect(localeTag.textContent).toContain('English');
        });

        it('should label the locale with its name and full ISO code, as the picker does', () => {
            const localeTag = spectator.query(byTestId('relationship-locale-tag'));
            expect(localeTag?.textContent?.trim()).toBe('English (en-us)');
        });
    });

    describe('Status column header alignment', () => {
        beforeEach(() => setup());

        it('should right-align the status header so it lines up with the chips', () => {
            const statusHeader = spectator.query(byTestId('relationship-status-header'));
            expect(statusHeader).toBeTruthy();
            expect(statusHeader).toHaveClass('text-right!');
            expect(statusHeader).not.toHaveClass('text-left');
        });
    });

    describe('Loading state', () => {
        const addButton = () =>
            spectator.query(byTestId('relationship-add-button'))?.querySelector('button');
        /**
         * Opens the "+" menu and clicks its "existing content" entry. The menu is opened from its
         * component because a loading field's "+" button is disabled and cannot open it.
         */
        const clickExistingContentItem = () => {
            spectator.query(Menu)?.show({ currentTarget: addButton() } as unknown as Event);
            spectator.detectChanges();
            const item = document.querySelector<HTMLElement>(
                '[data-automationid="relationship-existing-content-item"]'
            );

            expect(item, 'the menu renders its "existing content" entry').toBeTruthy();
            spectator.click(item as HTMLElement);
            spectator.detectChanges();
        };
        /** The widget renders without `dot-card-field`, so there is no `aria-busy` to check. */
        const SKELETON = { busyOn: null, skeleton: 'relationship-skeleton-row' } as const;

        describe('while the related items load', () => {
            // As the real store is while it loads: `initialize` has reset the columns, which only
            // arrive with the load's answer.
            beforeEach(() =>
                setup({
                    isLoading: vi.fn().mockReturnValue(true),
                    columns: vi.fn().mockReturnValue([]),
                    data: vi.fn().mockReturnValue([]),
                    formattedRelationship: vi.fn().mockReturnValue('')
                })
            );

            // The e2e row helpers tell related items from placeholders by this test id: an
            // unmarked placeholder row reads as an empty related item.
            it('should show three skeleton body rows, with nothing to drag and no empty message', () => {
                expectFieldLoading(spectator, { ...SKELETON, busy: true });
                expect(spectator.component.$isLoading()).toBe(true);
                expect(spectator.queryAll(byTestId('relationship-skeleton-row'))).toHaveLength(3);
                expect(spectator.queryAll(byTestId('relationship-row'))).toHaveLength(0);
                expect(spectator.queryAll(byTestId('relationship-drag-handle'))).toHaveLength(0);
                expect(spectator.query(byTestId('relationship-field-empty'))).toBeNull();
            });

            it('should keep the usual header: Title, Language and Status, then the "+" cell', () => {
                expect(spectator.query(byTestId('relationship-title-header'))).toBeTruthy();
                expect(spectator.query(byTestId('relationship-locale-header'))).toBeTruthy();
                expect(spectator.query(byTestId('relationship-status-header'))).toBeTruthy();
                expect(
                    spectator
                        .query(byTestId('relationship-actions-header'))
                        ?.querySelector('[data-testid="relationship-add-button"]')
                ).toBeTruthy();
            });

            it('should fill every skeleton row with a title, a language and a status placeholder', () => {
                const rows = spectator.queryAll(byTestId('relationship-skeleton-row'));

                expect(rows).toHaveLength(3);
                rows.forEach((row) => {
                    expect(
                        row.querySelectorAll('[data-testid="relationship-skeleton-title"]')
                    ).toHaveLength(1);
                    expect(
                        row.querySelectorAll('[data-testid="relationship-skeleton-language"]')
                    ).toHaveLength(1);
                    expect(
                        row.querySelectorAll('[data-testid="relationship-skeleton-status"]')
                    ).toHaveLength(1);
                });
            });

            it('should disable the "+" button, both entries of its menu and the relate link', () => {
                expect(addButton()?.disabled).toBe(true);
                expect(spectator.component.$menuItems().every((item) => item.disabled)).toBe(true);
                expect(spectator.query(byTestId('relationship-empty-relate-link'))).toBeNull();
            });

            it('should not open the existing-content dialog from its menu entry', () => {
                clickExistingContentItem();

                expect(spectator.inject(DialogService).open).not.toHaveBeenCalled();
            });

            it('should render no remove button to click', () => {
                expect(spectator.queryAll(byTestId('relationship-delete-button'))).toHaveLength(0);
                expect(storeMock.deleteItem).not.toHaveBeenCalled();
            });
        });

        // The opposite state of the blocked actions above, so they cannot pass vacuously.
        describe('once loaded', () => {
            beforeEach(() => setup());

            it('should open the existing-content dialog from its menu entry', () => {
                clickExistingContentItem();

                expect(spectator.inject(DialogService).open).toHaveBeenCalledTimes(1);
            });

            it('should remove an item from its remove button', () => {
                const removeButton = spectator
                    .query(byTestId('relationship-delete-button'))
                    ?.querySelector('button');

                expect(removeButton, 'the remove button renders').toBeTruthy();
                spectator.click(removeButton as HTMLButtonElement);

                expect(storeMock.deleteItem).toHaveBeenCalledWith('inode-1');
            });
        });

        it('should render the items and enable the "+" button once loaded', () => {
            setup();

            expectFieldLoading(spectator, { ...SKELETON, busy: false });
            expect(addButton()?.disabled).toBe(false);
        });

        it("should keep today's disabled look when ready and the form is disabled", () => {
            setup();
            spectator.component.setDisabledState(true);
            spectator.detectChanges();

            expectFieldLoading(spectator, { ...SKELETON, busy: false });
            expect(addButton()?.disabled).toBe(true);
            expect(spectator.query(byTestId('relationship-drag-handle'))).toBeNull();
        });

        // With the real store: a save, a workflow action or a reload hands down a new version of
        // the content and the field re-initialises from it. Only the first load shows skeletons.
        describe('first load only, with the real store', () => {
            const FIRST = buildItem({ inode: 'rel-1', identifier: 'rel-1', title: 'First' });
            const SECOND = buildItem({ inode: 'rel-2', identifier: 'rel-2', title: 'Second' });
            const parentWith = (inode: string, items: DotCMSContentlet[]) =>
                ({
                    ...buildItem({ inode, identifier: 'parent' }),
                    [FIELD_MOCK.variable]: items
                }) as DotCMSContentlet;

            /** One pending answer per `prepareField` call, answered by the test. */
            let answers: Subject<unknown>[];
            let control: FormControl<string | null>;
            let written: string[];

            const answer = (data: DotCMSContentlet[]) => {
                answers.at(-1)?.next({
                    contentType: null,
                    isNewEditorEnabled: true,
                    relationships: { cardinality: 0, isParentField: true },
                    selectionMode: 'multiple',
                    columns: [TITLE_COLUMN],
                    data
                });
                spectator.detectChanges();
            };
            const rowTitles = () =>
                spectator
                    .queryAll(byTestId('relationship-navigate-link'))
                    .map((link) => link.textContent?.trim());

            beforeEach(() => {
                answers = [];
                written = [];
                control = new FormControl<string | null>(null);
                ngControlStub = { control };
                sidePanels = { open: vi.fn(() => ({ close: vi.fn() })) };
                spectator = createComponent({
                    providers: [
                        { provide: RelationshipFieldStore, useClass: RelationshipFieldStore },
                        mockProvider(RelationshipFieldService, {
                            prepareField: vi.fn(() => {
                                const pending = new Subject<unknown>();
                                answers.push(pending);

                                return pending.asObservable();
                            })
                        }),
                        mockProvider(DotHttpErrorManagerService),
                        mockProvider(DotEditContentService)
                    ],
                    detectChanges: false
                });
                // What `formControlName` wires up: a view change writes the value and dirties it.
                spectator.component.registerOnChange((value: string) => {
                    written.push(value);
                    control.setValue(value);
                    control.markAsDirty();
                });
                spectator.component.registerOnTouched(vi.fn());
                spectator.setInput({
                    field: FIELD_MOCK,
                    contentlet: parentWith('v1', [FIRST]),
                    hasError: false,
                    isRequired: false
                });
                spectator.detectChanges();
            });

            it('should show the skeleton rows on the first load, then the related items', () => {
                expectFieldLoading(spectator, { ...SKELETON, busy: true });

                answer([FIRST]);

                expectFieldLoading(spectator, { ...SKELETON, busy: false });
                expect(rowTitles()).toEqual(['First']);
            });

            it('should keep the rows, without skeletons, while a later re-init refreshes them', () => {
                answer([FIRST]);

                spectator.setInput('contentlet', parentWith('v2', [FIRST, SECOND]));
                spectator.detectChanges();

                expect(answers).toHaveLength(2);
                expectFieldLoading(spectator, { ...SKELETON, busy: false });
                expect(spectator.component.$isLoading()).toBe(false);
                expect(rowTitles()).toEqual(['First']);

                answer([FIRST, SECOND]);

                expect(rowTitles()).toEqual(['First', 'Second']);
            });

            it('should never blank the value or dirty the control across a re-init', () => {
                answer([FIRST]);
                const afterFirstLoad = [...written];

                spectator.setInput('contentlet', parentWith('v2', [FIRST, SECOND]));
                spectator.detectChanges();

                expect(written).toEqual(afterFirstLoad);
                expect(control.value).toBe('rel-1');
                expect(control.pristine).toBe(true);

                answer([FIRST, SECOND]);

                expect(control.value).toBe('rel-1,rel-2');
                expect(control.pristine).toBe(true);
            });

            it('should end the first load when it fails, and not show skeletons after it', () => {
                answers.at(-1)?.error(new Error('boom'));
                spectator.detectChanges();

                expectFieldLoading(spectator, { ...SKELETON, busy: false });

                spectator.setInput('contentlet', parentWith('v2', [FIRST]));
                spectator.detectChanges();

                expectFieldLoading(spectator, { ...SKELETON, busy: false });
            });
        });
    });

    describe('Empty state', () => {
        beforeEach(() =>
            setup({
                data: vi.fn().mockReturnValue([]),
                formattedRelationship: vi.fn().mockReturnValue('')
            })
        );

        /** The table's icons are Material Symbols (#37958). */
        it('should draw the empty-state folder as a Material Symbol', () => {
            const emptyState = spectator.query(byTestId('relationship-field-empty'));
            const glyph = emptyState?.querySelector('.material-symbols-outlined');

            expect(emptyState?.querySelector('.pi')).toBeNull();
            expect(glyph).toHaveText('folder_open');
            expect(glyph).toHaveAttribute('aria-hidden', 'true');
        });

        it('should render the empty-state message and relate link', () => {
            const emptyState = spectator.query(byTestId('relationship-field-empty'));
            expect(emptyState).toBeTruthy();
            expect(emptyState.textContent).toContain('dot.file.relationship.field.empty.message');

            const relateLink = spectator.query(byTestId('relationship-empty-relate-link'));
            expect(relateLink).toBeTruthy();
            expect(relateLink.textContent.trim()).toContain(
                'dot.file.relationship.field.empty.relate.link'
            );
        });

        it('should open the existing-content dialog when the relate link is clicked', () => {
            const dialogService = spectator.inject(DialogService);
            spectator.click(byTestId('relationship-empty-relate-link'));
            expect(dialogService.open).toHaveBeenCalled();
        });

        it('wires the "New content" menu item to the create-new action', () => {
            // The menu item is the user-facing trigger; verify it calls the action (rather than
            // only exercising the method directly elsewhere).
            const createSpy = vi
                .spyOn(spectator.component, 'showCreateNewContentDialog')
                .mockResolvedValue();

            spectator.component.$menuItems()[1].command?.(undefined as never);

            expect(createSpy).toHaveBeenCalledTimes(1);
        });
    });

    // A field never opens panels itself: the host does (#38303, R8).
    it('never asks for the side-panel service', () => {
        setup();

        expect(sidePanelServiceInjected).toBe(false);
    });

    /**
     * "New content" asks the editor's host to create the related type (#38303, R8). The host opens
     * the panel; the field only places what it saves. A panel reports every save, not only the
     * last one, so the reply is an upsert (FR-030): the first save adds the row, later saves of the
     * same content refresh it.
     */
    describe('create new (asks the host to create related content)', () => {
        const RELATED_TYPE = { id: 'ct-1', variable: 'RelatedType', name: 'Related Type' };

        /** The related list, as the store holds it: `setData` and `refreshItem` change it. */
        let rows: DotCMSContentlet[];

        beforeEach(() => {
            rows = [buildItem()];
            setup({
                contentType: vi.fn().mockReturnValue(RELATED_TYPE),
                data: vi.fn(() => rows),
                setData: vi.fn((items: DotCMSContentlet[]) => (rows = items)),
                refreshItem: vi.fn(
                    (saved: DotCMSContentlet) =>
                        (rows = rows.map((row) =>
                            row.identifier === saved.identifier ? saved : row
                        ))
                )
            });
        });

        /** Starts a create and returns the save handler the field gave its host. */
        const createRelated = async (): Promise<(contentlet: DotCMSContentlet) => void> => {
            await spectator.component.showCreateNewContentDialog();
            const { onSaved } = openContentEvent();

            expect(onSaved, 'the field hands the host a save handler').toEqual(
                expect.any(Function)
            );

            return onSaved as (contentlet: DotCMSContentlet) => void;
        };

        it('asks the host to create the related type, joined to this relationship', async () => {
            await spectator.component.showCreateNewContentDialog();

            expect(hostStub.openContent).toHaveBeenCalledWith(
                expect.objectContaining({
                    request: {
                        mode: 'new',
                        contentType: 'RelatedType',
                        title: 'contenttypes.content.create.contenttype',
                        relationship: {
                            parentContentletId: 'inode-1',
                            relationshipName: 'relationshipField',
                            isParent: true
                        }
                    },
                    source: 'relationship',
                    onSaved: expect.any(Function)
                })
            );
        });

        it('opens no dialog and no panel itself', async () => {
            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockClear();

            await spectator.component.showCreateNewContentDialog();

            expect(dialogService.open).not.toHaveBeenCalled();
            expect(sidePanels.open.mock.calls.length).toBe(0);
        });

        it('adds the created content on its first save, with its language resolved', async () => {
            const onSaved = await createRelated();

            // What a workflow action actually returns: `languageId`, no `language` object. Passed
            // through as-is the new row's Locales cell stays blank until the parent is saved.
            onSaved(
                buildItem({
                    inode: 'created-inode',
                    identifier: 'created-id',
                    title: 'Just created',
                    language: undefined,
                    languageId: 1
                })
            );

            expect(storeMock.setData).toHaveBeenCalledTimes(1);
            expect(storeMock.setData).toHaveBeenCalledWith([
                expect.objectContaining({ identifier: 'id-1' }),
                expect.objectContaining({ identifier: 'created-id', language: ENGLISH_LANGUAGE })
            ]);
            expect(storeMock.refreshItem).not.toHaveBeenCalled();
        });

        it('refreshes that row on a later save, so the list keeps one item of it', async () => {
            const onSaved = await createRelated();

            onSaved(buildItem({ inode: 'created-1', identifier: 'created-id', title: 'Draft' }));
            onSaved(buildItem({ inode: 'created-2', identifier: 'created-id', title: 'Renamed' }));

            expect(storeMock.setData).toHaveBeenCalledTimes(1);
            expect(storeMock.refreshItem).toHaveBeenCalledWith(
                expect.objectContaining({ identifier: 'created-id', title: 'Renamed' })
            );
            expect(rows.filter((row) => row.identifier === 'created-id')).toEqual([
                expect.objectContaining({ title: 'Renamed' })
            ]);
        });
    });

    describe('create new for a related type on the legacy editor', () => {
        beforeEach(() => setup({ isNewEditorEnabled: vi.fn().mockReturnValue(false) }));

        it('stays disabled', () => {
            expect(spectator.component.$menuItems()[1].disabled).toBe(true);
        });
    });

    describe('Disabled state', () => {
        beforeEach(() => {
            setup({
                data: vi.fn().mockReturnValue([]),
                formattedRelationship: vi.fn().mockReturnValue('')
            });
            spectator.component.setDisabledState(true);
            spectator.detectChanges();
        });

        it('should hide the relate link when the field is disabled', () => {
            expect(spectator.query(byTestId('relationship-empty-relate-link'))).toBeFalsy();
        });

        it('should not render the suffix when disabled, leaving only the base message', () => {
            const emptyState = spectator.query(byTestId('relationship-field-empty'));
            expect(emptyState.textContent).toContain('dot.file.relationship.field.empty.message');
            // The suffix lives inside the same @if(!isDisabled) block as the link,
            // so the disabled state must not render "or click the + button.".
            expect(emptyState.textContent).not.toContain(
                'dot.file.relationship.field.empty.message.suffix'
            );
        });
    });

    describe('Horizontal scrolling', () => {
        beforeEach(() => setup());

        it('should render a PrimeNG scrollable table so extra columns are not clipped', () => {
            const table = spectator.query(byTestId('relationship-field-table'));
            expect(table).toBeTruthy();
            expect(table.classList).toContain('p-datatable-scrollable');
        });
    });

    describe('Summary template', () => {
        it('should not render hint or error text inside the table summary', () => {
            setup({ totalPages: vi.fn().mockReturnValue(1) });

            const hint = spectator.query(byTestId(`hint-${FIELD_MOCK.variable}`));
            expect(hint).toBeFalsy();
        });
    });

    describe('Form control contract', () => {
        beforeEach(() => setup());

        it('should register the onChange/onTouched callbacks without throwing', () => {
            const onChangeSpy = vi.fn();
            const onTouchedSpy = vi.fn();

            expect(() => {
                spectator.component.registerOnChange(onChangeSpy);
                spectator.component.registerOnTouched(onTouchedSpy);
            }).not.toThrow();
        });

        it('should toggle the disabled signal via setDisabledState', () => {
            spectator.component.setDisabledState(true);
            expect(spectator.component.$isDisabled()).toBe(true);

            spectator.component.setDisabledState(false);
            expect(spectator.component.$isDisabled()).toBe(false);
        });
    });

    describe('Touched state on value sync', () => {
        // Dirty/touched is driven by the store's `lastChangeSource`: a user-driven
        // change (relate/remove/reorder) marks the control touched; a programmatic
        // 'load' sync (initial load / locale re-init) must NOT, so a required empty
        // field shows no validation error on render and the unsaved-changes guard
        // does not fire on a content the user never touched.
        let onChangeSpy: Mock;
        let onTouchedSpy: Mock;

        const setupWithSource = (source: 'load' | 'user') => {
            setup({
                data: vi.fn().mockReturnValue([]),
                formattedRelationship: vi.fn().mockReturnValue(''),
                lastChangeSource: vi.fn().mockReturnValue(source)
            });

            onChangeSpy = vi.fn();
            onTouchedSpy = vi.fn();
            spectator.component.registerOnChange(onChangeSpy);
            spectator.component.registerOnTouched(onTouchedSpy);
        };

        it('should mark the control touched on a user-driven change', () => {
            setupWithSource('user');

            spectator.component.updateValueField('id-1');
            spectator.flushEffects();

            expect(onChangeSpy).toHaveBeenLastCalledWith('id-1');
            expect(onTouchedSpy).toHaveBeenCalled();
        });

        it('should NOT mark the control touched on a programmatic load sync', () => {
            setupWithSource('load');

            spectator.component.updateValueField('id-1');
            spectator.flushEffects();

            expect(onChangeSpy).toHaveBeenLastCalledWith('id-1');
            expect(onTouchedSpy).not.toHaveBeenCalled();
        });
    });

    /**
     * A related item's title asks the editor's host to open it (#38303, R8). The host decides how:
     * a panel over the full-screen editor, or an in-place reload with a breadcrumb inside a panel.
     * The field asks the same way in both chromes, and neither opens panels nor navigates itself.
     */
    describe('openRelated (asks the host to open the related content)', () => {
        const CURRENT = { inode: 'current-inode', title: 'Current content' };
        const RELATED = buildItem({
            inode: 'related-inode',
            identifier: 'related-id',
            title: 'Related content'
        });

        /**
         * Mounts the field as it is presented in one of the two editor chromes: `false` for the
         * full-screen route, `true` for a side panel.
         */
        const setupIn = (inPlaceNavigation: boolean) => {
            hostStub.inPlaceNavigation = inPlaceNavigation;
            setup({ data: vi.fn().mockReturnValue([RELATED]) });
            (spectator.inject(DotEditContentStore).contentlet as Mock).mockReturnValue(CURRENT);
        };

        describe.each([
            ['the full-screen editor', false],
            ['a side panel', true]
        ])('from %s', (_chrome, inPlaceNavigation) => {
            beforeEach(() => setupIn(inPlaceNavigation));

            it('asks the host to open the clicked item for editing, as a relationship', async () => {
                await spectator.component.openRelated(RELATED);

                expect(hostStub.openContent).toHaveBeenCalledWith(
                    expect.objectContaining({
                        request: {
                            mode: 'edit',
                            inode: 'related-inode',
                            title: 'Related content',
                            // Lets a side panel stack a legacy-editor item (#38664).
                            contentType: RELATED.contentType
                        },
                        source: 'relationship',
                        onSaved: expect.any(Function)
                    })
                );
            });

            it('neither navigates nor opens a panel itself', async () => {
                await spectator.component.openRelated(RELATED);

                expect(hostStub.goToRelatedContent).not.toHaveBeenCalled();
                expect(hostStub.goToCrumb).not.toHaveBeenCalled();
                expect(sidePanels.open.mock.calls.length).toBe(0);
            });
        });

        /** The host calls the field back on every save of the content it opened. */
        describe('a save of the related item', () => {
            beforeEach(() => setupIn(false));

            /** Opens the related item and hands its save back, as the host would. */
            const saveRelated = async (saved: DotCMSContentlet): Promise<void> => {
                await spectator.component.openRelated(RELATED);
                const { onSaved } = openContentEvent();

                expect(onSaved, 'the field hands the host a save handler').toEqual(
                    expect.any(Function)
                );
                onSaved?.(saved);
            };

            it('refreshes the edited row by identifier', async () => {
                const saved = buildItem({
                    inode: 'new-inode-after-save',
                    identifier: 'related-id',
                    title: 'Related content (edited)'
                });

                await saveRelated(saved);

                // Handed to the store's in-place replace, which marks it a load so it never
                // dirties the form, rather than setData, which is a user change.
                expect(storeMock.refreshItem).toHaveBeenCalledWith(saved);
                expect(storeMock.setData).not.toHaveBeenCalled();
            });

            it('resolves the language of the refreshed row so the Locales column still renders', async () => {
                // A workflow action returns `languageId` but no `language` object, so passing it
                // straight through would blank the Locales column until the parent is saved.
                await saveRelated(
                    buildItem({
                        inode: 'new-inode-after-save',
                        identifier: 'related-id',
                        title: 'Related content (edited)',
                        language: undefined,
                        languageId: 2
                    })
                );

                expect(storeMock.refreshItem).toHaveBeenCalledWith(
                    expect.objectContaining({
                        inode: 'new-inode-after-save',
                        language: SPANISH_LANGUAGE
                    })
                );
            });

            it('leaves an already-resolved language untouched', async () => {
                await saveRelated(
                    buildItem({
                        identifier: 'related-id',
                        language: ENGLISH_LANGUAGE,
                        languageId: 1
                    })
                );

                expect(storeMock.refreshItem).toHaveBeenCalledWith(
                    expect.objectContaining({ language: ENGLISH_LANGUAGE })
                );
            });

            it('leaves the row as-is when the language id matches no known locale', async () => {
                await saveRelated(
                    buildItem({
                        identifier: 'related-id',
                        language: undefined,
                        languageId: 999
                    })
                );

                // Blank column beats a wrong locale.
                expect(storeMock.refreshItem).toHaveBeenCalledWith(
                    expect.objectContaining({ language: undefined })
                );
            });

            it('forwards the save to the store, which ignores an unrelated identifier', async () => {
                // Whether the row exists is the store's call (covered in its own spec); the
                // component's job is only to resolve the language and hand it over.
                await saveRelated(buildItem({ identifier: 'someone-else' }));

                expect(storeMock.refreshItem).toHaveBeenCalledWith(
                    expect.objectContaining({ identifier: 'someone-else' })
                );
                expect(storeMock.setData).not.toHaveBeenCalled();
            });
        });

        describe('when there is nothing to open', () => {
            beforeEach(() => setupIn(false));

            it('asks nothing when the field is disabled (not navigable)', async () => {
                spectator.component.setDisabledState(true);
                spectator.detectChanges();

                await spectator.component.openRelated(buildItem({ inode: 'related-inode' }));

                expect(hostStub.openContent).not.toHaveBeenCalled();
            });

            it('asks nothing for the content already open', async () => {
                await spectator.component.openRelated(buildItem({ inode: CURRENT.inode }));

                expect(hostStub.openContent).not.toHaveBeenCalled();
            });

            it('asks nothing when the item has no inode', async () => {
                await spectator.component.openRelated(buildItem({ inode: undefined }));

                expect(hostStub.openContent).not.toHaveBeenCalled();
            });
        });
    });

    /**
     * US2 / T028 — the two states in which the picker must not be reachable at all.
     *
     * Both already hold today; these are regression guards for the refactor, not new behaviour.
     * They matter because the dialog is being replaced wholesale, and "the add button still opens
     * something" is an easy thing to keep while losing the guard in front of it.
     */
    describe('the picker title', () => {
        /** The dialog is titled "Select {type}", so it needs the target type's name. */
        it('hands the picker the target content type name', () => {
            setup({ contentType: vi.fn().mockReturnValue({ id: 'ct-1', name: 'Activity' }) });
            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockClear();

            spectator.component.showExistingContentDialog();

            expect(dialogService.open).toHaveBeenCalledWith(
                expect.anything(),
                expect.objectContaining({
                    data: expect.objectContaining({
                        contentTypeId: 'ct-1',
                        contentTypeName: 'Activity'
                    })
                })
            );
        });
    });

    describe('the picker language', () => {
        const pickerLanguageId = () => {
            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockClear();

            spectator.component.showExistingContentDialog();

            return (dialogService.open as Mock).mock.calls[0][1].data.contentletContext.languageId;
        };

        beforeEach(() => {
            setup({ contentType: vi.fn().mockReturnValue({ id: 'ct-1', name: 'Activity' }) });
            spectator.setInput('contentlet', buildItem({ languageId: ENGLISH_LANGUAGE.id }));
        });

        afterEach(() => {
            const editStore = spectator.inject(DotEditContentStore);
            (editStore.currentLocale as unknown as Mock).mockReturnValue(null);
            (editStore.isCopyingLocale as unknown as Mock).mockReturnValue(false);
        });

        it('uses the language of the contentlet', () => {
            expect(pickerLanguageId()).toBe(ENGLISH_LANGUAGE.id);
        });

        it('uses the new language while a translation still holds the source contentlet', () => {
            const editStore = spectator.inject(DotEditContentStore);
            (editStore.currentLocale as unknown as Mock).mockReturnValue(SPANISH_LANGUAGE);
            (editStore.isCopyingLocale as unknown as Mock).mockReturnValue(true);

            expect(pickerLanguageId()).toBe(SPANISH_LANGUAGE.id);
        });
    });

    describe('when the picker must not open (US2)', () => {
        it('does not open a dialog when the field is disabled', () => {
            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockClear();

            spectator.component.setDisabledState(true);
            spectator.component.showExistingContentDialog();

            expect(dialogService.open).not.toHaveBeenCalled();
        });

        it('offers no enabled add affordance once a single-cardinality field holds its item', () => {
            storeMock.isDisabledCreateNewContent.mockReturnValue(true);
            spectator.detectChanges();

            expect(spectator.component.$menuItems().every((menuItem) => menuItem.disabled)).toBe(
                true
            );
        });
    });

    /**
     * US4 — no paging control, and a Show all / Show less toggle instead.
     *
     * The two lists in #37192 are different lists: the *picker* keeps its paging; this one, the
     * related content inside the form, loses it so a drag can reach any pair of rows.
     */
    describe('the related list has no paging (US4)', () => {
        const rows = (n: number) =>
            Array.from({ length: n }, (_, i) => buildItem({ inode: `inode-${i}` }));

        it('renders no paging control for a short list', () => {
            setup({ data: vi.fn().mockReturnValue(rows(3)) });

            expect(spectator.query(byTestId('relationship-table-pagination'))).toBeNull();
        });

        it('renders no paging control for a list longer than the old page size', () => {
            setup({
                data: vi.fn().mockReturnValue(rows(95)),
                $visibleItems: vi.fn().mockReturnValue(rows(40)),
                $canToggleAll: vi.fn().mockReturnValue(true)
            });

            expect(spectator.query(byTestId('relationship-table-pagination'))).toBeNull();
        });

        it('offers no toggle when everything is on screen', () => {
            setup({ data: vi.fn().mockReturnValue(rows(12)) });

            expect(spectator.query(byTestId('relationship-show-all'))).toBeNull();
        });

        /**
         * The count is on "Show all" because that is the decision needing a number — how much is
         * hidden. It reads the whole list, not the withheld remainder: "Show all (95)" is what the
         * editor gets, not "Show all (55)".
         */
        it('offers Show all with the total count while rows are withheld', () => {
            setup({
                data: vi.fn().mockReturnValue(rows(95)),
                $visibleItems: vi.fn().mockReturnValue(rows(40)),
                $canToggleAll: vi.fn().mockReturnValue(true)
            });

            const toggle = spectator.query(byTestId('relationship-show-all'));

            expect(toggle?.textContent).toContain('95');
            expect(toggle?.getAttribute('aria-expanded')).toBe('false');
        });

        it('offers Show less once expanded, with no count', () => {
            setup({
                data: vi.fn().mockReturnValue(rows(95)),
                $visibleItems: vi.fn().mockReturnValue(rows(95)),
                $canToggleAll: vi.fn().mockReturnValue(true),
                showingAll: vi.fn().mockReturnValue(true)
            });

            const toggle = spectator.query(byTestId('relationship-show-all'));

            expect(toggle?.textContent).not.toContain('95');
            expect(toggle?.getAttribute('aria-expanded')).toBe('true');
        });

        it('asks the store to toggle when the control is used', () => {
            setup({
                data: vi.fn().mockReturnValue(rows(95)),
                $visibleItems: vi.fn().mockReturnValue(rows(40)),
                $canToggleAll: vi.fn().mockReturnValue(true)
            });

            spectator.click(spectator.query(byTestId('relationship-show-all')) as HTMLElement);

            expect(storeMock.toggleShowAll).toHaveBeenCalled();
        });

        /** Withholding is a rendering limit: the value keeps all 95, the DOM shows 40. */
        it('renders only the visible rows, not the whole list', () => {
            setup({
                data: vi.fn().mockReturnValue(rows(95)),
                $visibleItems: vi.fn().mockReturnValue(rows(40)),
                $remaining: vi.fn().mockReturnValue(55)
            });

            expect(spectator.queryAll(byTestId('relationship-drag-handle'))).toHaveLength(40);
        });
    });

    /**
     * US5 — the drag handle is revealed on hover, like the remove button already is.
     *
     * Hover cannot be simulated meaningfully in jsdom, so these assert the *contract that produces*
     * the hover behaviour — the same `group` / `group-hover` pair the remove button in this very
     * row already relies on. Asserting the mechanism is what a unit test can honestly claim; the
     * visual result is covered manually (quickstart §D6).
     */
    describe('the drag handle is quiet until hovered (US5)', () => {
        it('carries the hover-reveal classes rather than being permanently visible', () => {
            setup();

            const handle = spectator.query(byTestId('relationship-drag-handle'));

            expect(handle?.className).toContain('opacity-0');
            expect(handle?.className).toContain('group-hover:opacity-100');
        });

        it('sits inside the row that owns the hover group', () => {
            setup();

            const handle = spectator.query(byTestId('relationship-drag-handle'));

            expect(handle?.closest('tr')?.className).toContain('group');
        });

        /** Revealed by keyboard focus too, or the reorder affordance is pointer-only. */
        it('is revealed on focus as well as on hover', () => {
            setup();

            const handle = spectator.query(byTestId('relationship-drag-handle'));

            expect(handle?.className).toContain('focus-visible:opacity-100');
        });

        it('offers no drag handle at all when the field is disabled', () => {
            setup({ data: vi.fn().mockReturnValue([buildItem()]) });
            spectator.component.setDisabledState(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('relationship-drag-handle'))).toBeNull();
        });
    });

    /**
     * The handle is a single `drag_indicator` glyph, sized like the row's other icons, instead of
     * two overlapping `pi-ellipsis-v` glyphs that read larger than the add and remove icons
     * (#37958). The drag and keyboard hooks on the wrapper must survive the swap.
     */
    describe('the drag handle glyph', () => {
        it('shows one drag_indicator Material Symbol and no PrimeIcons', () => {
            setup();

            const handle = spectator.query(byTestId('relationship-drag-handle'));
            const glyphs = handle?.querySelectorAll('.material-symbols-outlined');

            expect(glyphs).toHaveLength(1);
            expect(glyphs?.[0]).toHaveText('drag_indicator');
            expect(glyphs?.[0]).toHaveAttribute('aria-hidden', 'true');
            expect(handle?.querySelector('.pi')).toBeNull();
        });

        /**
         * The add and remove buttons it is measured against: Material Symbols at the default size,
         * like the handle, so all three glyphs match (#37958). Rounded, like the editor's other
         * icon-only buttons — only a rounded icon-only button is as tall as it is wide.
         */
        it.each([
            ['relationship-add-button', 'add'],
            ['relationship-delete-button', 'close']
        ])('draws %s with the %s Material Symbol at the default size', (testId, symbol) => {
            setup();

            const host = spectator.query(byTestId(testId));
            const glyph = host?.querySelector('.material-symbols-outlined');

            expect(host).toBeTruthy();
            expect(host?.hasAttribute('icon')).toBe(false);
            expect(host?.querySelector('.pi')).toBeNull();
            expect(glyph).toHaveText(symbol);
            expect(glyph).toHaveAttribute('aria-hidden', 'true');
            expect(host?.querySelector('button')).not.toHaveClass('p-button-sm');
            expect(host?.querySelector('button')).toHaveClass('p-button-rounded');
        });

        /**
         * Icon-only, with an aria-hidden glyph: the name has to come from PrimeNG's `ariaLabel`,
         * which lands on the focusable `<button>` — `[attr.aria-label]` would only reach the
         * `<p-button>` host and leave the real button unnamed.
         */
        it.each([
            ['relationship-add-button', 'add'],
            ['relationship-delete-button', 'dot.common.remove']
        ])('gives %s the accessible name %s on its focusable button', (testId, name) => {
            setup();

            const button = spectator.query(byTestId(testId))?.querySelector('button');

            expect(button).toHaveAttribute('aria-label', name);
        });

        it('keeps the reorder hook and keyboard focus on the handle', () => {
            setup();

            const handle = spectator.query(byTestId('relationship-drag-handle'));

            expect(handle).toHaveAttribute('preorderablerowhandle');
            expect(handle).toHaveAttribute('tabindex', '0');
        });
    });

    /**
     * US6 — Status right-aligned, and the field respects the form's single-column width.
     */
    describe('columns line up (US6)', () => {
        /**
         * Status is right-aligned **because it is Status**, not because it happens to be the last
         * column. The template aligned every last column, so a fixture with Status at the end
         * passes without the requirement being implemented — which is what this fixture is for.
         */
        const withColumnAfterStatus = {
            columns: vi.fn().mockReturnValue([TITLE_COLUMN, STATUS_COLUMN, LANGUAGE_COLUMN])
        };

        it('right-aligns the Status column header even when it is not the last column', () => {
            setup(withColumnAfterStatus);

            expect(spectator.query(byTestId('relationship-status-header'))?.className).toContain(
                'text-right'
            );
        });

        it('right-aligns the Status column body cells even when it is not the last column', () => {
            setup(withColumnAfterStatus);

            expect(spectator.query(byTestId('relationship-status-cell'))?.className).toContain(
                'text-right'
            );
        });

        /**
         * The 720px / 1000px rule already lives at the form level (#36615). What this field owes it
         * is not to break out of the container — a table wider than its column pushes every other
         * field out of alignment.
         */
        it('never exceeds its container', () => {
            setup();

            const table = spectator.query(byTestId('relationship-field-table'));

            expect(table?.className).toContain('w-full');
            expect(table?.className).toContain('max-w-full');
        });

        it('scrolls horizontally inside the field rather than widening it', () => {
            setup();

            const table = spectator.query(byTestId('relationship-field-table'));

            expect(table?.className).toContain('overflow-hidden');
        });
    });
});

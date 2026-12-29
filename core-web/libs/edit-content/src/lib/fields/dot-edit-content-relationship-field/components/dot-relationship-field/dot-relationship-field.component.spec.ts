import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { EMPTY, NEVER, Observable, of, Subject, throwError } from 'rxjs';
import { Mock, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';

import { DialogService } from 'primeng/dynamicdialog';
import { Menu } from 'primeng/menu';
import { Table } from 'primeng/table';

import { DotMessageService } from '@dotcms/data-access';
import { ContentTypeRelationshipField, DotCMSContentlet, DotLanguage } from '@dotcms/dotcms-models';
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
import { RELATIONSHIP_FIELD_INVALID } from '../../dot-edit-content-relationship-field.constants';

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

const VARIABLE = 'relationshipField';

/** Many-to-many, so nothing limits how many items it holds. */
const MANY_TO_MANY = 1;
const ONE_TO_ONE = 2;

const fieldWith = (
    relationships: Partial<ContentTypeRelationshipField['relationships']> = {},
    showFields?: string
): ContentTypeRelationshipField =>
    ({
        ...createFakeRelationshipField({
            variable: VARIABLE,
            relationships: {
                cardinality: MANY_TO_MANY,
                isParentField: true,
                velocityVar: 'RelatedType',
                ...relationships
            }
        }),
        fieldVariables: showFields
            ? [
                  {
                      clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
                      fieldId: 'field-id',
                      id: 'show-fields',
                      key: 'showFields',
                      value: showFields
                  }
              ]
            : []
    }) as ContentTypeRelationshipField;

const FIELD_MOCK = fieldWith();

const buildItem = (overrides: Partial<DotCMSContentlet> = {}): DotCMSContentlet =>
    createFakeContentlet({
        title: 'Related item',
        inode: 'inode-1',
        identifier: 'id-1',
        language: ENGLISH_LANGUAGE,
        ...overrides
    });

/** `count` related items, each with its own identifier, inode and title. */
const buildItems = (count: number): DotCMSContentlet[] =>
    Array.from({ length: count }, (_, i) =>
        buildItem({ identifier: `id-${i + 1}`, inode: `inode-${i + 1}`, title: `Item ${i + 1}` })
    );

/** The content being edited, holding `items` in the relationship field. */
const parentWith = (
    items: DotCMSContentlet[],
    overrides: Partial<DotCMSContentlet> = {}
): DotCMSContentlet =>
    buildItem({ identifier: 'parent', inode: 'parent-inode', [VARIABLE]: items, ...overrides });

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

    const isCopyingLocale = signal(false);
    const currentLocale = signal<DotLanguage | null>(null);
    const currentContentlet = signal<{ inode: string; title: string } | null>(null);
    const getContentById =
        vi.fn<(params: { id: string; languageId: number }) => Observable<DotCMSContentlet>>();

    const openDialog = vi.fn();

    /** What the field wrote to the form, and whether it marked the control as touched. */
    let onChange: Mock;
    let onTouched: Mock;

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
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            mockProvider(DotMessageService, messageServiceMock),
            mockProvider(DotEditContentStore, {
                // BaseWrapperField gates required errors on this.
                hasAttemptedSubmit: vi.fn().mockReturnValue(false),
                contentType: vi.fn().mockReturnValue(null),
                currentLocale,
                isCopyingLocale,
                contentlet: currentContentlet,
                translationSourceInode: vi.fn().mockReturnValue(null),
                // Every system language, which is what the endpoint behind this slice returns.
                locales: vi.fn().mockReturnValue([ENGLISH_LANGUAGE, SPANISH_LANGUAGE])
            }),
            mockProvider(DotEditContentService, { getContentById }),
            mockProvider(DialogService, { open: openDialog }),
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

    const setup = ({
        items = [buildItem()],
        field = FIELD_MOCK
    }: { items?: DotCMSContentlet[]; field?: ContentTypeRelationshipField } = {}) => {
        sidePanels = { open: vi.fn(() => ({ close: vi.fn() })) };
        sidePanelServiceInjected = false;
        onChange = vi.fn();
        onTouched = vi.fn();
        spectator = createComponent({ detectChanges: false });
        spectator.component.registerOnChange(onChange);
        spectator.component.registerOnTouched(onTouched);
        // The inputs are declared with aliases (`$field` → `field`), so they are set by their
        // public binding name; `createComponent`'s `props` is typed by the class member names.
        spectator.setInput({
            field,
            contentlet: parentWith(items),
            hasError: false,
            isRequired: false
        });
        spectator.detectChanges();
    };

    beforeEach(() => {
        isCopyingLocale.set(false);
        currentLocale.set(null);
        currentContentlet.set(null);
        getContentById.mockReset();
        getContentById.mockReturnValue(NEVER);
        openDialog.mockReset();
        // The component pipes `onClose` right after open(): EMPTY is a dialog that stays open.
        openDialog.mockReturnValue({ onClose: EMPTY });
    });

    const rows = () => spectator.queryAll(byTestId('relationship-row'));

    const rowTitles = () =>
        spectator
            .queryAll(byTestId('relationship-navigate-link'))
            .map((link) => link.textContent?.trim());

    const addButton = () =>
        spectator.query(byTestId('relationship-add-button'))?.querySelector('button');

    const removeRow = (index: number) => {
        const button = spectator
            .queryAll(byTestId('relationship-delete-button'))
            [index]?.querySelector('button');

        expect(button, `row ${index} has a remove button`).toBeTruthy();
        spectator.click(button as HTMLButtonElement);
        spectator.detectChanges();
    };

    /** Drops a row in another place, as the table reports it. */
    const moveRow = (dragIndex: number | undefined, dropIndex: number | undefined) => {
        spectator.triggerEventHandler('p-table', 'onRowReorder', { dragIndex, dropIndex });
        spectator.detectChanges();
    };

    const toggle = () => spectator.query(byTestId('relationship-show-all'));

    const clickToggle = () => {
        expect(toggle(), 'the field offers Show all / Show less').toBeTruthy();
        spectator.click(toggle() as HTMLElement);
        spectator.detectChanges();
    };

    /** Opens the picker and returns the data it was given and a way to close it. */
    const openPicker = () => {
        const onClose = new Subject<DotCMSContentlet[] | null | undefined>();
        openDialog.mockReturnValue({ onClose });

        spectator.component.showExistingContentDialog();
        expect(openDialog).toHaveBeenCalledTimes(1);

        return {
            data: openDialog.mock.calls[0][1].data,
            close: (items: DotCMSContentlet[] | null | undefined) => {
                onClose.next(items);
                spectator.detectChanges();
            }
        };
    };

    describe('re-initialisation from the contentlet (R5, #38724)', () => {
        beforeEach(() => {
            setup({ items: buildItems(2) });
            removeRow(0);
            expect(rowTitles()).toEqual(['Item 2']);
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

            expect(rowTitles()).toEqual(['Item 2']);
        });

        it('should re-initialise when another version of the content is loaded', () => {
            spectator.setInput('contentlet', {
                ...spectator.component.$contentlet(),
                inode: 'another-inode'
            });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Item 1', 'Item 2']);
        });

        it('should re-initialise when the server changed the relationship on the same version', () => {
            spectator.setInput('contentlet', {
                ...spectator.component.$contentlet(),
                [VARIABLE]: [buildItem({ title: 'Related by the server' })]
            });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Related by the server']);
        });
    });

    describe("reading the field's definition", () => {
        it('should give the picker the type, the relationship and the items it holds', () => {
            const items = buildItems(2);
            setup({ items, field: fieldWith({ velocityVar: 'RelatedType.relationshipField' }) });

            expect(openPicker().data).toEqual(
                expect.objectContaining({
                    contentTypeId: 'RelatedType',
                    selectionMode: 'multiple',
                    selected: items,
                    cardinality: MANY_TO_MANY,
                    isParentField: true
                })
            );
        });

        it('should let the author pick a single item when the relationship allows only one', () => {
            setup({ items: [], field: fieldWith({ cardinality: ONE_TO_ONE }) });

            expect(openPicker().data.selectionMode).toBe('single');
        });

        it('should report a cardinality it does not know, and not let the author add', () => {
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            setup({ field: fieldWith({ cardinality: 9999 }) });

            expect(spectator.component.$loadError()).toBe(RELATIONSHIP_FIELD_INVALID);
            expect(addButton()?.disabled).toBe(true);
            expect(rows()).toHaveLength(1);
        });

        it('should report nothing when the definition is usable', () => {
            setup();

            expect(spectator.component.$loadError()).toBeNull();
        });
    });

    describe('thumbnail next to the title', () => {
        it.each([
            ['no item has a title image', [false, false], 0],
            ['one item has a title image', [false, true], 2],
            ['the server sends the flag as the text "true"', ['true'], 1],
            ['the server sends the flag as the text "false"', ['false'], 0]
        ])('when %s', (_case, flags, thumbnails) => {
            setup({
                items: flags.map((flag, i) =>
                    buildItem({ inode: `inode-${i}`, hasTitleImage: flag as boolean })
                )
            });

            expect(rows()).toHaveLength(flags.length);
            expect(
                spectator.element.querySelectorAll('[data-testid="contentlet-thumbnail"]')
            ).toHaveLength(thumbnails);
        });
    });

    describe('translating into a new language', () => {
        /** A manual translation has no contentlet: the field keeps the items it was showing. */
        const translateTo = (language: DotLanguage) => {
            currentLocale.set(language);
            isCopyingLocale.set(true);
            spectator.setInput('contentlet', null as unknown as DotCMSContentlet);
            spectator.detectChanges();
        };

        it('should not look for translated versions when nothing is being translated', () => {
            setup();

            expect(getContentById).not.toHaveBeenCalled();
        });

        it('should not look for translated versions when nothing is related', () => {
            setup({ items: [] });
            translateTo(SPANISH_LANGUAGE);

            expect(getContentById).not.toHaveBeenCalled();
        });

        it('should show each item in the new language, without writing to the form', () => {
            // As the endpoint answers: with `languageId` but no `language` object.
            getContentById.mockImplementation(({ id }) =>
                of(buildItem({ identifier: id, title: `${id} (es)`, language: undefined }))
            );
            setup({ items: buildItems(2) });
            translateTo(SPANISH_LANGUAGE);

            expect(getContentById.mock.calls.map(([params]) => params)).toEqual([
                { id: 'id-1', languageId: SPANISH_LANGUAGE.id },
                { id: 'id-2', languageId: SPANISH_LANGUAGE.id }
            ]);
            expect(rowTitles()).toEqual(['id-1 (es)', 'id-2 (es)']);
            expect(
                spectator
                    .queryAll(byTestId('relationship-locale-tag'))
                    .map((tag) => tag.textContent?.trim())
            ).toEqual(['Espanol (es-es)', 'Espanol (es-es)']);
            expect(onChange).not.toHaveBeenCalled();
        });

        it('should keep an item that has no version in the new language', () => {
            getContentById.mockImplementation(({ id }) =>
                id === 'id-1'
                    ? throwError(() => new Error('Not found'))
                    : of(buildItem({ identifier: id, title: 'Item 2 (es)' }))
            );
            setup({ items: buildItems(2) });
            translateTo(SPANISH_LANGUAGE);

            expect(rowTitles()).toEqual(['Item 1', 'Item 2 (es)']);
        });

        it('should ignore a language that answers after the author moved to another one', () => {
            const spanish = new Subject<DotCMSContentlet>();
            const english = new Subject<DotCMSContentlet>();
            getContentById.mockImplementation(({ languageId }) =>
                languageId === SPANISH_LANGUAGE.id ? spanish : english
            );
            setup({ items: buildItems(1) });

            translateTo(SPANISH_LANGUAGE);
            translateTo(ENGLISH_LANGUAGE);
            spanish.next(buildItem({ title: 'Late Spanish' }));
            spanish.complete();
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Item 1']);

            english.next(buildItem({ title: 'English' }));
            english.complete();
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['English']);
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

    describe('Adding and removing', () => {
        /**
         * Opens the "+" menu and clicks its "existing content" entry.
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
        describe('once loaded', () => {
            beforeEach(() => setup());

            it('should open the existing-content dialog from its menu entry', () => {
                clickExistingContentItem();

                expect(openDialog).toHaveBeenCalledTimes(1);
            });
        });

        it('should render the items and enable the "+" button once loaded', () => {
            setup();

            expect(addButton()?.disabled).toBe(false);
        });

        it("should keep today's disabled look when ready and the form is disabled", () => {
            setup();
            spectator.component.setDisabledState(true);
            spectator.detectChanges();

            expect(addButton()?.disabled).toBe(true);
            expect(spectator.query(byTestId('relationship-drag-handle'))).toBeNull();
        });
    });

    describe('Empty state', () => {
        beforeEach(() => setup({ items: [] }));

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
            spectator.click(byTestId('relationship-empty-relate-link'));
            expect(openDialog).toHaveBeenCalled();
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
        beforeEach(() => setup());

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
                        relationship: {
                            parentContentletId: 'parent-inode',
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
            await spectator.component.showCreateNewContentDialog();

            expect(openDialog).not.toHaveBeenCalled();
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
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Related item', 'Just created']);
            expect(
                spectator.queryAll(byTestId('relationship-locale-tag'))[1]?.textContent?.trim()
            ).toBe('English (en-us)');
            expect(onChange).toHaveBeenCalledExactlyOnceWith('id-1,created-id');
        });

        it('refreshes that row on a later save, so the list keeps one item of it', async () => {
            const onSaved = await createRelated();

            onSaved(buildItem({ inode: 'created-1', identifier: 'created-id', title: 'Draft' }));
            onSaved(buildItem({ inode: 'created-2', identifier: 'created-id', title: 'Renamed' }));

            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Related item', 'Renamed']);
            // Only the first save changed the relationship.
            expect(onChange).toHaveBeenCalledExactlyOnceWith('id-1,created-id');
        });
    });

    describe('Disabled state', () => {
        beforeEach(() => {
            setup({ items: [] });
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
            setup();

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

    describe('writing the value to the form', () => {
        beforeEach(() => setup({ items: buildItems(3) }));

        it('should not write when the field opens', () => {
            expect(onChange).not.toHaveBeenCalled();
            expect(onTouched).not.toHaveBeenCalled();
        });

        it('should write the value and mark the control touched when the author removes an item', () => {
            removeRow(0);

            expect(rowTitles()).toEqual(['Item 2', 'Item 3']);
            expect(onChange).toHaveBeenCalledExactlyOnceWith('id-2,id-3');
            expect(onTouched).toHaveBeenCalled();
        });

        it('should write an empty value once the author removed every item', () => {
            removeRow(0);
            removeRow(0);
            removeRow(0);

            expect(rows()).toHaveLength(0);
            expect(onChange).toHaveBeenLastCalledWith('');
        });

        it('should write the new order when the author moves an item', () => {
            moveRow(0, 2);

            expect(rowTitles()).toEqual(['Item 2', 'Item 3', 'Item 1']);
            expect(onChange).toHaveBeenCalledExactlyOnceWith('id-2,id-3,id-1');
        });

        it.each([
            [undefined, 1],
            [0, undefined]
        ])('should ignore a move the table reports from %s to %s', (dragIndex, dropIndex) => {
            moveRow(dragIndex, dropIndex);

            expect(rowTitles()).toEqual(['Item 1', 'Item 2', 'Item 3']);
            expect(onChange).not.toHaveBeenCalled();
        });

        it('should write what the author confirmed in the picker', () => {
            openPicker().close([buildItem({ identifier: 'picked', title: 'Picked' })]);

            expect(rowTitles()).toEqual(['Picked']);
            expect(onChange).toHaveBeenCalledExactlyOnceWith('picked');
        });

        it('should write an empty value when the author confirmed an empty selection', () => {
            openPicker().close([]);

            expect(rows()).toHaveLength(0);
            expect(onChange).toHaveBeenCalledExactlyOnceWith('');
        });

        it.each([[null], [undefined]])(
            'should change nothing when the picker is cancelled with %s',
            (result) => {
                openPicker().close(result);

                expect(rows()).toHaveLength(3);
                expect(onChange).not.toHaveBeenCalled();
            }
        );

        it('should neither remove nor move items while the field is disabled', () => {
            spectator.component.setDisabledState(true);
            spectator.detectChanges();

            spectator.component.deleteItem('inode-1');
            moveRow(0, 1);

            expect(rows()).toHaveLength(3);
            expect(onChange).not.toHaveBeenCalled();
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
            setup({ items: [RELATED] });
            currentContentlet.set(CURRENT);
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

            const localeTag = () =>
                spectator.query(byTestId('relationship-locale-tag'))?.textContent?.trim();

            /** Opens the related item and hands its save back, as the host would. */
            const saveRelated = async (saved: DotCMSContentlet): Promise<void> => {
                await spectator.component.openRelated(RELATED);
                const { onSaved } = openContentEvent();

                expect(onSaved, 'the field hands the host a save handler').toEqual(
                    expect.any(Function)
                );
                onSaved?.(saved);
                spectator.detectChanges();
            };

            it('refreshes the edited row by identifier', async () => {
                const saved = buildItem({
                    inode: 'new-inode-after-save',
                    identifier: 'related-id',
                    title: 'Related content (edited)'
                });

                await saveRelated(saved);

                expect(rowTitles()).toEqual(['Related content (edited)']);
                // The relationship did not change, so the form must not see an edit.
                expect(onChange).not.toHaveBeenCalled();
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

                expect(localeTag()).toBe('Espanol (es-es)');
            });

            it('leaves an already-resolved language untouched', async () => {
                await saveRelated(
                    buildItem({
                        identifier: 'related-id',
                        language: ENGLISH_LANGUAGE,
                        // Another locale's id, so looking it up would show the wrong one.
                        languageId: SPANISH_LANGUAGE.id
                    })
                );

                expect(localeTag()).toBe('English (en-us)');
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
                expect(rows()).toHaveLength(1);
                expect(localeTag()).toBeUndefined();
            });

            it('ignores a save of content that is no longer related', async () => {
                await saveRelated(buildItem({ identifier: 'someone-else', title: 'Unrelated' }));

                expect(rowTitles()).toEqual(['Related content']);
                expect(onChange).not.toHaveBeenCalled();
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
    describe('the picker language', () => {
        const pickerLanguageId = () => openPicker().data.contentletContext.languageId;

        beforeEach(() => {
            setup();
            spectator.setInput('contentlet', parentWith([], { languageId: ENGLISH_LANGUAGE.id }));
        });

        it('uses the language of the contentlet', () => {
            expect(pickerLanguageId()).toBe(ENGLISH_LANGUAGE.id);
        });

        it('uses the new language while a translation still holds the source contentlet', () => {
            currentLocale.set(SPANISH_LANGUAGE);
            isCopyingLocale.set(true);

            expect(pickerLanguageId()).toBe(SPANISH_LANGUAGE.id);
        });
    });

    describe('when the picker must not open (US2)', () => {
        it('does not open a dialog when the field is disabled', () => {
            setup();
            spectator.component.setDisabledState(true);
            spectator.component.showExistingContentDialog();

            expect(openDialog).not.toHaveBeenCalled();
        });

        it('offers no enabled add affordance once a single-cardinality field holds its item', () => {
            setup({ field: fieldWith({ cardinality: ONE_TO_ONE }) });

            expect(spectator.component.$menuItems().map(({ disabled }) => disabled)).toEqual([
                true,
                true
            ]);

            removeRow(0);

            expect(spectator.component.$menuItems().map(({ disabled }) => disabled)).toEqual([
                false,
                false
            ]);
        });
    });

    /**
     * US4 — no paging control, and a Show all / Show less toggle instead.
     *
     * The two lists in #37192 are different lists: the *picker* keeps its paging; this one, the
     * related content inside the form, loses it so a drag can reach any pair of rows.
     */
    describe('the related list has no paging (US4)', () => {
        /** Rows rendered before the author asks for all of them. */
        const FIRST_PAGE = 40;
        const TOTAL = 95;

        it.each([[3], [TOTAL]])('renders no paging control for %i items', (count) => {
            setup({ items: buildItems(count) });

            expect(rows().length).toBeGreaterThan(0);
            expect(spectator.query(byTestId('relationship-table-pagination'))).toBeNull();
        });

        it('offers no toggle when everything is on screen', () => {
            setup({ items: buildItems(FIRST_PAGE) });

            expect(rows()).toHaveLength(FIRST_PAGE);
            expect(toggle()).toBeNull();
        });

        it('offers the toggle as soon as one item is withheld', () => {
            setup({ items: buildItems(FIRST_PAGE + 1) });

            expect(rows()).toHaveLength(FIRST_PAGE);
            expect(toggle()).toBeTruthy();
        });

        /**
         * The count is on "Show all" because that is the decision needing a number — how much is
         * hidden. It reads the whole list, not the withheld remainder: "Show all (95)" is what the
         * editor gets, not "Show all (55)".
         */
        it('shows everything in one step and collapses back to the first page', () => {
            setup({ items: buildItems(TOTAL) });

            expect(toggle()?.textContent).toContain('95');
            expect(toggle()?.getAttribute('aria-expanded')).toBe('false');

            clickToggle();

            expect(rows()).toHaveLength(TOTAL);
            expect(toggle()?.textContent).not.toContain('95');
            expect(toggle()?.getAttribute('aria-expanded')).toBe('true');

            clickToggle();

            expect(rows()).toHaveLength(FIRST_PAGE);
        });

        /** Withholding is a rendering limit: the value keeps every item (FR-022). */
        it('writes the withheld items too', () => {
            const items = buildItems(TOTAL);
            setup({ items });

            removeRow(0);

            expect(onChange).toHaveBeenCalledExactlyOnceWith(
                items
                    .slice(1)
                    .map(({ identifier }) => identifier)
                    .join(',')
            );
        });

        /**
         * FR-023. Deriving what is rendered from the list would snap the table back to the first
         * page on every change.
         */
        describe('once expanded', () => {
            let items: DotCMSContentlet[];

            beforeEach(() => {
                items = buildItems(TOTAL);
                setup({ items });
                clickToggle();
            });

            it('stays expanded when an item is removed', () => {
                removeRow(0);

                expect(rows()).toHaveLength(TOTAL - 1);
            });

            it('stays expanded when the picker writes a new set', () => {
                openPicker().close(buildItems(TOTAL));

                expect(rows()).toHaveLength(TOTAL);
            });

            it('stays expanded when a related item is saved in its own editor', () => {
                spectator.click(spectator.queryAll(byTestId('relationship-navigate-link'))[90]);
                openContentEvent().onSaved?.({ ...items[90], inode: 'saved', title: 'Edited' });
                spectator.detectChanges();

                expect(rows()).toHaveLength(TOTAL);
                expect(rowTitles()[90]).toBe('Edited');
            });

            /** Reordering works across all related items, not just the first page. */
            it('moves an item from past the first page to the front', () => {
                moveRow(90, 0);

                expect(rows()).toHaveLength(TOTAL);
                expect(rowTitles().slice(0, 2)).toEqual(['Item 91', 'Item 1']);
                expect(onChange.mock.lastCall?.[0].split(',')).toHaveLength(TOTAL);
            });
        });

        /**
         * PrimeNG moves the row inside the array it was given before it emits, so this drops a row
         * through the table itself: triggering only the event would miss a second move.
         */
        it('moves an item once when the whole list is shown', () => {
            const items = buildItems(TOTAL);
            const [first, second, third, ...rest] = items;
            setup({ items });
            clickToggle();

            const table = spectator.query(Table) as Table;
            const row = spectator.query(byTestId('relationship-row')) as HTMLElement;
            table.draggedRowIndex = 0;
            table.droppedRowIndex = 3;
            table.onRowDrop(new Event('drop') as DragEvent, row);
            spectator.detectChanges();

            expect(onChange).toHaveBeenCalledExactlyOnceWith(
                [second, third, first, ...rest].map(({ identifier }) => identifier).join(',')
            );
            expect(rowTitles().slice(0, 3)).toEqual(['Item 2', 'Item 3', 'Item 1']);
        });

        it('leaves the withheld items in place when a visible one is moved', () => {
            const items = buildItems(TOTAL);
            setup({ items });

            moveRow(0, 1);

            expect(onChange).toHaveBeenCalledExactlyOnceWith(
                [items[1], items[0], ...items.slice(2)]
                    .map(({ identifier }) => identifier)
                    .join(',')
            );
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
            setup();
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
        const withColumnAfterStatus = { field: fieldWith({}, 'title,status,language') };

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

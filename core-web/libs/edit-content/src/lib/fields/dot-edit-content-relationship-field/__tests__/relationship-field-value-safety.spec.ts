import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { NEVER, Observable, of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { Component, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { DialogService, DynamicDialogRef } from 'primeng/dynamicdialog';
import { Menu } from 'primeng/menu';

import {
    DotContentTypeService,
    DotHttpErrorManagerService,
    DotMessageService
} from '@dotcms/data-access';
import { ContentTypeRelationshipField, DotCMSContentlet, DotLanguage } from '@dotcms/dotcms-models';
import {
    createFakeContentlet,
    createFakeLanguage,
    createFakeRelationshipField
} from '@dotcms/utils-testing';

import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../../store/edit-content.store';
import { DotEditContentRelationshipFieldComponent } from '../dot-edit-content-relationship-field.component';

const VARIABLE = 'relationshipField';

const FIELD = createFakeRelationshipField({
    variable: VARIABLE,
    relationships: { cardinality: 1, isParentField: true, velocityVar: 'Related' }
});

const fieldShowing = (showFields: string) =>
    ({
        ...FIELD,
        fieldVariables: [
            {
                clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
                fieldId: FIELD.id,
                id: 'show-fields',
                key: 'showFields',
                value: showFields
            }
        ]
    }) as ContentTypeRelationshipField;

const FIRST = createFakeContentlet({
    identifier: 'id-1',
    inode: 'inode-1',
    title: 'First',
    summary: 'First summary'
});
const SECOND = createFakeContentlet({
    identifier: 'id-2',
    inode: 'inode-2',
    title: 'Second',
    summary: 'Second summary'
});

const THIRD = createFakeContentlet({ identifier: 'id-3', inode: 'inode-3', title: 'Third' });

const SPANISH = createFakeLanguage({ id: 2, language: 'Espanol', languageCode: 'es' });
const FRENCH = createFakeLanguage({ id: 3, language: 'Francais', languageCode: 'fr' });

const parentWith = (items: DotCMSContentlet[]): DotCMSContentlet =>
    createFakeContentlet({
        identifier: 'parent',
        inode: 'parent-1',
        modDate: '2026-12-01T10:00:00Z',
        [VARIABLE]: items
    });

@Component({
    standalone: false,
    selector: 'dot-value-safety-host',
    template: ''
})
class HostFormComponent {
    formGroup!: FormGroup;
    field!: ContentTypeRelationshipField;
    contentlet!: DotCMSContentlet | null;
}

/**
 * The value in the form is what a save sends, and the server reads `''` as "remove every
 * relationship" (#39160). These tests mount the real field in a real form that already holds the
 * saved identifiers, and only look at that value and at what the author sees.
 */
describe('Relationship field: the saved value survives its loads (#39160)', () => {
    let spectator: SpectatorHost<DotEditContentRelationshipFieldComponent, HostFormComponent>;
    let control: FormControl<string>;

    const isCopyingLocale = signal(false);
    const currentLocale = signal<DotLanguage | null>(null);
    const openContent = vi.fn();
    const getContentById = vi.fn<(params: { id: string }) => Observable<DotCMSContentlet>>();

    const createHost = createHostFactory({
        component: DotEditContentRelationshipFieldComponent,
        host: HostFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        providers: [
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) }),
            // Never answers: whatever the field does must work without the related content type.
            mockProvider(DotContentTypeService, {
                getContentType: vi.fn(() => NEVER),
                filterContentTypes: vi.fn(() => NEVER)
            }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotEditContentService, { getContentById }),
            mockProvider(DialogService),
            mockProvider(DotEditContentStore, {
                setFieldLoading: vi.fn(),
                hasAttemptedSubmit: signal(false),
                contentType: signal(null),
                contentlet: signal(null),
                translationSourceInode: signal(null),
                locales: signal([]),
                currentLocale,
                isCopyingLocale
            }),
            { provide: EDIT_CONTENT_HOST, useValue: { openContent } }
        ]
    });

    const setup = ({ items = [FIRST, SECOND], field = FIELD } = {}) => {
        // As the edit form builds it: from the contentlet, before the field exists.
        control = new FormControl(items.map(({ identifier }) => identifier).join(','), {
            nonNullable: true
        });
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-relationship-field [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({ [VARIABLE]: control }),
                    field,
                    contentlet: parentWith(items)
                }
            }
        );
        spectator.detectChanges();
    };

    const rowTitles = () =>
        spectator
            .queryAll(byTestId('relationship-navigate-link'))
            .map((link) => link.textContent?.trim());

    const addButton = () =>
        spectator.query(byTestId('relationship-add-button'))?.querySelector('button');

    /** Opens the "+" menu and clicks one of its entries. */
    const chooseFromAddMenu = (label: string) => {
        spectator.query(Menu)?.show({ currentTarget: addButton() } as unknown as Event);
        spectator.detectChanges();
        const entry = Array.from(
            document.querySelectorAll<HTMLElement>(
                '.p-menu-item:not(.p-disabled) .p-menu-item-link'
            )
        ).find((link) => link.textContent?.includes(label));

        expect(entry, `the menu offers "${label}"`).toBeTruthy();
        spectator.click(entry as HTMLElement);
        spectator.detectChanges();
    };

    const removeFirstRow = () => {
        const button = spectator
            .query(byTestId('relationship-delete-button'))
            ?.querySelector('button');

        expect(button, 'the first row has a remove button').toBeTruthy();
        spectator.click(button as HTMLButtonElement);
        spectator.detectChanges();
    };

    beforeEach(() => {
        isCopyingLocale.set(false);
        currentLocale.set(null);
        getContentById.mockReset();
        openContent.mockReset();
    });

    describe('when the field opens', () => {
        it('should keep the saved identifiers in the form', () => {
            setup();

            expect(control.value).toBe('id-1,id-2');
            expect(control.pristine).toBe(true);
        });

        it('should show the related items', () => {
            setup();

            expect(rowTitles()).toEqual(['First', 'Second']);
        });

        it('should show the values of the configured showFields', () => {
            setup({ field: fieldShowing('title,summary') });

            const rows = spectator.queryAll(byTestId('relationship-row'));

            expect(rows).toHaveLength(2);
            expect(rows[0]).toContainText('First summary');
            expect(rows[1]).toContainText('Second summary');
        });

        // What the server sends for a set field: with the content, or in the picker's results. The
        // picker sends an image field as a bare identifier, and names it in `titleImage`.
        it.each([
            ['image', { hero: { identifier: 'hero-1', name: 'a.png', mimeType: 'image/png' } }],
            ['binary', { hero: '/dA/id-1/hero/a.png', heroContentAsset: 'id-1/hero' }],
            ['image just picked', { hero: 'hero-1', titleImage: 'hero' }]
        ])('should show a column holding an %s as a thumbnail', (_, hero) => {
            setup({
                items: [{ ...FIRST, hasTitleImage: false, ...hero } as DotCMSContentlet],
                field: fieldShowing('title,hero')
            });

            const row = spectator.query(byTestId('relationship-row'));

            expect(row, 'the related item has its row').toBeTruthy();
            expect(row).not.toContainText('[object Object]');
            expect(row).not.toContainText('/dA/');
            expect(row).not.toContainText('hero-1');
            expect(row?.querySelector('[data-testid="contentlet-thumbnail"]')).toBeTruthy();
        });

        it('should not request the related content type', () => {
            setup();

            const contentTypes = spectator.inject(DotContentTypeService);

            expect(contentTypes.getContentType).not.toHaveBeenCalled();
            expect(contentTypes.filterContentTypes).not.toHaveBeenCalled();
        });
    });

    describe('adding related content', () => {
        it('should offer the "+" button at once', () => {
            setup();

            expect(addButton()?.disabled).toBe(false);
        });

        it('should open the picker on the type the field names', () => {
            setup();

            chooseFromAddMenu('dot.file.relationship.field.table.existing.content');

            expect(spectator.inject(DialogService).open).toHaveBeenCalledWith(
                expect.anything(),
                expect.objectContaining({
                    data: expect.objectContaining({
                        contentTypeId: 'Related',
                        selected: [FIRST, SECOND]
                    })
                })
            );
        });

        it('should write the items the author picked', () => {
            const onClose = new Subject<DotCMSContentlet[]>();
            setup();
            spectator
                .inject(DialogService)
                .open.mockReturnValue({ onClose } as unknown as DynamicDialogRef);

            chooseFromAddMenu('dot.file.relationship.field.table.existing.content');
            onClose.next([SECOND]);
            spectator.detectChanges();

            expect(control.value).toBe('id-2');
            expect(control.dirty).toBe(true);
            expect(rowTitles()).toEqual(['Second']);
        });

        // The host picks the editor, new or legacy, from the type.
        it('should ask the host to create content of the type the field names', () => {
            setup();

            chooseFromAddMenu('dot.file.relationship.field.table.new.content');

            expect(openContent).toHaveBeenCalledWith(
                expect.objectContaining({
                    request: expect.objectContaining({ mode: 'new', contentType: 'Related' }),
                    source: 'relationship'
                })
            );
        });
    });

    describe("when the field's definition does not say what it relates", () => {
        const UNUSABLE = {
            ...FIELD,
            relationships: null
        } as unknown as ContentTypeRelationshipField;

        it('should say so in the field, keep the related items and not let the author add', () => {
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            setup({ field: UNUSABLE });

            expect(spectator.query(byTestId('field-load-error'))).toBeTruthy();
            expect(addButton()?.disabled).toBe(true);
            expect(rowTitles()).toEqual(['First', 'Second']);
            expect(control.value).toBe('id-1,id-2');
        });
    });

    // A custom field can set this value through its API, and name content the list does not have.
    describe('when another field relates content the list does not have', () => {
        const NEW_VALUE = 'id-3,id-2';

        const relateFromAnotherField = (value = NEW_VALUE) => {
            control.setValue(value);
            spectator.detectChanges();
        };

        it('should load it and show it in its place, without writing to the form', () => {
            getContentById.mockReturnValue(of(THIRD));
            setup();
            relateFromAnotherField();
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Third', 'Second']);
            expect(control.value).toBe(NEW_VALUE);

            removeFirstRow();

            expect(control.value).toBe('id-2');
        });

        it('should keep it when the author edits the list before it loads', () => {
            const response = new Subject<DotCMSContentlet>();
            getContentById.mockReturnValue(response);
            setup();
            relateFromAnotherField();

            expect(rowTitles()).toEqual(['Second']);

            removeFirstRow();

            expect(control.value).toBe('id-3');

            response.next(THIRD);
            response.complete();
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Third']);
            expect(control.value).toBe('id-3');
        });

        it('should write it once when the author picks it before it loads, and let them remove it', () => {
            const onClose = new Subject<DotCMSContentlet[]>();
            const response = new Subject<DotCMSContentlet>();
            getContentById.mockReturnValue(response);
            setup();
            spectator
                .inject(DialogService)
                .open.mockReturnValue({ onClose } as unknown as DynamicDialogRef);
            relateFromAnotherField();

            chooseFromAddMenu('dot.file.relationship.field.table.existing.content');
            onClose.next([THIRD, SECOND]);
            spectator.detectChanges();

            expect(control.value).toBe('id-3,id-2');

            removeFirstRow();
            response.next(THIRD);
            response.complete();
            spectator.detectChanges();

            expect(control.value).toBe('id-2');
            expect(rowTitles()).toEqual(['Second']);
        });

        it('should keep it when it can not be loaded, and not ask for it again', () => {
            getContentById.mockReturnValue(throwError(() => new Error('403')));
            setup();
            relateFromAnotherField();
            spectator.detectChanges();
            const requests = getContentById.mock.calls.length;

            removeFirstRow();

            expect(control.value).toBe('id-3');
            expect(getContentById).toHaveBeenCalledTimes(requests);
        });

        it('should replace it when the relationship allows one item and the author picks another', () => {
            const onClose = new Subject<DotCMSContentlet[]>();
            getContentById.mockReturnValue(throwError(() => new Error('403')));
            setup({
                items: [],
                field: {
                    ...FIELD,
                    relationships: { cardinality: 2, isParentField: true, velocityVar: 'Related' }
                }
            });
            spectator
                .inject(DialogService)
                .open.mockReturnValue({ onClose } as unknown as DynamicDialogRef);
            relateFromAnotherField('id-3');

            chooseFromAddMenu('dot.file.relationship.field.table.existing.content');
            onClose.next([SECOND]);
            spectator.detectChanges();

            expect(control.value).toBe('id-2');
        });

        it('should not load the items of a new version, which brings its own', () => {
            setup();
            control = new FormControl('id-3', { nonNullable: true });
            spectator.setHostInput({
                formGroup: new FormGroup({ [VARIABLE]: control }),
                contentlet: { ...parentWith([THIRD]), inode: 'parent-2' }
            });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Third']);
            expect(getContentById).not.toHaveBeenCalled();
        });
    });

    describe('content with nothing related', () => {
        it('should show the empty message and offer to relate content', () => {
            setup({ items: [] });

            expect(spectator.query(byTestId('relationship-field-empty'))).toBeTruthy();
            expect(spectator.query(byTestId('relationship-empty-relate-link'))).toBeTruthy();
            expect(control.value).toBe('');
            expect(control.pristine).toBe(true);
        });
    });

    describe('when the content is saved or reloaded', () => {
        it('should show the new version at once, without writing to the form', () => {
            setup();

            spectator.setHostInput({
                contentlet: { ...parentWith([SECOND]), inode: 'parent-2' }
            });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Second']);
            // The edit form rebuilds the control from the new version; the field never writes it.
            expect(control.value).toBe('id-1,id-2');
            expect(control.pristine).toBe(true);
        });
    });

    /**
     * The same version can come back while the author has unsaved changes: after a Move, which keeps
     * the inode, or once a related item was saved elsewhere. The edit form keeps its value then,
     * unless one of its own fields changed, so the rows have to follow the form. Otherwise the
     * author sees one list and saves another.
     */
    describe('when the same version is loaded again over unsaved changes', () => {
        const SECOND_SAVED = { ...SECOND, inode: 'inode-2-saved', title: 'Second, edited' };

        const pick = (items: DotCMSContentlet[]) => {
            const onClose = new Subject<DotCMSContentlet[]>();
            spectator
                .inject(DialogService)
                .open.mockReturnValue({ onClose } as unknown as DynamicDialogRef);
            chooseFromAddMenu('dot.file.relationship.field.table.existing.content');
            onClose.next(items);
            spectator.detectChanges();
        };

        const loadAgain = (items: DotCMSContentlet[]) => {
            spectator.setHostInput({ contentlet: parentWith(items) });
            spectator.detectChanges();
        };

        it('should keep a removed item out, and refresh the ones that stay', () => {
            setup();
            removeFirstRow();

            loadAgain([FIRST, SECOND_SAVED]);

            expect(rowTitles()).toEqual(['Second, edited']);
            expect(control.value).toBe('id-2');
        });

        it('should keep an added item', () => {
            setup();
            pick([FIRST, SECOND, THIRD]);

            loadAgain([FIRST, SECOND_SAVED]);

            expect(rowTitles()).toEqual(['First', 'Second, edited', 'Third']);
            expect(control.value).toBe('id-1,id-2,id-3');
        });

        it('should keep the order the author chose', () => {
            setup();
            pick([SECOND, FIRST]);

            loadAgain([FIRST, SECOND_SAVED]);

            expect(rowTitles()).toEqual(['Second, edited', 'First']);
            expect(control.value).toBe('id-2,id-1');
        });

        it('should show the items the server related meanwhile', () => {
            setup();
            removeFirstRow();

            // Other items make the edit form build its value again.
            control = new FormControl('id-3', { nonNullable: true });
            spectator.setHostInput({
                formGroup: new FormGroup({ [VARIABLE]: control }),
                contentlet: parentWith([THIRD])
            });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Third']);
            expect(control.value).toBe('id-3');
        });

        it('should go back to the saved items when the edit form does', () => {
            setup();
            removeFirstRow();
            expect(rowTitles()).toEqual(['Second']);

            // The edit form builds new controls from the content, as when a Move changes its Site
            // or Folder field.
            control = new FormControl('id-1,id-2', { nonNullable: true });
            spectator.setHostInput({
                formGroup: new FormGroup({ [VARIABLE]: control }),
                contentlet: parentWith([FIRST, SECOND])
            });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['First', 'Second']);
            expect(control.value).toBe('id-1,id-2');
            expect(control.pristine).toBe(true);
        });
    });

    describe('when a related item is edited in its own editor', () => {
        it('should refresh its row without marking the relationship as edited', () => {
            setup();

            spectator.click(byTestId('relationship-navigate-link'));
            const [{ onSaved }] = openContent.mock.calls[0];
            onSaved({ ...FIRST, inode: 'inode-1-saved', title: 'First, edited' });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['First, edited', 'Second']);
            expect(control.value).toBe('id-1,id-2');
            expect(control.pristine).toBe(true);
        });
    });

    describe('removing every item on purpose', () => {
        it('should empty the value and mark it as edited', () => {
            setup();

            removeFirstRow();
            removeFirstRow();

            expect(control.value).toBe('');
            expect(control.dirty).toBe(true);
            expect(spectator.query(byTestId('relationship-field-empty'))).toBeTruthy();
        });
    });

    describe('translating into a new language', () => {
        const startTranslation = (contentlet: DotCMSContentlet | null) => {
            currentLocale.set(SPANISH);
            isCopyingLocale.set(true);
            spectator.setHostInput({ contentlet });
            spectator.detectChanges();
        };

        it('should keep the relationships when translating by hand', () => {
            getContentById.mockReturnValue(new Subject());
            setup();

            // A manual translation has no contentlet: the field keeps what it was showing.
            startTranslation(null);

            expect(control.value).toBe('id-1,id-2');
            expect(rowTitles()).toEqual(['First', 'Second']);
        });

        it('should keep the relationships when copying the values into the new language', () => {
            getContentById.mockReturnValue(new Subject());
            setup();

            startTranslation(parentWith([FIRST, SECOND]));

            expect(control.value).toBe('id-1,id-2');
            expect(rowTitles()).toEqual(['First', 'Second']);
        });

        it('should keep a removed item out when moving on to another new language', () => {
            getContentById.mockReturnValue(new Subject());
            setup();
            startTranslation(parentWith([FIRST, SECOND]));
            removeFirstRow();

            // The edit form keeps its value: it was already copying the content.
            currentLocale.set(FRENCH);
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['Second']);
            expect(control.value).toBe('id-2');
        });

        it('should not bring back a removed item when the translated versions arrive', () => {
            const versions: Record<string, Subject<DotCMSContentlet>> = {
                'id-1': new Subject(),
                'id-2': new Subject()
            };
            getContentById.mockImplementation(({ id }) => versions[id]);
            setup();
            startTranslation(null);

            removeFirstRow();
            versions['id-1'].next({ ...FIRST, title: 'Primero' });
            versions['id-1'].complete();
            versions['id-2'].next({ ...SECOND, title: 'Segundo' });
            versions['id-2'].complete();
            spectator.detectChanges();

            expect(control.value).toBe('id-2');
            expect(rowTitles()).toEqual(['Segundo']);
        });
    });
});

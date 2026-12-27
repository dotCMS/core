import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { defer, Observable, of, Subject } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { Component, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { DialogService } from 'primeng/dynamicdialog';

import {
    DotContentTypeService,
    DotFieldService,
    DotHttpErrorManagerService,
    DotMessageService
} from '@dotcms/data-access';
import {
    ContentTypeRelationshipField,
    DotCMSContentlet,
    DotCMSContentType,
    DotLanguage
} from '@dotcms/dotcms-models';
import {
    createFakeContentlet,
    createFakeContentType,
    createFakeImageField,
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

const SPANISH = createFakeLanguage({ id: 2, language: 'Espanol', languageCode: 'es' });

const parentWith = (items: DotCMSContentlet[]): DotCMSContentlet =>
    createFakeContentlet({ identifier: 'parent', inode: 'parent-1', [VARIABLE]: items });

@Component({
    standalone: false,
    selector: 'dot-value-safety-host',
    template: ''
})
class HostFormComponent {
    formGroup: FormGroup;
    field: ContentTypeRelationshipField;
    contentlet: DotCMSContentlet | null;
}

/**
 * The value in the form is what a save sends, and the server reads `''` as "remove every
 * relationship" (#39160). These tests mount the real field in a real form that already holds the
 * saved identifiers, and only look at that value and at what the author sees.
 */
describe('Relationship field: the saved value survives its loads (#39160)', () => {
    let spectator: SpectatorHost<DotEditContentRelationshipFieldComponent, HostFormComponent>;
    let control: FormControl<string>;

    /** One pending answer per content type request, answered by the test. */
    let contentTypeRequests: Subject<DotCMSContentType>[];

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
            mockProvider(DotContentTypeService, {
                // Cold, like the real request: each subscription, a retry included, is a new one.
                getContentType: vi.fn(() =>
                    defer(() => {
                        const request = new Subject<DotCMSContentType>();
                        contentTypeRequests.push(request);

                        return request;
                    })
                )
            }),
            mockProvider(DotFieldService, { getFields: vi.fn(() => of([])) }),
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

    const contentTypeLoads = (overrides: Partial<DotCMSContentType> = {}) => {
        const request = contentTypeRequests.at(-1);
        request?.next(
            createFakeContentType({ id: 'related-id', variable: 'Related', ...overrides })
        );
        request?.complete();
        spectator.detectChanges();
    };

    /** Fails the pending request and leaves time for a delayed retry to start. */
    const requestFails = () => {
        contentTypeRequests.at(-1)?.error(new HttpErrorResponse({ status: 500 }));
        vi.advanceTimersByTime(10_000);
        spectator.detectChanges();
    };

    /** The first request and its one retry fail. */
    const contentTypeFails = () => {
        requestFails();
        requestFails();
    };

    const rowTitles = () =>
        spectator
            .queryAll(byTestId('relationship-navigate-link'))
            .map((link) => link.textContent?.trim());

    const addButton = () =>
        spectator.query(byTestId('relationship-add-button'))?.querySelector('button');

    const removeFirstRow = () => {
        const button = spectator
            .query(byTestId('relationship-delete-button'))
            ?.querySelector('button');

        expect(button, 'the first row has a remove button').toBeTruthy();
        spectator.click(button as HTMLButtonElement);
        spectator.detectChanges();
    };

    beforeEach(() => {
        vi.useFakeTimers();
        contentTypeRequests = [];
        isCopyingLocale.set(false);
        currentLocale.set(null);
        getContentById.mockReset();
        openContent.mockReset();
    });

    afterEach(() => vi.useRealTimers());

    describe('while the related content type loads', () => {
        it('should keep the saved identifiers in the form', () => {
            setup();

            expect(control.value).toBe('id-1,id-2');
            expect(control.pristine).toBe(true);
        });

        it('should already show the related items', () => {
            setup();

            expect(rowTitles()).toEqual(['First', 'Second']);
        });

        it('should already show the values of the configured showFields', () => {
            setup({ field: fieldShowing('title,summary') });

            const rows = spectator.queryAll(byTestId('relationship-row'));

            expect(rows).toHaveLength(2);
            expect(rows[0]).toContainText('First summary');
            expect(rows[1]).toContainText('Second summary');
        });

        // What the server sends for a set field of a related item.
        it.each([
            ['image', { hero: { identifier: 'hero-1', name: 'a.png', mimeType: 'image/png' } }],
            ['binary', { hero: '/dA/id-1/hero/a.png', heroContentAsset: 'id-1/hero' }]
        ])('should already show an %s column as a thumbnail, from the value itself', (_, hero) => {
            setup({
                items: [{ ...FIRST, hasTitleImage: false, ...hero } as DotCMSContentlet],
                field: fieldShowing('title,hero')
            });

            const row = spectator.query(byTestId('relationship-row'));

            expect(row, 'the related item has its row').toBeTruthy();
            expect(row).not.toContainText('[object Object]');
            expect(row).not.toContainText('/dA/');
            expect(row?.querySelector('[data-testid="contentlet-thumbnail"]')).toBeTruthy();
        });

        it('should say why the "+" button is disabled', () => {
            setup();

            spectator
                .query(byTestId('relationship-add-button'))
                ?.dispatchEvent(new MouseEvent('mouseenter'));
            vi.advanceTimersByTime(1_000);
            spectator.detectChanges();

            expect(document.querySelector('.p-tooltip')?.textContent).toContain(
                'dot.file.relationship.field.add.loading'
            );
        });

        it('should keep the "+" button disabled until the content type arrives', () => {
            setup();
            expect(addButton()?.disabled).toBe(true);

            contentTypeLoads();
            expect(addButton()?.disabled).toBe(false);
        });

        it('should not bring back an item the author removed when the content type arrives', () => {
            setup();

            removeFirstRow();
            expect(control.value).toBe('id-2');

            contentTypeLoads();
            expect(control.value).toBe('id-2');
            expect(rowTitles()).toEqual(['Second']);
        });
    });

    describe('content with nothing related', () => {
        it('should show the empty message while the content type loads', () => {
            setup({ items: [] });

            expect(spectator.query(byTestId('relationship-field-empty'))).toBeTruthy();
            expect(control.value).toBe('');
            expect(control.pristine).toBe(true);
        });
    });

    describe('when the content is saved or reloaded', () => {
        it('should show the new version at once, without writing to the form', () => {
            setup();
            contentTypeLoads();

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

    describe('when a related item is edited in its own editor', () => {
        it('should refresh its row without marking the relationship as edited', () => {
            setup();
            contentTypeLoads();

            spectator.click(byTestId('relationship-navigate-link'));
            const [{ onSaved }] = openContent.mock.calls[0];
            onSaved({ ...FIRST, inode: 'inode-1-saved', title: 'First, edited' });
            spectator.detectChanges();

            expect(rowTitles()).toEqual(['First, edited', 'Second']);
            expect(control.value).toBe('id-1,id-2');
            expect(control.pristine).toBe(true);
        });
    });

    describe('once the related content type loaded', () => {
        it('should take the column types from it, without asking for the fields', () => {
            // An item related from the picker holds the image's identifier, not an object.
            setup({
                items: [{ ...FIRST, hasTitleImage: false, hero: 'hero-1' } as DotCMSContentlet],
                field: fieldShowing('title,hero')
            });
            contentTypeLoads({
                fields: [createFakeImageField({ variable: 'hero' })]
            });

            expect(
                spectator
                    .query(byTestId('relationship-row'))
                    ?.querySelector('[data-testid="contentlet-thumbnail"]')
            ).toBeTruthy();
            expect(spectator.inject(DotFieldService).getFields).not.toHaveBeenCalled();
        });
    });

    describe('when the related content type request fails', () => {
        it('should retry once before showing an error', () => {
            setup();

            requestFails();
            expect(contentTypeRequests).toHaveLength(2);
            expect(spectator.query(byTestId('field-load-error'))).toBeNull();

            requestFails();
            expect(contentTypeRequests).toHaveLength(2);
            expect(spectator.query(byTestId('field-load-error'))).toBeTruthy();
        });

        it('should recover without an error when a retry works', () => {
            setup();

            requestFails();
            expect(contentTypeRequests).toHaveLength(2);
            contentTypeLoads();

            expect(spectator.query(byTestId('field-load-error'))).toBeNull();
            expect(addButton()?.disabled).toBe(false);
        });

        it('should report the failure only in the field, and keep "+" disabled', () => {
            setup();
            contentTypeFails();

            expect(spectator.query(byTestId('field-load-error'))).toBeTruthy();
            expect(spectator.inject(DotHttpErrorManagerService).handle).not.toHaveBeenCalled();
            expect(addButton()?.disabled).toBe(true);
        });

        it('should keep the saved identifiers and the related items', () => {
            setup();
            contentTypeFails();

            expect(control.value).toBe('id-1,id-2');
            expect(rowTitles()).toEqual(['First', 'Second']);
        });

        it('should still let the author remove an item', () => {
            setup();
            contentTypeFails();

            removeFirstRow();

            expect(control.value).toBe('id-2');
            expect(control.dirty).toBe(true);
        });

        it('should not offer to relate content when nothing is related', () => {
            setup({ items: [] });
            contentTypeFails();

            expect(spectator.query(byTestId('field-load-error'))).toBeTruthy();
            expect(spectator.query(byTestId('relationship-empty-relate-link'))).toBeNull();
        });
    });

    describe('removing every item on purpose', () => {
        it('should empty the value and mark it as edited', () => {
            setup();
            contentTypeLoads();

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

        it('should keep the relationships when translating before the content type loaded', () => {
            getContentById.mockReturnValue(new Subject());
            setup();

            // A manual translation has no contentlet: the field keeps what it was showing.
            startTranslation(null);

            expect(control.value).toBe('id-1,id-2');
            expect(rowTitles()).toEqual(['First', 'Second']);
        });

        it('should keep the relationships when translating after the content type failed', () => {
            getContentById.mockReturnValue(new Subject());
            setup();
            contentTypeFails();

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

        it('should not bring back a removed item when the translated versions arrive', () => {
            const versions: Record<string, Subject<DotCMSContentlet>> = {
                'id-1': new Subject(),
                'id-2': new Subject()
            };
            getContentById.mockImplementation(({ id }) => versions[id]);
            setup();
            contentTypeLoads();
            startTranslation(null);
            contentTypeLoads();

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

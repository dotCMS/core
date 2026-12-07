import {
    byTestId,
    createHostFactory,
    mockProvider,
    SpectatorHost,
    SpyObject
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { of, Subject } from 'rxjs';
import { vi } from 'vitest';

import { Component } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { DotHttpErrorManagerService, DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';

import {
    CATEGORY_FIELD_CONTENTLET_MOCK,
    MOCK_SELECTED_CATEGORIES_OBJECT,
    CATEGORY_FIELD_MOCK,
    CATEGORY_FIELD_VARIABLE_NAME,
    CATEGORY_HIERARCHY_MOCK
} from './../../mocks/category-field.mocks';
import { CategoriesService } from './../../services/categories.service';
import { CategoryFieldStore } from './../../store/content-category-field.store';
import { DotCategoryFieldDialogComponent } from './../dot-category-field-dialog/dot-category-field-dialog.component';
import { DotCategoryFieldComponent } from './dot-category-field.component';

@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockFormComponent {
    // Host Props
    formGroup: FormGroup;
    field: DotCMSContentTypeField;
    contentlet: DotCMSContentlet;
    hasError: boolean;
}

const FAKE_FORM_GROUP = new FormGroup({
    [CATEGORY_FIELD_VARIABLE_NAME]: new FormControl()
});

describe('DotCategoryFieldComponent', () => {
    let spectator: SpectatorHost<DotCategoryFieldComponent, MockFormComponent>;
    let service: SpyObject<CategoriesService>;

    const createHost = createHostFactory({
        component: DotCategoryFieldComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule, MockComponent(DotCategoryFieldDialogComponent)],
        providers: [mockProvider(DotMessageService), mockProvider(DotHttpErrorManagerService)],
        componentViewProviders: [
            CategoryFieldStore,
            mockProvider(CategoriesService, {
                getSelectedHierarchy: vi.fn().mockReturnValue(of(CATEGORY_HIERARCHY_MOCK))
            })
        ],
        detectChanges: false
    });

    describe('Elements', () => {
        describe('With selected', () => {
            beforeEach(() => {
                spectator = createHost(
                    `<form [formGroup]="formGroup">
                        <dot-category-field
                            [field]="field"
                            [contentlet]="contentlet"
                            formControlName="categorias"
                            [hasError]="hasError" />
                    </form>`,
                    {
                        hostProps: {
                            formGroup: FAKE_FORM_GROUP,
                            field: CATEGORY_FIELD_MOCK,
                            contentlet: CATEGORY_FIELD_CONTENTLET_MOCK,
                            hasError: false
                        }
                    }
                );
                service = spectator.inject(CategoriesService, true);
            });

            /**
             * AC-209 — this widget's value is a collection, so there is no single control for
             * `<label for>` to reach. The widget itself is the named thing, via aria-labelledby
             * pointing at the field label. No aria-required: ARIA defines it on radiogroup, not on
             * a plain group.
             */
            it('should expose itself as a group named by the field label', () => {
                // `role` is a static host attribute, applied at creation; aria-labelledby is a
                // binding and needs a change-detection pass, which this suite's setup does not run.
                spectator.detectChanges();

                expect(spectator.element.getAttribute('role')).toBe('group');
                expect(spectator.element.getAttribute('aria-labelledby')).toBe(
                    'label-' + CATEGORY_FIELD_MOCK.variable
                );
                expect(spectator.element.getAttribute('aria-required')).toBeNull();
            });

            it('should render a button for selecting categories', () => {
                spectator.detectChanges();
                expect(spectator.query(byTestId('show-dialog-btn'))).not.toBeNull();
            });

            it('should the button be type=button', () => {
                spectator.detectChanges();
                const selectBtn = spectator.query<HTMLButtonElement>(byTestId('show-dialog-btn'));
                expect(selectBtn.type).toBe('button');
            });

            it('should render the `Select` button as primary', () => {
                spectator.detectChanges();
                const selectBtn = spectator.query<HTMLButtonElement>(byTestId('show-dialog-btn'));
                expect(selectBtn.classList).not.toContain('p-button-secondary');
                expect(selectBtn.classList).not.toContain('p-button-text');
            });

            it('should render a `Clear all` button when there are selected categories', () => {
                spectator.detectChanges();
                expect(spectator.query(byTestId('clear-all-btn'))).not.toBeNull();
            });

            it('should invoke `clearAllSelected` method when the `Clear all` button is clicked', () => {
                spectator.detectChanges();
                const clearAllBtn = spectator.query(byTestId('clear-all-btn'));
                const clearAllSelectedSpy = vi.spyOn(spectator.component, 'clearAllSelected');
                expect(clearAllBtn).not.toBeNull();

                spectator.click(clearAllBtn);

                expect(clearAllSelectedSpy).toHaveBeenCalled();
            });

            it('should clear the store selection and emit an empty value when `Clear all` is clicked', fakeAsync(() => {
                spectator.detectChanges();
                spectator.component.ngOnInit();
                spectator.detectChanges();
                expect(spectator.component.store.selected().length).toBe(2);

                // `onChange` is the ControlValueAccessor callback the effect() in
                // ngOnInit calls whenever `store.selected()` changes; spying on it
                // directly is more reliable in this test harness than reading the
                // value back off the shared host FormGroup (see the disabled tests
                // at the bottom of this file for the same limitation).
                const onChangeSpy = vi.spyOn(
                    spectator.component as unknown as { onChange: (value: unknown) => void },
                    'onChange'
                );

                const clearAllBtn = spectator.query(byTestId('clear-all-btn'));
                spectator.click(clearAllBtn);
                spectator.detectChanges();
                spectator.flushEffects();
                tick();

                expect(spectator.component.store.selected().length).toBe(0);
                expect(onChangeSpy).toHaveBeenCalledWith([]);
            }));

            it('should not render the `Clear all` button after clearing all selected categories', fakeAsync(() => {
                spectator.detectChanges();
                spectator.component.ngOnInit();
                spectator.detectChanges();
                const clearAllBtn = spectator.query(byTestId('clear-all-btn'));
                spectator.click(clearAllBtn);
                spectator.detectChanges();
                tick();

                expect(spectator.query(byTestId('clear-all-btn'))).toBeNull();
            }));

            it('should display the category list with chips when there are categories', async () => {
                spectator.detectChanges();
                spectator.component.ngOnInit();
                spectator.detectChanges();
                expect(spectator.query(byTestId('category-chip-list'))).not.toBeNull();
            });

            it('should form control has the values loaded on the store via ControlValueAccessor', () => {
                // Simulate ControlValueAccessor behavior - writeValue would be called with existing data
                const expectedInodes = MOCK_SELECTED_CATEGORIES_OBJECT.map((cat) => cat.inode);

                // Manually call writeValue to simulate Angular forms integration
                spectator.hostComponent.formGroup
                    .get(CATEGORY_FIELD_MOCK.variable)
                    ?.setValue(expectedInodes);
                spectator.detectChanges();

                // Verify the store has the correct selected categories
                expect(spectator.component.store.selected().length).toBe(2);
            });
        });
    });

    describe('No selected', () => {
        it('should not display the category list with chips when there are no categories', () => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-category-field [field]="field" [contentlet]="contentlet" formControlName="categorias" [hasError]="hasError" />
                </form>`,
                {
                    hostProps: {
                        formGroup: FAKE_FORM_GROUP,
                        field: CATEGORY_FIELD_MOCK,
                        contentlet: {
                            ...CATEGORY_FIELD_CONTENTLET_MOCK,
                            [CATEGORY_FIELD_MOCK.variable]: []
                        },
                        hasError: false
                    }
                }
            );

            service = spectator.inject(CategoriesService, true);
            service.getSelectedHierarchy.mockReturnValue(of([]));

            spectator.detectChanges();

            expect(spectator.query(byTestId('category-chip-list'))).toBeNull();
        });

        it('should not render the `Clear all` button when there are no categories', () => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-category-field [field]="field" [contentlet]="contentlet" formControlName="categorias" [hasError]="hasError" />
                </form>`,
                {
                    hostProps: {
                        formGroup: FAKE_FORM_GROUP,
                        field: CATEGORY_FIELD_MOCK,
                        contentlet: {
                            ...CATEGORY_FIELD_CONTENTLET_MOCK,
                            [CATEGORY_FIELD_MOCK.variable]: []
                        },
                        hasError: false
                    }
                }
            );

            service = spectator.inject(CategoriesService, true);
            service.getSelectedHierarchy.mockReturnValue(of([]));

            spectator.detectChanges();

            expect(spectator.query(byTestId('clear-all-btn'))).toBeNull();
        });
    });

    describe('Interactions', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-category-field [field]="field" [contentlet]="contentlet" formControlName="categorias" [hasError]="hasError" />
                </form>`,
                {
                    hostProps: {
                        formGroup: FAKE_FORM_GROUP,
                        field: CATEGORY_FIELD_MOCK,
                        contentlet: CATEGORY_FIELD_CONTENTLET_MOCK,
                        hasError: false
                    }
                }
            );

            // Initialize form control with mock data
            const expectedInodes = MOCK_SELECTED_CATEGORIES_OBJECT.map((cat) => cat.inode);
            spectator.hostComponent.formGroup
                .get(CATEGORY_FIELD_MOCK.variable)
                ?.setValue(expectedInodes);
        });

        it('should invoke `showCategoriesDialog` method when the select button is clicked', () => {
            spectator.detectChanges();
            const selectBtn = spectator.query(byTestId('show-dialog-btn'));
            const showCategoriesDialogSpy = vi.spyOn(spectator.component, 'openCategoriesDialog');
            expect(selectBtn).not.toBeNull();

            spectator.click(selectBtn);

            expect(showCategoriesDialogSpy).toHaveBeenCalled();
        });

        it('should disable the `Select` button after `openCategoriesDialog` method is invoked', () => {
            const selectBtn = spectator.query(byTestId('show-dialog-btn')) as HTMLButtonElement;
            expect(selectBtn).not.toBeNull();

            spectator.click(selectBtn);

            spectator.detectChanges();

            expect(selectBtn.disabled).toBe(true);
        });

        it('should create a DotCategoryFieldDialogComponent instance when the `Select` button is clicked', async () => {
            spectator.detectChanges();
            const selectBtn = spectator.query<HTMLButtonElement>(byTestId('show-dialog-btn'));
            expect(selectBtn).not.toBeNull();

            expect(spectator.query(DotCategoryFieldDialogComponent)).toBeNull();

            spectator.click(selectBtn);
            await spectator.fixture.whenStable();

            expect(spectator.query(DotCategoryFieldDialogComponent)).not.toBeNull();
        });

        it.skip('should remove DotCategoryFieldDialogComponent when `closedDialog` emit', fakeAsync(async () => {
            spectator.detectChanges();
            spectator.component.ngOnInit();
            spectator.detectChanges();
            const selectBtn = spectator.query(byTestId('show-dialog-btn')) as HTMLButtonElement;

            expect(selectBtn).not.toBeNull();
            spectator.click(selectBtn);
            await spectator.fixture.whenStable();

            const dialogComponentRef = spectator.query(DotCategoryFieldDialogComponent);
            expect(dialogComponentRef).not.toBeNull();

            dialogComponentRef.closedDialog.emit();

            spectator.detectChanges();

            // Check if the dialog component is removed
            expect(spectator.query(DotCategoryFieldDialogComponent)).toBeNull();

            // Check if the button is enabled again
            expect(selectBtn.disabled).toBe(false);

            // Check if the form has the correct value - should maintain the initial values
            const categoryValue = spectator.hostComponent.formGroup.get(
                CATEGORY_FIELD_MOCK.variable
            )?.value;
            const expectedInodes = MOCK_SELECTED_CATEGORIES_OBJECT.map((cat) => cat.inode);
            expect(categoryValue).toEqual(expectedInodes);
        }));
        /*

        it('should set form control value when adding a new category', fakeAsync(() => {
            const newItem: DotCategoryFieldKeyValueObj = {
                key: CATEGORY_LEVEL_2[0].key,
                value: CATEGORY_LEVEL_2[0].categoryName,
                inode: CATEGORY_LEVEL_2[0].inode,
                path: CATEGORY_LEVEL_2[0].categoryName
            };

            // Spy on the onChange callback to verify it gets called

            store.openDialog();
            store.addSelected(newItem);
            store.applyDialogSelection();
            spectator.detectChanges();

            // Wait for effects to run
            tick();
            spectator.detectChanges();

            // Verify the store has the correct selected categories
            const expectedSelectedCategories = [...MOCK_SELECTED_CATEGORIES_OBJECT, newItem];
            expect(store.selected().length).toBe(expectedSelectedCategories.length);

            // Verify the onChange callback was called with the correct values
            const expectedInodes = expectedSelectedCategories.map((cat) => cat.inode);
            const categoryValue = spectator.hostComponent.formGroup.get(
                CATEGORY_FIELD_VARIABLE_NAME
            )?.value;
            expect(categoryValue).toEqual(expectedInodes);
        }));

        it('should set form control value when removing a category', fakeAsync(() => {
            // Get the current store selected items
            const initialSelectedItems = store.selected();
            expect(initialSelectedItems.length).toBe(2);

            store.openDialog();
            store.removeSelected(MOCK_SELECTED_CATEGORIES_OBJECT[1].key);
            store.applyDialogSelection();
            spectator.detectChanges();

            // Wait for effects to run
            tick();
            spectator.detectChanges();

            // Verify the store has one less selected category
            const updatedSelectedItems = store.selected();
            expect(updatedSelectedItems.length).toBe(1);

            // Verify the onChange callback was called with the correct values
            const expectedInodes = updatedSelectedItems.map((cat) => cat.inode);
            const categoryValue = spectator.hostComponent.formGroup.get(
                CATEGORY_FIELD_VARIABLE_NAME
            )?.value;
            expect(categoryValue).toEqual(expectedInodes);
        }));
        */
    });
    // #38884: while the stored categories load, chip skeletons stand in for the chips and
    // neither "Select" nor "Clear all" does anything.
    describe('Loading state (#38884)', () => {
        let hierarchy$: Subject<typeof CATEGORY_HIERARCHY_MOCK>;

        const render = (contentlet: DotCMSContentlet = CATEGORY_FIELD_CONTENTLET_MOCK) => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-category-field
                        [field]="field"
                        [contentlet]="contentlet"
                        formControlName="categorias"
                        [hasError]="hasError" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CATEGORY_FIELD_VARIABLE_NAME]: new FormControl()
                        }),
                        field: CATEGORY_FIELD_MOCK,
                        contentlet,
                        hasError: false
                    },
                    detectChanges: false
                }
            );
            service = spectator.inject(CategoriesService, true);
        };

        const selectButton = () => spectator.query<HTMLButtonElement>(byTestId('show-dialog-btn'));
        const clearAllButton = () => spectator.query<HTMLButtonElement>(byTestId('clear-all-btn'));

        describe('while the stored categories load', () => {
            beforeEach(() => {
                hierarchy$ = new Subject();
                render();
                service.getSelectedHierarchy.mockReturnValue(hierarchy$);
                spectator.detectChanges();
            });

            afterEach(() => {
                service.getSelectedHierarchy.mockReturnValue(of(CATEGORY_HIERARCHY_MOCK));
            });

            it('should show chip skeletons instead of the chips', () => {
                expect(spectator.query(byTestId('category-chips-skeleton'))).toBeTruthy();
                expect(spectator.query(byTestId('category-chip-list'))).toBeNull();
            });

            it('should mark the widget busy', () => {
                expect(spectator.element.getAttribute('aria-busy')).toBe('true');
                expect(spectator.element).toHaveClass(
                    'dot-category-field__container--has-categories',
                    'dot-category-field__container--disabled'
                );
            });

            it('should render "Clear all" and "Select", both disabled', () => {
                expect(clearAllButton()?.disabled).toBe(true);
                expect(selectButton()?.disabled).toBe(true);
            });

            it('should not open the dialog', () => {
                spectator.component.openCategoriesDialog();

                expect(spectator.component.store.isDialogOpen()).toBe(false);
            });

            it('should leave the loading state once the categories arrive', () => {
                hierarchy$.next(CATEGORY_HIERARCHY_MOCK);
                spectator.detectChanges();

                expect(spectator.query(byTestId('category-chips-skeleton'))).toBeNull();
                expect(spectator.query(byTestId('category-chip-list'))).toBeTruthy();
                expect(spectator.element.getAttribute('aria-busy')).toBeNull();
                expect(selectButton()?.disabled).toBe(false);
                expect(clearAllButton()?.disabled).toBe(false);
            });

            it('should leave the loading state when the request fails', () => {
                hierarchy$.error(new Error('boom'));
                spectator.detectChanges();

                expect(spectator.query(byTestId('category-chips-skeleton'))).toBeNull();
                expect(spectator.element.getAttribute('aria-busy')).toBeNull();
                expect(selectButton()?.disabled).toBe(false);
            });
        });

        it('should not load for content without stored categories', () => {
            render({} as DotCMSContentlet);
            spectator.detectChanges();

            expect(spectator.query(byTestId('category-chips-skeleton'))).toBeNull();
            expect(spectator.element.getAttribute('aria-busy')).toBeNull();
            expect(selectButton()?.disabled).toBe(false);
        });

        it('should look like today when ready and the form is disabled', () => {
            render();
            spectator.detectChanges();
            spectator.hostComponent.formGroup.get(CATEGORY_FIELD_VARIABLE_NAME)?.disable();
            spectator.detectChanges();

            expect(spectator.query(byTestId('category-chips-skeleton'))).toBeNull();
            expect(spectator.query(byTestId('category-chip-list'))).toBeTruthy();
            expect(spectator.element.getAttribute('aria-busy')).toBeNull();
            expect(selectButton()?.disabled).toBe(true);
            expect(clearAllButton()?.disabled).toBe(true);
        });
    });
});

/* eslint-disable @typescript-eslint/no-empty-function */
/* eslint-disable @typescript-eslint/no-explicit-any */
import { of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, DebugElement, EventEmitter, Input, Output } from '@angular/core';
import { ComponentFixture, fakeAsync, TestBed, tick, waitForAsync } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { BrowserAnimationsModule } from '@angular/platform-browser/animations';
import { ActivatedRoute } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';

import { ConfirmationService, MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';

import {
    DotAlertConfirmService,
    DotContentTypesInfoService,
    DotCrudService,
    DotEventsService,
    DotFieldService,
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService,
    DotRouterService,
    DOT_STORAGE,
    dotStorage
} from '@dotcms/data-access';
import { LoginService, SiteService } from '@dotcms/dotcms-js';
import {
    DotCMSClazzes,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSContentTypeLayoutRow
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DotIconComponent } from '@dotcms/ui';
import {
    cleanUpDialog,
    createFakeEvent,
    dotcmsContentTypeBasicMock,
    dotcmsContentTypeFieldBasicMock,
    DotMessageDisplayServiceMock,
    LoginServiceMock,
    MockDotMessageService,
    MockDotRouterService,
    mockResponseView,
    SiteServiceMock
} from '@dotcms/utils-testing';

import { DotEditContentTypeCacheService } from './components/fields/content-type-fields-properties-form/field-properties/dot-relationships-property/services/dot-edit-content-type-cache.service';
import { DotContentTypesEditComponent } from './dot-content-types-edit.component';

import { DotMenuService } from '../../../api/services/dot-menu.service';

@Component({
    selector: 'dot-content-type-fields-drop-zone',
    template: '',
    standalone: false
})
class TestContentTypeFieldsDropZoneComponent {
    @Input() layout: DotCMSContentTypeLayoutRow[];
    @Input() loading: boolean;
    @Input() contentType: DotCMSContentType;
    @Output() saveFields = new EventEmitter<DotCMSContentTypeField[]>();
    @Output() removeFields = new EventEmitter<DotCMSContentTypeField[]>();

    cancelLastDragAndDrop(): void {}
}

@Component({
    selector: 'dot-content-type-layout',
    template: '<ng-content></ng-content>',
    standalone: true
})
class TestContentTypeLayoutComponent {
    @Input() contentType: DotCMSContentType;
    @Output() openEditDialog: EventEmitter<any> = new EventEmitter();
    @Output() changeContentTypeName: EventEmitter<string> = new EventEmitter();
}

@Component({
    selector: 'dot-content-types-form',
    template: '',
    standalone: true
})
class TestContentTypesFormComponent {
    @Input() data: DotCMSContentType;
    @Input() layout: DotCMSContentTypeField[];
    @Input() contentType: DotCMSContentType;
    @Output() $send: EventEmitter<DotCMSContentType> = new EventEmitter();
    @Output() $valid: EventEmitter<boolean> = new EventEmitter();

    resetForm = vi.fn();

    submitForm(): void {}
}

@Component({
    selector: 'dot-menu',
    template: '',
    standalone: false
})
export class TestDotMenuComponent {
    @Input() icon: string;
    @Input() float: boolean;
    @Input() model: MenuItem[];
}

const messageServiceMock = new MockDotMessageService({
    'contenttypes.action.form.cancel': 'Cancel',
    'contenttypes.action.edit': 'Edit',
    'contenttypes.action.create': 'Create',
    'contenttypes.action.update': 'Update',
    'contenttypes.content.variable': 'Variable',
    'contenttypes.content.edit.contenttype': 'Edit {0}',
    'contenttypes.content.create.contenttype': 'Create {0}',
    'contenttypes.form.identifier': 'Idenfifier',
    'contenttypes.content.content': 'Content',
    'contenttypes.dropzone.rows.add': 'Add rows',
    'contenttypes.dropzone.rows.tab_divider': 'Add tab'
});

describe('DotContentTypesEditComponent', () => {
    let comp: DotContentTypesEditComponent;
    let fixture: ComponentFixture<DotContentTypesEditComponent>;
    let de: DebugElement;
    let crudService: DotCrudService;
    let location: Location;
    let dotRouterService: DotRouterService;
    let dotHttpErrorManagerService: DotHttpErrorManagerService;
    let dialog: DebugElement;

    const getConfig = (route) => {
        return {
            declarations: [
                DotContentTypesEditComponent,
                TestContentTypeFieldsDropZoneComponent,
                TestDotMenuComponent
            ],
            imports: [
                TestContentTypeLayoutComponent,
                TestContentTypesFormComponent,
                RouterTestingModule.withRoutes([
                    {
                        path: 'content-types-angular',
                        component: DotContentTypesEditComponent
                    }
                ]),
                BrowserAnimationsModule,
                DotIconComponent,
                ButtonModule,
                DialogModule
            ],
            providers: [
                provideHttpClient(),
                provideHttpClientTesting(),
                {
                    provide: LoginService,
                    useClass: LoginServiceMock
                },
                {
                    provide: SiteService,
                    useClass: SiteServiceMock
                },
                {
                    provide: DotMessageService,
                    useValue: messageServiceMock
                },
                {
                    provide: ActivatedRoute,
                    useValue: { data: of(route) }
                },
                { provide: DotRouterService, useClass: MockDotRouterService },
                {
                    provide: DotMessageDisplayService,
                    useClass: DotMessageDisplayServiceMock
                },
                ConfirmationService,
                DotAlertConfirmService,
                DotContentTypesInfoService,
                DotCrudService,
                DotEditContentTypeCacheService,
                DotHttpErrorManagerService,
                DotMenuService,
                DotEventsService,
                DotFieldService,
                Location,
                { provide: GlobalStore, useValue: { addNewBreadcrumb: vi.fn() } }
            ]
        };
    };

    describe('create mode', () => {
        beforeEach(waitForAsync(() => {
            const configCreateMode = getConfig({
                contentType: {
                    baseType: 'CONTENT'
                }
            });

            TestBed.configureTestingModule(configCreateMode);

            fixture = TestBed.createComponent(DotContentTypesEditComponent);
            comp = fixture.componentInstance;
            de = fixture.debugElement;

            crudService = de.injector.get(DotCrudService);
            location = de.injector.get(Location);
            dotRouterService = de.injector.get(DotRouterService);
            dotHttpErrorManagerService = de.injector.get(DotHttpErrorManagerService);

            fixture.detectChanges();
            dialog = de.query(By.css('p-dialog'));

            vi.spyOn(comp, 'onDialogHide');
        }));

        it('should have dialog opened by default & has css base-type class', () => {
            expect(dialog).not.toBeNull();
            expect(comp.show()).toBeTruthy();
        });

        it('should set dialog actions set correctly', () => {
            expect(comp.dialogActions).toEqual({
                accept: {
                    disabled: true,
                    label: 'Create',
                    action: expect.any(Function)
                },
                cancel: {
                    label: 'Cancel',
                    action: expect.any(Function)
                }
            });
        });

        it('should close the dialog when cancel button is clicked', fakeAsync(() => {
            // Open the dialog first
            comp.show.set(true);
            fixture.detectChanges();
            tick();

            const portlet = dotRouterService.currentPortlet.id;

            // Find and click the cancel button
            const cancelButton = de.query(By.css('[data-testId="dotDialogCancelAction"]'));
            expect(cancelButton).toBeTruthy();

            // Simulate user clicking the cancel button
            cancelButton.nativeElement.click();
            fixture.detectChanges();
            tick();

            // Verify that clicking the button called onDialogHide and navigated
            expect(comp.onDialogHide).toHaveBeenCalledTimes(1);
            expect(dotRouterService.gotoPortlet).toHaveBeenCalledWith(`/${portlet}`);
        }));

        it('should NOT have dot-content-type-layout', () => {
            const contentTypeLayout = de.query(By.css('dot-content-type-layout'));
            expect(contentTypeLayout === null).toBe(true);
        });

        it('should have show form by default', () => {
            const contentTypeForm = de.query(By.css('dot-content-types-form'));
            expect(contentTypeForm).not.toBeNull();
            expect(dialog).not.toBeNull();
        });

        it('should NOT have dot-content-type-fields-drop-zone', () => {
            const contentTypeForm = de.query(By.css('dot-content-type-fields-drop-zone'));
            expect(contentTypeForm === null).toBe(true);
        });

        it('should have create title create mode', () => {
            expect(comp.templateInfo.header).toEqual('Create Content');
        });

        it('should disable the dialog focusOnShow while leaving focus trap and closable alone', () => {
            // PrimeNG focuses the first focusable element in DOM order once the open transition
            // ends, which would steal focus from the Name input. See dialogFocusOnShow.
            // The real focus outcome is asserted in
            // content-types-form-dialog-focus.integration.spec.ts.
            expect(dialog.componentInstance.focusOnShow).toBe(false);
            expect(dialog.componentInstance.closable).toBe(false);
            // focusTrap is never bound by us -- this asserts PrimeNG's default as a tripwire, so
            // disabling focusOnShow can never be mistaken for disabling the trap too.
            expect(dialog.componentInstance.focusTrap).toBe(true);
        });

        describe('create', () => {
            let mockContentType: DotCMSContentType;
            let contentTypeForm: DebugElement;

            beforeEach(() => {
                mockContentType = {
                    ...dotcmsContentTypeBasicMock,
                    clazz: 'com.dotcms.contenttype.model.type.ImmutableWidgetContentType',
                    defaultType: false,
                    fixed: false,
                    folder: 'SYSTEM_FOLDER',
                    host: null,
                    name: 'Hello World',
                    system: false
                };

                contentTypeForm = de.query(By.css('dot-content-types-form'));
            });

            it('should create content type', () => {
                const responseContentType: DotCMSContentType = {
                    ...mockContentType,
                    ...{ id: '123' },
                    ...{
                        fields: [
                            {
                                ...dotcmsContentTypeFieldBasicMock,
                                name: 'hello world'
                            }
                        ],
                        layout: [
                            {
                                divider: {
                                    ...dotcmsContentTypeFieldBasicMock
                                },
                                columns: [
                                    {
                                        columnDivider: {
                                            ...dotcmsContentTypeFieldBasicMock
                                        },
                                        fields: [
                                            {
                                                ...dotcmsContentTypeFieldBasicMock,
                                                name: 'hello world'
                                            }
                                        ]
                                    }
                                ]
                            }
                        ]
                    }
                };

                vi.spyOn(crudService, 'postData').mockReturnValue(of([responseContentType]));
                vi.spyOn(location, 'replaceState').mockImplementation(() => {});

                contentTypeForm.triggerEventHandler('$send', mockContentType);

                const replacedWorkflowsPropContentType = {
                    ...mockContentType
                };

                replacedWorkflowsPropContentType['workflow'] = mockContentType.workflows.map(
                    (workflow) => workflow.id
                );
                delete replacedWorkflowsPropContentType.workflows;

                expect(crudService.postData).toHaveBeenCalledWith(
                    'v1/contenttype',
                    replacedWorkflowsPropContentType
                );
                expect(comp.data).toEqual(responseContentType);
                expect(comp.layout).toEqual(responseContentType.layout);
                expect(dotRouterService.goToEditContentType).toHaveBeenCalledWith(
                    '123',
                    dotRouterService.currentPortlet.id
                );
            });

            it('should handle error', () => {
                vi.spyOn(crudService, 'postData').mockReturnValue(
                    throwError(() => mockResponseView(403))
                );
                vi.spyOn(dotHttpErrorManagerService, 'handle');

                contentTypeForm.triggerEventHandler('$send', mockContentType);
                expect(dotHttpErrorManagerService.handle).toHaveBeenCalledTimes(1);
            });

            it('should update workflows value', () => {
                vi.spyOn(crudService, 'postData').mockReturnValue(of([]));

                contentTypeForm.triggerEventHandler('$send', {
                    workflows: [
                        {
                            id: '123',
                            name: 'Hello'
                        },
                        {
                            id: '456',
                            name: 'Work'
                        }
                    ]
                });

                expect(crudService.postData).toHaveBeenCalledWith('v1/contenttype', {
                    workflow: ['123', '456']
                });
            });

            it('should set savingContentType to true while creating and false on success', fakeAsync(() => {
                const response$ = new Subject<DotCMSContentType[]>();
                vi.spyOn(crudService, 'postData').mockReturnValue(response$.asObservable());

                contentTypeForm.triggerEventHandler('$send', mockContentType);
                expect(comp.savingContentType()).toBe(true);

                response$.next([{ ...mockContentType, id: '123', layout: [] }]);
                response$.complete();
                tick();

                expect(comp.savingContentType()).toBe(false);
            }));

            it('should set savingContentType to false on create error', () => {
                vi.spyOn(crudService, 'postData').mockReturnValue(
                    throwError(() => mockResponseView(403))
                );
                vi.spyOn(dotHttpErrorManagerService, 'handle');

                contentTypeForm.triggerEventHandler('$send', mockContentType);
                expect(comp.savingContentType()).toBe(false);
            });
        });

        describe('bind dialog actions to form', () => {
            let form: DebugElement;

            beforeEach(() => {
                form = de.query(By.css('dot-content-types-form'));
                vi.spyOn(form.componentInstance, 'submitForm');
            });

            it('should bind save button disabled attribute to canSave property from the form', () => {
                form.triggerEventHandler('$valid', true);
                expect(comp.dialogActions.accept.disabled).toBe(false);
            });

            it('should submit form when save button is clicked', fakeAsync(() => {
                form.triggerEventHandler('$valid', true);
                tick();
                fixture.detectChanges();
                // Call accept action directly via component
                comp.dialogActions.accept.action();
                expect(form.componentInstance.submitForm).toHaveBeenCalledTimes(1);
            }));
        });

        describe('checkAndOpenFormDialog', () => {
            it('should open form dialog by default in create mode', () => {
                const dialog = de.query(By.css('p-dialog'));
                expect(dialog).not.toBeNull();
                expect(comp.show()).toBeTruthy();
            });
        });
    });

    const currentFieldsInServer = [
        {
            ...dotcmsContentTypeFieldBasicMock,
            name: 'fieldName',
            id: '4',
            clazz: DotCMSClazzes.TEXT,
            sortOrder: 1
        },
        {
            ...dotcmsContentTypeFieldBasicMock,
            name: 'field 3',
            id: '3',
            clazz: DotCMSClazzes.COLUMN,
            sortOrder: 3
        }
    ];

    const currentLayoutInServer: DotCMSContentTypeLayoutRow[] = [
        {
            divider: {
                ...dotcmsContentTypeFieldBasicMock
            },
            columns: [
                {
                    columnDivider: {
                        ...dotcmsContentTypeFieldBasicMock
                    },
                    fields: currentFieldsInServer
                }
            ]
        }
    ];

    const fakeContentType: DotCMSContentType = {
        ...dotcmsContentTypeBasicMock,
        baseType: 'CONTENT',
        id: '1234567890',
        clazz: 'com.dotcms.contenttype.model.type.ImmutableWidgetContentType',
        fields: currentFieldsInServer,
        layout: currentLayoutInServer,
        defaultType: true,
        fixed: true,
        folder: 'folder',
        host: 'host',
        name: 'name',
        owner: 'owner',
        system: false,
        variable: 'helloVariable'
    };

    describe('edit mode', () => {
        let fieldService: DotFieldService;
        let queryParams: Subject<any>;

        beforeEach(waitForAsync(() => {
            queryParams = new Subject();
            const testConfig = getConfig({
                contentType: fakeContentType
            });

            TestBed.configureTestingModule({
                declarations: testConfig.declarations,
                imports: testConfig.imports,
                providers: [
                    {
                        provide: ActivatedRoute,
                        useValue: {
                            data: of({ contentType: fakeContentType }),
                            queryParams: queryParams.asObservable()
                        }
                    },
                    { provide: LoginService, useClass: LoginServiceMock },
                    { provide: SiteService, useClass: SiteServiceMock },
                    { provide: DotMessageService, useValue: messageServiceMock },
                    { provide: DotRouterService, useClass: MockDotRouterService },
                    { provide: DotMessageDisplayService, useClass: DotMessageDisplayServiceMock },
                    { provide: GlobalStore, useValue: { addNewBreadcrumb: vi.fn() } },
                    ConfirmationService,
                    DotAlertConfirmService,
                    DotContentTypesInfoService,
                    DotCrudService,
                    DotEditContentTypeCacheService,
                    DotHttpErrorManagerService,
                    DotMenuService,
                    DotEventsService,
                    DotFieldService,
                    Location
                ]
            });

            fixture = TestBed.createComponent(DotContentTypesEditComponent);
            comp = fixture.componentInstance;
            de = fixture.debugElement;

            fieldService = de.injector.get(DotFieldService);
            crudService = fixture.debugElement.injector.get(DotCrudService);
            location = fixture.debugElement.injector.get(Location);
            dotRouterService = fixture.debugElement.injector.get(DotRouterService);
            dotHttpErrorManagerService = fixture.debugElement.injector.get(
                DotHttpErrorManagerService
            );

            fixture.detectChanges();
            vi.spyOn(comp, 'onDialogHide');
        }));

        const clickEditButton = () => {
            const contentTypeLayout = de.query(By.css('dot-content-type-layout'));
            contentTypeLayout.componentInstance.openEditDialog.next();
            fixture.detectChanges();
            dialog = de.query(By.css('p-dialog'));
        };

        it('should have contentType set in dot-content-type-fields-drop-zone', () => {
            const dropZone = de.query(By.css('dot-content-type-fields-drop-zone'));
            expect(dropZone.componentInstance.contentType.name).toBe('name');
        });

        it('should set data and fields', () => {
            expect(comp.data).toBe(fakeContentType);
            expect(comp.layout).toBe(fakeContentType.layout);
        });

        it('should have dot-content-type-layout', () => {
            const contentTypeLayout = de.query(By.css('dot-content-type-layout'));
            expect(contentTypeLayout === null).toBe(false);
        });

        it('should have dot-content-type-fields-drop-zone', () => {
            const contentTypeForm = de.query(By.css('dot-content-type-fields-drop-zone'));
            expect(contentTypeForm === null).toBe(false);
        });

        it('should have edit content type title', () => {
            clickEditButton();
            expect(comp.templateInfo.header).toEqual('Edit Content');
        });

        it('should open dialog on edit button click', () => {
            clickEditButton();

            expect(dialog).not.toBeNull();
            expect(comp.show()).toBeTruthy();
        });

        it('should disable the dialog focusOnShow while leaving focus trap and closable alone', () => {
            clickEditButton();

            // Same reason as create mode: PrimeNG would steal focus from the Name input after the
            // open transition. focusTrap is an independent input and stays enabled.
            expect(dialog.componentInstance.focusOnShow).toBe(false);
            expect(dialog.componentInstance.closable).toBe(true);
            // See the create-mode counterpart: asserting PrimeNG's own focusTrap default.
            expect(dialog.componentInstance.focusTrap).toBe(true);
        });

        it('should send notifications to add rows & tab divider', () => {
            const dotEventsService = fixture.debugElement.injector.get(DotEventsService);
            vi.spyOn(dotEventsService, 'notify');

            comp.contentTypeActions[0].command({ originalEvent: createFakeEvent('click') });
            expect(comp.contentTypeActions[0].label).toBe('Add rows');
            expect(dotEventsService.notify).toHaveBeenCalledWith('add-row');
            expect(dotEventsService.notify).toHaveBeenCalledTimes(1);

            comp.contentTypeActions[1].command({ originalEvent: createFakeEvent('click') });
            expect(comp.contentTypeActions[1].label).toBe('Add tab');
            expect(dotEventsService.notify).toHaveBeenCalledWith('add-tab-divider');
            expect(dotEventsService.notify).toHaveBeenCalledTimes(2);
        });

        it('should close the dialog', fakeAsync(() => {
            clickEditButton();
            tick();
            fixture.detectChanges();

            // Simulate dialog hide event (visibleChange) - this is what p-dialog emits when closed
            comp.onDialogHide();
            tick();
            fixture.detectChanges();

            expect(comp.onDialogHide).toHaveBeenCalledTimes(1);
            expect(dotRouterService.gotoPortlet).not.toHaveBeenCalled();
        }));

        it('should close the dialog when cancel button is clicked in edit mode', fakeAsync(() => {
            clickEditButton();
            tick();
            fixture.detectChanges();
            expect(comp.show()).toBe(true);

            const cancelButton = de.query(By.css('[data-testId="dotDialogCancelAction"]'));
            expect(cancelButton).toBeTruthy();

            cancelButton.nativeElement.click();
            fixture.detectChanges();
            tick();

            // Edit-mode Cancel must flip show() to false (regression fix for #36298);
            // routing stays on the edit URL — onDialogHide clears the open-config query param
            // instead of routing back to the portlet list.
            expect(comp.show()).toBe(false);
            expect(dotRouterService.gotoPortlet).not.toHaveBeenCalled();
        }));

        it('should mount the form on open and unmount it on dialog hide', fakeAsync(() => {
            // The "form stays mounted through the close fade" guarantee depends on p-dialog's
            // post-animation onHide timing, which jsdom doesn't simulate. We assert the unit-
            // testable invariants: form is mounted while open, unmounted after onDialogHide.
            clickEditButton();
            tick();
            fixture.detectChanges();
            expect(comp.$renderForm()).toBe(true);

            comp.onDialogHide();
            fixture.detectChanges();
            expect(comp.$renderForm()).toBe(false);
        }));

        it('should update fields attribute when a field is edit', () => {
            const layout: DotCMSContentTypeLayoutRow[] = structuredClone(currentLayoutInServer);
            const fieldToUpdate: DotCMSContentTypeField = layout[0].columns[0].fields[0];
            fieldToUpdate.name = 'Updated field';

            vi.spyOn(fieldService, 'saveFields').mockReturnValue(of(layout));

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));
            contentTypeFieldsDropZone.componentInstance.saveFields.emit([fieldToUpdate]);

            expect<any>(fieldService.saveFields).toHaveBeenCalledWith('1234567890', [
                fieldToUpdate
            ]);
            expect(comp.layout).toEqual(layout);
        });

        it('should update fields on dropzone event', () => {
            const layout: DotCMSContentTypeLayoutRow[] = structuredClone(currentLayoutInServer);
            const fieldToUpdate: DotCMSContentTypeField = layout[0].columns[0].fields[0];

            vi.spyOn(fieldService, 'updateField').mockReturnValue(of(layout));

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            comp.layout = [];

            contentTypeFieldsDropZone.triggerEventHandler('editField', fieldToUpdate);

            expect(fieldService.updateField).toHaveBeenCalledWith('1234567890', fieldToUpdate);
            expect(fieldService.updateField).toHaveBeenCalledTimes(1);

            expect(comp.layout).toEqual(layout);
        });

        it('should save fields on dropzone event', () => {
            const newFieldsAdded: DotCMSContentTypeField[] = [
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 1',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableRowField',
                    sortOrder: 1
                },
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 2',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableColumnField',
                    sortOrder: 2
                }
            ];

            const fieldsReturnByServer: DotCMSContentTypeLayoutRow[] =
                structuredClone(currentLayoutInServer);

            vi.spyOn(fieldService, 'saveFields').mockReturnValue(of(fieldsReturnByServer));

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.saveFields.emit(newFieldsAdded);

            // then: the saveFields method has to be called in FileService ...
            expect<any>(fieldService.saveFields).toHaveBeenCalledWith('1234567890', newFieldsAdded);
        });

        it('should show loading when saving fields on dropzone', fakeAsync(() => {
            const newFieldsAdded: DotCMSContentTypeField[] = [
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 1',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableRowField',
                    sortOrder: 1
                },
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 2',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableColumnField',
                    sortOrder: 2
                }
            ];

            const fieldsReturnByServer: DotCMSContentTypeLayoutRow[] =
                structuredClone(currentLayoutInServer);

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            vi.spyOn(fieldService, 'saveFields').mockImplementation(() => {
                // Check loading is set to true before the observable completes
                expect(comp.loadingFields()).toBe(true);
                return of(fieldsReturnByServer);
            });

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.saveFields.emit(newFieldsAdded);
            tick();
            fixture.detectChanges();

            fixture.detectChanges();
            expect(contentTypeFieldsDropZone.componentInstance.loading).toBe(false);
        }));

        it('should update fields on dropzone event when creating a new one or update', () => {
            const newFieldsAdded: DotCMSContentTypeField[] = [
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 1',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableRowField',
                    sortOrder: 1
                }
            ];

            const fieldsReturnByServer: DotCMSContentTypeLayoutRow[] =
                structuredClone(currentLayoutInServer);
            newFieldsAdded.concat(fieldsReturnByServer[0].columns[0].fields);
            fieldsReturnByServer[0].columns[0].fields = newFieldsAdded;

            vi.spyOn(fieldService, 'saveFields').mockReturnValue(of(fieldsReturnByServer));

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.saveFields.emit(newFieldsAdded);
            // ...and the comp.data.fields has to be set to the fields return by the service
            expect(comp.layout).toEqual(fieldsReturnByServer);
        });

        it('should update fields on dropzone event when creating a new row and move a existing field', () => {
            const fieldsReturnByServer: DotCMSContentTypeField[] = currentFieldsInServer.map(
                (field) => {
                    const newfield = Object.assign({}, field);

                    if (!newfield.id) {
                        newfield.id = new Date().getMilliseconds().toString();
                    }

                    return newfield;
                }
            );

            const layout: DotCMSContentTypeLayoutRow[] = structuredClone(currentLayoutInServer);
            layout[0].columns[0].fields = fieldsReturnByServer;
            layout[0].divider.id = new Date().getMilliseconds().toString();
            layout[0].columns[0].columnDivider.id = new Date().getMilliseconds().toString();

            const newRow: DotCMSContentTypeLayoutRow = {
                divider: {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 1',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableRowField',
                    sortOrder: 1
                }
            };

            layout.push(newRow);

            vi.spyOn(fieldService, 'saveFields').mockReturnValue(of(layout));

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.saveFields.emit(layout);
            // ...and the comp.data.fields has to be set to the fields return by the service
            expect(comp.layout).toEqual(layout);
        });

        it('should handle 403 when user does not have permission to save feld', () => {
            const dropZone = de.query(By.css('dot-content-type-fields-drop-zone'));
            vi.spyOn(dropZone.componentInstance, 'cancelLastDragAndDrop');

            const newFieldsAdded: DotCMSContentTypeField[] = [
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 1',
                    id: '1',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableRowField',
                    sortOrder: 1
                },
                {
                    ...dotcmsContentTypeFieldBasicMock,
                    name: 'field 2',
                    id: '2',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableColumnField',
                    sortOrder: 2
                }
            ];

            vi.spyOn(dotHttpErrorManagerService, 'handle');
            vi.spyOn(fieldService, 'saveFields').mockReturnValue(
                throwError(() => mockResponseView(403))
            );

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.saveFields.emit(newFieldsAdded);

            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledTimes(1);
            expect(dropZone.componentInstance.cancelLastDragAndDrop).toHaveBeenCalledTimes(1);
        });

        it('should remove fields on dropzone event', () => {
            const layout: DotCMSContentTypeLayoutRow[] = structuredClone(currentLayoutInServer);
            layout[0].columns[0].fields = layout[0].columns[0].fields.slice(-1);

            vi.spyOn(fieldService, 'deleteFields').mockReturnValue(
                of({ fields: layout, deletedIds: ['3'] })
            );

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            const fieldToRemove = {
                name: 'field 3',
                id: '3',
                clazz: 'com.dotcms.contenttype.model.field.ImmutableColumnField',
                sortOrder: 3
            };

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.removeFields.emit([fieldToRemove]);

            // then: the saveFields method has to be called in FileService with the field ids ...
            expect<any>(fieldService.deleteFields).toHaveBeenCalledWith('1234567890', ['3']);
            // ...and the comp.data.fields has to be set to the fields return by the service
            expect(comp.layout).toEqual(layout);
        });

        it('should handle remove field error', () => {
            vi.spyOn(dotHttpErrorManagerService, 'handle');

            vi.spyOn(fieldService, 'deleteFields').mockReturnValue(
                throwError(() => mockResponseView(403))
            );

            const contentTypeFieldsDropZone = de.query(By.css('dot-content-type-fields-drop-zone'));

            const fieldToRemove = {
                name: 'field 3',
                id: '3',
                clazz: 'com.dotcms.contenttype.model.field.ImmutableColumnField',
                sortOrder: 3
            };

            // when: the saveFields event is tiggered in content-type-fields-drop-zone
            contentTypeFieldsDropZone.componentInstance.removeFields.emit([fieldToRemove]);

            expect(dotHttpErrorManagerService.handle).toHaveBeenCalledTimes(1);
        });

        it('should update Content Type name on dot-content-type-layout event', () => {
            const responseContentType = Object.assign({}, fakeContentType, {
                name: 'CT changed'
            });

            vi.spyOn(crudService, 'putData').mockReturnValue(of(responseContentType));

            const contentTypeLayout = de.query(By.css('dot-content-type-layout'));
            contentTypeLayout.triggerEventHandler('changeContentTypeName', 'CT changed');

            // eslint-disable-next-line @typescript-eslint/no-unused-vars
            const { layout, fields, workflows, ...replacedWorkflowsPropContentType } = {
                ...responseContentType
            };

            replacedWorkflowsPropContentType['workflow'] = fakeContentType.workflows.map(
                (workflow) => workflow.id
            );

            expect(crudService.putData).toHaveBeenCalledWith(
                'v1/contenttype/id/1234567890',
                replacedWorkflowsPropContentType
            );
            expect(comp.data).toEqual(responseContentType);
        });

        describe('update', () => {
            let contentTypeForm: DebugElement;

            beforeEach(() => {
                clickEditButton();
                contentTypeForm = de.query(By.css('dot-content-types-form'));
            });

            it('should update content type', () => {
                const responseContentType = Object.assign({}, fakeContentType, {
                    fields: [{ hello: 'world' }]
                });

                vi.spyOn(crudService, 'putData').mockReturnValue(of(responseContentType));

                contentTypeForm.triggerEventHandler('$send', fakeContentType);

                const replacedWorkflowsPropContentType = {
                    ...fakeContentType
                };

                replacedWorkflowsPropContentType['workflow'] = fakeContentType.workflows.map(
                    (workflow) => workflow.id
                );
                delete replacedWorkflowsPropContentType.workflows;

                expect(crudService.putData).toHaveBeenCalledWith(
                    'v1/contenttype/id/1234567890',
                    replacedWorkflowsPropContentType
                );
                expect(comp.data).toEqual(responseContentType);
            });

            it('should handle error', () => {
                vi.spyOn(dotHttpErrorManagerService, 'handle');
                vi.spyOn(crudService, 'putData').mockReturnValue(
                    throwError(() => mockResponseView(403))
                );

                contentTypeForm.triggerEventHandler('$send', fakeContentType);

                expect(dotHttpErrorManagerService.handle).toHaveBeenCalledTimes(1);
            });

            it('should set savingContentType to true while updating and false on success', fakeAsync(() => {
                const response$ = new Subject<DotCMSContentType>();
                vi.spyOn(crudService, 'putData').mockReturnValue(response$.asObservable());

                contentTypeForm.triggerEventHandler('$send', fakeContentType);
                expect(comp.savingContentType()).toBe(true);

                response$.next(fakeContentType);
                response$.complete();
                tick();

                expect(comp.savingContentType()).toBe(false);
            }));

            it('should set savingContentType to false on update error', () => {
                vi.spyOn(crudService, 'putData').mockReturnValue(
                    throwError(() => mockResponseView(403))
                );
                vi.spyOn(dotHttpErrorManagerService, 'handle');

                contentTypeForm.triggerEventHandler('$send', fakeContentType);
                expect(comp.savingContentType()).toBe(false);
            });

            it('should close the dialog after a successful update', fakeAsync(() => {
                const response$ = new Subject<DotCMSContentType>();
                vi.spyOn(crudService, 'putData').mockReturnValue(response$.asObservable());

                contentTypeForm.triggerEventHandler('$send', fakeContentType);
                fixture.detectChanges();

                expect(comp.show()).toBe(true);

                response$.next(fakeContentType);
                response$.complete();
                tick();
                fixture.detectChanges();

                expect(comp.show()).toBe(false);
            }));

            it('should keep dialog closed after update (no reopen)', fakeAsync(() => {
                const response$ = new Subject<DotCMSContentType>();
                vi.spyOn(crudService, 'putData').mockReturnValue(response$.asObservable());
                vi.spyOn(comp, 'startFormDialog');

                contentTypeForm.triggerEventHandler('$send', fakeContentType);

                response$.next(fakeContentType);
                response$.complete();
                tick();
                fixture.detectChanges();

                expect(comp.show()).toBe(false);
                expect(comp.startFormDialog).not.toHaveBeenCalled();
            }));
        });

        describe('checkAndOpenFormDialog', () => {
            beforeEach(() => {
                vi.spyOn(comp, 'startFormDialog');
            });

            it('should open form dialog when open-config is true', fakeAsync(() => {
                // First detectChanges to trigger subscription
                fixture.detectChanges();
                tick();

                queryParams.next({ 'open-config': 'true' });
                tick();

                expect(comp.startFormDialog).toHaveBeenCalled();
                // Opening via query param gets the same focus handling as every other trigger.
                expect(comp.dialogFocusOnShow).toBe(false);
            }));

            it('should not open form dialog when open-config is false', () =>
                new Promise<void>((done) => {
                    queryParams.next({ 'open-config': 'false' });
                    fixture.detectChanges();

                    setTimeout(() => {
                        expect(comp.startFormDialog).not.toHaveBeenCalled();
                        done();
                    });
                }));

            it('should not open form dialog when open-config is not present', () =>
                new Promise<void>((done) => {
                    queryParams.next({});
                    fixture.detectChanges();

                    setTimeout(() => {
                        expect(comp.startFormDialog).not.toHaveBeenCalled();
                        done();
                    });
                }));

            it('should only subscribe once to queryParams', fakeAsync(() => {
                // First detectChanges to trigger subscription
                fixture.detectChanges();
                tick();

                queryParams.next({ 'open-config': 'true' });
                tick();

                expect(comp.startFormDialog).toHaveBeenCalledTimes(1);

                queryParams.next({ 'open-config': 'true' });
                tick();

                expect(comp.startFormDialog).toHaveBeenCalledTimes(1);
            }));

            it('should not reopen dialog when route.data emits again after update', fakeAsync(() => {
                // Simulate successful update: dialog opens, update fires, dialog closes
                queryParams.next({ 'open-config': 'true' });
                tick();

                expect(comp.startFormDialog).toHaveBeenCalledTimes(1);
                expect(comp.show()).toBe(true);

                comp.show.set(false); // simulates show.set(false) from updateContentType

                // Simulate route.data re-emitting (e.g. triggered by onDialogHide navigation)
                // Since isFirstLoad = false (data was already set on first emission),
                // checkAndOpenFormDialog should NOT run again
                queryParams.next({ 'open-config': 'true' });
                tick();

                expect(comp.startFormDialog).toHaveBeenCalledTimes(1);
                expect(comp.show()).toBe(false);
            }));
        });
    });

    describe('handing the content type over to Content Drive (#38092, FR-026)', () => {
        const handoff = DOT_STORAGE.contentDrive.editorContentType;

        const openEditorWith = (contentType: Partial<DotCMSContentType>) => {
            TestBed.configureTestingModule(getConfig({ contentType }));

            fixture = TestBed.createComponent(DotContentTypesEditComponent);
            fixture.detectChanges();
        };

        // The app's test setup stubs sessionStorage with one that keeps nothing; a handoff
        // needs a storage that keeps what is written.
        const testSetupStorage = window.sessionStorage;

        beforeEach(() => {
            const entries = new Map<string, string>();

            Object.defineProperty(window, 'sessionStorage', {
                value: {
                    getItem: (key: string) => entries.get(key) ?? null,
                    setItem: (key: string, value: string) => entries.set(key, value),
                    removeItem: (key: string) => entries.delete(key)
                },
                writable: true
            });
        });

        afterEach(() => {
            Object.defineProperty(window, 'sessionStorage', {
                value: testSetupStorage,
                writable: true
            });
        });

        it('should hand over the content type it opens', () => {
            openEditorWith(fakeContentType);

            expect(dotStorage.take(handoff)).toBe(fakeContentType.variable);
        });

        it('should replace a content type handed over earlier', () => {
            dotStorage.set(handoff, 'earlier');

            openEditorWith(fakeContentType);

            expect(dotStorage.take(handoff)).toBe(fakeContentType.variable);
        });

        it('should withdraw the handoff when it opens a form', () => {
            dotStorage.set(handoff, 'earlier');

            openEditorWith({ ...fakeContentType, baseType: 'FORM' });

            expect(dotStorage.take(handoff)).toBeNull();
        });

        it('should withdraw the handoff when it opens a system type', () => {
            dotStorage.set(handoff, 'earlier');

            openEditorWith({ ...fakeContentType, system: true });

            expect(dotStorage.take(handoff)).toBeNull();
        });

        it('should leave the handoff alone while creating a new one', () => {
            dotStorage.set(handoff, 'earlier');

            openEditorWith({ baseType: 'CONTENT' });

            expect(dotStorage.take(handoff)).toBe('earlier');
        });

        it('should not write the key Content Drive used to read', () => {
            openEditorWith(fakeContentType);

            expect(sessionStorage.getItem('dotcms.content-drive.lastContentType')).toBeNull();
        });
    });

    afterEach(() => {
        cleanUpDialog(fixture);
    });
});

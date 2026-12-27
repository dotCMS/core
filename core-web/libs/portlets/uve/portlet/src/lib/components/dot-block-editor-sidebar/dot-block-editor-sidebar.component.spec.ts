import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { Component, CUSTOM_ELEMENTS_SCHEMA, input, output } from '@angular/core';

import { ConfirmationService } from 'primeng/api';
import { Drawer } from 'primeng/drawer';

import { BlockEditorModule } from '@dotcms/block-editor';
import {
    DotAlertConfirmService,
    DotContentTypeService,
    DotMessageService,
    DotPropertiesService,
    DotWorkflowActionsFireService
} from '@dotcms/data-access';
import { DotCMSContentType, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotCMSEditorComponent } from '@dotcms/new-block-editor';
import {
    dotcmsContentTypeBasicMock,
    MockDotMessageService,
    mockResponseView
} from '@dotcms/utils-testing';

import { DotBlockEditorSidebarComponent } from './dot-block-editor-sidebar.component';

const BLOCK_EDITOR_FIELD = {
    clazz: 'com.dotcms.contenttype.model.field.ImmutableStoryBlockField',
    contentTypeId: '799f176a-d32e-4844-a07c-1b5fcd107578',
    dataType: 'LONG_TEXT',
    fieldType: 'Story-Block',
    fieldTypeLabel: 'Block Editor',
    fixed: false,
    iDate: 1649791703000,
    id: '71fe962eb681c5ffd6cd1623e5fc575a',
    indexed: false,
    listed: false,
    hint: 'A helper text',
    modDate: 1699364930000,
    name: 'Blog Content',
    readOnly: false,
    required: false,
    searchable: false,
    sortOrder: 13,
    unique: false,
    variable: 'testName',
    fieldVariables: [
        {
            clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
            fieldId: '71fe962eb681c5ffd6cd1623e5fc575a',
            id: 'b19e1d5d-47ad-40d7-b2bf-ccd0a5a86590',
            key: 'allowedBlocks',
            value: 'heading1'
        },
        {
            clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
            fieldId: '71fe962eb681c5ffd6cd1623e5fc575a',
            id: 'b19e1d5d-47ad-40d7-b2bf-ccd0a5a86590',
            key: 'allowedContentTypes',
            value: 'Activity'
        },
        {
            clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
            fieldId: '71fe962eb681c5ffd6cd1623e5fc575a',
            id: 'b19e1d5d-47ad-40d7-b2bf-ccd0a5a86590',
            key: 'styles',
            value: 'height:50%'
        }
    ]
} as unknown as DotCMSContentTypeField;

const messageServiceMock = new MockDotMessageService({
    'editpage.inline.error': 'An error occurred',
    error: 'Error'
});

const EVENT_DATA = {
    fieldName: 'testName',
    contentType: 'Blog',
    language: 2,
    inode: 'testInode',
    content: {
        conent: [],
        type: 'doc'
    }
};

const contentTypeMock: DotCMSContentType = {
    ...dotcmsContentTypeBasicMock,
    fields: [BLOCK_EDITOR_FIELD]
};

/** The contentlet a block editor's "Edit" names. */
const CONTENTLET_EDIT = {
    identifier: 'embedded-identifier',
    inode: 'embedded-inode',
    contentType: 'Activity',
    title: 'Embedded activity'
};

describe('DotBlockEditorSidebarComponent', () => {
    let spectator: Spectator<DotBlockEditorSidebarComponent>;
    let dotContentTypeService: DotContentTypeService;
    let dotAlertConfirmService: DotAlertConfirmService;
    let dotWorkflowActionsFireService: DotWorkflowActionsFireService;

    const createComponent = createComponentFactory({
        component: DotBlockEditorSidebarComponent,
        schemas: [CUSTOM_ELEMENTS_SCHEMA],
        overrideComponents: [
            [
                DotBlockEditorSidebarComponent,
                {
                    remove: { imports: [DotCMSEditorComponent, BlockEditorModule] },
                    add: { imports: [MockComponent(DotCMSEditorComponent)] }
                }
            ]
        ],
        providers: [
            DotAlertConfirmService,
            ConfirmationService,
            { provide: DotMessageService, useValue: messageServiceMock },
            {
                provide: DotWorkflowActionsFireService,
                useValue: {
                    saveContentlet: vi.fn()
                }
            },
            mockProvider(DotContentTypeService),
            mockProvider(DotPropertiesService, {
                getFeatureFlag: vi.fn().mockReturnValue(of(true))
            })
        ]
    });

    beforeEach(() => {
        spectator = createComponent();
        dotContentTypeService = spectator.inject(DotContentTypeService, true);
        dotAlertConfirmService = spectator.inject(DotAlertConfirmService, true);
        dotWorkflowActionsFireService = spectator.inject(DotWorkflowActionsFireService, true);

        vi.spyOn(dotContentTypeService, 'getContentType').mockReturnValue(of(contentTypeMock));

        spectator.component.open(EVENT_DATA);
        spectator.detectChanges();
    });

    it('should set drawer with correct inputs', () => {
        const drawer = spectator.query(Drawer);
        expect(drawer!.position()).toBe('right');
        expect(drawer!.blockScroll).toBe(true);
        expect(drawer!.dismissible).toBe(false);
        expect(drawer!.closable).toBe(false);
        expect(drawer!.closeOnEscape).toBe(false);
    });

    it('should set inputs to the block editor', () => {
        const blockEditor = spectator.query(DotCMSEditorComponent);

        expect(blockEditor!.field).toEqual(BLOCK_EDITOR_FIELD);
        expect(blockEditor!.languageId).toBe(EVENT_DATA.language);
        expect(blockEditor!.value).toEqual(EVENT_DATA.content);
        // The editor must fill the drawer height when rendered inline in the UVE sidebar.
        expect(blockEditor!.fillHeight).toBe(true);
        expect(dotContentTypeService.getContentType).toHaveBeenCalledWith('Blog');
    });

    it('should save changes in the editor', () => {
        const spyWorkflowService = vi
            .spyOn(dotWorkflowActionsFireService, 'saveContentlet')
            .mockReturnValue(of({}));
        const blockEditor = spectator.query(DotCMSEditorComponent);

        const newValue = { data: 'test value 1' };
        blockEditor!.valueChange.emit(newValue);

        spectator.detectChanges();

        const saveBtn = spectator.query(byTestId('save-btn')) as HTMLButtonElement;

        saveBtn.click();
        spectator.detectChanges();

        expect(dotContentTypeService.getContentType).toHaveBeenCalledWith('Blog');
        expect(spyWorkflowService).toHaveBeenCalledWith(
            expect.objectContaining({
                variantName: 'DEFAULT',
                testName: JSON.stringify(newValue)
            })
        );
    });

    it('should pass the variantName input to saveContentlet when set', () => {
        const spyWorkflowService = vi
            .spyOn(dotWorkflowActionsFireService, 'saveContentlet')
            .mockReturnValue(of({}));
        const blockEditor = spectator.query(DotCMSEditorComponent);

        spectator.setInput('variantName', 'my-experiment-variant');

        const newValue = { data: 'variant value' };
        blockEditor!.valueChange.emit(newValue);
        spectator.detectChanges();

        const saveBtn = spectator.query(byTestId('save-btn')) as HTMLButtonElement;
        saveBtn.click();
        spectator.detectChanges();

        expect(spyWorkflowService).toHaveBeenCalledWith(
            expect.objectContaining({ variantName: 'my-experiment-variant' })
        );
    });

    it('should call drawer close when cancel is clicked', () => {
        const drawer = spectator.query(Drawer);
        const closeSpy = vi.spyOn(drawer!, 'close');

        const cancelBtn = spectator.query(byTestId('cancel-btn')) as HTMLButtonElement;
        cancelBtn.click();
        spectator.detectChanges();

        expect(closeSpy).toHaveBeenCalled();
    });

    it('should display a toast on saving error', () => {
        const error404 = mockResponseView(404, '', null!, {
            error: { message: 'An error occurred' }
        });
        const dotAletConfirmServiceSpy = vi.spyOn(dotAlertConfirmService, 'alert');
        const spyWorkflowService = vi
            .spyOn(dotWorkflowActionsFireService, 'saveContentlet')
            .mockReturnValue(throwError(() => error404));

        const blockEditor = spectator.query(DotCMSEditorComponent);
        const newValue = { data: 'test value 1' };
        blockEditor!.valueChange.emit(newValue);

        spectator.detectChanges();

        const saveBtn = spectator.query(byTestId('save-btn')) as HTMLButtonElement;
        saveBtn.click();
        spectator.detectChanges();

        expect(spyWorkflowService).toHaveBeenCalled();
        expect(dotAletConfirmServiceSpy).toHaveBeenCalled();
    });

    it('should call event.stopPropagation on escape keydown', () => {
        const event = new KeyboardEvent('keydown', { key: 'Escape' });
        vi.spyOn(event, 'stopPropagation');

        const container = spectator.query('[data-testId="dot-container"]');
        container!.dispatchEvent(event);

        expect(event.stopPropagation).toHaveBeenCalled();
    });

    // A contentlet's "Edit" in the editor's toolbar asks the host to open it; the UVE opens it in
    // the side panel (#38303, review R1).
    it('should pass on the contentlet the new block editor asks to edit', () => {
        const contentletEdit = vi.fn();
        spectator.output('contentletEdit').subscribe(contentletEdit);

        spectator.query(DotCMSEditorComponent)?.contentletEdit.emit(CONTENTLET_EDIT);

        expect(contentletEdit).toHaveBeenCalledTimes(1);
        expect(contentletEdit).toHaveBeenCalledWith(CONTENTLET_EDIT);
    });

    afterEach(() => vi.clearAllMocks());
});

/** Stands in for the legacy block editor, which `BlockEditorModule` declares. */
@Component({
    selector: 'dot-old-block-editor',
    template: ''
})
class MockOldBlockEditorComponent {
    readonly field = input<DotCMSContentTypeField>();
    readonly value = input<unknown>();
    readonly languageId = input<number>();
    readonly valueChange = output<unknown>();
    readonly contentletEdit = output<{ inode: string; contentType: string }>();
}

describe('DotBlockEditorSidebarComponent with the legacy block editor', () => {
    let spectator: Spectator<DotBlockEditorSidebarComponent>;

    const createComponent = createComponentFactory({
        component: DotBlockEditorSidebarComponent,
        schemas: [CUSTOM_ELEMENTS_SCHEMA],
        overrideComponents: [
            [
                DotBlockEditorSidebarComponent,
                {
                    remove: { imports: [DotCMSEditorComponent, BlockEditorModule] },
                    add: { imports: [MockOldBlockEditorComponent] }
                }
            ]
        ],
        providers: [
            DotAlertConfirmService,
            ConfirmationService,
            { provide: DotMessageService, useValue: messageServiceMock },
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(DotContentTypeService, {
                getContentType: vi.fn().mockReturnValue(of(contentTypeMock))
            }),
            mockProvider(DotPropertiesService, {
                getFeatureFlag: vi.fn().mockReturnValue(of(false))
            })
        ]
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.component.open(EVENT_DATA);
        spectator.detectChanges();
    });

    it('should pass on the contentlet the legacy block editor asks to edit', () => {
        const contentletEdit = vi.fn();
        spectator.output('contentletEdit').subscribe(contentletEdit);

        spectator.query(MockOldBlockEditorComponent)?.contentletEdit.emit(CONTENTLET_EDIT);

        expect(contentletEdit).toHaveBeenCalledTimes(1);
        expect(contentletEdit).toHaveBeenCalledWith(CONTENTLET_EDIT);
    });
});

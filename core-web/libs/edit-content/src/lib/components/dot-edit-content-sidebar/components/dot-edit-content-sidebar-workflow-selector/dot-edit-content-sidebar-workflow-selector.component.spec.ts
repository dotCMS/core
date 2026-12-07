import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { expect, vi } from 'vitest';

import { SelectItem } from 'primeng/api';
import { ButtonDirective } from 'primeng/button';
import { ConfirmDialog } from 'primeng/confirmdialog';
import { Dialog } from 'primeng/dialog';
import { MultiSelect } from 'primeng/multiselect';
import { Select } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSWorkflow } from '@dotcms/dotcms-models';

import { DotEditContentSidebarWorkflowSelectorComponent } from './dot-edit-content-sidebar-workflow-selector.component';

import { WorkflowSelectionState } from '../../../../models/dot-edit-content.model';
import { MOCK_WORKFLOW_DATA } from '../../../../utils/edit-content.mock';
import { DotEditContentSidebarNoticeComponent } from '../dot-edit-content-sidebar-notice/dot-edit-content-sidebar-notice.component';

const SYSTEM = MOCK_WORKFLOW_DATA[0].scheme as DotCMSWorkflow;
const BLOGS = MOCK_WORKFLOW_DATA[1].scheme as DotCMSWorkflow;
const ARCHIVED = { ...BLOGS, id: 'archived-id', name: 'Old', archived: true } as DotCMSWorkflow;
/** The assign multiselect; `ngModelChange` comes from NgModel, so it is triggered by selector. */
const ASSIGN_SELECT = '[data-testid="sidebar-workflow-assign-select"]';

/** The selector's inputs, by alias, so a test table with a misspelt input fails to compile. */
type SelectorInputs = {
    state: WorkflowSelectionState;
    contentTypeName?: string;
    assignOptions?: DotCMSWorkflow[];
    assignOptionsLoading?: boolean;
    assigning?: boolean;
    selectOptions?: SelectItem[];
    canAccessWorkflowSchemes?: boolean | null;
    selectedSchemeId?: string | null;
    assignRejected?: boolean;
    disabled?: boolean;
};

/** Echoes the message key, followed by its arguments, so the texts can be asserted. */
const echoMessage = (key: string, ...args: string[]) =>
    args.length ? `${key}:${args.join(',')}` : key;

/**
 * The workflow area of the Actions tab when there is no action to show yet (#38648).
 * DotMessageService echoes the key, followed by its arguments, so the texts can be asserted.
 */
describe('DotEditContentSidebarWorkflowSelectorComponent', () => {
    let spectator: Spectator<DotEditContentSidebarWorkflowSelectorComponent>;

    const createComponent = createComponentFactory({
        component: DotEditContentSidebarWorkflowSelectorComponent,
        providers: [
            {
                provide: DotMessageService,
                useValue: {
                    get: vi.fn(echoMessage)
                }
            }
        ],
        detectChanges: false
    });

    /**
     * Creates the selector with its inputs set by alias. Spectator types `props` by class field
     * (`$state`), not by alias (`state`), so the one cast lives here and the callers stay typed.
     */
    const createSelector = (props: SelectorInputs) => createComponent({ props: props as never });

    const multiSelect = () => spectator.query(MultiSelect);
    const assignButton = () =>
        spectator.query<HTMLButtonElement>('button[data-testid="sidebar-workflow-assign-button"]');
    const notice = () => spectator.query(byTestId('sidebar-workflow-selector-notice'));
    const selectLabel = () =>
        spectator.query<HTMLLabelElement>(byTestId('sidebar-workflow-select-label'));
    const noticeComponent = () => spectator.query(DotEditContentSidebarNoticeComponent);
    /** The notice icon is a Material Symbols ligature, so its name is its text. */
    const noticeIcon = () =>
        spectator.query(
            '[data-testid="sidebar-workflow-selector-notice"] [data-testid="sidebar-notice-icon"]'
        );

    describe('notice icon', () => {
        it.each([
            { state: 'assign', assignOptions: [SYSTEM] },
            { state: 'assign-denied', assignOptions: [SYSTEM] },
            { state: 'select', selectOptions: [] },
            { state: 'no-actions', canAccessWorkflowSchemes: false }
        ] satisfies SelectorInputs[])('should show the warning symbol in $state', (props) => {
            spectator = createSelector(props);
            spectator.detectChanges();

            expect(noticeIcon()?.textContent?.trim()).toBe('warning');
        });
    });

    describe('assign: the content type has no scheme', () => {
        beforeEach(() => {
            spectator = createSelector({
                state: 'assign',
                contentTypeName: 'Blog Post',
                assignOptions: [SYSTEM, ARCHIVED]
            });
            spectator.detectChanges();
        });

        it('should name the content type in the notice', () => {
            expect(notice()).toContainText(
                'edit.content.sidebar.workflow.assign.message:Blog Post'
            );
        });

        // qa final: a failed options load could only be retried by reloading the page.
        it('should ask for the options each time the multiselect opens', () => {
            const requestSpy = vi.fn();
            spectator.output('assignOptionsRequested').subscribe(requestSpy);

            spectator.triggerEventHandler(ASSIGN_SELECT, 'onPanelShow', null);
            spectator.triggerEventHandler(ASSIGN_SELECT, 'onPanelShow', null);

            expect(requestSpy).toHaveBeenCalledTimes(2);
        });

        it('should offer the schemes as given, enabled', () => {
            expect(multiSelect()).toExist();
            expect(multiSelect()?.options).toEqual([SYSTEM, ARCHIVED]);
            expect(multiSelect()?.$disabled()).toBe(false);
        });

        // Developer, 2026-12-01: no visible label; the name is kept for screen readers.
        it('should name the multiselect without a visible label', () => {
            expect(spectator.query(byTestId('sidebar-workflow-assign-select'))).toExist();
            expect(spectator.query('label')).toBeNull();
            expect(multiSelect()?.ariaLabel).toBe('edit.content.sidebar.workflow.assign.label');
        });

        it('should not label archived schemes', () => {
            expect(spectator.element).not.toContainText('archived');
        });

        it('should disable Assign until a scheme is selected', () => {
            expect(assignButton()).toExist();
            expect(assignButton()?.disabled).toBe(true);
        });

        it('should emit the ids of the selected schemes on Assign, with no confirmation', () => {
            const assignSpy = vi.fn();
            spectator.output('assign').subscribe(assignSpy);

            spectator.triggerEventHandler(ASSIGN_SELECT, 'ngModelChange', [SYSTEM, BLOGS]);
            spectator.detectChanges();
            expect(assignButton()?.disabled).toBe(false);

            spectator.click(assignButton() ?? undefined);

            expect(assignSpy).toHaveBeenCalledTimes(1);
            expect(assignSpy).toHaveBeenCalledWith([SYSTEM.id, BLOGS.id]);
            expect(spectator.query(Dialog)).toBeNull();
            expect(spectator.query(ConfirmDialog)).toBeNull();
        });

        // When loading the options fails, the store reports the error and leaves the list
        // empty: nothing can be picked, so nothing can be assigned.
        it('should keep Assign disabled when there are no options', () => {
            spectator.setInput('assignOptions', []);
            spectator.setInput('assignOptionsLoading', false);
            spectator.detectChanges();

            expect(multiSelect()?.options).toEqual([]);
            expect(assignButton()?.disabled).toBe(true);
        });

        it('should show the multiselect loading while the options load', () => {
            spectator.setInput('assignOptionsLoading', true);
            spectator.detectChanges();

            expect(multiSelect()?.loading).toBe(true);
        });

        // qa, 2026-12-01: after a 403 the disabled picker still showed the picked schemes.
        it('should clear the picked schemes when the state becomes assign-denied', async () => {
            spectator.triggerEventHandler(ASSIGN_SELECT, 'ngModelChange', [SYSTEM, BLOGS]);
            spectator.detectChanges();

            spectator.setInput('state', 'assign-denied');
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();

            expect(multiSelect()?.modelValue() ?? []).toEqual([]);
        });

        // dotreviewer: the pick could change while the earlier one was being saved.
        it('should disable the multiselect while saving', () => {
            spectator.setInput('assigning', true);
            spectator.detectChanges();

            expect(multiSelect()?.$disabled()).toBe(true);
        });

        it('should disable Assign and show it loading while saving', () => {
            spectator.triggerEventHandler(ASSIGN_SELECT, 'ngModelChange', [SYSTEM]);
            spectator.setInput('assigning', true);
            spectator.detectChanges();

            expect(assignButton()?.disabled).toBe(true);
            expect(spectator.query(ButtonDirective)?.loading).toBe(true);
        });
    });

    describe('assign-denied: the user may not edit content types (up front, or after a 403)', () => {
        beforeEach(() => {
            spectator = createSelector({
                state: 'assign-denied',
                contentTypeName: 'Blog Post',
                assignOptions: [SYSTEM]
            });
            spectator.detectChanges();
        });

        it('should tell the author to contact an admin', () => {
            expect(notice()).toContainText('edit.content.sidebar.workflow.assign.denied');
        });

        it('should keep the yellow warning notice when the denial is known up front', () => {
            expect(noticeComponent()?.severity()).toBe('warning');
        });

        // Developer, 2026-12-01: a 403 after trying is shown as an error, with the same text.
        it('should show the notice as an error when the server refused the assign', () => {
            spectator.setInput('assignRejected', true);
            spectator.detectChanges();

            expect(noticeComponent()?.severity()).toBe('error');
            expect(notice()).toContainText('edit.content.sidebar.workflow.assign.denied');
        });

        it('should show the multiselect and the Assign button, both disabled', () => {
            expect(multiSelect()).toExist();
            expect(multiSelect()?.$disabled()).toBe(true);
            expect(assignButton()).toExist();
            expect(assignButton()?.disabled).toBe(true);
        });
    });

    describe('select: two or more schemes, none picked yet', () => {
        const OPTIONS = [
            { value: SYSTEM.id, label: SYSTEM.name },
            { value: BLOGS.id, label: BLOGS.name }
        ];

        beforeEach(() => {
            spectator = createSelector({ state: 'select', selectOptions: OPTIONS });
            spectator.detectChanges();
        });

        it('should ask the author to pick a workflow', () => {
            expect(notice()).toContainText('edit.content.sidebar.workflow.select.message');
        });

        it('should offer the schemes in a single select', () => {
            const select = spectator.query(Select);

            expect(spectator.query(byTestId('sidebar-workflow-select'))).toExist();
            expect(select?.options).toEqual(OPTIONS);
            expect(multiSelect()).toBeNull();
            expect(assignButton()).toBeNull();
        });

        it('should label the select "Workflow Actions"', () => {
            expect(selectLabel()).toExist();
            expect(selectLabel()).toHaveText('edit.content.sidebar.workflow.actions.label');
        });

        // PrimeNG's select is a <span role="combobox">, which `<label for>` cannot name.
        it('should name the select by its label through aria-labelledby', () => {
            const labelId = selectLabel()?.id;
            const combobox = spectator.query('[role="combobox"]');

            expect(labelId).toBeTruthy();
            expect(combobox?.getAttribute('aria-labelledby')).toBe(labelId);
            expect(spectator.query(Select)?.ariaLabel).toBeUndefined();
        });

        it('should emit the picked scheme once, without a button', () => {
            const selectSpy = vi.fn();
            spectator.output('schemeSelected').subscribe(selectSpy);

            spectator.triggerEventHandler(Select, 'onChange', {
                originalEvent: new Event('change'),
                value: BLOGS.id
            });

            expect(selectSpy).toHaveBeenCalledTimes(1);
            expect(selectSpy).toHaveBeenCalledWith(BLOGS.id);
        });

        it('should show no value', async () => {
            await spectator.fixture.whenStable();

            expect(spectator.query(Select)?.modelValue()).toBeFalsy();
        });
    });

    // Developer review 2026-12-01 (AC-010): above the actions, to switch the current scheme.
    describe('select with a scheme already current', () => {
        const OPTIONS = [
            { value: SYSTEM.id, label: SYSTEM.name },
            { value: BLOGS.id, label: BLOGS.name }
        ];

        beforeEach(() => {
            spectator = createSelector({
                state: 'select',
                selectOptions: OPTIONS,
                selectedSchemeId: BLOGS.id
            });
            spectator.detectChanges();
        });

        it('should show the current scheme in the select', async () => {
            await spectator.fixture.whenStable();

            expect(spectator.query(Select)?.modelValue()).toBe(BLOGS.id);
        });

        it('should not ask the author to pick one', () => {
            expect(notice()).toBeNull();
        });

        it('should still label the select "Workflow Actions"', () => {
            expect(selectLabel()).toHaveText('edit.content.sidebar.workflow.actions.label');
        });

        it('should emit the other scheme when the author switches', () => {
            const selectSpy = vi.fn();
            spectator.output('schemeSelected').subscribe(selectSpy);

            spectator.triggerEventHandler(Select, 'onChange', {
                originalEvent: new Event('change'),
                value: SYSTEM.id
            });

            expect(selectSpy).toHaveBeenCalledWith(SYSTEM.id);
        });

        it('should keep the select enabled by default', () => {
            expect(spectator.query(Select)?.$disabled()).toBe(false);
        });

        // dotreviewer, round 2: no switching while an action is saving.
        it('should disable the select when disabled is set', () => {
            spectator.setInput('disabled', true);
            spectator.detectChanges();

            expect(spectator.query(Select)?.$disabled()).toBe(true);
        });
    });

    describe('no-actions: schemes assigned, no action available', () => {
        // One usable scheme with no action lands here, not on `select`: no select, no label.
        it('should not show the "Workflow Actions" label', () => {
            spectator = createSelector({ state: 'no-actions', canAccessWorkflowSchemes: true });
            spectator.detectChanges();

            expect(selectLabel()).toBeNull();
            expect(spectator.query(Select)).toBeNull();
        });

        const link = () =>
            spectator.query<HTMLAnchorElement>('a[data-testid="sidebar-workflow-schemes-link"]');

        it('should link to the Workflows portlet for a user who can open it', () => {
            spectator = createSelector({ state: 'no-actions', canAccessWorkflowSchemes: true });
            spectator.detectChanges();

            expect(notice()).toContainText('edit.content.sidebar.workflow.no.actions.admin');
            expect(link()).toExist();
            expect(link()?.getAttribute('href')).toBe('/dotAdmin/#/c/workflow-schemes');
            expect(link()).toContainText('edit.content.sidebar.workflow.no.actions.link');
        });

        // qa final: whitespace around the link rendered "Check your workflow scheme ."
        it('should read as one sentence around the link, with no stray spaces', () => {
            const get = vi.mocked(spectator.inject(DotMessageService).get);
            const texts: Record<string, string> = {
                'edit.content.sidebar.workflow.no.actions.admin':
                    'There are no workflow actions available for this step. Check your {0}.',
                'edit.content.sidebar.workflow.no.actions.link': 'workflow scheme'
            };
            get.mockImplementation((key: string, ...args: string[]) =>
                key in texts ? texts[key] : echoMessage(key, ...args)
            );

            try {
                spectator = createSelector({ state: 'no-actions', canAccessWorkflowSchemes: true });
                spectator.detectChanges();

                const content = spectator.query(
                    '[data-testid="sidebar-workflow-selector-notice"] [data-testid="sidebar-notice-content"]'
                );
                expect(content?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
                    'There are no workflow actions available for this step. Check your workflow scheme.'
                );
            } finally {
                get.mockImplementation(echoMessage);
            }
        });

        it.each([false, null])(
            'should tell the author to contact an admin when access is %s',
            (canAccessWorkflowSchemes) => {
                spectator = createSelector({ state: 'no-actions', canAccessWorkflowSchemes });
                spectator.detectChanges();

                expect(notice()).toContainText('edit.content.sidebar.workflow.no.actions');
                expect(notice()).not.toContainText('no.actions.admin');
                expect(link()).toBeNull();
            }
        );

        it('should show no control', () => {
            spectator = createSelector({ state: 'no-actions', canAccessWorkflowSchemes: true });
            spectator.detectChanges();

            expect(multiSelect()).toBeNull();
            expect(spectator.query(Select)).toBeNull();
            expect(assignButton()).toBeNull();
        });
    });
});

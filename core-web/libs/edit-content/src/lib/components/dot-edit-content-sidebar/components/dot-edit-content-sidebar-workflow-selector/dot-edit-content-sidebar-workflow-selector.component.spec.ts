import { byTestId, createComponentFactory, Spectator, SpyObject } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { afterEach, expect, vi } from 'vitest';

import { SelectItem } from 'primeng/api';
import { Select } from 'primeng/select';

import { DotCurrentUserService, DotMessageService } from '@dotcms/data-access';
import { DotCMSWorkflow } from '@dotcms/dotcms-models';

import { DotEditContentSidebarWorkflowSelectorComponent } from './dot-edit-content-sidebar-workflow-selector.component';

import { WorkflowAreaStatus } from '../../../../models/dot-edit-content.model';
import { MOCK_WORKFLOW_DATA } from '../../../../utils/edit-content.mock';

const SYSTEM = MOCK_WORKFLOW_DATA[0].scheme as DotCMSWorkflow;
const BLOGS = MOCK_WORKFLOW_DATA[1].scheme as DotCMSWorkflow;

/** The selector's inputs, by alias, so a test table with a misspelt input fails to compile. */
type SelectorInputs = {
    status: WorkflowAreaStatus;
    schemeOptions?: SelectItem[];
    schemeId?: string | null;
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
    let dotCurrentUserService: SpyObject<DotCurrentUserService>;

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
        mocks: [DotCurrentUserService],
        detectChanges: false
    });

    /**
     * Creates the selector with its inputs set by alias, and the given answer to the Workflows
     * portlet access check. Spectator types `props` by class field (`$status`), not by alias
     * (`status`), so the one cast lives here and the callers stay typed.
     */
    const createSelector = (props: SelectorInputs, canAccessWorkflowSchemes = true) => {
        const created = createComponent({ props: props as never });
        dotCurrentUserService = created.inject(DotCurrentUserService);
        dotCurrentUserService.hasAccessToPortlet.mockReturnValue(of(canAccessWorkflowSchemes));

        return created;
    };

    /** Renders, lets the portlet access check answer, and renders its answer. */
    const render = async () => {
        spectator.detectChanges();
        await spectator.fixture.whenStable();
        spectator.detectChanges();
    };

    const notice = () => spectator.query(byTestId('sidebar-workflow-selector-notice'));
    const link = () =>
        spectator.query<HTMLAnchorElement>('a[data-testid="sidebar-workflow-schemes-link"]');
    /** The notice icon is a Material Symbols ligature, so its name is its text. */
    const noticeIcon = () =>
        spectator.query(
            '[data-testid="sidebar-workflow-selector-notice"] [data-testid="sidebar-notice-icon"]'
        );
    /** The notice text, with the whitespace collapsed. */
    const noticeText = () =>
        spectator
            .query(
                '[data-testid="sidebar-workflow-selector-notice"] [data-testid="sidebar-notice-content"]'
            )
            ?.textContent?.replace(/\s+/g, ' ')
            .trim();

    /** Makes DotMessageService return the given texts, echoing any other key. */
    const useTexts = (texts: Record<string, string>) =>
        vi
            .mocked(spectator.inject(DotMessageService).get)
            .mockImplementation((key: string, ...args: string[]) =>
                key in texts ? texts[key] : echoMessage(key, ...args)
            );

    afterEach(() =>
        vi.mocked(spectator.inject(DotMessageService).get).mockImplementation(echoMessage)
    );

    describe('notice icon', () => {
        it.each([
            { status: 'no-scheme' },
            { status: 'select', schemeOptions: [] },
            { status: 'no-actions' }
        ] satisfies SelectorInputs[])(
            'should show the warning symbol in $status',
            async (props) => {
                spectator = createSelector(props);
                await render();

                expect(noticeIcon()?.textContent?.trim()).toBe('warning');
            }
        );
    });

    describe('no-scheme: the content type has no scheme', () => {
        it('should link to the Workflows portlet for a user who can open it', async () => {
            spectator = createSelector({ status: 'no-scheme' });
            await render();

            expect(notice()).toContainText('edit.content.sidebar.workflow.no.scheme.admin');
            expect(link()).toExist();
            expect(link()?.getAttribute('href')).toBe('/dotAdmin/#/c/workflow-schemes');
            expect(link()).toContainText('edit.content.sidebar.workflow.no.actions.link');
        });

        it('should read as one sentence around the link, with no stray spaces', async () => {
            spectator = createSelector({ status: 'no-scheme' });
            useTexts({
                'edit.content.sidebar.workflow.no.scheme.admin':
                    "This content type doesn't have a workflow assigned. Check your {0}.",
                'edit.content.sidebar.workflow.no.actions.link': 'workflow scheme'
            });
            await render();

            expect(noticeText()).toBe(
                "This content type doesn't have a workflow assigned. Check your workflow scheme."
            );
        });

        it('should tell the author to contact an admin when the user cannot open the portlet', async () => {
            spectator = createSelector({ status: 'no-scheme' }, false);
            await render();

            expect(notice()).toContainText('edit.content.sidebar.workflow.no.scheme');
            expect(notice()).not.toContainText('no.scheme.admin');
            expect(link()).toBeNull();
        });

        it('should show no control', async () => {
            spectator = createSelector({ status: 'no-scheme' });
            await render();

            expect(spectator.query(Select)).toBeNull();
            expect(spectator.query('button')).toBeNull();
        });
    });

    describe('select: two or more schemes, none picked yet', () => {
        const OPTIONS = [
            { value: SYSTEM.id, label: SYSTEM.name },
            { value: BLOGS.id, label: BLOGS.name }
        ];

        beforeEach(() => {
            spectator = createSelector({ status: 'select', schemeOptions: OPTIONS });
            spectator.detectChanges();
        });

        it('should ask the author to pick a workflow', () => {
            expect(notice()).toContainText('edit.content.sidebar.workflow.select.message');
        });

        it('should offer the schemes in a single select named by its label', () => {
            const select = spectator.query(Select);

            expect(spectator.query(byTestId('sidebar-workflow-select'))).toExist();
            expect(select?.options).toEqual(OPTIONS);
            expect(spectator.query('label')).toHaveText(
                'edit.content.sidebar.workflow.actions.label'
            );
            expect(select?.ariaLabelledBy).toBe(spectator.query('label')?.id);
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
                status: 'select',
                schemeOptions: OPTIONS,
                schemeId: BLOGS.id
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
        it('should link to the Workflows portlet for a user who can open it', async () => {
            spectator = createSelector({ status: 'no-actions' });
            await render();

            expect(notice()).toContainText('edit.content.sidebar.workflow.no.actions.admin');
            expect(link()).toExist();
            expect(link()?.getAttribute('href')).toBe('/dotAdmin/#/c/workflow-schemes');
            expect(link()).toContainText('edit.content.sidebar.workflow.no.actions.link');
        });

        // qa final: whitespace around the link rendered "Check your workflow scheme ."
        it('should read as one sentence around the link, with no stray spaces', async () => {
            spectator = createSelector({ status: 'no-actions' });
            useTexts({
                'edit.content.sidebar.workflow.no.actions.admin':
                    'There are no workflow actions available for this step. Check your {0}.',
                'edit.content.sidebar.workflow.no.actions.link': 'workflow scheme'
            });
            await render();

            expect(noticeText()).toBe(
                'There are no workflow actions available for this step. Check your workflow scheme.'
            );
        });

        it('should tell the author to contact an admin when the user cannot open the portlet', async () => {
            spectator = createSelector({ status: 'no-actions' }, false);
            await render();

            expect(notice()).toContainText('edit.content.sidebar.workflow.no.actions');
            expect(notice()).not.toContainText('no.actions.admin');
            expect(link()).toBeNull();
        });

        it('should show no control', async () => {
            spectator = createSelector({ status: 'no-actions' });
            await render();

            expect(spectator.query(Select)).toBeNull();
            expect(spectator.query('button')).toBeNull();
        });
    });

    describe('Workflows portlet access check', () => {
        it.each(['no-scheme', 'no-actions'] satisfies WorkflowAreaStatus[])(
            'should ask once whether the user can open the Workflows portlet in %s',
            async (status) => {
                spectator = createSelector({ status });
                await render();
                await render();

                expect(dotCurrentUserService.hasAccessToPortlet).toHaveBeenCalledTimes(1);
                expect(dotCurrentUserService.hasAccessToPortlet).toHaveBeenCalledWith(
                    'workflow-schemes'
                );
            }
        );

        it('should not ask in select', async () => {
            spectator = createSelector({ status: 'select', schemeOptions: [] });
            await render();

            expect(dotCurrentUserService.hasAccessToPortlet).not.toHaveBeenCalled();
        });

        it('should not ask again when the status moves between no-scheme and no-actions', async () => {
            spectator = createSelector({ status: 'no-scheme' });
            await render();

            spectator.setInput('status', 'no-actions');
            await render();

            expect(dotCurrentUserService.hasAccessToPortlet).toHaveBeenCalledTimes(1);
            expect(link()).toExist();
        });

        it('should ask when the status moves from select to no-actions', async () => {
            spectator = createSelector({ status: 'select', schemeOptions: [] });
            await render();
            expect(dotCurrentUserService.hasAccessToPortlet).not.toHaveBeenCalled();

            spectator.setInput('status', 'no-actions');
            await render();

            expect(dotCurrentUserService.hasAccessToPortlet).toHaveBeenCalledTimes(1);
            expect(link()).toExist();
        });

        it('should show no link while the check is running', () => {
            spectator = createSelector({ status: 'no-scheme' });
            dotCurrentUserService.hasAccessToPortlet.mockReturnValue(new Subject<boolean>());
            spectator.detectChanges();

            expect(notice()).toContainText('edit.content.sidebar.workflow.no.scheme');
            expect(link()).toBeNull();
        });

        describe('when the check fails', () => {
            afterEach(() => vi.restoreAllMocks());

            it('should treat it as no access and log the error with the portlet id', async () => {
                const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
                const error = new Error('network');
                spectator = createSelector({ status: 'no-scheme' });
                dotCurrentUserService.hasAccessToPortlet.mockReturnValue(throwError(() => error));
                await render();

                expect(link()).toBeNull();
                expect(notice()).toContainText('edit.content.sidebar.workflow.no.scheme');
                expect(warn).toHaveBeenCalledWith(
                    expect.stringContaining('workflow-schemes'),
                    error
                );
            });
        });
    });
});

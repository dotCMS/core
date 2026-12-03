import {
    Spectator,
    byTestId,
    createComponentFactory,
    mockProvider
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { ButtonModule } from 'primeng/button';
import { SkeletonModule } from 'primeng/skeleton';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSWorkflowAction } from '@dotcms/dotcms-models';
import { DotMessagePipe, mockWorkflowsActions } from '@dotcms/utils-testing';

import { DotEditContentSidebarWorkflowComponent } from './dot-edit-content-sidebar-workflow.component';

import { DotWorkflowState } from '../../../../models/dot-edit-content.model';
import { WORKFLOW_MOCKS } from '../../../../utils/mocks';

/** The card's inputs, by alias. */
type CardInputs = {
    isLoading?: boolean;
    workflow?: DotWorkflowState | null;
    resetWorkflowAction?: DotCMSWorkflowAction | null;
};

/**
 * The Workflow card of the sidebar Info tab. It only shows the workflow; picking or switching
 * a scheme happens in the Actions tab (#38648), so the card has no dialog, link or pencil.
 */
describe('DotEditContentSidebarWorkflowComponent', () => {
    let spectator: Spectator<DotEditContentSidebarWorkflowComponent>;

    const createComponent = createComponentFactory({
        component: DotEditContentSidebarWorkflowComponent,
        imports: [DotMessagePipe, SkeletonModule, ButtonModule],
        providers: [
            mockProvider(DotMessageService, {
                get: (key: string) => key
            })
        ]
    });

    /**
     * Sets the card's inputs by alias. Spectator types `setInput` by class field (`$workflow`),
     * not by alias (`workflow`), so the one cast lives here and the callers stay typed.
     */
    const setCardInputs = (inputs: CardInputs) => spectator.setInput(inputs as never);

    const expectNoWayToPickAScheme = () => {
        expect(spectator.query(byTestId('select-workflow-link'))).toBeNull();
        expect(spectator.query(byTestId('edit-workflow-button'))).toBeNull();
        expect(spectator.query('p-dialog')).toBeNull();
    };

    beforeEach(() => {
        spectator = createComponent({ detectChanges: false });
    });

    describe('Initial State and Loading', () => {
        it('should show loading skeletons when isLoading is true', () => {
            setCardInputs({
                isLoading: true,
                workflow: WORKFLOW_MOCKS.EXISTING
            });
            spectator.detectChanges();

            expect(spectator.queryAll('p-skeleton').length).toBeGreaterThan(0);
            expect(spectator.query(byTestId('reset-workflow-button'))).toBeNull();
            expectNoWayToPickAScheme();
        });
    });

    describe('Workflow Display', () => {
        beforeEach(() => {
            setCardInputs({
                isLoading: false,
                workflow: WORKFLOW_MOCKS.EXISTING
            });
            spectator.detectChanges();
        });

        it('should display workflow scheme name', () => {
            const workflowName = spectator.query(byTestId('workflow-name'));
            expect(workflowName.textContent.trim()).toBe(WORKFLOW_MOCKS.EXISTING.scheme.name);
        });

        it('should display workflow step', () => {
            const workflowStep = spectator.query(byTestId('workflow-step'));
            expect(workflowStep.textContent.trim()).toBe(WORKFLOW_MOCKS.EXISTING.step.name);
        });

        it('should display assignee when task exists', () => {
            const workflowAssigned = spectator.query(byTestId('workflow-assigned'));
            expect(workflowAssigned?.textContent?.trim()).toBe(
                WORKFLOW_MOCKS.EXISTING.task?.assignedTo
            );
        });
    });

    describe('Scheme selected on new content with several schemes', () => {
        beforeEach(() => {
            setCardInputs({
                isLoading: false,
                workflow: { ...WORKFLOW_MOCKS.NEW, resetAction: undefined }
            });
            spectator.detectChanges();
        });

        it('should show the scheme name with no pencil to switch it', () => {
            expect(spectator.query(byTestId('workflow-name'))).toHaveText(
                WORKFLOW_MOCKS.NEW.scheme.name
            );
            expectNoWayToPickAScheme();
        });
    });

    describe('Reset', () => {
        it('should show reset button when resetAction is available', () => {
            setCardInputs({
                isLoading: false,
                workflow: WORKFLOW_MOCKS.EXISTING
            });
            spectator.detectChanges();

            expect(spectator.query(byTestId('reset-workflow-button'))).toExist();
        });

        it('should not show reset button when resetAction is not available', () => {
            setCardInputs({
                isLoading: false,
                workflow: { ...WORKFLOW_MOCKS.NEW, resetAction: undefined }
            });
            spectator.detectChanges();

            expect(spectator.query(byTestId('reset-workflow-button'))).toBeNull();
        });

        it('should emit reset action with correct ID when reset button is clicked', () => {
            const resetSpy = vi.spyOn(spectator.component.onResetWorkflow, 'emit');
            setCardInputs({
                isLoading: false,
                workflow: {
                    ...WORKFLOW_MOCKS.EXISTING,
                    resetAction: { ...mockWorkflowsActions[0], id: '123' }
                }
            });
            spectator.detectChanges();

            spectator.click(spectator.query(byTestId('reset-workflow-button')) ?? undefined);
            expect(resetSpy).toHaveBeenCalledWith('123');
        });
    });
});

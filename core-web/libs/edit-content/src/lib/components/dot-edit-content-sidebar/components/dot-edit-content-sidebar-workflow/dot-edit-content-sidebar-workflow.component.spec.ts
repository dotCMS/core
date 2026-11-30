/* eslint-disable @typescript-eslint/no-explicit-any */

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
import { DotMessagePipe } from '@dotcms/utils-testing';

import { DotEditContentSidebarWorkflowComponent } from './dot-edit-content-sidebar-workflow.component';

import { WORKFLOW_MOCKS } from '../../../../utils/mocks';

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
            spectator.setInput({
                isLoading: true,
                workflow: WORKFLOW_MOCKS.EXISTING,
                hasSelectedScheme: true
            } as any);
            spectator.detectChanges();

            expect(spectator.queryAll('p-skeleton').length).toBeGreaterThan(0);
            expect(spectator.query(byTestId('reset-workflow-button'))).toBeNull();
            expectNoWayToPickAScheme();
        });
    });

    describe('Workflow Display', () => {
        beforeEach(() => {
            spectator.setInput({
                isLoading: false,
                workflow: WORKFLOW_MOCKS.EXISTING,
                hasSelectedScheme: true
            } as any);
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
            expect(workflowAssigned.textContent.trim()).toBe(
                WORKFLOW_MOCKS.EXISTING.task?.assignedTo
            );
        });
    });

    describe('No scheme selected yet', () => {
        beforeEach(() => {
            spectator.setInput({
                isLoading: false,
                workflow: WORKFLOW_MOCKS.EXISTING,
                hasSelectedScheme: false
            } as any);
            spectator.detectChanges();
        });

        it('should offer no link, pencil or dialog to pick one', () => {
            expectNoWayToPickAScheme();
        });

        // qa r1: a bare "Workflow" label with no value read as broken.
        it('should show a dash for the workflow, with no reset', () => {
            expect(spectator.query(byTestId('workflow-name'))?.textContent?.trim()).toBe('-');
            expect(spectator.query(byTestId('reset-workflow-button'))).toBeNull();
        });

        it('should hide the step and assignee rows', () => {
            expect(spectator.query(byTestId('workflow-step'))).toBeNull();
            expect(spectator.query(byTestId('workflow-assigned'))).toBeNull();
        });
    });

    describe('Scheme selected on new content with several schemes', () => {
        beforeEach(() => {
            spectator.setInput({
                isLoading: false,
                workflow: { ...WORKFLOW_MOCKS.NEW, resetAction: null },
                hasSelectedScheme: true
            } as any);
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
            spectator.setInput({
                isLoading: false,
                workflow: WORKFLOW_MOCKS.EXISTING,
                hasSelectedScheme: true
            } as any);
            spectator.detectChanges();

            expect(spectator.query(byTestId('reset-workflow-button'))).toBeTruthy();
        });

        it('should not show reset button when resetAction is not available', () => {
            spectator.setInput({
                isLoading: false,
                workflow: { ...WORKFLOW_MOCKS.NEW, resetAction: null },
                hasSelectedScheme: true
            } as any);
            spectator.detectChanges();

            expect(spectator.query(byTestId('reset-workflow-button'))).toBeNull();
        });

        it('should emit reset action with correct ID when reset button is clicked', () => {
            const resetSpy = vi.spyOn(spectator.component.onResetWorkflow, 'emit');
            spectator.setInput({
                isLoading: false,
                workflow: {
                    ...WORKFLOW_MOCKS.EXISTING,
                    resetAction: { id: '123' }
                },
                hasSelectedScheme: true
            } as any);
            spectator.detectChanges();

            spectator.click(spectator.query(byTestId('reset-workflow-button')) ?? undefined);
            expect(resetSpy).toHaveBeenCalledWith('123');
        });
    });
});

import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { Mock, vi } from 'vitest';

import { signal } from '@angular/core';
import { By } from '@angular/platform-browser';

import { Listbox } from 'primeng/listbox';
import { Popover } from 'primeng/popover';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotWorkflowService
} from '@dotcms/data-access';
import { ComponentStatus, DotCMSWorkflow, WorkflowStep } from '@dotcms/dotcms-models';
import { DOT_FILTER_FACADE, DotFilterFacade } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotContentDriveWorkflowFilterComponent } from './dot-content-drive-workflow-filter.component';

import { DotContentDriveState } from '../../../../shared/models';
import { DotContentDriveStore } from '../../../../store/dot-content-drive.store';

const SCHEME_A = { id: 'a', name: 'Blogs' } as DotCMSWorkflow;
const SCHEME_B = { id: 'b', name: 'System Workflow' } as DotCMSWorkflow;
const MOCK_SCHEMES: DotCMSWorkflow[] = [SCHEME_A, SCHEME_B];

const STEPS_A = [
    { id: 'a1', name: 'Draft', schemeId: 'a' } as WorkflowStep,
    { id: 'a2', name: 'Published', schemeId: 'a' } as WorkflowStep
];
const STEPS_B = [{ id: 'b1', name: 'Open', schemeId: 'b' } as WorkflowStep];

const STEPS_BY_SCHEME: Record<string, WorkflowStep[]> = { a: STEPS_A, b: STEPS_B };

const messageServiceMock = new MockDotMessageService({
    'content-drive.workflow-filter.title': 'Workflow',
    'content-drive.workflow-filter.column.scheme': 'Workflow',
    'content-drive.workflow-filter.column.step': 'Step',
    'content-drive.workflow-filter.empty-state': 'No steps found',
    'content-drive.workflow-filter.select-scheme': 'Select a workflow to see its steps',
    'content-drive.workflow-filter.no-workflows': 'This content type has no workflows',
    'content-drive.workflow-filter.no-workflows.plural': 'These content types have no workflows',
    'content-drive.workflow-filter.no-schemes': 'No workflow schemes found',
    'content-drive.chip-filter.overflow-label': '{0} and {1} more'
});

/** The schemes the store loaded, and where that load stands (#38089, FR-008c). */
const schemesSignal = signal<DotCMSWorkflow[]>(MOCK_SCHEMES);
const schemesStatusSignal = signal<DotContentDriveState['workflowSchemesStatus']>(
    ComponentStatus.LOADED
);

/** Bumped to ask the panel, like every filter overlay, to close. */
const closeOverlays = signal(0);

/** Drives the component the way the store mock used to; assertions target it directly. */
const filterFacade = {
    getFilterValue: vi.fn(),
    patchFilters: vi.fn(),
    removeFilter: vi.fn(),
    clearFilters: vi.fn(),
    $hasNonDefaultFilters: signal(false),
    $closeOverlays: closeOverlays
} satisfies DotFilterFacade;

describe('DotContentDriveWorkflowFilterComponent', () => {
    let spectator: Spectator<DotContentDriveWorkflowFilterComponent>;
    let workflowService: SpyObject<DotWorkflowService>;

    const createComponent = createComponentFactory({
        component: DotContentDriveWorkflowFilterComponent,
        providers: [
            // The component reads and writes filters through the facade now, so the behaviour this
            // suite used to drive through the store mock lives here instead.
            { provide: DOT_FILTER_FACADE, useValue: filterFacade },
            { provide: DotMessageService, useValue: messageServiceMock },
            mockProvider(DotHttpErrorManagerService),
            // The store loads the schemes; the component only loads the steps.
            mockProvider(DotContentDriveStore, {
                workflowSchemes: schemesSignal,
                workflowSchemesStatus: schemesStatusSignal
            }),
            mockProvider(DotWorkflowService, {
                getSteps: vi
                    .fn()
                    .mockImplementation((schemeId: string) => of(STEPS_BY_SCHEME[schemeId] ?? []))
            })
        ],
        detectChanges: false
    });

    /** Plain attribute selector — `click`/`triggerEventHandler` need a string, not a DOMSelector. */
    const testId = (id: string) => `[data-testid="${id}"]`;

    /** Default store: no active filters. Override `workflow`/`contentType` per test. */
    const stubFilters = (values: Record<string, string[]> = {}) =>
        filterFacade.getFilterValue.mockImplementation((key: string) => values[key]);

    const openPanel = () => {
        spectator.click(byTestId('workflow-filter-chip'));
        spectator.detectChanges();
    };

    const focusScheme = (schemeId: string) => {
        spectator.triggerEventHandler(testId('workflow-scheme-listbox'), 'ngModelChange', schemeId);
        spectator.detectChanges();
    };

    const toggleScheme = (schemeId: string) => {
        spectator.triggerEventHandler(
            testId(`workflow-scheme-checkbox-${schemeId}`),
            'onChange',
            {}
        );
        spectator.detectChanges();
    };

    const pinStep = (stepId: string | null) => {
        spectator.triggerEventHandler(testId('workflow-step-listbox'), 'ngModelChange', stepId);
        spectator.detectChanges();
    };

    const resetStoreWriteSpies = () => {
        filterFacade.patchFilters.mockClear();
        filterFacade.removeFilter.mockClear();
    };

    beforeEach(() => {
        spectator = createComponent();
        workflowService = spectator.inject(DotWorkflowService, true);
        // Re-establish defaults each test — vi.clearAllMocks() clears call history
        // but not return values, so a per-test override would otherwise leak.
        schemesSignal.set(MOCK_SCHEMES);
        schemesStatusSignal.set(ComponentStatus.LOADED);
        (workflowService.getSteps as Mock).mockImplementation((schemeId: string) =>
            of(STEPS_BY_SCHEME[schemeId] ?? [])
        );
        stubFilters();
    });

    afterEach(() => vi.clearAllMocks());

    // The store loads the schemes and drops the selected ones that do not exist; its spec covers
    // that. Here, the component shows what the store holds.
    describe('schemes from the store', () => {
        const schemeListbox = () =>
            spectator.fixture.debugElement.query(By.css('[data-testid="workflow-scheme-listbox"]'))
                ?.componentInstance as Listbox | undefined;

        it('should list the schemes the store loaded', () => {
            spectator.detectChanges();
            openPanel();

            expect(schemeListbox()?.options).toEqual(MOCK_SCHEMES);
        });

        it('should show loading while the store loads the schemes', () => {
            schemesStatusSignal.set(ComponentStatus.LOADING);
            spectator.detectChanges();
            openPanel();

            expect(
                spectator.fixture.debugElement.query(
                    By.css('[data-testid="workflow-scheme-loading"]')
                )
            ).toBeTruthy();
            expect(schemeListbox()).toBeFalsy();
        });

        it('should focus the selected scheme once the schemes load', () => {
            stubFilters({ workflow: ['b'] });
            schemesStatusSignal.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            schemesStatusSignal.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            expect(spectator.component.$focusedScheme()).toBe('b');
            expect(workflowService.getSteps).toHaveBeenCalledWith('b');
        });

        it('should keep the selection and write nothing when its scheme exists', () => {
            stubFilters({ contentType: ['ct1'], workflow: ['a'] });

            spectator.detectChanges();

            expect(spectator.component.$selection()).toEqual([{ scheme: 'a' }]);
            expect(filterFacade.removeFilter).not.toHaveBeenCalled();
            expect(filterFacade.patchFilters).not.toHaveBeenCalled();
        });
    });

    describe('chip', () => {
        it('should render the title "Workflow"', () => {
            spectator.detectChanges();

            const title = spectator
                .query(byTestId('workflow-filter-chip'))
                ?.querySelector('[data-testid="chip-title"]');
            expect(title?.textContent?.trim()).toBe('Workflow');
        });

        it('should show "<scheme> — <step>" for a pinned scheme and the bare name otherwise', () => {
            stubFilters({ workflow: ['a:a2', 'b'] });

            spectator.detectChanges();

            expect(spectator.component.$chipSelections()).toEqual([
                'Blogs — Published',
                'System Workflow'
            ]);
        });

        it('should clear the selection and remove the filter when the chip emits removed', () => {
            stubFilters({ workflow: ['a'] });
            spectator.detectChanges();
            resetStoreWriteSpies();

            spectator.triggerEventHandler(testId('workflow-filter-chip'), 'removed', undefined);

            expect(spectator.component.$selection()).toEqual([]);
            expect(filterFacade.removeFilter).toHaveBeenCalledWith('workflow');
        });
    });

    describe('selection', () => {
        it('should select a whole scheme when its checkbox is toggled on', () => {
            spectator.detectChanges();
            openPanel();
            resetStoreWriteSpies();

            toggleScheme('a');

            expect(filterFacade.patchFilters).toHaveBeenCalledWith({ workflow: ['a'] });
        });

        it('should remove the filter when the only selected scheme is toggled off', () => {
            stubFilters({ workflow: ['a'] });
            spectator.detectChanges();
            openPanel();
            resetStoreWriteSpies();

            toggleScheme('a');

            expect(filterFacade.removeFilter).toHaveBeenCalledWith('workflow');
        });

        it('should load the steps of a focused scheme', () => {
            spectator.detectChanges();
            openPanel();

            focusScheme('a');

            expect(workflowService.getSteps).toHaveBeenCalledWith('a');
            expect(spectator.component.$state().steps).toEqual(STEPS_A);
        });

        it('should surface the error and show an empty step column when steps fail to load', () => {
            const httpErrorManager = spectator.inject(DotHttpErrorManagerService, true);
            (workflowService.getSteps as Mock).mockReturnValue(throwError(() => new Error('boom')));
            spectator.detectChanges();
            openPanel();

            focusScheme('a');

            expect(httpErrorManager.handle).toHaveBeenCalled();
            expect(spectator.component.$state().steps).toEqual([]);
            expect(spectator.component.$state().loadingSteps).toBe(false);
        });

        it('should not cache an errored step load — re-focusing the scheme retries', () => {
            // Only the first getSteps call fails; the scheme must NOT be cached as
            // empty, so returning to it triggers a fresh (successful) load.
            (workflowService.getSteps as Mock).mockReturnValueOnce(
                throwError(() => new Error('boom'))
            );
            spectator.detectChanges();
            openPanel();

            focusScheme('a'); // errors → not cached
            focusScheme('b'); // move away
            focusScheme('a'); // back → retries instead of serving empty from cache

            const aCalls = (workflowService.getSteps as Mock).mock.calls.filter(
                ([id]) => id === 'a'
            ).length;
            expect(aCalls).toBe(2);
            expect(spectator.component.$state().steps).toEqual(STEPS_A);
        });

        it('should pin a step (and select its scheme) when a step is chosen', () => {
            spectator.detectChanges();
            openPanel();
            focusScheme('a');
            resetStoreWriteSpies();

            pinStep('a2');

            expect(filterFacade.patchFilters).toHaveBeenCalledWith({ workflow: ['a:a2'] });
        });

        it('should keep step selection per scheme (switching focus does not lose the other pin)', () => {
            stubFilters({ workflow: ['a:a2'] });
            spectator.detectChanges();
            openPanel();

            // Focus B (no pin) then back to A — A's pinned step is still reflected.
            focusScheme('b');
            focusScheme('a');

            expect(spectator.component.$selection()).toContainEqual({ scheme: 'a', step: 'a2' });
        });

        it('should unpin the step but keep the scheme when the step is deselected', () => {
            stubFilters({ workflow: ['a:a2'] });
            spectator.detectChanges();
            openPanel();
            focusScheme('a');
            resetStoreWriteSpies();

            // PrimeNG single-select listbox emits null when the selected item is re-clicked.
            pinStep(null);

            expect(filterFacade.patchFilters).toHaveBeenCalledWith({ workflow: ['a'] });
        });

        it('should not overwrite the step column with a late response after focus changed', () => {
            const stepsA$ = new Subject<WorkflowStep[]>();
            const stepsB$ = new Subject<WorkflowStep[]>();
            (workflowService.getSteps as Mock).mockImplementation((id: string) =>
                id === 'a' ? stepsA$ : stepsB$
            );
            spectator.detectChanges();
            openPanel();

            focusScheme('a');
            focusScheme('b');

            stepsB$.next(STEPS_B);
            // Late response for the scheme the user already moved away from.
            stepsA$.next(STEPS_A);

            expect(spectator.component.$state().steps).toEqual(STEPS_B);
        });
    });

    describe('focus follows checkbox toggle', () => {
        it('focuses a scheme when its checkbox is checked (right list shows its steps)', () => {
            spectator.detectChanges();
            openPanel();

            toggleScheme('a');

            expect(spectator.component.$focusedScheme()).toBe('a');
            expect(workflowService.getSteps).toHaveBeenCalledWith('a');
            expect(spectator.component.$state().steps).toEqual(STEPS_A);
        });

        it('clears focus and the step column when the focused scheme is unchecked', () => {
            // Scheme A is selected and (via reconcile) focused on open.
            stubFilters({ workflow: ['a'] });
            spectator.detectChanges();
            openPanel();
            expect(spectator.component.$focusedScheme()).toBe('a');

            toggleScheme('a'); // uncheck the focused scheme

            expect(spectator.component.$focusedScheme()).toBeNull();
            expect(spectator.component.$state().steps).toEqual([]);
        });

        it('leaves focus untouched when a scheme other than the focused one is unchecked', () => {
            // Both selected; reconcile focuses the first kept scheme (A).
            stubFilters({ workflow: ['a', 'b'] });
            spectator.detectChanges();
            openPanel();
            expect(spectator.component.$focusedScheme()).toBe('a');

            toggleScheme('b'); // uncheck the NON-focused scheme

            expect(spectator.component.$focusedScheme()).toBe('a');
            expect(spectator.component.$state().steps).toEqual(STEPS_A);
            expect(filterFacade.patchFilters).toHaveBeenCalledWith({ workflow: ['a'] });
        });

        it('stops mousedown propagation on the checkbox so a sibling popover stays dismissable', () => {
            // Without this, PrimeNG's popover marks selfClick=true on the
            // checkbox mousedown and never resets it (the click is
            // stopPropagation'd), leaving this popover open when another chip
            // is clicked.
            spectator.detectChanges();
            openPanel();
            const event = { stopPropagation: vi.fn() };

            spectator.triggerEventHandler(testId('workflow-scheme-checkbox-a'), 'mousedown', event);

            expect(event.stopPropagation).toHaveBeenCalled();
        });
    });

    describe('empty schemes', () => {
        const schemeEmptyText = () =>
            spectator.fixture.debugElement
                .query(By.css('[data-testid="workflow-scheme-empty"]'))
                ?.nativeElement.textContent.trim();

        it('should show the singular no-workflows message for one content type', () => {
            stubFilters({ contentType: ['ct1'] });
            schemesSignal.set([]);
            spectator.detectChanges();
            openPanel();

            expect(schemeEmptyText()).toBe('This content type has no workflows');
        });

        it('should show the plural no-workflows message for multiple content types', () => {
            stubFilters({ contentType: ['ct1', 'ct2'] });
            schemesSignal.set([]);
            spectator.detectChanges();
            openPanel();

            expect(schemeEmptyText()).toBe('These content types have no workflows');
        });

        it('should show a generic no-schemes message when no content type is selected', () => {
            schemesSignal.set([]);
            spectator.detectChanges();
            openPanel();

            expect(schemeEmptyText()).toBe('No workflow schemes found');
        });
    });

    describe('listbox configuration', () => {
        it('should render the scheme listbox as single-select', () => {
            spectator.detectChanges();
            openPanel();

            const listbox = spectator.fixture.debugElement.query(
                By.css('[data-testid="workflow-scheme-listbox"]')
            ).componentInstance as Listbox;

            expect(listbox.multiple).toBeFalsy();
        });
    });

    // A Content Drive site switch asks for this: the panel was opened for the old site (#38089, FR-007).
    it('closes its panel when the surface asks every filter overlay to close', () => {
        spectator.detectChanges();
        openPanel();
        expect(spectator.query(Popover)?.overlayVisible).toBe(true);

        closeOverlays.update((count) => count + 1);
        spectator.detectChanges();

        expect(spectator.query(Popover)?.overlayVisible).toBe(false);
    });
});

import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component, inject } from '@angular/core';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { ActivatedRouteSnapshot, RouterStateSnapshot, type CanDeactivateFn } from '@angular/router';

import { ConfirmationService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet } from '@dotcms/dotcms-models';

import { unsavedChangesGuard } from './unsaved-changes.guard';

import { DotEditContentLayoutComponent } from '../components/dot-edit-content-layout/dot-edit-content.layout.component';
import { stubOffsetParentForFocus } from '../utils/unsaved-changes-confirmation.testing';

/**
 * Stands in for the layout: it provides the `ConfirmationService` the guard prompts through and
 * renders the real `<p-confirmDialog />` subscribed to it, as the layout's template does.
 */
@Component({
    selector: 'dot-test-guard-dialog-host',
    imports: [ConfirmDialogModule],
    providers: [ConfirmationService],
    template: '<p-confirmDialog />'
})
class TestDialogHostComponent {
    readonly confirmationService = inject(ConfirmationService);
}

const KEEP = 'edit.content.unsaved.changes.keep';
const DISCARD = 'edit.content.unsaved.changes.discard';

describe('unsavedChangesGuard', () => {
    let spectator: Spectator<TestDialogHostComponent>;
    let restoreOffsetParent: () => void;

    const createHost = createComponentFactory({
        component: TestDialogHostComponent,
        providers: [mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })]
    });

    // Build a component stub mirroring the parts of
    // `DotEditContentLayoutComponent` the guard reaches into:
    // `$store.workflowActionSuccess()` (post-save bypass),
    // `hasUnsavedChanges()`, `markFormPristine()`, and the component-scoped
    // `confirmationService` the guard uses to open the prompt.
    const buildComponent = (
        overrides: Partial<DotEditContentLayoutComponent> & {
            workflowActionSuccess?: () => DotCMSContentlet | null;
        } = {}
    ): Partial<DotEditContentLayoutComponent> => {
        const { workflowActionSuccess = () => null, ...rest } = overrides;

        return {
            $store: { workflowActionSuccess },
            confirmationService: spectator.component.confirmationService,
            markFormPristine: vi.fn(),
            ...rest
        } as unknown as Partial<DotEditContentLayoutComponent>;
    };

    // The guard ignores route/state snapshot args by design; pass empty stubs
    // and don't bother typing them rigorously.
    const runGuard = (component: Partial<DotEditContentLayoutComponent>) =>
        TestBed.runInInjectionContext(() =>
            (unsavedChangesGuard as CanDeactivateFn<DotEditContentLayoutComponent>)(
                component as DotEditContentLayoutComponent,
                {} as ActivatedRouteSnapshot,
                {} as RouterStateSnapshot,
                {} as RouterStateSnapshot
            )
        );

    /** Runs the guard on a dirty form and waits for the dialog to open and move the focus. */
    const promptDirtyForm = (component: Partial<DotEditContentLayoutComponent>) => {
        const result = runGuard(component) as Promise<boolean>;
        spectator.detectChanges();
        tick(1000);

        return result;
    };

    const footerButtons = () =>
        Array.from(document.querySelectorAll<HTMLButtonElement>('.p-dialog-footer button'));

    const button = (label: string) =>
        footerButtons().find((element) => element.textContent?.includes(label));

    const settledValue = (promise: Promise<boolean>) => {
        let value: boolean | undefined;
        promise.then((resolved) => (value = resolved));
        tick();

        return value;
    };

    beforeAll(() => {
        restoreOffsetParent = stubOffsetParentForFocus();
    });

    afterAll(() => restoreOffsetParent());

    beforeEach(() => {
        spectator = createHost();
    });

    afterEach(() => {
        spectator.component.confirmationService.close();
        spectator.detectChanges();
    });

    // Locks in the design invariant that the navigation stays pending until
    // the user makes a choice in the prompt.
    it('should keep navigation pending until the author chooses', fakeAsync(() => {
        const result = promptDirtyForm(buildComponent({ hasUnsavedChanges: () => true }));

        expect(footerButtons().length).toBe(2);
        expect(settledValue(result)).toBeUndefined();
    }));

    it('should allow navigation immediately when the form is pristine', () => {
        const confirmSpy = vi.spyOn(spectator.component.confirmationService, 'confirm');

        const result = runGuard(buildComponent({ hasUnsavedChanges: () => false }));

        expect(result).toBe(true);
        expect(confirmSpy).not.toHaveBeenCalled();
    });

    // After a successful workflow action (publish, save & assign, etc.) the
    // workflow feature programmatically navigates to the new inode. The form
    // is still dirty at the time `canDeactivate` runs (the post-save effect
    // marks it pristine asynchronously), so the guard must short-circuit on
    // `workflowActionSuccess` to avoid prompting the user with a dialog
    // immediately after they clicked Save.
    it('should bypass the prompt for post-save navigations', () => {
        const confirmSpy = vi.spyOn(spectator.component.confirmationService, 'confirm');
        const component = buildComponent({
            hasUnsavedChanges: () => true,
            workflowActionSuccess: () => ({ inode: 'new-inode' }) as DotCMSContentlet
        });

        const result = runGuard(component);

        expect(result).toBe(true);
        expect(confirmSpy).not.toHaveBeenCalled();
    });

    // #38858 defect 2: PrimeNG focuses the first footer button; it must not be "Discard changes".
    it('should focus "Keep editing" when the prompt opens', fakeAsync(() => {
        promptDirtyForm(buildComponent({ hasUnsavedChanges: () => true }));

        expect(document.activeElement).toBe(button(KEEP));
    }));

    it('should cancel navigation when Enter activates the focused button', fakeAsync(() => {
        const markFormPristine = vi.fn();
        const result = promptDirtyForm(
            buildComponent({ hasUnsavedChanges: () => true, markFormPristine })
        );

        // Enter on a focused button activates it, which is a click.
        (document.activeElement as HTMLElement).click();

        expect(settledValue(result)).toBe(false);
        expect(markFormPristine).not.toHaveBeenCalled();
    }));

    it('should allow navigation when the author clicks "Discard changes"', fakeAsync(() => {
        const markFormPristine = vi.fn();
        const result = promptDirtyForm(
            buildComponent({ hasUnsavedChanges: () => true, markFormPristine })
        );

        button(DISCARD)?.click();

        expect(settledValue(result)).toBe(true);
        // Form should be reset to pristine so any downstream beforeunload
        // does not re-prompt with the browser's native dialog.
        expect(markFormPristine).toHaveBeenCalledTimes(1);
    }));

    // A click on the X (or a stray Escape) must never silently discard the author's work.
    it('should cancel navigation when the author dismisses the prompt (X)', fakeAsync(() => {
        const markFormPristine = vi.fn();
        const result = promptDirtyForm(
            buildComponent({ hasUnsavedChanges: () => true, markFormPristine })
        );

        (document.querySelector('.p-dialog-close-button') as HTMLElement).click();

        expect(settledValue(result)).toBe(false);
        expect(markFormPristine).not.toHaveBeenCalled();
    }));
});

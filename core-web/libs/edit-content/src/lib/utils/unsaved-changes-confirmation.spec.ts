import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { Mock, vi } from 'vitest';

import { Component, inject } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';

import { ConfirmationService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';

import { DotMessageService } from '@dotcms/data-access';

import { unsavedChangesConfirmation } from './unsaved-changes-confirmation';
import { stubOffsetParentForFocus } from './unsaved-changes-confirmation.testing';

/** Renders the real PrimeNG dialog, as the editor's layout does. */
@Component({
    selector: 'dot-test-unsaved-changes-host',
    imports: [ConfirmDialogModule],
    providers: [ConfirmationService],
    template: '<p-confirmDialog />'
})
class TestHostComponent {
    readonly confirmationService = inject(ConfirmationService);
    readonly messages = inject(DotMessageService);
}

const KEEP = 'edit.content.unsaved.changes.keep';
const DISCARD = 'edit.content.unsaved.changes.discard';

describe('unsavedChangesConfirmation (#38858 defect 2)', () => {
    let spectator: Spectator<TestHostComponent>;
    let onDiscard: Mock<() => void>;
    let onKeep: Mock<() => void>;

    const createHost = createComponentFactory({
        component: TestHostComponent,
        providers: [mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })]
    });

    const footerButtons = () =>
        Array.from(document.querySelectorAll<HTMLButtonElement>('.p-dialog-footer button'));

    const button = (label: string) =>
        footerButtons().find((element) => element.textContent?.includes(label));

    // Lets PrimeNG's real focus code run in jsdom (see stubOffsetParentForFocus).
    let restoreOffsetParent: () => void;

    beforeAll(() => {
        restoreOffsetParent = stubOffsetParentForFocus();
    });

    afterAll(() => restoreOffsetParent());

    beforeEach(fakeAsync(() => {
        spectator = createHost();
        onDiscard = vi.fn<() => void>();
        onKeep = vi.fn<() => void>();

        spectator.component.confirmationService.confirm(
            unsavedChangesConfirmation(spectator.component.messages, { onDiscard, onKeep })
        );
        spectator.detectChanges();
        // The dialog focuses its first footer button after its transition, on a timer.
        tick(1000);
    }));

    afterEach(() => {
        spectator.component.confirmationService.close();
        spectator.detectChanges();
    });

    it('should render "Keep editing" first, so it is the button the dialog focuses', () => {
        expect(footerButtons()[0]?.textContent).toContain(KEEP);
        expect(footerButtons()[1]?.textContent).toContain(DISCARD);
    });

    it('should focus "Keep editing", not "Discard changes", when it opens', () => {
        expect(document.activeElement).toBe(button(KEEP));
    });

    it('should keep editing when the focused button is activated (Enter)', fakeAsync(() => {
        // Enter on a focused button activates it, which is a click.
        (document.activeElement as HTMLElement).click();
        tick(1000);

        expect(onKeep).toHaveBeenCalledTimes(1);
        expect(onDiscard).not.toHaveBeenCalled();
    }));

    it('should discard only when the author picks "Discard changes"', fakeAsync(() => {
        button(DISCARD)?.click();
        tick(1000);

        expect(onDiscard).toHaveBeenCalledTimes(1);
        expect(onKeep).not.toHaveBeenCalled();
    }));

    it('should keep editing when the dialog is dismissed (X or Escape)', fakeAsync(() => {
        (document.querySelector('.p-dialog-close-button') as HTMLElement | null)?.click();
        tick(1000);

        expect(onKeep).toHaveBeenCalledTimes(1);
        expect(onDiscard).not.toHaveBeenCalled();
    }));

    it('should show text-only buttons with "Discard changes" outlined', () => {
        expect(button(DISCARD)?.className).toContain('p-button-outlined');
        expect(button(KEEP)?.className).not.toContain('p-button-outlined');
    });
});

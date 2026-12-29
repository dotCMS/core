import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { MessageService } from 'primeng/api';
import { AutoComplete } from 'primeng/autocomplete';
import { Button } from 'primeng/button';
import { ContextMenu } from 'primeng/contextmenu';
import { Dialog } from 'primeng/dialog';
import { DynamicDialogRef } from 'primeng/dynamicdialog';
import { Menu } from 'primeng/menu';
import { Message } from 'primeng/message';
import { RadioButton } from 'primeng/radiobutton';
import { Tag } from 'primeng/tag';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingEnvironmentsDialogComponent } from './dot-publishing-environments-dialog.component';
import { DotEnvironmentsDialogStatus } from './dot-publishing-environments.constants';
import {
    DotChangeFailure,
    DotPendingState,
    DotSaveResult,
    DotWorkingEnvironment
} from './dot-publishing-environments.models';
import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';
import { createEnvironmentsStoreStub } from './testing/dot-publishing-environments.mocks';

const MESSAGES = {
    'publishing-environments.form.name.placeholder': 'e.g. Production',
    'publishing-environments.form.who-can-send.placeholder': 'Search users and roles',
    'publishing-environments.form.name.required': 'Environment name is required.',
    'publishing-environments.form.name.duplicate': 'Another environment already has this name.',
    'publishing-environments.form.required': 'This field is required.',
    'publishing-environments.endpoint-form.add-title': 'Add Endpoint',
    'publishing-environments.endpoint-form.environment': 'Environment: {0}',
    'publishing-environments.confirm.delete-endpoint': 'Delete endpoint {0}?',
    'publishing-environments.confirm.delete-environment': 'Delete environment {0}?',
    'publishing-environments.discard.title': 'Discard unsaved changes?',
    'publishing-environments.save-result': '{0} saved, {1} failed',
    'publishing-environments.saved.warning': '{0} was saved with a warning',
    'publishing-environments.failure.waiting': 'Waiting for its environment to be saved',
    'publishing-environments.failure.unknown':
        'Not known whether this was saved. Review it and save again.'
};

const PROD: DotWorkingEnvironment = {
    id: 'env-prod',
    name: 'Prod',
    pushMode: 'PUSH_TO_ONE',
    whoCanSend: [{ id: 'r1', name: 'Publishers', type: 'ROLE' }],
    endpoints: [
        {
            id: 'ep-a',
            name: 'A',
            protocol: 'http',
            address: 'a.example.com',
            port: '80',
            enabled: true,
            hasKey: true,
            properties: null,
            token: null,
            deleted: false
        }
    ]
};

const STAGING: DotWorkingEnvironment = {
    id: 'env-staging',
    name: 'Staging',
    pushMode: 'PUSH_TO_ALL',
    whoCanSend: [],
    endpoints: []
};

describe('DotPublishingEnvironmentsDialogComponent — editing and closing', () => {
    let spectator: Spectator<DotPublishingEnvironmentsDialogComponent>;
    let dialogRef: { close: ReturnType<typeof vi.fn> };

    const status = signal<DotEnvironmentsDialogStatus>(DotEnvironmentsDialogStatus.LOADED);
    const environments = signal<DotWorkingEnvironment[]>([PROD, STAGING]);
    const selectedId = signal<string | null>('env-prod');
    const hasPendingChanges = signal(false);
    const pendingStates = signal<Record<string, DotPendingState>>({});
    const saveResult = signal<DotSaveResult | null>(null);
    const failures = signal<Record<string, DotChangeFailure>>({});
    const failedRemovals = signal<DotWorkingEnvironment[]>([]);
    const storeStub = createEnvironmentsStoreStub({
        failedRemovals,
        status,
        environments,
        selectedId,
        saveResult,
        failures,
        hasPendingChanges,
        pendingStates,
        select: vi.fn((id: string) => selectedId.set(id))
    });

    const createComponent = createComponentFactory({
        component: DotPublishingEnvironmentsDialogComponent,
        componentProviders: [
            mockProvider(DotPublishingEnvironmentsStore, storeStub),
            MessageService
        ],
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) },
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotPublishingEnvironmentsService, {
                searchWhoCanSend: vi.fn(() => of([]))
            })
        ]
    });

    beforeEach(() => {
        status.set(DotEnvironmentsDialogStatus.LOADED);
        environments.set([PROD, STAGING]);
        selectedId.set('env-prod');
        hasPendingChanges.set(false);
        pendingStates.set({});
        saveResult.set(null);
        failures.set({});
        failedRemovals.set([]);
        Object.values(storeStub).forEach((value) => {
            if (typeof value === 'function' && 'mockClear' in value) {
                (value as ReturnType<typeof vi.fn>).mockClear();
            }
        });
        // Set back here, not at the end of a test, so a failing test cannot leave it changed.
        storeStub.canDeletePushHistory.mockReturnValue(false);
        dialogRef = { close: vi.fn() };
        spectator = createComponent({
            providers: [{ provide: DynamicDialogRef, useValue: dialogRef }]
        });
    });

    /** Types into an input found by test id. */
    const type = (testId: string, value: string) =>
        spectator.typeInElement(value, spectator.query(byTestId(testId)) as HTMLInputElement);

    /**
     * An element by test id. A PrimeNG menu item carries it as its automation id, in a menu
     * appended to the body, outside the component.
     */
    const find = (testId: string): HTMLElement | null =>
        spectator.query<HTMLElement>(byTestId(testId)) ??
        document.querySelector<HTMLElement>(`[data-automationid="${testId}"]`);

    /** Clicks a button, whether the test id sits on the PrimeNG host or on the button itself. */
    const button = (testId: string): HTMLElement => {
        const el = find(testId) as HTMLElement;
        return el.matches('button, a') ? el : (el.querySelector('button') ?? el);
    };

    const click = (testId: string) => spectator.click(button(testId));

    describe('environment form', () => {
        it('opens empty, with Push to One preselected, from New', async () => {
            click('pe-env-new-btn');
            await spectator.fixture.whenStable();
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-form'))).toBeTruthy();
            expect((spectator.query(byTestId('pe-env-form-name')) as HTMLInputElement).value).toBe(
                ''
            );
            expect(
                spectator.query<HTMLInputElement>(
                    '[data-testid="pe-env-form-mode-PUSH_TO_ONE"] input[type="radio"]'
                )?.checked
            ).toBe(true);
        });

        it('refuses an empty name', () => {
            click('pe-env-new-btn');
            click('pe-env-form-save');

            expect(spectator.query(byTestId('pe-env-form-error'))).toContainText(
                'Environment name is required.'
            );
            expect(storeStub.addEnvironment).not.toHaveBeenCalled();
        });

        it('refuses a name another environment already has', () => {
            click('pe-env-new-btn');
            type('pe-env-form-name', 'staging');
            click('pe-env-form-save');

            expect(spectator.query(byTestId('pe-env-form-error'))).toContainText(
                'Another environment already has this name.'
            );
            expect(storeStub.addEnvironment).not.toHaveBeenCalled();
        });

        it('adds the environment as a pending change and closes', () => {
            click('pe-env-new-btn');
            type('pe-env-form-name', 'QA');
            click('pe-env-form-mode-PUSH_TO_ALL');
            click('pe-env-form-save');

            expect(storeStub.addEnvironment).toHaveBeenCalledWith({
                name: 'QA',
                pushMode: 'PUSH_TO_ALL',
                whoCanSend: []
            });
            expect(spectator.query(byTestId('pe-env-form'))).toBeFalsy();
        });

        it('edits the selected environment from its actions menu, filled with its values', () => {
            click('pe-env-menu-btn');
            click('pe-env-menu-edit');

            expect((spectator.query(byTestId('pe-env-form-name')) as HTMLInputElement).value).toBe(
                'Prod'
            );
            type('pe-env-form-name', 'Production');
            click('pe-env-form-save');

            expect(storeStub.updateEnvironment).toHaveBeenCalledWith('env-prod', {
                name: 'Production',
                pushMode: 'PUSH_TO_ONE',
                whoCanSend: PROD.whoCanSend
            });
        });

        it('deletes the selected environment after confirming', () => {
            click('pe-env-menu-btn');
            click('pe-env-menu-delete');

            expect(spectator.query(byTestId('pe-confirm'))).toContainText(
                'Delete environment Prod?'
            );
            click('pe-confirm-accept');

            expect(storeStub.deleteEnvironment).toHaveBeenCalledWith('env-prod');
        });

        it('confirms with a primary button and cancels with a text button', () => {
            click('pe-env-menu-btn');
            click('pe-env-menu-delete');
            const button = (testId: string) =>
                spectator
                    .queryAll(Button)
                    .find((b) =>
                        b.el.nativeElement.querySelector(`[data-testid="${testId}"]`)
                    ) as Button;

            expect(button('pe-confirm-accept').severity).toBeUndefined();
            expect(button('pe-confirm-accept').outlined).toBeFalsy();
            expect(button('pe-confirm-accept').text).toBeFalsy();
            expect(button('pe-confirm-cancel').text).toBe(true);
            expect(button('pe-confirm-cancel').outlined).toBeFalsy();
        });
    });

    describe('endpoint form and row actions', () => {
        // The port comes prefilled (80 for HTTP); a new dotCMS receiver needs a token (FR-020).
        it('requires a name, an address and a token for a new endpoint', () => {
            click('pe-endpoint-add-btn');
            click('pe-endpoint-form-save');

            expect(spectator.query(byTestId('pe-endpoint-form-error-name'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-endpoint-form-error-address'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-endpoint-form-error-token'))).toBeTruthy();
            expect(storeStub.addEndpoint).not.toHaveBeenCalled();
        });

        it('adds an enabled endpoint to the selected environment', () => {
            click('pe-endpoint-add-btn');
            type('pe-endpoint-form-name', 'B');
            type('pe-endpoint-form-address', 'b.example.com');
            type('pe-endpoint-form-port', '8080');
            type('pe-endpoint-form-token', 'token-b');
            click('pe-endpoint-form-save');

            expect(storeStub.addEndpoint).toHaveBeenCalledWith('env-prod', {
                name: 'B',
                protocol: 'http',
                address: 'b.example.com',
                port: '8080',
                enabled: true,
                token: 'token-b',
                properties: null
            });
            expect(spectator.query(byTestId('pe-endpoint-form'))).toBeFalsy();
        });

        it('deletes an endpoint after confirming', () => {
            click('pe-endpoint-menu-btn');
            click('pe-endpoint-menu-delete');

            expect(spectator.query(byTestId('pe-confirm'))).toContainText('Delete endpoint A?');
            click('pe-confirm-accept');

            expect(storeStub.deleteEndpoint).toHaveBeenCalledWith('env-prod', 'ep-a');
        });

        it('switches an endpoint as a pending change', () => {
            spectator.click(
                spectator
                    .query(byTestId('pe-endpoint-enabled'))
                    ?.querySelector('input') as HTMLElement
            );

            expect(storeStub.setEndpointEnabled).toHaveBeenCalledWith('env-prod', 'ep-a', false);
        });

        it('marks rows with pending changes', () => {
            pendingStates.set({ 'ep-a': 'updated' });
            spectator.detectChanges();

            expect(
                spectator
                    .query(byTestId('pe-endpoint-row'))
                    ?.querySelector('[data-testid="pe-pending-marker"]')
            ).toBeTruthy();
        });
    });

    it('names the icon-only buttons on the button itself, not only on its host', () => {
        const button = (testId: string) =>
            spectator.query(byTestId(testId))?.querySelector('button');

        expect(button('pe-close-btn')).toHaveAttribute(
            'aria-label',
            'publishing-environments.close'
        );
        expect(button('pe-env-menu-btn')).toHaveAttribute(
            'aria-label',
            'publishing-environments.actions'
        );
        expect(
            spectator.queryAll(byTestId('pe-endpoint-menu-btn'))[0]?.querySelector('button')
        ).toHaveAttribute('aria-label', 'publishing-environments.endpoint.actions');
    });

    describe('Save', () => {
        it('is disabled without pending changes', () => {
            expect(button('pe-save-btn')).toBeDisabled();
        });

        it('saves the pending changes', () => {
            hasPendingChanges.set(true);
            spectator.detectChanges();

            click('pe-save-btn');

            expect(storeStub.save).toHaveBeenCalledTimes(1);
        });

        it('closes the dialog once every change is saved', () => {
            saveResult.set({ saved: 2, failed: 0, warnings: [] });
            spectator.detectChanges();

            expect(dialogRef.close).toHaveBeenCalledWith({ saved: 2, warnings: [] });
        });

        it('hands the warnings a saved endpoint came back with to the queue as it closes', () => {
            const warnings = [{ endpointName: 'S3', message: 'AWS denied access (AccessDenied).' }];
            saveResult.set({ saved: 1, failed: 0, warnings });
            spectator.detectChanges();

            expect(dialogRef.close).toHaveBeenCalledWith({ saved: 1, warnings });
        });
    });

    describe('a Save that partly fails (US6)', () => {
        it('reports how many changes were saved and failed, and stays open', () => {
            saveResult.set({ saved: 2, failed: 1, warnings: [] });
            hasPendingChanges.set(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-save-banner'))).toContainText('2 saved, 1 failed');
            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        it('warns, in its own toast, about an endpoint saved with a warning while it stays open', () => {
            const messages = spectator.inject(MessageService, true);
            vi.spyOn(messages, 'add');
            saveResult.set({
                saved: 1,
                failed: 1,
                warnings: [{ endpointName: 'S3', message: 'The bucket ID is not set.' }]
            });
            spectator.detectChanges();

            expect(messages.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    summary: 'S3 was saved with a warning',
                    detail: 'The bucket ID is not set.'
                })
            );
        });

        it("shows the server's message on the change it refused", () => {
            pendingStates.set({ 'ep-a': 'updated' });
            failures.set({ 'ep-a': { reason: 'error', message: 'Endpoint name already exists' } });
            spectator.detectChanges();

            expect(
                spectator
                    .query(byTestId('pe-endpoint-row'))
                    ?.querySelector('[data-testid="pe-change-failure"]')
            ).toHaveText('Endpoint name already exists');
        });

        it('says when a change waits on an environment that was not created', () => {
            pendingStates.set({ 'ep-a': 'created' });
            failures.set({ 'ep-a': { reason: 'waiting', on: 'env-prod' } });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-change-failure'))).toContainText(
                'Waiting for its environment to be saved'
            );
        });

        it('lists an environment whose deletion failed, marked To be removed, with the message', () => {
            environments.set([PROD]);
            failedRemovals.set([STAGING]);
            pendingStates.set({ 'env-staging': 'deleted' });
            failures.set({ 'env-staging': { reason: 'error', message: 'Environment is in use' } });
            spectator.detectChanges();

            const removed = spectator.query(byTestId('pe-env-removed'));
            expect(removed).toContainText('Staging');
            expect(removed?.querySelector('[data-testid="pe-pending-marker"]')).toHaveText(
                'publishing-environments.pending.deleted'
            );
            expect(removed?.querySelector('[data-testid="pe-change-failure"]')).toHaveText(
                'Environment is in use'
            );
        });

        it('lists no removed environment while every deletion is saved', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-removed'))).toBeNull();
        });

        it('asks the user to review a change whose outcome is unknown', () => {
            pendingStates.set({ 'ep-a': 'updated' });
            failures.set({ 'ep-a': { reason: 'unknown' } });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-change-failure'))).toContainText(
                'Not known whether this was saved'
            );
        });
    });

    describe('closing (FR-026)', () => {
        it('closes at once without pending changes', () => {
            click('pe-cancel-btn');

            expect(dialogRef.close).toHaveBeenCalledTimes(1);
        });

        it.each(['pe-cancel-btn', 'pe-close-btn'])(
            'asks before discarding pending changes from %s',
            (testId) => {
                hasPendingChanges.set(true);
                spectator.detectChanges();

                click(testId);

                expect(spectator.query(byTestId('pe-discard-confirm'))).toContainText(
                    'Discard unsaved changes?'
                );
                expect(dialogRef.close).not.toHaveBeenCalled();
            }
        );

        it('asks before discarding pending changes on Escape', () => {
            hasPendingChanges.set(true);
            spectator.detectChanges();

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-discard-confirm'))).toBeTruthy();
            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        it('discards and closes when the user confirms', () => {
            hasPendingChanges.set(true);
            spectator.detectChanges();
            click('pe-cancel-btn');

            click('pe-discard-accept');

            expect(storeStub.discard).toHaveBeenCalled();
            expect(dialogRef.close).toHaveBeenCalled();
        });

        it('keeps every change when the user goes back', () => {
            hasPendingChanges.set(true);
            spectator.detectChanges();
            click('pe-cancel-btn');

            click('pe-discard-cancel');

            expect(spectator.query(byTestId('pe-discard-confirm'))).toBeFalsy();
            expect(storeStub.discard).not.toHaveBeenCalled();
            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        // Stacked over the same dialog as the delete confirmations, so it looks like them.
        it('discards with a primary button and keeps editing with a text button', () => {
            hasPendingChanges.set(true);
            spectator.detectChanges();
            click('pe-cancel-btn');
            const button = (testId: string) =>
                spectator
                    .queryAll(Button)
                    .find((b) =>
                        b.el.nativeElement.querySelector(`[data-testid="${testId}"]`)
                    ) as Button;

            expect(button('pe-discard-accept').severity).toBeUndefined();
            expect(button('pe-discard-accept').outlined).toBeFalsy();
            expect(button('pe-discard-accept').text).toBeFalsy();
            expect(button('pe-discard-cancel').text).toBe(true);
            expect(button('pe-discard-cancel').outlined).toBeFalsy();
        });

        it('closes only the topmost layer on Escape and returns focus to its opener', () => {
            const newButton = button('pe-env-new-btn');
            click('pe-env-new-btn');

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-form'))).toBeFalsy();
            expect(dialogRef.close).not.toHaveBeenCalled();
            expect(document.activeElement).toBe(newButton);
        });
    });

    describe('environment context menu (FR-017, US2 scenario 4)', () => {
        /** Right-clicks the environment list item at the given position. */
        const rightClick = (index: number) => {
            const item = spectator.queryAll(byTestId('pe-env-item'))[index] as HTMLElement;
            spectator.dispatchMouseEvent(item, 'contextmenu', 40, 60);
            spectator.detectChanges();
        };

        /** What the right-click menu offers, by test id, while it is on screen. */
        const contextItems = (): string[] => {
            const menu = spectator.query(ContextMenu);
            return menu?.visible()
                ? (menu.model ?? []).flatMap((item) =>
                      item.automationId ? [item.automationId] : []
                  )
                : [];
        };

        it('opens on right-click with Edit and Delete, and selects the environment', () => {
            rightClick(1);

            expect(storeStub.select).toHaveBeenCalledWith('env-staging');
            expect(
                spectator.query('[data-testid="pe-env-context-menu"]', { read: ContextMenu })
            ).toBeTruthy();
            expect(find('pe-env-context-edit')).toBeTruthy();
            expect(find('pe-env-context-delete')).toBeTruthy();
        });

        it('offers Delete Push History only where it is allowed', () => {
            rightClick(0);
            expect(contextItems()).not.toContain('pe-env-context-delete-history');

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            storeStub.canDeletePushHistory.mockReturnValue(true);
            rightClick(0);

            expect(contextItems()).toContain('pe-env-context-delete-history');
        });

        it('edits the environment it was opened on', () => {
            rightClick(0);

            click('pe-env-context-edit');

            expect(contextItems()).toEqual([]);
            expect((spectator.query(byTestId('pe-env-form-name')) as HTMLInputElement).value).toBe(
                'Prod'
            );
        });

        it('asks before deleting the environment it was opened on', () => {
            rightClick(0);

            click('pe-env-context-delete');

            expect(spectator.query(byTestId('pe-confirm'))).toContainText(
                'Delete environment Prod?'
            );
        });

        it('closes on Escape without closing the dialog', () => {
            rightClick(0);

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(contextItems()).toEqual([]);
            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        it('returns focus to the environment it was opened on when Escape closes it (FR-026)', () => {
            rightClick(1);

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(document.activeElement).toBe(spectator.queryAll(byTestId('pe-env-item'))[1]);
        });
    });

    describe('menus give focus back when Escape closes them (FR-026)', () => {
        it('the environment menu, to its button', () => {
            click('pe-env-menu-btn');

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(document.activeElement).toBe(button('pe-env-menu-btn'));
        });

        it("an endpoint's row menu, to its button", () => {
            click('pe-endpoint-menu-btn');

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(document.activeElement).toBe(button('pe-endpoint-menu-btn'));
        });
    });

    describe('a click outside (FR-026)', () => {
        /** A click on PrimeNG's mask around the dialog, outside it. */
        const clickMask = () => {
            const mask = document.createElement('div');
            mask.className = 'p-dialog-mask';
            document.body.appendChild(mask);
            spectator.click(mask);
            spectator.detectChanges();
            mask.remove();
        };

        it('on the backdrop of an open layer closes only that layer and returns focus', () => {
            const newButton = button('pe-env-new-btn');
            click('pe-env-new-btn');

            spectator.click(find('pe-env-form-mask') as HTMLElement);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-form'))).toBeFalsy();
            expect(dialogRef.close).not.toHaveBeenCalled();
            expect(document.activeElement).toBe(newButton);
        });

        it('inside an open layer does not close it', () => {
            click('pe-env-new-btn');

            spectator.click(byTestId('pe-env-form'));
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-form'))).toBeTruthy();
        });

        it('on the mask closes the topmost layer, not the dialog', () => {
            click('pe-env-new-btn');

            clickMask();

            expect(spectator.query(byTestId('pe-env-form'))).toBeFalsy();
            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        it('on the mask closes the dialog at once when nothing is pending', () => {
            clickMask();

            expect(dialogRef.close).toHaveBeenCalledTimes(1);
        });

        it('on the mask asks before discarding pending changes', () => {
            hasPendingChanges.set(true);
            spectator.detectChanges();

            clickMask();

            expect(spectator.query(byTestId('pe-discard-confirm'))).toBeTruthy();
            expect(dialogRef.close).not.toHaveBeenCalled();
        });
    });

    describe('Get Token as its own layer (FR-026)', () => {
        it('closes only the Get Token form on Escape, keeping the endpoint form and its values', () => {
            click('pe-endpoint-add-btn');
            type('pe-endpoint-form-name', 'Receiver');
            // Get Token needs an address to ask.
            type('pe-endpoint-form-address', 'receiver.example.com');
            click('pe-get-token-btn');
            expect(spectator.query(byTestId('pe-get-token-form'))).toBeTruthy();

            spectator.dispatchKeyboardEvent(document, 'keydown', 'Escape');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-get-token-form'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-endpoint-form'))).toBeTruthy();
            expect(
                (spectator.query(byTestId('pe-endpoint-form-name')) as HTMLInputElement).value
            ).toBe('Receiver');
            expect(document.activeElement).toBe(button('pe-get-token-btn'));
        });
    });

    // The dialog is built from the PrimeNG components the rest of dotCMS uses (Styling Standards).
    describe('PrimeNG building blocks', () => {
        /** Whether an element is shown inside the PrimeNG dialog with the given test id. */
        const insideDialog = (dialogTestId: string, testId: string) =>
            !!find(dialogTestId)?.contains(find(testId) ?? null);

        it('opens the endpoint form in a dialog titled Add Endpoint, with the environment under it', () => {
            click('pe-endpoint-add-btn');

            expect(insideDialog('pe-endpoint-form-dialog', 'pe-endpoint-form')).toBe(true);
            expect(find('pe-endpoint-form-header')).toContainText('Add Endpoint');
            expect(find('pe-endpoint-form-header')).toContainText('Environment: Prod');
        });

        it("closes the endpoint form from its header's X without adding anything", () => {
            click('pe-endpoint-add-btn');

            spectator.click(button('pe-endpoint-form-close'));
            spectator.detectChanges();

            expect(find('pe-endpoint-form')).toBeFalsy();
            expect(storeStub.addEndpoint).not.toHaveBeenCalled();
        });

        it('opens the environment form, the confirmation and the discard prompt as dialogs', () => {
            click('pe-env-new-btn');
            expect(insideDialog('pe-env-form-dialog', 'pe-env-form')).toBe(true);
            click('pe-env-form-cancel');

            click('pe-endpoint-menu-btn');
            click('pe-endpoint-menu-delete');
            expect(insideDialog('pe-confirm-dialog', 'pe-confirm')).toBe(true);
            click('pe-confirm-cancel');

            hasPendingChanges.set(true);
            spectator.detectChanges();
            click('pe-cancel-btn');
            expect(insideDialog('pe-discard-dialog', 'pe-discard-confirm')).toBe(true);
            expect(spectator.queryAll(Dialog).length).toBeGreaterThan(0);
        });

        it('shows each environment as a clickable card: name and endpoint count, push mode below', () => {
            const [selected, other] = spectator.queryAll<HTMLElement>(byTestId('pe-env-item'));

            // The selected card is marked; the other is not.
            expect(selected).toHaveClass('border-primary-500');
            expect(other).not.toHaveClass('border-primary-500');

            expect(selected).toContainText('Prod');
            expect(selected.querySelector('[data-testid="pe-env-item-count"]')).toBeTruthy();
            expect(selected.querySelector('[data-testid="pe-env-item-mode"]')).toBeTruthy();
        });

        it('hints what to type in the name and in who can send', () => {
            click('pe-env-new-btn');

            expect(find('pe-env-form-name')).toHaveAttribute('placeholder', 'e.g. Production');
            expect(
                spectator.query('[data-testid="pe-env-form-who"]', { read: AutoComplete })
                    ?.placeholder
            ).toBe('Search users and roles');
        });

        it('offers the push modes as PrimeNG radio buttons inside clickable cards', () => {
            click('pe-env-new-btn');

            expect(spectator.queryAll(RadioButton).length).toBe(2);

            const one = find('pe-env-form-mode-PUSH_TO_ONE') as HTMLElement;
            const all = find('pe-env-form-mode-PUSH_TO_ALL') as HTMLElement;

            // The whole card is the radio's label, so a click anywhere on it chooses the mode.
            expect(one.tagName).toBe('LABEL');
            expect(one).toHaveClass('bg-primary-50');
            expect(all).not.toHaveClass('bg-primary-50');

            spectator.click(all);
            spectator.detectChanges();

            expect(all).toHaveClass('bg-primary-50');
            expect(one).not.toHaveClass('bg-primary-50');
        });

        it('lists the environment and endpoint actions in PrimeNG menus', () => {
            click('pe-env-menu-btn');
            expect(spectator.query('[data-testid="pe-env-menu"]', { read: Menu })).toBeTruthy();
            expect(find('pe-env-menu-edit')).toBeTruthy();

            click('pe-endpoint-menu-btn');
            expect(
                spectator.query('[data-testid="pe-endpoint-menu"]', { read: Menu })
            ).toBeTruthy();
            expect(find('pe-endpoint-menu-delete')).toBeTruthy();
            expect(spectator.queryAll(Menu).length).toBe(2);
            expect(spectator.query(ContextMenu)).toBeTruthy();
        });

        it('marks pending changes with a warning tag', () => {
            pendingStates.set({ 'ep-a': 'updated' });
            spectator.detectChanges();

            const marker = spectator.query('[data-testid="pe-pending-marker"]', { read: Tag });
            expect(marker?.severity).toBe('warn');
        });

        it('reports a failed Save in an error message', () => {
            saveResult.set({ saved: 0, failed: 1, warnings: [] });
            hasPendingChanges.set(true);
            spectator.detectChanges();

            expect(
                spectator.query('[data-testid="pe-save-banner"]', { read: Message })?.severity
            ).toBe('error');
        });

        it('marks the environment name as required and says why it is refused in an error message', () => {
            click('pe-env-new-btn');
            click('pe-env-form-save');

            expect(find('pe-env-form-name-label')).toHaveClass('p-label-input-required');
            expect(
                spectator.query('[data-testid="pe-env-form-error"]', { read: Message })?.severity
            ).toBe('error');
        });
    });
});

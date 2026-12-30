import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotConfigurationOutboundComponent } from './dot-configuration-outbound.component';

import { DotConfigurationStore } from '../../store/dot-configuration.store';
import { createConfigurationStoreSignals } from '../../testing/configuration-store.stub';

const createStoreStub = () => ({
    ...createConfigurationStoreSignals(),
    adminSiteURL: signal<string | null>(null),
    patchBranding: vi.fn()
});

describe('DotConfigurationOutboundComponent', () => {
    let spectator: Spectator<DotConfigurationOutboundComponent>;
    let store: ReturnType<typeof createStoreStub>;

    const createComponent = createComponentFactory({
        component: DotConfigurationOutboundComponent,
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'configuration.validation.email': 'Enter an address like Sender <a@b.com>.'
                })
            }
        ],
        detectChanges: false
    });

    const sendButton = () =>
        spectator
            .query(byTestId('configuration-send-test-mail-btn'))
            ?.querySelector('button') as HTMLButtonElement;

    beforeEach(() => {
        store = createStoreStub();
        spectator = createComponent({
            providers: [{ provide: DotConfigurationStore, useValue: store }]
        });
        spectator.detectChanges();
    });

    it('puts Send Test Email in an input group addon, so PrimeNG squares the corners it shares with the email field', () => {
        const button = spectator.query(byTestId('configuration-send-test-mail-btn'));

        expect(button?.parentElement?.tagName).toBe('P-INPUTGROUP-ADDON');
    });

    it.each(['configuration-portal-url', 'configuration-email'])(
        'tells screen readers that %s is required, as its label asterisk shows',
        (testId) => {
            expect(spectator.query(byTestId(testId))).toHaveAttribute('aria-required', 'true');
        }
    );

    it('shows the configured admin URL instead of the portal URL editor', () => {
        const url = 'https://admin.example.com';
        store.adminSiteURL.set(url);
        spectator.detectChanges();

        expect(spectator.query(byTestId('configuration-portal-url'))).not.toExist();
        const field = spectator.query<HTMLInputElement>(byTestId('configuration-admin-site-url'));
        expect(field?.value).toBe(url);
        expect(field?.readOnly).toBe(true);
    });

    it('writes the portal URL to the store', () => {
        spectator.typeInElement('demo.dotcms.com', byTestId('configuration-portal-url'));

        expect(store.patchBranding).toHaveBeenCalledWith({ portalURL: 'demo.dotcms.com' });
    });

    it('writes the sender address to the store', () => {
        spectator.typeInElement('Acme <noreply@acme.com>', byTestId('configuration-email'));

        expect(store.patchBranding).toHaveBeenCalledWith({
            emailAddress: 'Acme <noreply@acme.com>'
        });
    });

    it('asks the page to send a test mail from the current address', () => {
        const spy = vi.spyOn(spectator.component.sendTestMail, 'emit');

        spectator.click(sendButton());

        expect(spy).toHaveBeenCalledWith('dotCMS Website <website@dotcms.com>');
    });

    describe('with an invalid address', () => {
        beforeEach(() => {
            store.errors.set({ emailAddress: 'configuration.validation.email' });
            spectator.detectChanges();
        });

        it('shows the validation message', () => {
            expect(spectator.query(byTestId('configuration-email-error'))).toHaveText(
                'Enter an address like Sender <a@b.com>.'
            );
            expect(spectator.query(byTestId('configuration-email'))).toHaveAttribute(
                'aria-invalid',
                'true'
            );
        });

        it('does not let the user send a test mail', () => {
            expect(sendButton()).toBeDisabled();
        });

        it('links the message to the field, so a screen reader reads why it is invalid', () => {
            const error = spectator.query(byTestId('configuration-email-error'));

            expect(error?.id).toBeTruthy();
            expect(spectator.query(byTestId('configuration-email'))).toHaveAttribute(
                'aria-describedby',
                error?.id
            );
        });
    });

    it('shows the portal URL validation message', () => {
        store.errors.set({ portalURL: 'configuration.validation.email' });
        spectator.detectChanges();

        expect(spectator.query(byTestId('configuration-portal-url-error'))).toExist();
    });

    it('links the portal URL message to the field, so a screen reader reads why it is invalid', () => {
        store.errors.set({ portalURL: 'configuration.validation.required' });
        spectator.detectChanges();

        const error = spectator.query(byTestId('configuration-portal-url-error'));

        expect(error?.id).toBeTruthy();
        expect(spectator.query(byTestId('configuration-portal-url'))).toHaveAttribute(
            'aria-describedby',
            error?.id
        );
    });

    it('describes neither field with an error while both are valid', () => {
        expect(spectator.query(byTestId('configuration-portal-url'))).not.toHaveAttribute(
            'aria-describedby'
        );
        expect(spectator.query(byTestId('configuration-email'))).not.toHaveAttribute(
            'aria-describedby'
        );
    });
});

import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { NEVER, of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { Message } from 'primeng/message';
import { Select } from 'primeng/select';

import { DotMessageService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotEndpointValues } from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotEndpointFormComponent } from './dot-endpoint-form.component';

const MESSAGES = {
    'publishing-environments.get-token.no-answer':
        "The receiving server didn't respond. Check the address, port and protocol.",
    'publishing-environments.type.http': 'Dynamic dotCMS HTTP',
    'publishing-environments.type.https': 'Dynamic dotCMS HTTPS',
    'publishing-environments.type.awss3': 'Static AWS S3',
    'publishing-environments.type.static': 'Static',
    'publishing-environments.endpoint-form.token.required':
        'An authorization token or key file is required.',
    'publishing-environments.get-token.unavailable': 'Paste a token from the receiving server.',
    'publishing-environments.endpoint-form.properties.hint':
        'One key=value per line. {hostname} and {languageIso} are replaced when content is pushed.'
};

const SAVED_S3: DotEndpointValues = {
    name: 's3-1',
    protocol: 'awss3',
    address: 'static.dotcms.com',
    port: '80',
    enabled: true,
    token: null,
    properties:
        'aws_access_key=********\naws_secret_access_key=********\naws_bucket_name=real-bucket'
};

const SAVED_HTTPS: DotEndpointValues = {
    name: 'prod-1',
    protocol: 'https',
    address: 'prod.example.com',
    port: '443',
    enabled: true,
    token: null,
    properties: null
};

describe('DotEndpointFormComponent', () => {
    let spectator: Spectator<DotEndpointFormComponent>;
    const requestRemoteToken = vi.fn();

    const createComponent = createComponentFactory({
        component: DotEndpointFormComponent,
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) },
            mockProvider(DotPublishingEnvironmentsService, { requestRemoteToken })
        ]
    });

    /** Creates the form. */
    function create(props: {
        initial?: DotEndpointValues | null;
        platform?: boolean;
        canRequestToken?: boolean;
    }): void {
        spectator = createComponent({
            props: {
                initial: props.initial ?? null,
                platform: props.platform ?? false,
                canRequestToken: props.canRequestToken ?? true
            } as never
        });
    }

    const input = (testId: string) => spectator.query(byTestId(testId)) as HTMLInputElement;

    const type = (testId: string, value: string) => spectator.typeInElement(value, input(testId));

    const button = (testId: string): HTMLElement => {
        const el = spectator.query(byTestId(testId)) as HTMLElement;
        return el.matches('button') ? el : (el.querySelector('button') ?? el);
    };

    const click = (testId: string) => spectator.click(button(testId));

    /** Picks an endpoint type from the Type select. */
    const pickType = (protocol: string) => {
        spectator.triggerEventHandler(Select, 'onChange', {
            originalEvent: new Event('change'),
            value: protocol
        });
        spectator.detectChanges();
    };

    /** The types the Type select offers. */
    const offeredTypes = () =>
        (spectator.query(Select)?.options as { value: string }[] | undefined)?.map((o) => o.value);

    /** What the form handed to the dialog on its last save. */
    let saved: DotEndpointValues | undefined;

    beforeEach(() => {
        requestRemoteToken.mockReset();
        saved = undefined;
    });

    /** Listens to the form's save output. */
    const listen = () =>
        spectator.output('$saved').subscribe((v) => (saved = v as DotEndpointValues));

    describe('types (FR-019)', () => {
        it('offers only the dotCMS types without a Platform license', () => {
            create({ platform: false });

            expect(offeredTypes()).toEqual(['http', 'https']);
        });

        it('offers the types in a select, with Dynamic dotCMS HTTP chosen', async () => {
            create({});
            // The select takes its value from ngModel, which writes it asynchronously.
            await spectator.fixture.whenStable();
            spectator.detectChanges();

            const select = spectator.query(Select);
            expect(
                spectator.query('[data-testid="pe-endpoint-form-type"]', { read: Select })
            ).toBeTruthy();
            expect(select?.options?.[0]).toEqual({ label: 'Dynamic dotCMS HTTP', value: 'http' });
            expect(spectator.query(byTestId('pe-endpoint-form-type'))).toContainText(
                'Dynamic dotCMS HTTP'
            );
        });

        it('offers the static types too with a Platform license', () => {
            create({ platform: true });

            expect(offeredTypes()).toEqual(['http', 'https', 'awss3', 'static']);
        });
    });

    // Design of the Add Endpoint dialog, in the dotCMS form markup (Styling Standards → Form Fields).
    describe('form markup', () => {
        const label = (field: string) => spectator.query(byTestId(`${field}-label`));

        it('marks name, address and port as required, and the type through its own label', () => {
            create({});

            expect(label('pe-endpoint-form-name')).toHaveClass('p-label-input-required');
            expect(label('pe-endpoint-form-address')).toHaveClass('p-label-input-required');
            expect(label('pe-endpoint-form-port')).toHaveClass('p-label-input-required');
            expect(label('pe-endpoint-form-type')).toHaveClass('p-label-input-required');
            expect(label('pe-endpoint-form-token')).not.toHaveClass('p-label-input-required');
        });

        it('shows an example in the empty name, address and token fields', () => {
            create({});

            expect(input('pe-endpoint-form-name')).toHaveAttribute(
                'placeholder',
                'publishing-environments.endpoint-form.name.placeholder'
            );
            expect(input('pe-endpoint-form-address')).toHaveAttribute(
                'placeholder',
                'publishing-environments.endpoint-form.address.placeholder'
            );
            expect(input('pe-endpoint-form-token')).toHaveAttribute(
                'placeholder',
                'publishing-environments.endpoint-form.token.placeholder'
            );
        });

        it('takes the token in a multi-line field, with a hint and Get Token below it', () => {
            create({});

            expect(input('pe-endpoint-form-token').tagName).toBe('TEXTAREA');
            expect(spectator.query(byTestId('pe-endpoint-form-token-hint'))).toHaveClass(
                'p-field-hint'
            );
            expect(spectator.query(byTestId('pe-endpoint-form-token-hint'))).toContainText(
                'publishing-environments.endpoint-form.token.hint'
            );
            expect(spectator.query(byTestId('pe-get-token-btn'))).toBeTruthy();
        });

        it('says a value is missing in an error message under the field', () => {
            create({});
            click('pe-endpoint-form-save');

            const error = spectator.query(byTestId('pe-endpoint-form-error-name'));
            expect(error?.tagName).toBe('P-MESSAGE');
            expect(
                spectator.query('[data-testid="pe-endpoint-form-error-name"]', { read: Message })
                    ?.severity
            ).toBe('error');
        });

        it('keeps its hints in the hint style', () => {
            create({ initial: SAVED_HTTPS, canRequestToken: false });

            expect(spectator.query(byTestId('pe-get-token-unavailable'))).toHaveClass(
                'p-field-hint'
            );
        });
    });

    describe('dotCMS receivers (FR-020)', () => {
        it('prefills port 80 for HTTP and 443 for HTTPS', () => {
            create({});

            expect(input('pe-endpoint-form-port').value).toBe('80');
            pickType('https');
            expect(input('pe-endpoint-form-port').value).toBe('443');
        });

        it('refuses a new endpoint without a token or key file', () => {
            create({});
            listen();
            type('pe-endpoint-form-name', 'B');
            type('pe-endpoint-form-address', 'b.example.com');

            click('pe-endpoint-form-save');

            expect(spectator.query(byTestId('pe-endpoint-form-error-token'))).toContainText(
                'An authorization token or key file is required.'
            );
            expect(saved).toBeUndefined();
        });

        // FR-022: the stored token is never shown, and an empty field keeps it.
        it('shows an empty token field when editing, and keeps the stored token when left empty', () => {
            create({ initial: SAVED_HTTPS });
            listen();

            expect(input('pe-endpoint-form-token').value).toBe('');
            click('pe-endpoint-form-save');

            expect(saved).toEqual({ ...SAVED_HTTPS, token: null });
        });

        // The stored key of a static endpoint is its configuration, not a token: keeping it would
        // save a receiver every push to fails.
        it('requires a token when a saved static endpoint becomes a dotCMS receiver', () => {
            create({ initial: SAVED_S3, platform: true });
            listen();

            pickType('https');
            type('pe-endpoint-form-address', 'prod.example.com');
            click('pe-endpoint-form-save');

            expect(spectator.query(byTestId('pe-endpoint-form-error-token'))).toContainText(
                'An authorization token or key file is required.'
            );
            expect(saved).toBeUndefined();
        });

        it('saves a static endpoint turned into a dotCMS receiver once a token is given', () => {
            create({ initial: SAVED_S3, platform: true });
            listen();

            pickType('https');
            type('pe-endpoint-form-address', 'prod.example.com');
            type('pe-endpoint-form-token', 'a-receiver-token');
            click('pe-endpoint-form-save');

            expect(saved?.protocol).toBe('https');
            expect(saved?.token).toBe('a-receiver-token');
        });

        it('keeps the stored token when a saved receiver only changes from HTTPS to HTTP', () => {
            create({ initial: SAVED_HTTPS });
            listen();

            pickType('http');
            click('pe-endpoint-form-save');

            expect(saved?.protocol).toBe('http');
            expect(saved?.token).toBeNull();
        });
    });

    describe('static types (FR-020)', () => {
        it('asks for properties prefilled with the AWS S3 template instead of an address', () => {
            create({ platform: true });

            pickType('awss3');

            const properties = input('pe-endpoint-form-properties').value;
            expect(properties).toContain('aws_access_key=');
            expect(properties).toContain('aws_secret_access_key=');
            expect(properties).toContain('aws_bucket_name=dotcms-bucket-{hostname}-{languageIso}');
            expect(properties).toContain('aws_bucket_region=');
            expect(spectator.query(byTestId('pe-endpoint-form-address'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-endpoint-form-token'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-endpoint-form-properties-hint'))).toContainText(
                '{hostname}'
            );
        });

        it('saves a static endpoint with its properties', () => {
            create({ platform: true });
            listen();
            pickType('static');
            type('pe-endpoint-form-name', 'static-1');

            click('pe-endpoint-form-save');

            expect(saved?.protocol).toBe('static');
            expect(saved?.properties).toBe(
                'static_publish_to=dotcms-static-{hostname}-{languageIso}'
            );
            expect(saved?.token).toBeNull();
        });

        it('puts back the saved configuration when the type returns to the saved one', () => {
            create({ initial: SAVED_S3, platform: true });

            pickType('static');
            pickType('awss3');

            expect(input('pe-endpoint-form-properties').value).toBe(SAVED_S3.properties);
        });

        it('offers the template for a static type that is not the saved one', () => {
            create({ initial: SAVED_S3, platform: true });

            pickType('static');

            expect(input('pe-endpoint-form-properties').value).toBe(
                'static_publish_to=dotcms-static-{hostname}-{languageIso}'
            );
        });
    });

    describe('Get Token (FR-021)', () => {
        /** Fills the address and opens the Get Token form. */
        function openGetToken(): void {
            type('pe-endpoint-form-address', 'receiver.example.com');
            click('pe-get-token-btn');
        }

        it('closes as its own layer: the password is forgotten and focus returns to Get Token (FR-026)', () => {
            create({});
            openGetToken();
            type('pe-get-token-password', 'secret');

            expect(spectator.component.closeInnerLayer()).toBe(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-get-token-form'))).toBeFalsy();
            expect(document.activeElement).toBe(button('pe-get-token-btn'));
            click('pe-get-token-btn');
            expect(input('pe-get-token-password').value).toBe('');
        });

        it('reports that there was no inner layer to close when Get Token is not open', () => {
            create({});

            expect(spectator.component.closeInnerLayer()).toBe(false);
        });

        it('is not offered when the server does not allow it, and says a token can be pasted', () => {
            create({ canRequestToken: false });

            expect(spectator.query(byTestId('pe-get-token-btn'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-get-token-unavailable'))).toContainText(
                'Paste a token from the receiving server.'
            );
        });

        it('fills the token field with the issued token and clears the password', () => {
            requestRemoteToken.mockReturnValue(of('issued-token'));
            create({});
            openGetToken();
            type('pe-get-token-login', 'admin@dotcms.com');
            type('pe-get-token-password', 'admin');

            click('pe-get-token-request');

            expect(requestRemoteToken).toHaveBeenCalledWith(
                expect.objectContaining({
                    protocol: 'http',
                    host: 'receiver.example.com',
                    port: '80',
                    login: 'admin@dotcms.com',
                    password: 'admin'
                })
            );
            expect(input('pe-endpoint-form-token').value).toBe('issued-token');
            expect(spectator.query(byTestId('pe-get-token-form'))).toBeFalsy();
        });

        it("shows the server's message, keeps the token field and clears the password on failure", () => {
            requestRemoteToken.mockReturnValue(
                throwError(
                    () =>
                        new HttpErrorResponse({ status: 401, error: { message: 'Invalid login' } })
                )
            );
            create({});
            type('pe-endpoint-form-token', 'typed-before');
            openGetToken();
            type('pe-get-token-login', 'admin@dotcms.com');
            type('pe-get-token-password', 'wrong');

            click('pe-get-token-request');

            expect(spectator.query(byTestId('pe-get-token-error'))).toContainText('Invalid login');
            expect(input('pe-get-token-password').value).toBe('');
            expect(input('pe-endpoint-form-token').value).toBe('typed-before');
        });

        it('keeps the password and locks what the request uses while it runs, then clears the password (FR-021)', () => {
            const answer = new Subject<string>();
            requestRemoteToken.mockReturnValue(answer.asObservable());
            create({});
            openGetToken();
            type('pe-get-token-login', 'admin@dotcms.com');
            type('pe-get-token-password', 'wrong');

            click('pe-get-token-request');
            spectator.detectChanges();

            // Still there while the request runs, so a failure need not mean typing it again…
            expect(input('pe-get-token-password').value).toBe('wrong');
            // …and nothing the request already read can be changed and silently ignored.
            for (const field of [
                'pe-get-token-login',
                'pe-get-token-password',
                'pe-get-token-days',
                'pe-endpoint-form-address',
                'pe-endpoint-form-port'
            ]) {
                expect(input(field).disabled).toBe(true);
            }

            answer.error(
                new HttpErrorResponse({ status: 401, error: { message: 'Invalid login' } })
            );
            spectator.detectChanges();

            expect(input('pe-get-token-password').value).toBe('');
            expect(input('pe-get-token-login').disabled).toBe(false);
            expect(input('pe-endpoint-form-address').disabled).toBe(false);
        });

        it('stops the request on Cancel, so a late answer fills nothing', () => {
            const answer = new Subject<string>();
            requestRemoteToken.mockReturnValue(answer.asObservable());
            create({});
            openGetToken();
            type('pe-get-token-login', 'admin@dotcms.com');
            type('pe-get-token-password', 'admin');
            click('pe-get-token-request');

            click('pe-get-token-cancel');
            spectator.detectChanges();

            expect(answer.observed).toBe(false);
            answer.next('late-token');
            spectator.detectChanges();
            expect(input('pe-endpoint-form-token').value).toBe('');
            expect(spectator.query(byTestId('pe-get-token-form'))).toBeFalsy();
            expect(input('pe-endpoint-form-address').disabled).toBe(false);
        });

        it('stops the request when Get Token is closed as a layer (Escape)', () => {
            const answer = new Subject<string>();
            requestRemoteToken.mockReturnValue(answer.asObservable());
            create({});
            openGetToken();
            type('pe-get-token-login', 'admin@dotcms.com');
            type('pe-get-token-password', 'admin');
            click('pe-get-token-request');

            spectator.component.closeInnerLayer();

            expect(answer.observed).toBe(false);
        });

        it('gives up on a receiver that does not answer, says so and unlocks the form', () => {
            vi.useFakeTimers();
            try {
                requestRemoteToken.mockReturnValue(NEVER);
                create({});
                openGetToken();
                type('pe-get-token-login', 'admin@dotcms.com');
                type('pe-get-token-password', 'admin');
                click('pe-get-token-request');

                vi.advanceTimersByTime(29_999);
                spectator.detectChanges();
                expect(input('pe-get-token-login').disabled).toBe(true);

                vi.advanceTimersByTime(1);
                spectator.detectChanges();

                expect(spectator.query(byTestId('pe-get-token-error'))).toContainText(
                    "The receiving server didn't respond. Check the address, port and protocol."
                );
                expect(input('pe-get-token-password').value).toBe('');
                expect(input('pe-get-token-login').disabled).toBe(false);
            } finally {
                vi.useRealTimers();
            }
        });

        it('is available while editing a saved endpoint', () => {
            create({ initial: SAVED_HTTPS });

            expect(spectator.query(byTestId('pe-get-token-btn'))).toBeTruthy();
        });
    });
});

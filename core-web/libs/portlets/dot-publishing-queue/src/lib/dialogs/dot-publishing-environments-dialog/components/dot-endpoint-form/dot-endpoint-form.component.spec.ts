import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { DotMessageService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotEndpointValues } from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotEndpointFormComponent } from './dot-endpoint-form.component';

const MESSAGES = {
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

    /** Picks an endpoint type from the type list. */
    const pickType = (protocol: string) => click(`pe-endpoint-form-type-${protocol}`);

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

            expect(spectator.query(byTestId('pe-endpoint-form-type-http'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-endpoint-form-type-https'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-endpoint-form-type-awss3'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-endpoint-form-type-static'))).toBeFalsy();
        });

        it('offers the static types too with a Platform license', () => {
            create({ platform: true });

            expect(spectator.query(byTestId('pe-endpoint-form-type-awss3'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-endpoint-form-type-static'))).toBeTruthy();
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

        it('is available while editing a saved endpoint', () => {
            create({ initial: SAVED_HTTPS });

            expect(spectator.query(byTestId('pe-get-token-btn'))).toBeTruthy();
        });
    });
});

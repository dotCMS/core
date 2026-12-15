import { HttpErrorResponse } from '@angular/common/http';
import {
    Component,
    ElementRef,
    OnInit,
    computed,
    inject,
    input,
    output,
    signal
} from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { SelectModule } from 'primeng/select';
import { TextareaModule } from 'primeng/textarea';
import { ToggleSwitchModule } from 'primeng/toggleswitch';

import { take } from 'rxjs/operators';

import { DotMessageService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotEndpointProtocol, DotEndpointValues } from '@dotcms/dotcms-models';
import { DotFieldRequiredDirective, DotMessagePipe } from '@dotcms/ui';

/** Fields the endpoint form can flag as missing. */
type DotEndpointField = 'name' | 'address' | 'port' | 'token' | 'properties';

/** Default port of each dotCMS receiver protocol. */
const DEFAULT_PORTS: Record<'http' | 'https', string> = { http: '80', https: '443' };

/**
 * Configuration a static type starts with, as the legacy form prefills it; `{hostname}` and
 * `{languageIso}` are replaced at push time.
 */
const PROPERTY_TEMPLATES: Record<'awss3' | 'static', string> = {
    awss3: [
        'aws_access_key=myToken',
        'aws_secret_access_key=mySecret',
        'aws_bucket_name=dotcms-bucket-{hostname}-{languageIso}',
        'aws_bucket_region=us-west-2'
    ].join('\n'),
    static: 'static_publish_to=dotcms-static-{hostname}-{languageIso}'
};

/** Address the legacy form gives static endpoints, which have no receiver. */
const STATIC_ADDRESS = 'static.dotcms.com';

/**
 * Adds or edits an endpoint of an environment. dotCMS receivers take an address, a port and an
 * authorization token, which Get Token can request from the receiver; static types take their
 * `key=value` configuration instead and need a Platform license (FR-019, FR-020, FR-021). The
 * stored token is never shown: an empty field keeps it when editing (FR-022).
 */
@Component({
    selector: 'dot-endpoint-form',
    imports: [
        FormsModule,
        ButtonModule,
        InputTextModule,
        MessageModule,
        SelectModule,
        TextareaModule,
        ToggleSwitchModule,
        DotFieldRequiredDirective,
        DotMessagePipe
    ],
    templateUrl: './dot-endpoint-form.component.html'
})
export class DotEndpointFormComponent implements OnInit {
    readonly #service = inject(DotPublishingEnvironmentsService);
    readonly #messages = inject(DotMessageService);
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);

    /** The endpoint being edited, or `null` to add one. */
    readonly $initial = input<DotEndpointValues | null>(null, { alias: 'initial' });
    /** Whether the license is Platform, which the static types need (FR-019). */
    readonly $platform = input<boolean>(false, { alias: 'platform' });
    /** Whether the user may request a token from the receiving server (FR-021). */
    readonly $canRequestToken = input<boolean>(false, { alias: 'canRequestToken' });

    readonly $saved = output<DotEndpointValues>({ alias: 'saved' });
    readonly $cancelled = output<void>({ alias: 'cancelled' });

    protected readonly $name = signal('');
    protected readonly $protocol = signal<DotEndpointProtocol>('http');
    protected readonly $address = signal('');
    protected readonly $port = signal(DEFAULT_PORTS.http);
    protected readonly $token = signal('');
    protected readonly $properties = signal('');
    protected readonly $enabled = signal(true);
    /** Fields left empty on the last attempt to save. */
    protected readonly $missing = signal<DotEndpointField[]>([]);

    /** The types offered: the static ones only with a Platform license. */
    protected readonly $protocols = computed<DotEndpointProtocol[]>(() =>
        this.$platform() ? ['http', 'https', 'awss3', 'static'] : ['http', 'https']
    );

    /** The types as options of the Type select, with their translated names. */
    protected readonly $typeOptions = computed(() =>
        this.$protocols().map((value) => ({
            label: this.#messages.get(`publishing-environments.type.${value}`),
            value
        }))
    );

    /** Whether the chosen type is a dotCMS receiver. */
    protected readonly $isDynamic = computed(
        () => this.$protocol() === 'http' || this.$protocol() === 'https'
    );

    // Get Token sub-form
    protected readonly $getTokenOpen = signal(false);
    protected readonly $login = signal('');
    protected readonly $password = signal('');
    protected readonly $expirationDays = signal(365);
    protected readonly $requestingToken = signal(false);
    protected readonly $getTokenError = signal<string | null>(null);

    ngOnInit(): void {
        const initial = this.$initial();
        if (initial) {
            this.$name.set(initial.name);
            this.$protocol.set(initial.protocol);
            this.$address.set(initial.address);
            this.$port.set(initial.port);
            this.$enabled.set(initial.enabled);
            this.$properties.set(initial.properties ?? '');
        }
    }

    /**
     * Switches the endpoint type: a dotCMS receiver gets its default port unless one was typed, a
     * static type gets its configuration template.
     *
     * @param protocol the new type
     */
    pickProtocol(protocol: DotEndpointProtocol): void {
        this.$protocol.set(protocol);
        this.$missing.set([]);
        if (protocol === 'http' || protocol === 'https') {
            if (Object.values(DEFAULT_PORTS).includes(this.$port()) || !this.$port().trim()) {
                this.$port.set(DEFAULT_PORTS[protocol]);
            }
        } else {
            // Back on the saved type, its saved configuration returns; the template would replace
            // the real credentials if saved unnoticed.
            const initial = this.$initial();
            this.$properties.set(
                initial?.protocol === protocol
                    ? (initial.properties ?? '')
                    : PROPERTY_TEMPLATES[protocol]
            );
        }
    }

    /** Checks the required fields and hands the values to the dialog. */
    save(): void {
        const missing = this.#missingFields();
        this.$missing.set(missing);
        if (missing.length > 0) {
            return;
        }

        if (this.$isDynamic()) {
            const token = this.$token().trim();
            this.$saved.emit({
                name: this.$name().trim(),
                protocol: this.$protocol(),
                address: this.$address().trim(),
                port: this.$port().trim(),
                enabled: this.$enabled(),
                token: token || null,
                properties: null
            });

            return;
        }

        this.$saved.emit({
            name: this.$name().trim(),
            protocol: this.$protocol(),
            address: STATIC_ADDRESS,
            port: DEFAULT_PORTS.http,
            enabled: this.$enabled(),
            token: null,
            properties: this.$properties().trim()
        });
    }

    /** Opens the Get Token form. */
    openGetToken(): void {
        this.$getTokenError.set(null);
        this.$getTokenOpen.set(true);
    }

    /** Closes the Get Token form, forgetting the password. */
    closeGetToken(): void {
        this.$password.set('');
        this.$getTokenOpen.set(false);
    }

    /**
     * Closes a layer open inside the form, so Escape or a click outside closes it before the form
     * (FR-026): the Get Token form, forgetting the password and giving focus back to Get Token.
     *
     * @returns `true` when a layer was closed, `false` when none was open
     */
    closeInnerLayer(): boolean {
        if (!this.$getTokenOpen()) {
            return false;
        }
        this.closeGetToken();
        // The test id sits on PrimeNG's <button> through `pt`; fall back to the one inside the host.
        const getToken = this.#host.nativeElement.querySelector<HTMLElement>(
            '[data-testid="pe-get-token-btn"]'
        );
        (getToken?.matches('button') ? getToken : getToken?.querySelector('button'))?.focus();

        return true;
    }

    /**
     * Requests a token from the receiving server for the address and port in the form. On success
     * it fills the token field; either way the password is cleared at once (FR-021).
     */
    requestToken(): void {
        const protocol = this.$protocol() === 'https' ? 'https' : 'http';
        const request = {
            protocol,
            host: this.$address().trim(),
            port: this.$port().trim(),
            login: this.$login().trim(),
            password: this.$password(),
            expirationDays: this.$expirationDays()
        } as const;
        this.$password.set('');
        this.$getTokenError.set(null);
        this.$requestingToken.set(true);

        this.#service
            .requestRemoteToken(request)
            .pipe(take(1))
            .subscribe({
                next: (token) => {
                    this.$requestingToken.set(false);
                    this.$token.set(token);
                    this.$getTokenOpen.set(false);
                },
                error: (error: unknown) => {
                    this.$requestingToken.set(false);
                    this.$getTokenError.set(messageOf(error));
                }
            });
    }

    /** Whether an empty token field keeps a stored token: only a saved dotCMS receiver has one. */
    #keepsStoredToken(): boolean {
        const protocol = this.$initial()?.protocol;

        return protocol === 'http' || protocol === 'https';
    }

    /** The required fields that are empty for the chosen type. */
    #missingFields(): DotEndpointField[] {
        const missing: DotEndpointField[] = [];
        if (!this.$name().trim()) {
            missing.push('name');
        }
        if (!this.$isDynamic()) {
            if (!this.$properties().trim()) {
                missing.push('properties');
            }

            return missing;
        }
        if (!this.$address().trim()) {
            missing.push('address');
        }
        if (!this.$port().trim()) {
            missing.push('port');
        }
        // A new receiver needs a key (#38702); when editing, an empty field keeps the stored one,
        // unless the endpoint was static: its stored key is its configuration, not a token.
        if (!this.$token().trim() && !this.#keepsStoredToken()) {
            missing.push('token');
        }

        return missing;
    }
}

/**
 * The message to show for a failed token request: the server's own message when it sent one.
 *
 * @param error what the request failed with
 * @returns the message
 */
function messageOf(error: unknown): string {
    if (error instanceof HttpErrorResponse) {
        const body = error.error as { message?: string; errors?: { message?: string }[] } | null;

        return body?.message ?? body?.errors?.[0]?.message ?? error.message;
    }

    return error instanceof Error ? error.message : String(error);
}

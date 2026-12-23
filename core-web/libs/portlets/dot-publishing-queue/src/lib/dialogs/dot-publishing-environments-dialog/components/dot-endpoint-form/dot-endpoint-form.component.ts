import { patchState, signalState } from '@ngrx/signals';
import { Subscription, TimeoutError } from 'rxjs';

import {
    Component,
    DestroyRef,
    ElementRef,
    OnInit,
    computed,
    inject,
    input,
    output
} from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { SelectModule } from 'primeng/select';
import { TextareaModule } from 'primeng/textarea';
import { ToggleSwitchModule } from 'primeng/toggleswitch';

import { take, timeout } from 'rxjs/operators';

import { DotMessageService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotEndpointProtocol, DotEndpointValues } from '@dotcms/dotcms-models';
import { DotFieldRequiredDirective, DotMessagePipe } from '@dotcms/ui';

import { isDotCMSReceiver } from '../../../../util/endpoint-protocol.util';
import { serverMessage } from '../../../../util/server-message.util';
import { DotEndpointField } from '../../dot-publishing-environments.constants';
import { DotEndpointFormFields } from '../../dot-publishing-environments.models';

/** Default port of each dotCMS receiver protocol. */
const DEFAULT_PORTS = {
    [DotEndpointProtocol.HTTP]: '80',
    [DotEndpointProtocol.HTTPS]: '443'
} as const;

/**
 * Configuration a static type starts with, as the legacy form prefills it; `{hostname}` and
 * `{languageIso}` are replaced at push time.
 */
const PROPERTY_TEMPLATES = {
    [DotEndpointProtocol.AWS_S3]: [
        'aws_access_key=myToken',
        'aws_secret_access_key=mySecret',
        'aws_bucket_name=dotcms-bucket-{hostname}-{languageIso}',
        'aws_bucket_region=us-west-2'
    ].join('\n'),
    [DotEndpointProtocol.STATIC]: 'static_publish_to=dotcms-static-{hostname}-{languageIso}'
} as const;

/** Every type, in the order the Type select offers them. */
const ALL_PROTOCOLS: DotEndpointProtocol[] = Object.values(DotEndpointProtocol);

/** Address the legacy form gives static endpoints, which have no receiver. */
const STATIC_ADDRESS = 'static.dotcms.com';

/**
 * How long Get Token waits for the receiving server. The server asks it with no timeout of its
 * own, so without this a receiver that never answers leaves the request spinning forever.
 */
const GET_TOKEN_TIMEOUT_MS = 30_000;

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
    /** The Get Token request in flight, stopped when the Get Token form closes. */
    #tokenRequest: Subscription | null = null;

    constructor() {
        // A form closed with its dialog leaves no request behind.
        inject(DestroyRef).onDestroy(() => this.#tokenRequest?.unsubscribe());
    }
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

    /** The form's fields and its Get Token sub-form. */
    protected readonly $state = signalState<DotEndpointFormFields>({
        name: '',
        protocol: DotEndpointProtocol.HTTP,
        address: '',
        port: DEFAULT_PORTS[DotEndpointProtocol.HTTP],
        token: '',
        properties: '',
        enabled: true,
        missing: [],
        getTokenOpen: false,
        login: '',
        password: '',
        expirationDays: 365,
        requestingToken: false,
        getTokenError: null
    });

    protected readonly Field = DotEndpointField;

    /** The types offered: the static ones only with a Platform license. */
    protected readonly $protocols = computed<DotEndpointProtocol[]>(() =>
        this.$platform() ? ALL_PROTOCOLS : ALL_PROTOCOLS.filter(isDotCMSReceiver)
    );

    /** The types as options of the Type select, with their translated names. */
    protected readonly $typeOptions = computed(() =>
        this.$protocols().map((value) => ({
            label: this.#messages.get(`publishing-environments.type.${value}`),
            value
        }))
    );

    /** Whether the chosen type is a dotCMS receiver. */
    protected readonly $isDynamic = computed(() => isDotCMSReceiver(this.$state.protocol()));

    /** Get Token needs the receiver's address and port to ask it. */
    protected readonly $canOpenGetToken = computed(
        () => !!this.$state.address().trim() && !!this.$state.port().trim()
    );

    /** Get Token can ask once a login and a password are typed. */
    protected readonly $canAskForToken = computed(
        () => !!this.$state.login().trim() && !!this.$state.password()
    );

    ngOnInit(): void {
        const initial = this.$initial();
        if (initial) {
            patchState(this.$state, {
                name: initial.name,
                protocol: initial.protocol,
                address: initial.address,
                port: initial.port,
                enabled: initial.enabled,
                properties: initial.properties ?? ''
            });
        }
    }

    /**
     * Updates one field as it is typed.
     *
     * @param changes the field and its new value
     */
    protected patch(changes: Partial<DotEndpointFormFields>): void {
        patchState(this.$state, changes);
    }

    /**
     * The text of the field an `input` event came from.
     *
     * @param event the event
     * @returns the field's value
     */
    protected inputValue(event: Event): string {
        return (event.target as HTMLInputElement | HTMLTextAreaElement).value;
    }

    /**
     * Updates how long a requested token lasts: at least a day.
     *
     * @param days what was typed
     */
    protected setExpirationDays(days: number): void {
        patchState(this.$state, { expirationDays: days > 0 ? days : 1 });
    }

    /**
     * Switches the endpoint type: a dotCMS receiver gets its default port unless one was typed, a
     * static type gets its configuration template.
     *
     * @param protocol the new type
     */
    pickProtocol(protocol: DotEndpointProtocol): void {
        patchState(this.$state, { protocol, missing: [] });
        if (protocol === DotEndpointProtocol.HTTP || protocol === DotEndpointProtocol.HTTPS) {
            const port = this.$state.port();
            if (Object.values<string>(DEFAULT_PORTS).includes(port) || !port.trim()) {
                patchState(this.$state, { port: DEFAULT_PORTS[protocol] });
            }

            return;
        }
        // Back on the saved type, its saved configuration returns; the template would replace
        // the real credentials if saved unnoticed.
        const initial = this.$initial();
        patchState(this.$state, {
            properties:
                initial?.protocol === protocol
                    ? (initial.properties ?? '')
                    : PROPERTY_TEMPLATES[protocol]
        });
    }

    /** Checks the required fields and hands the values to the dialog. */
    save(): void {
        const missing = this.#missingFields();
        patchState(this.$state, { missing });
        if (missing.length > 0) {
            return;
        }

        const { name, protocol, address, port, enabled, token, properties } = this.$state();
        if (this.$isDynamic()) {
            this.$saved.emit({
                name: name.trim(),
                protocol,
                address: address.trim(),
                port: port.trim(),
                enabled,
                token: token.trim() || null,
                properties: null
            });

            return;
        }

        this.$saved.emit({
            name: name.trim(),
            protocol,
            address: STATIC_ADDRESS,
            port: DEFAULT_PORTS[DotEndpointProtocol.HTTP],
            enabled,
            token: null,
            properties: properties.trim()
        });
    }

    /** Opens the Get Token form. */
    openGetToken(): void {
        patchState(this.$state, { getTokenError: null, getTokenOpen: true });
    }

    /**
     * Closes the Get Token form, forgetting the password and stopping a request still running, so
     * a late answer fills nothing in a form the user has left.
     */
    closeGetToken(): void {
        this.#tokenRequest?.unsubscribe();
        this.#tokenRequest = null;
        patchState(this.$state, { password: '', getTokenOpen: false, requestingToken: false });
    }

    /**
     * Closes a layer open inside the form, so Escape or a click outside closes it before the form
     * (FR-026): the Get Token form, forgetting the password and giving focus back to Get Token.
     *
     * @returns `true` when a layer was closed, `false` when none was open
     */
    closeInnerLayer(): boolean {
        if (!this.$state.getTokenOpen()) {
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
     * it fills the token field. The password stays while the request runs, so a failure does not
     * mean typing it again, and is cleared once the request finishes, whatever the outcome
     * (FR-021). The template locks the fields the request already read until then. A receiver
     * that does not answer within {@link GET_TOKEN_TIMEOUT_MS} is given up on, with a message.
     */
    requestToken(): void {
        const { protocol, address, port, login, password, expirationDays } = this.$state();
        const request = {
            protocol:
                protocol === DotEndpointProtocol.HTTPS
                    ? DotEndpointProtocol.HTTPS
                    : DotEndpointProtocol.HTTP,
            host: address.trim(),
            port: port.trim(),
            login: login.trim(),
            password,
            expirationDays
        };
        patchState(this.$state, { getTokenError: null, requestingToken: true });

        this.#tokenRequest?.unsubscribe();
        this.#tokenRequest = this.#service
            .requestRemoteToken(request)
            .pipe(take(1), timeout(GET_TOKEN_TIMEOUT_MS))
            .subscribe({
                next: (token) =>
                    patchState(this.$state, {
                        requestingToken: false,
                        password: '',
                        token,
                        getTokenOpen: false
                    }),
                error: (error: unknown) =>
                    patchState(this.$state, {
                        requestingToken: false,
                        password: '',
                        getTokenError:
                            error instanceof TimeoutError
                                ? this.#messages.get('publishing-environments.get-token.no-answer')
                                : serverMessage(error)
                    })
            });
    }

    /** Whether an empty token field keeps a stored token: only a saved dotCMS receiver has one. */
    #keepsStoredToken(): boolean {
        return isDotCMSReceiver(this.$initial()?.protocol);
    }

    /** The required fields that are empty for the chosen type. */
    #missingFields(): DotEndpointField[] {
        const { name, address, port, token, properties } = this.$state();
        const missing: DotEndpointField[] = [];
        if (!name.trim()) {
            missing.push(DotEndpointField.NAME);
        }
        if (!this.$isDynamic()) {
            if (!properties.trim()) {
                missing.push(DotEndpointField.PROPERTIES);
            }

            return missing;
        }
        if (!address.trim()) {
            missing.push(DotEndpointField.ADDRESS);
        }
        if (!port.trim()) {
            missing.push(DotEndpointField.PORT);
        }
        // A new receiver needs a key (#38702); when editing, an empty field keeps the stored one,
        // unless the endpoint was static: its stored key is its configuration, not a token.
        if (!token.trim() && !this.#keepsStoredToken()) {
            missing.push(DotEndpointField.TOKEN);
        }

        return missing;
    }
}

import { Component, OnInit, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { ToggleSwitchModule } from 'primeng/toggleswitch';

import { DotEndpointProtocol, DotEndpointValues } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

/** The fields the endpoint form requires. */
type DotEndpointRequiredField = 'name' | 'address' | 'port';

/**
 * Adds or edits an endpoint of an environment: name, type, address and port, the authorization
 * token, and whether it is enabled. An empty token keeps the stored one when editing (FR-022).
 */
@Component({
    selector: 'dot-endpoint-form',
    imports: [
        FormsModule,
        ButtonModule,
        InputTextModule,
        SelectModule,
        ToggleSwitchModule,
        DotMessagePipe
    ],
    templateUrl: './dot-endpoint-form.component.html'
})
export class DotEndpointFormComponent implements OnInit {
    /** The endpoint being edited, or `null` to add one. */
    readonly $initial = input<DotEndpointValues | null>(null, { alias: 'initial' });
    /** Name of the environment the endpoint belongs to, for the subtitle. */
    readonly $environmentName = input<string>('', { alias: 'environmentName' });

    readonly $saved = output<DotEndpointValues>({ alias: 'saved' });
    readonly $cancelled = output<void>({ alias: 'cancelled' });

    protected readonly protocols: DotEndpointProtocol[] = ['http', 'https', 'awss3', 'static'];
    protected readonly requiredFields: DotEndpointRequiredField[] = ['name', 'address', 'port'];

    protected readonly $name = signal('');
    protected readonly $protocol = signal<DotEndpointProtocol>('http');
    protected readonly $address = signal('');
    protected readonly $port = signal('80');
    protected readonly $token = signal('');
    protected readonly $enabled = signal(true);
    /** Required fields left empty on the last attempt to save. */
    protected readonly $missing = signal<DotEndpointRequiredField[]>([]);

    ngOnInit(): void {
        const initial = this.$initial();
        if (initial) {
            this.$name.set(initial.name);
            this.$protocol.set(initial.protocol);
            this.$address.set(initial.address);
            this.$port.set(initial.port);
            this.$enabled.set(initial.enabled);
        } else {
            this.$port.set('');
        }
    }

    /**
     * The current value of a required field.
     *
     * @param field the field
     * @returns its value
     */
    protected valueOf(field: DotEndpointRequiredField): string {
        return { name: this.$name, address: this.$address, port: this.$port }[field]();
    }

    /** Checks the required fields and hands the values to the dialog. */
    save(): void {
        const missing = this.requiredFields.filter((field) => !this.valueOf(field).trim());
        this.$missing.set(missing);
        if (missing.length > 0) {
            return;
        }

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
    }
}

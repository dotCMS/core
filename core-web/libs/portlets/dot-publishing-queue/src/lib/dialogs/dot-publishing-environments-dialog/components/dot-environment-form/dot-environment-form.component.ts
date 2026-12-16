import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { AutoCompleteCompleteEvent, AutoCompleteModule } from 'primeng/autocomplete';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { RadioButtonModule } from 'primeng/radiobutton';

import { take } from 'rxjs/operators';

import { DotHttpErrorManagerService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotEnvironmentValues, DotPushMode, DotWhoCanSend } from '@dotcms/dotcms-models';
import { DotFieldRequiredDirective, DotMessagePipe } from '@dotcms/ui';

/**
 * Adds or edits an environment: a required name unique among the dialog's environments, the push
 * mode as two cards, and who can send to it, picked through a search of users and roles.
 */
@Component({
    selector: 'dot-environment-form',
    imports: [
        FormsModule,
        AutoCompleteModule,
        ButtonModule,
        InputTextModule,
        MessageModule,
        RadioButtonModule,
        DotFieldRequiredDirective,
        DotMessagePipe
    ],
    templateUrl: './dot-environment-form.component.html'
})
export class DotEnvironmentFormComponent implements OnInit {
    readonly #service = inject(DotPublishingEnvironmentsService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);

    /** The environment being edited, or `null` to add one. */
    readonly $initial = input<DotEnvironmentValues | null>(null, { alias: 'initial' });
    /** Names of the other environments in the dialog; the name must not repeat one. */
    readonly $otherNames = input<string[]>([], { alias: 'otherNames' });

    readonly $saved = output<DotEnvironmentValues>({ alias: 'saved' });
    readonly $cancelled = output<void>({ alias: 'cancelled' });

    protected readonly pushModes: DotPushMode[] = Object.values(DotPushMode);

    protected readonly $name = signal('');
    protected readonly $pushMode = signal<DotPushMode>(DotPushMode.PUSH_TO_ONE);
    protected readonly $whoCanSend = signal<DotWhoCanSend[]>([]);
    protected readonly $suggestions = signal<DotWhoCanSend[]>([]);
    /** Message key of the name error, or `null`. */
    protected readonly $error = signal<string | null>(null);

    ngOnInit(): void {
        const initial = this.$initial();
        if (initial) {
            this.$name.set(initial.name);
            this.$pushMode.set(initial.pushMode);
            this.$whoCanSend.set(initial.whoCanSend);
        }
    }

    /**
     * Updates the name as it is typed, clearing the error it had.
     *
     * @param event the `input` event of the name field
     */
    protected onNameInput(event: Event): void {
        this.$name.set((event.target as HTMLInputElement).value);
        this.$error.set(null);
    }

    /**
     * Offers the users and roles whose name contains what was typed.
     *
     * @param event what was typed
     */
    search(event: AutoCompleteCompleteEvent): void {
        this.#service
            .searchWhoCanSend(event.query)
            .pipe(take(1))
            .subscribe({
                next: (found) => this.$suggestions.set(found),
                // Offer nothing rather than the last search's results, and say why.
                error: (error: HttpErrorResponse) => {
                    this.$suggestions.set([]);
                    this.#httpErrorManager.handle(error);
                }
            });
    }

    /** Checks the name and hands the values to the dialog. */
    save(): void {
        const name = this.$name().trim();
        if (!name) {
            this.$error.set('publishing-environments.form.name.required');

            return;
        }

        if (this.$otherNames().some((other) => other.toLowerCase() === name.toLowerCase())) {
            this.$error.set('publishing-environments.form.name.duplicate');

            return;
        }

        this.$saved.emit({ name, pushMode: this.$pushMode(), whoCanSend: this.$whoCanSend() });
    }
}

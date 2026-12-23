import { patchState, signalState } from '@ngrx/signals';

import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { AutoCompleteCompleteEvent, AutoCompleteModule } from 'primeng/autocomplete';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { RadioButtonModule } from 'primeng/radiobutton';

import { take } from 'rxjs/operators';

import { DotHttpErrorManagerService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotEnvironmentValues, DotPushMode } from '@dotcms/dotcms-models';
import { DotFieldRequiredDirective, DotMessagePipe } from '@dotcms/ui';

import { DotEnvironmentFormFields } from '../../dot-publishing-environments.models';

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

    /** The form's fields and the state of its who-can-send search. */
    protected readonly $state = signalState<DotEnvironmentFormFields>({
        name: '',
        pushMode: DotPushMode.PUSH_TO_ONE,
        whoCanSend: [],
        suggestions: [],
        error: null
    });

    ngOnInit(): void {
        const initial = this.$initial();
        if (initial) {
            patchState(this.$state, {
                name: initial.name,
                pushMode: initial.pushMode,
                whoCanSend: initial.whoCanSend
            });
        }
    }

    /**
     * Whether a push mode is the one chosen, so its card shows as selected.
     *
     * @param mode the push mode of the card
     * @returns `true` when it is chosen
     */
    protected isChosen(mode: DotPushMode): boolean {
        return this.$state.pushMode() === mode;
    }

    /**
     * Border and background of a push mode card: highlighted when chosen.
     *
     * @param mode the push mode of the card
     * @returns the classes
     */
    protected modeCardClass(mode: DotPushMode): string {
        return this.isChosen(mode)
            ? 'border-primary-500 bg-primary-50'
            : 'border-gray-200 hover:bg-gray-50';
    }

    /**
     * Chooses a push mode.
     *
     * @param pushMode the push mode
     */
    protected setPushMode(pushMode: DotPushMode): void {
        patchState(this.$state, { pushMode });
    }

    /**
     * Sets who can send to the environment.
     *
     * @param whoCanSend the users and roles picked
     */
    protected setWhoCanSend(whoCanSend: DotEnvironmentFormFields['whoCanSend']): void {
        patchState(this.$state, { whoCanSend });
    }

    /**
     * Updates the name as it is typed, clearing the error it had.
     *
     * @param event the `input` event of the name field
     */
    protected onNameInput(event: Event): void {
        patchState(this.$state, { name: (event.target as HTMLInputElement).value, error: null });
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
                next: (suggestions) => patchState(this.$state, { suggestions }),
                // Offer nothing rather than the last search's results, and say why.
                error: (error: HttpErrorResponse) => {
                    patchState(this.$state, { suggestions: [] });
                    this.#httpErrorManager.handle(error);
                }
            });
    }

    /** Checks the name and hands the values to the dialog. */
    save(): void {
        const name = this.$state.name().trim();
        if (!name) {
            patchState(this.$state, { error: 'publishing-environments.form.name.required' });

            return;
        }

        if (this.$otherNames().some((other) => other.toLowerCase() === name.toLowerCase())) {
            patchState(this.$state, { error: 'publishing-environments.form.name.duplicate' });

            return;
        }

        this.$saved.emit({
            name,
            pushMode: this.$state.pushMode(),
            whoCanSend: this.$state.whoCanSend()
        });
    }
}

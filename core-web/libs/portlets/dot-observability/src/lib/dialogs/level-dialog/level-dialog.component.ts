import {
    afterNextRender,
    ChangeDetectionStrategy,
    Component,
    computed,
    DOCUMENT,
    effect,
    ElementRef,
    inject,
    Injector,
    input,
    model,
    output,
    signal,
    untracked,
    viewChild
} from '@angular/core';

import { ConfirmationService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';

import { DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';

import {
    OBSERVABILITY_LOGGER_LEVELS,
    OBSERVABILITY_ROOT_LOGGER,
    ObservabilityLoggerLevel
} from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';
import { loggerName } from '../../utils/logging-text';

/** The fixed duration choices, as in the profile dialog; four hours is the cap, so it is not offered. */
const DURATION_CHOICES = [30, 60, 120] as const;

type DurationChoice = (typeof DURATION_CHOICES)[number] | 'custom';

const MAX_MINUTES = 240;

/** Levels more detailed than INFO; only these take a duration (FR-030). */
const TIMED_LEVELS: readonly string[] = ['DEBUG', 'TRACE', 'ALL'];

/** Levels that write so much that setting them asks for confirmation (FR-030). */
const HIGH_VOLUME_LEVELS: readonly string[] = ['TRACE', 'ALL'];

/**
 * Sets the level of one logger, package or class. A level more detailed than INFO asks for a
 * duration as a profile does; INFO or less detailed asks none and says it lasts until restart.
 * The root logger, TRACE and ALL note the log volume and ask for confirmation in the product's
 * confirm dialog. The dialog closes once the change is made, so the notice above the logger table
 * shows the result and Undo.
 */
@Component({
    selector: 'dot-observability-level-dialog',
    imports: [MessageModule, ButtonModule, DialogModule, InputTextModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './level-dialog.component.html'
})
export class DotObservabilityLevelDialogComponent {
    readonly visible = model(false);
    /** The logger, package or class name; `ROOT` for the root logger. */
    readonly name = input('');
    /** The logger's level now, if it is known. */
    readonly currentLevel = input<string | null>(null);
    /** Emits the logger's name on closing when the control that opened the dialog has gone. */
    readonly openerGone = output<string>();

    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #confirmation = inject(ConfirmationService);
    readonly #document = inject(DOCUMENT);
    readonly #injector = inject(Injector);
    private readonly body = viewChild<ElementRef<HTMLElement>>('body');

    protected readonly levels = OBSERVABILITY_LOGGER_LEVELS;
    /** A logger name has nowhere to break, so a long one must wrap or it pushes the close button out. */
    protected readonly dialogPt = { title: { class: 'min-w-0 wrap-anywhere' } };
    protected readonly durationChoices = DURATION_CHOICES;
    protected readonly level = signal<ObservabilityLoggerLevel>('DEBUG');
    protected readonly duration = signal<DurationChoice>(30);
    protected readonly customMinutes = signal('');
    /** True once the custom minutes field has been typed in or left, so it is not called invalid before. */
    protected readonly customTouched = signal(false);

    #opener: HTMLElement | null = null;
    /** True from a submit until its answer arrives, so only this dialog's change closes it. */
    #submitted = false;

    constructor() {
        effect(() => {
            if (this.visible()) {
                untracked(() => this.#onOpen());
            } else {
                untracked(() => this.#restoreFocus());
            }
        });

        effect(() => {
            const change = this.store.loggingLastChange();
            if (change && this.#submitted) {
                this.#submitted = false;
                untracked(() => this.visible.set(false));
            }
        });
    }

    protected readonly displayName = computed(() => loggerName(this.#messages, this.name()));

    protected readonly header = computed(() =>
        this.#messages.get('observability.logging.level-dialog.header', this.displayName())
    );

    protected readonly timed = computed(() => TIMED_LEVELS.includes(this.level()));

    protected readonly needsConfirmation = computed(
        () => this.name() === OBSERVABILITY_ROOT_LOGGER || HIGH_VOLUME_LEVELS.includes(this.level())
    );

    /** The chosen minutes, or null when a custom value is not a whole number from 1 to 240. */
    protected readonly minutes = computed(() => {
        const duration = this.duration();
        if (duration !== 'custom') {
            return duration;
        }

        const text = this.customMinutes().trim();
        const value = Number(text);

        return /^\d+$/.test(text) && value >= 1 && value <= MAX_MINUTES ? value : null;
    });

    protected readonly showMinutesError = computed(
        () => this.customTouched() && this.minutes() === null
    );

    protected readonly submitLabel = computed(() => {
        const level = this.level();
        if (!this.timed()) {
            return this.#messages.get(
                'observability.logging.level-dialog.set.until-restart',
                level
            );
        }

        const minutes = this.minutes();
        if (minutes === null) {
            return this.#messages.get('observability.logging.level-dialog.set.level', level);
        }

        if (minutes === 1) {
            return this.#messages.get('observability.logging.level-dialog.set.minute', level);
        }

        if (minutes === 60) {
            return this.#messages.get('observability.logging.level-dialog.set.hour', level);
        }

        return minutes > 60 && minutes % 60 === 0
            ? this.#messages.get(
                  'observability.logging.level-dialog.set.hours',
                  level,
                  `${minutes / 60}`
              )
            : this.#messages.get(
                  'observability.logging.level-dialog.set.minutes',
                  level,
                  `${minutes}`
              );
    });

    protected readonly canSubmit = computed(
        () => !this.store.loggingSaving() && (!this.timed() || this.minutes() !== null)
    );

    protected submit(): void {
        if (!this.canSubmit()) {
            return;
        }

        if (!this.needsConfirmation()) {
            this.#send();

            return;
        }

        this.#confirmation.confirm({
            header: this.#messages.get('observability.logging.confirm.level.header'),
            message: this.#messages.get(
                'observability.logging.confirm.level.message',
                this.displayName(),
                this.level(),
                this.#messages.get('observability.logging.level-dialog.volume-note')
            ),
            acceptLabel: this.#messages.get('observability.logging.confirm.level.accept'),
            rejectLabel: this.#messages.get('observability.logging.confirm.cancel'),
            rejectButtonStyleClass: 'p-button-outlined',
            accept: () => this.#send()
        });
    }

    protected close(): void {
        this.visible.set(false);
    }

    #send(): void {
        this.#submitted = true;
        this.store.setLevel({
            name: this.name(),
            level: this.level(),
            durationMinutes: this.timed() ? this.minutes() : null
        });
    }

    #onOpen(): void {
        const active = this.#document.activeElement;
        this.#opener =
            active instanceof HTMLElement && active !== this.#document.body ? active : null;
        this.#submitted = false;
        this.level.set('DEBUG');
        this.duration.set(30);
        this.customMinutes.set('');
        this.customTouched.set(false);
        this.store.clearLoggingResult();

        // PrimeNG focuses the dialog once its opening motion ends; focusing the first control as
        // soon as it renders keeps focus inside even when that motion is skipped.
        afterNextRender(
            () => this.body()?.nativeElement.querySelector<HTMLElement>('input, button')?.focus(),
            { injector: this.#injector }
        );
    }

    #restoreFocus(): void {
        const opener = this.#opener;
        this.#opener = null;
        // After the dialog has gone, so its own focus handling cannot take it back.
        if (opener) {
            const name = this.name();
            setTimeout(() => {
                if (opener.isConnected) {
                    opener.focus();
                } else {
                    this.openerGone.emit(name);
                }
            });
        }
    }
}

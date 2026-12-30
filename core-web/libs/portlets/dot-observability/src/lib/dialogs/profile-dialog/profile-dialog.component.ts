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
    signal,
    untracked,
    viewChild
} from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { ObservabilityLoggingChange } from '../../models/observability.models';
import { ObservabilityStore } from '../../store/observability.store';
import { changeLabel } from '../../utils/logging-text';
import { userLocale } from '../../utils/user-locale';

/** The fixed choices; four hours is the cap, so it is never offered. */
const DURATION_CHOICES = [30, 60, 120] as const;

type DurationChoice = (typeof DURATION_CHOICES)[number] | 'custom';

const MAX_MINUTES = 240;

const TIME_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'short' };

/**
 * Turns a log profile on, or extends an active change, in one dialog: profiles as radio cards
 * with their logger names and the high-volume warning, durations whose primary button names the
 * choice, the node confirmations after, and refusals as translated text. Extending shows the new
 * end time and refuses one past the four-hour cap before asking the server.
 */
@Component({
    selector: 'dot-observability-profile-dialog',
    imports: [MessageModule, ButtonModule, DialogModule, InputTextModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './profile-dialog.component.html'
})
export class DotObservabilityProfileDialogComponent {
    readonly visible = model(false);
    /** The profile to start with selected, if the opener chose one. */
    readonly profileId = input<string | null>(null);
    /** The active change to extend; the dialog is in extend mode when set. */
    readonly change = input<ObservabilityLoggingChange | null>(null);

    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #login = inject(LoginService);
    readonly #document = inject(DOCUMENT);
    readonly #injector = inject(Injector);
    private readonly body = viewChild<ElementRef<HTMLElement>>('body');

    /** A logger name has nowhere to break, so a long one must wrap or it pushes the close button out. */
    protected readonly dialogPt = { title: { class: 'min-w-0 wrap-anywhere' } };
    protected readonly durationChoices = DURATION_CHOICES;
    protected readonly selectedProfileId = signal<string | null>(null);
    protected readonly duration = signal<DurationChoice>(30);
    protected readonly customMinutes = signal('');
    /** True once the custom minutes field has been typed in or left, so it is not called invalid before. */
    protected readonly customTouched = signal(false);
    /** The change being extended: the one passed in, or the one that refused a turn-on. */
    protected readonly extending = signal<ObservabilityLoggingChange | null>(null);

    #opener: HTMLElement | null = null;

    constructor() {
        effect(() => {
            if (this.visible()) {
                untracked(() => this.#onOpen());
            } else {
                untracked(() => this.#restoreFocus());
            }
        });
    }

    protected readonly profilesFailed = computed(
        () => this.store.loggingProfilesStatus() === ComponentStatus.ERROR
    );

    protected readonly selectedProfile = computed(() =>
        this.store.loggingProfiles().find((profile) => profile.id === this.selectedProfileId())
    );

    protected readonly header = computed(() => {
        const extending = this.extending();

        return extending
            ? this.#messages.get(
                  'observability.logging.dialog.extend.header',
                  changeLabel(this.#messages, extending)
              )
            : this.#messages.get('observability.logging.dialog.header');
    });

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

    protected readonly newEndsAt = computed(() => {
        const extending = this.extending();
        const minutes = this.minutes();
        if (!extending || minutes === null) {
            return null;
        }

        const from = extending.endsAt ? Date.parse(extending.endsAt) : Date.now();

        return new Date(from + minutes * 60_000).toISOString();
    });

    protected readonly beyondCap = computed(() => {
        const cap = this.extending()?.latestAllowedEndsAt;
        const ends = this.newEndsAt();

        return !!cap && !!ends && Date.parse(ends) > Date.parse(cap);
    });

    protected readonly submitLabel = computed(() => {
        const minutes = this.minutes();
        const action = this.extending() ? 'extend' : 'turn-on';
        const prefix = `observability.logging.dialog.${action}`;

        if (minutes === null) {
            return this.#messages.get(
                `observability.logging.profiles.${this.extending() ? 'extend' : 'turn-on'}`
            );
        }

        if (minutes === 1) {
            return this.#messages.get(`${prefix}.minute`);
        }

        if (minutes === 60) {
            return this.#messages.get(`${prefix}.hour`);
        }

        return minutes > 60 && minutes % 60 === 0
            ? this.#messages.get(`${prefix}.hours`, `${minutes / 60}`)
            : this.#messages.get(`${prefix}.minutes`, `${minutes}`);
    });

    /** The change can be sent when it is complete, nothing is being saved, and it has not already succeeded. */
    protected readonly canSubmit = computed(
        () =>
            this.minutes() !== null &&
            !this.store.loggingSaving() &&
            !this.store.loggingLastChange() &&
            (this.extending() ? !this.beyondCap() : !!this.selectedProfileId())
    );

    /**
     * The value a refusal's text names: the latest allowed end time for a refusal past the cap, the change being
     * extended for a change that no longer exists, otherwise the profile the dialog is for.
     */
    protected readonly errorArgs = computed(() => {
        if (this.store.loggingErrorKey() === 'observability.error.END_TIME_BEYOND_MAXIMUM') {
            const cap = this.extending()?.latestAllowedEndsAt;

            return [cap ? this.formatTime(cap) : ''];
        }
        if (this.store.loggingErrorKey() === 'observability.error.CHANGE_NOT_FOUND') {
            return [this.extending()?.changeId ?? ''];
        }

        return [this.selectedProfileId() ?? this.extending()?.profileId ?? ''];
    });

    /**
     * What the last write's confirmations say, with the nodes that did not confirm and those that restarted since the change; a recheck is offered
     * whenever the confirmation is not complete, including when no node was asked.
     */
    protected readonly result = computed(() => {
        const confirmation = this.store.loggingLastChange()?.confirmation;
        if (!confirmation) {
            return null;
        }

        const unconfirmed = confirmation.nodes
            .filter((node) => node.state === 'NOT_CONFIRMED' || node.state === 'FAILED')
            .map((node) => node.name);
        const restarted = confirmation.nodes
            .filter((node) => node.state === 'RESTARTED')
            .map((node) => node.name);

        let text: string;
        if (confirmation.requested === 0) {
            text = this.#messages.get('observability.logging.result.none');
        } else if (confirmation.confirmed < confirmation.requested) {
            text = this.#messages.get(
                'observability.logging.result.partial',
                `${confirmation.confirmed}`,
                `${confirmation.requested}`
            );
        } else if (confirmation.requested === 1) {
            text = this.#messages.get('observability.logging.result.single');
        } else {
            text = this.#messages.get(
                'observability.logging.result.all',
                `${confirmation.requested}`
            );
        }

        return {
            text,
            unconfirmed: unconfirmed.join(', '),
            restarted: restarted.join(', '),
            changeId: confirmation.changeId,
            canRecheck: !confirmation.complete
        };
    });

    protected readonly conflictBy = computed(() => {
        const createdBy = this.store.loggingConflict()?.createdBy;

        return createdBy ? (createdBy.name ?? createdBy.userId) : '';
    });

    /** A message split around its `{0}`, so the time can sit in a `<time>` element. */
    protected around(key: string): [string, string] {
        const [before, after = ''] = this.#messages.get(key).split('{0}');

        return [before, after];
    }

    protected formatTime(value: string): string {
        return new Intl.DateTimeFormat(
            userLocale(this.#login.currentUserLanguageId),
            TIME_FORMAT
        ).format(new Date(value));
    }

    protected selectProfile(profileId: string): void {
        this.selectedProfileId.set(profileId);
        // What the last attempt answered, such as "already on", is about the profile chosen before.
        this.store.clearLoggingResult();
    }

    protected extendInstead(): void {
        this.extending.set(this.store.loggingConflict());
        this.store.clearLoggingResult();
    }

    protected submit(): void {
        const minutes = this.minutes();
        if (!this.canSubmit() || minutes === null) {
            return;
        }

        const extending = this.extending();
        const profileId = this.selectedProfileId();
        if (extending) {
            this.store.extendChange({ changeId: extending.changeId, extendByMinutes: minutes });
        } else if (profileId) {
            this.store.turnOnProfile({ profileId, durationMinutes: minutes });
        }
    }

    protected close(): void {
        this.visible.set(false);
    }

    #onOpen(): void {
        const active = this.#document.activeElement;
        this.#opener =
            active instanceof HTMLElement && active !== this.#document.body ? active : null;
        this.selectedProfileId.set(this.change()?.profileId ?? this.profileId());
        this.duration.set(30);
        this.customMinutes.set('');
        this.customTouched.set(false);
        this.extending.set(this.change());
        this.store.clearLoggingResult();
        if (!this.change()) {
            this.store.loadProfiles();
        }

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
            setTimeout(() => opener.focus());
        }
    }
}

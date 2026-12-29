import { DOCUMENT } from '@angular/common';
import {
    ChangeDetectionStrategy,
    Component,
    effect,
    inject,
    signal,
    untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';

import { ConfirmationService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';
import { TabsModule } from 'primeng/tabs';

import { filter } from 'rxjs/operators';

import { DotMessageService } from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityLoggingBannerComponent } from '../components/logging-banner/logging-banner.component';
import {
    OBSERVABILITY_SECTIONS,
    ObservabilityLoggingChange,
    ObservabilitySectionId
} from '../models/observability.models';
import { ObservabilityStore } from '../store/observability.store';
import { changeLabel, injectTickingNow } from '../utils/logging-text';

const PORTLET_ID = 'observability-beta';

const FIVE_MINUTES_MS = 5 * 60_000;

/**
 * Shell of the Observability (Beta) portlet: the access gate, the notice slot above the
 * sections, the routed section tabs, the outlet, the confirm dialog every section and the notice
 * use, and a polite live region. It provides the store, so the store outlives section switches
 * and each area is loaded once, not once per section.
 *
 * The live region says only what FR-043 allows for logging: a profile turned on or off by this
 * user, and five minutes left on a change, once. The countdown itself is never announced.
 *
 * Tabs are routed so each section has its own address; `[value]` is bound only so PrimeNG
 * reports `aria-selected` and `aria-controls` correctly, the latter pointing at the one panel
 * that holds the outlet.
 */
@Component({
    selector: 'dot-observability-shell',
    imports: [
        RouterOutlet,
        RouterLink,
        TabsModule,
        MessageModule,
        SkeletonModule,
        ConfirmDialogModule,
        DotMessagePipe,
        DotObservabilityLoggingBannerComponent
    ],
    providers: [ObservabilityStore, ConfirmationService],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './dot-observability-shell.component.html',
    host: { class: 'flex h-full min-h-0 flex-col' }
})
export class DotObservabilityShellComponent {
    readonly #router = inject(Router);
    protected readonly store = inject(ObservabilityStore);
    protected readonly sections = OBSERVABILITY_SECTIONS;
    /** The last logging announcement for the live region. */
    protected readonly loggingSaid = signal('');

    readonly #messages = inject(DotMessageService);
    readonly #now = injectTickingNow();

    /**
     * PrimeNG's confirm dialog does not pass its `closeAriaLabel` input on to the dialog it wraps,
     * so the icon-only close button would have no name. The passthrough reaches that button.
     */
    protected readonly confirmDialogPt = {
        pcCloseButton: { root: { 'aria-label': this.#messages.get('close') } }
    };
    readonly #document = inject(DOCUMENT);
    /** The control that was focused when the confirm dialog opened, which asked for it. */
    #confirmOpener: HTMLElement | null = null;
    /** Changes seen with more than five minutes left, so crossing five minutes is said once. */
    readonly #watching = new Set<string>();

    constructor() {
        // PrimeNG's confirm dialog does not hand focus back when it closes, so whatever opened it
        // (the notice's Turn off button, a section's action) is remembered here and refocused.
        inject(ConfirmationService)
            .requireConfirmation$.pipe(takeUntilDestroyed())
            .subscribe((confirmation) => {
                // close() emits null, and a second confirm() comes from inside the open dialog:
                // neither names the control that opened it.
                if (!confirmation || this.#confirmOpener) {
                    return;
                }

                const active = this.#document.activeElement;
                this.#confirmOpener = active instanceof HTMLElement ? active : null;
            });

        inject(GlobalStore).setBreadcrumbs([
            {
                id: PORTLET_ID,
                label: this.#messages.get(
                    'com.dotcms.repackage.javax.portlet.title.observability-beta'
                ),
                url: `/dotAdmin/#/${PORTLET_ID}`,
                target: '_self'
            }
        ]);

        this.#router.events
            .pipe(
                filter((event) => event instanceof NavigationEnd),
                takeUntilDestroyed()
            )
            .subscribe(() => this.store.setActiveSection(this.#sectionFromUrl()));
        this.store.setActiveSection(this.#sectionFromUrl());

        effect(() => {
            const announcement = this.store.loggingAnnouncement();
            if (announcement) {
                untracked(() =>
                    this.loggingSaid.set(
                        this.#messages.get(
                            announcement.key,
                            changeLabel(this.#messages, announcement.change)
                        )
                    )
                );
            }
        });

        effect(() => {
            const serverNow = this.#now() + this.store.loggingClockOffsetMs();
            const active = this.store.loggingActive();
            untracked(() => this.#announceFiveMinutes(active, serverNow));
        });
    }

    /** Accept, Cancel, the close button and Escape all end here, once the dialog has gone. */
    protected restoreConfirmFocus(): void {
        const opener = this.#confirmOpener;
        this.#confirmOpener = null;
        if (opener) {
            setTimeout(() => opener.isConnected && opener.focus());
        }
    }

    #announceFiveMinutes(active: ObservabilityLoggingChange[], serverNow: number): void {
        const ids = new Set(active.map((change) => change.changeId));
        for (const id of [...this.#watching]) {
            if (!ids.has(id)) {
                this.#watching.delete(id);
            }
        }

        for (const change of active) {
            if (!change.endsAt) {
                continue;
            }

            const left = Date.parse(change.endsAt) - serverNow;
            if (left > FIVE_MINUTES_MS) {
                this.#watching.add(change.changeId);
            } else if (left > 0 && this.#watching.delete(change.changeId)) {
                this.loggingSaid.set(
                    this.#messages.get(
                        'observability.logging.announce.five-minutes',
                        changeLabel(this.#messages, change)
                    )
                );
            }
        }
    }

    #sectionFromUrl(): ObservabilitySectionId {
        const segment = this.#router.url.split(/[/?#]/)[2];

        return this.sections.find((section) => section.id === segment)?.id ?? 'overview';
    }
}

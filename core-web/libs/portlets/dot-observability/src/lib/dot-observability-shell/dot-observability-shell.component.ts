import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';

import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';
import { TabsModule } from 'primeng/tabs';

import { filter } from 'rxjs/operators';

import { DotMessageService } from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';
import { DotMessagePipe } from '@dotcms/ui';

import { OBSERVABILITY_SECTIONS, ObservabilitySectionId } from '../models/observability.models';
import { ObservabilityStore } from '../store/observability.store';

const PORTLET_ID = 'observability-beta';

/**
 * Shell of the Observability (Beta) portlet: the access gate, the routed section tabs, the
 * outlet and a polite live region. It provides the store, so the store outlives section
 * switches and each area is loaded once, not once per section.
 *
 * Tabs are routed so each section has its own address; `[value]` is bound only so PrimeNG
 * reports `aria-selected` and `aria-controls` correctly, the latter pointing at the one panel
 * that holds the outlet.
 */
@Component({
    selector: 'dot-observability-shell',
    imports: [RouterOutlet, RouterLink, TabsModule, MessageModule, SkeletonModule, DotMessagePipe],
    providers: [ObservabilityStore],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './dot-observability-shell.component.html',
    host: { class: 'flex h-full min-h-0 flex-col' }
})
export class DotObservabilityShellComponent {
    readonly #router = inject(Router);
    protected readonly store = inject(ObservabilityStore);
    protected readonly sections = OBSERVABILITY_SECTIONS;

    constructor() {
        inject(GlobalStore).setBreadcrumbs([
            {
                id: PORTLET_ID,
                label: inject(DotMessageService).get(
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
    }

    #sectionFromUrl(): ObservabilitySectionId {
        const segment = this.#router.url.split(/[/?#]/)[2];

        return this.sections.find((section) => section.id === segment)?.id ?? 'overview';
    }
}

import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';
import { TagModule } from 'primeng/tag';

import { DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotObservabilityProfileDialogComponent } from '../../../dialogs/profile-dialog/profile-dialog.component';
import { ObservabilityLoggingChange } from '../../../models/observability.models';
import { ObservabilityStore } from '../../../store/observability.store';
import { injectTickingNow, remainingText } from '../../../utils/logging-text';
import { logViewerLink } from '../../log-viewer/log-viewer-query-params';

/**
 * The log profiles with their logger count, expected volume and whether each is on, and a
 * turn-on or extend action that opens the profile dialog, and for a profile that is on a link to
 * the Log viewer on its names since it was turned on. Whether a profile is on comes from the
 * active changes, which every refresh reads, so it stays current without reading the list again.
 */
@Component({
    selector: 'dot-observability-profile-list',
    imports: [
        TagModule,
        MessageModule,
        ButtonModule,
        SkeletonModule,
        DotMessagePipe,
        RouterLink,
        DotObservabilityProfileDialogComponent
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './profile-list.component.html'
})
export class DotObservabilityProfileListComponent {
    protected readonly store = inject(ObservabilityStore);
    readonly #messages = inject(DotMessageService);
    readonly #now = injectTickingNow();

    protected readonly dialogOpen = signal(false);
    protected readonly dialogProfileId = signal<string | null>(null);
    protected readonly dialogChange = signal<ObservabilityLoggingChange | null>(null);

    constructor() {
        this.store.loadProfiles();
    }

    protected readonly isLoading = computed(() => {
        const status = this.store.loggingProfilesStatus();

        return status === ComponentStatus.LOADING || status === ComponentStatus.INIT;
    });

    protected readonly isError = computed(
        () => this.store.loggingProfilesStatus() === ComponentStatus.ERROR
    );

    protected readonly rows = computed(() => {
        const serverNow = this.#now() + this.store.loggingClockOffsetMs();
        const active = this.store.loggingActive();

        return this.store.loggingProfiles().map((profile) => {
            const change =
                active.find((item) => item.type === 'PROFILE' && item.profileId === profile.id) ??
                null;

            return {
                profile,
                change,
                remaining: change ? remainingText(this.#messages, change.endsAt, serverNow) : '',
                link: change ? logViewerLink({ names: change.names, from: change.createdAt }) : null
            };
        });
    });

    protected turnOn(profileId: string): void {
        this.dialogProfileId.set(profileId);
        this.dialogChange.set(null);
        this.dialogOpen.set(true);
    }

    protected extend(change: ObservabilityLoggingChange): void {
        this.dialogProfileId.set(null);
        this.dialogChange.set(change);
        this.dialogOpen.set(true);
    }
}

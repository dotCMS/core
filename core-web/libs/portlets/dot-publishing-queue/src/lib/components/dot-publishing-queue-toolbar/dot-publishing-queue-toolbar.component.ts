import { Subject } from 'rxjs';

import { Component, DestroyRef, computed, inject, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { IconFieldModule } from 'primeng/iconfield';
import { InputIconModule } from 'primeng/inputicon';
import { InputTextModule } from 'primeng/inputtext';
import { ToolbarModule } from 'primeng/toolbar';

import { debounceTime, distinctUntilChanged } from 'rxjs/operators';

import { PublishAuditStatus } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotPublishingQueueStore } from '../../store/dot-publishing-queue.store';
import { DotPublishingQueueStatusFilterComponent } from '../dot-publishing-queue-status-filter/dot-publishing-queue-status-filter.component';

@Component({
    selector: 'dot-publishing-queue-toolbar',
    imports: [
        FormsModule,
        ButtonModule,
        IconFieldModule,
        InputIconModule,
        InputTextModule,
        ToolbarModule,
        DotMessagePipe,
        DotPublishingQueueStatusFilterComponent
    ],
    templateUrl: './dot-publishing-queue-toolbar.component.html'
})
export class DotPublishingQueueToolbarComponent {
    protected readonly store = inject(DotPublishingQueueStore);
    readonly $uploadClick = output<void>({ alias: 'uploadClick' });
    readonly $deleteClick = output<void>({ alias: 'deleteClick' });
    /** Asks the shell to open the Publishing Environments dialog. */
    readonly $environmentsClick = output<void>({ alias: 'environmentsClick' });

    readonly #destroyRef = inject(DestroyRef);
    #searchSubject = new Subject<string>();

    /** Bulk actions appear only when the user has explicitly checked one or more rows. */
    protected readonly $hasBulkActions = computed(() => this.store.bundlesSelectedIds().length > 0);

    constructor() {
        this.#searchSubject
            .pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed(this.#destroyRef))
            .subscribe((value) => this.store.setSearch(value));
    }

    onSearch(value: string): void {
        this.#searchSubject.next(value);
    }

    /**
     * Retries the selected bundles that have been sent. A selected New row was never sent, and a
     * Scheduled bundle has not been sent yet, so there is nothing to retry and both are left out;
     * with only those selected nothing is sent.
     */
    onBulkRetry(): void {
        const notSent = new Set([
            ...this.store.newBundles().map((row) => row.bundleId),
            ...this.store
                .bundlesRows()
                .filter((row) => row.status === PublishAuditStatus.SCHEDULED)
                .map((row) => row.bundleId)
        ]);
        const bundleIds = this.store.bundlesSelectedIds().filter((id) => !notSent.has(id));

        if (bundleIds.length > 0) {
            this.store.retryBundles({ bundleIds });
        }
    }
}

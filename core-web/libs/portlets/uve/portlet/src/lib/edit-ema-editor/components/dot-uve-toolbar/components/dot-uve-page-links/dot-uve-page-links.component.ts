import { ClipboardModule } from '@angular/cdk/clipboard';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { PopoverModule } from 'primeng/popover';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';
import { DotMessagePipe } from '@dotcms/ui';
import { WINDOW } from '@dotcms/utils';

import { PageURL } from './types';

import { UVEStore } from '../../../../../store/dot-uve.store';
import { createFullURL } from '../../../../../utils';

/** A button that lists the addresses of the page, each to open or to copy. */
@Component({
    selector: 'dot-uve-page-links',
    imports: [ClipboardModule, ButtonModule, PopoverModule, TooltipModule, DotMessagePipe],
    templateUrl: './dot-uve-page-links.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotUvePageLinksComponent {
    readonly #store = inject(UVEStore);
    readonly #globalStore = inject(GlobalStore);
    readonly #window = inject(WINDOW);
    readonly #messageService = inject(MessageService);
    readonly #dotMessageService = inject(DotMessageService);

    protected readonly $pageURLS = computed<PageURL[]>(() => {
        const params = this.#store.pageParams();

        // With no page loaded there is no page URL to list.
        if (!params) {
            return [];
        }

        const siteId = this.#store.pageAsset()?.site?.identifier;
        const host = params.clientHost || this.#window.location.origin;
        const path = params.url?.replace(/\/index(\.html)?$/, '') || '/';

        const currentSiteHostname = this.#globalStore.siteDetails()?.hostname;

        const urls: PageURL[] = [
            {
                label: 'uve.toolbar.page.live.url',
                value: new URL(path, host).toString()
            },
            {
                label: 'uve.toolbar.page.current.view.url',
                value: createFullURL(params, siteId)
            }
        ];

        if (currentSiteHostname) {
            urls.push({
                label: 'uve.toolbar.page.current.site.url',
                value: new URL(path, `https://${currentSiteHostname}`).toString()
            });
        }

        return urls;
    });

    protected triggerCopyToast(): void {
        this.#messageService.add({
            severity: 'success',
            summary: this.#dotMessageService.get('Copied'),
            life: 3000
        });
    }
}

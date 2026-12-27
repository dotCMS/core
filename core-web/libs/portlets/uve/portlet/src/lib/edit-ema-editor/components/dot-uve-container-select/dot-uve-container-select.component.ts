import { of, Subject, timer } from 'rxjs';

import {
    afterRenderEffect,
    Component,
    computed,
    ElementRef,
    inject,
    input,
    output,
    signal,
    viewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { ListboxChangeEvent, ListboxModule } from 'primeng/listbox';
import { PopoverModule } from 'primeng/popover';

import { catchError, switchMap } from 'rxjs/operators';

import { DotContainersService, DotMessageService } from '@dotcms/data-access';
import { CONTAINER_SOURCE, DotContainer } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';

/** The most containers one search gets. The user finds the others by name. */
const MAX_CONTAINERS = 100;

/** Milliseconds without typing before the server is searched. */
const SEARCH_DELAY = 300;

/** What the server calls the site of the containers that every site has. */
const SYSTEM_HOST = 'SYSTEM_HOST';

/** The containers of one site, as a group of the list. */
interface ContainerSite {
    name: string;
    containers: DotContainer[];
}

/**
 * A button that opens the containers the user can add, by site and with a search, and tells which
 * one they choose. The site of the page comes first.
 */
@Component({
    selector: 'dot-uve-container-select',
    imports: [ButtonModule, DotMessagePipe, FormsModule, ListboxModule, PopoverModule],
    templateUrl: './dot-uve-container-select.component.html',
    host: { class: 'block' }
})
export class DotUveContainerSelectComponent {
    readonly #containersService = inject(DotContainersService);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #store = inject(UVEStore) as UVEStoreInstance;

    /** Whether the button is over the page, where it needs an outline to stand out. */
    readonly $isOnPage = input(false, { alias: 'onPage' });

    /** Whether the button has no room for its text. */
    readonly $isIconOnly = input(false, { alias: 'iconOnly' });

    /** The chosen container as a layout names it: a file container by its path. */
    readonly containerChosen = output<string>();

    /** The list, while the picker is open. */
    readonly $list = viewChild('list', { read: ElementRef<HTMLElement> });

    readonly #searches = new Subject<string>();

    /** Every container found since the page was loaded; `null` until the first ones are here. */
    readonly #$found = signal<DotContainer[] | null>(null);

    protected readonly $sites = computed<ContainerSite[] | null>(() => {
        const found = this.#$found();

        if (!found) {
            return null;
        }

        const current = this.#store.pageAsset()?.site?.hostname;
        const names = [...new Set(found.map(({ hostName }) => hostName ?? ''))].sort(
            (a, b) => Number(b === current) - Number(a === current) || a.localeCompare(b)
        );

        return names.map((name) => ({
            name:
                !name || name === SYSTEM_HOST
                    ? this.#dotMessageService.get('uve.layout.container.system.host')
                    : name,
            containers: found
                .filter(({ hostName }) => (hostName ?? '') === name)
                .sort((a, b) => (a.title ?? '').localeCompare(b.title ?? ''))
        }));
    });

    constructor() {
        // The popover only gives the focus to what is there when it opens, and the list loads later
        afterRenderEffect(() =>
            this.$list()?.nativeElement.querySelector('input')?.focus({ preventScroll: true })
        );

        this.#searches
            .pipe(
                switchMap((text) =>
                    (text ? timer(SEARCH_DELAY) : of(0)).pipe(
                        switchMap(() =>
                            this.#containersService.getFiltered(
                                encodeURIComponent(text),
                                MAX_CONTAINERS,
                                true
                            )
                        ),
                        catchError((error) => {
                            console.error(error);

                            return of([]);
                        })
                    )
                ),
                takeUntilDestroyed()
            )
            .subscribe((containers) => this.#keep(containers));
    }

    /** Looks for containers on the server, as the list may not have all of them. */
    protected search(text: string): void {
        this.#searches.next(text.trim());
    }

    protected choose({ value }: ListboxChangeEvent): void {
        const { source, path, identifier } = value as DotContainer;
        const chosen = source === CONTAINER_SOURCE.FILE && path ? path : identifier;

        if (chosen) {
            this.containerChosen.emit(chosen);
        }
    }

    /**
     * Adds what a search found to the list, which filters by itself. The server only searches by
     * title, so replacing the list would lose the containers found by their site.
     */
    #keep(containers: DotContainer[]): void {
        this.#$found.update((found) => [
            ...new Map(
                [...(found ?? []), ...containers].map((container) => [
                    container.identifier,
                    container
                ])
            ).values()
        ]);
    }
}

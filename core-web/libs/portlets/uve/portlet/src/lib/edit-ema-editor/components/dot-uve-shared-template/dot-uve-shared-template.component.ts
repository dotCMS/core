import { of, Subject, timer } from 'rxjs';

import {
    afterRenderEffect,
    Component,
    computed,
    effect,
    ElementRef,
    inject,
    signal,
    untracked,
    viewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { ListboxModule } from 'primeng/listbox';
import { MessageModule } from 'primeng/message';
import { ToastModule } from 'primeng/toast';

import { catchError, switchMap } from 'rxjs/operators';

import { DotPageLayoutService } from '@dotcms/data-access';
import { DotTemplate } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../store/dot-uve.store';
import { contentWithoutPlace } from '../../../utils/page-template';

/** Milliseconds without typing before the server is searched. */
const SEARCH_DELAY = 300;

/** The most items the warning names, so that the buttons stay in sight. */
const MAX_NAMED = 5;

/** Tells the message with "Undo" from the other messages of the editor. */
const TOAST_KEY = 'uve-shared-template';

/**
 * Lets the user replace the template that belongs to this page only with a shared one. It warns what
 * that does to the content before anything changes, and offers to undo it after.
 */
@Component({
    selector: 'dot-uve-shared-template',
    imports: [
        ButtonModule,
        DialogModule,
        DotMessagePipe,
        FormsModule,
        ListboxModule,
        MessageModule,
        ToastModule
    ],
    templateUrl: './dot-uve-shared-template.component.html',
    host: { class: 'contents' }
})
export class DotUveSharedTemplateComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;
    readonly #layoutService = inject(DotPageLayoutService);
    readonly #messageService = inject(MessageService);

    protected readonly toastKey = TOAST_KEY;

    /** The list, once the first templates are here. */
    protected readonly $list = viewChild('list', { read: ElementRef<HTMLElement> });

    readonly #searches = new Subject<string>();

    /** Every template found since the dialog opened; `null` until the first ones are here. */
    protected readonly $templates = signal<DotTemplate[] | null>(null);

    protected readonly $chosen = signal<DotTemplate | null>(null);

    /** The content the chosen template hides, or `null` when that cannot be told. */
    protected readonly $hidden = computed(() => {
        const titles = contentWithoutPlace(
            this.store.pageAsset()?.containers ?? {},
            this.$chosen()?.layout
        );

        return (
            titles && {
                count: titles.length,
                named: titles.slice(0, MAX_NAMED).join(', '),
                more: Math.max(0, titles.length - MAX_NAMED)
            }
        );
    });

    protected readonly $canConfirm = computed(
        () => !!this.$chosen() && this.store.layoutSaveStatus() !== 'saving'
    );

    /** What had the focus before the dialog opened. */
    #opener: Element | null = null;

    constructor() {
        // The list can be here before the dialog is open, or after
        afterRenderEffect(() => this.focusSearch());

        effect(() => {
            if (this.store.layoutTemplatePicker()) {
                untracked(() => this.#start());
            }
        });

        effect(() => {
            const undo = this.store.layoutTemplateUndo();

            untracked(() => {
                this.#messageService.clear(TOAST_KEY);

                if (undo) {
                    // It stays until it is closed, as nothing else brings the page's template back
                    this.#messageService.add({
                        key: TOAST_KEY,
                        severity: 'success',
                        summary: undo.title,
                        sticky: true
                    });
                }
            });
        });

        this.#searches
            .pipe(
                switchMap((text) =>
                    (text ? timer(SEARCH_DELAY) : of(0)).pipe(
                        switchMap(() => this.#layoutService.findTemplates(text)),
                        catchError((error) => {
                            console.error(error);

                            return of<DotTemplate[]>([]);
                        })
                    )
                ),
                takeUntilDestroyed()
            )
            .subscribe((templates) => this.#keep(templates));
    }

    /** Lets the user type at once. */
    protected focusSearch(): void {
        this.$list()?.nativeElement.querySelector('input')?.focus({ preventScroll: true });
    }

    /** Looks for templates on the server, as the list may not have all of them. */
    protected search(text: string): void {
        this.#searches.next(text.trim());
    }

    protected confirm(): void {
        const chosen = this.$chosen();

        if (chosen) {
            this.store.layoutUseTemplate({
                identifier: chosen.identifier,
                title: chosen.title ?? chosen.name
            });
        }
    }

    /** Gives the focus back once the dialog is closed, as the PrimeNG dialog leaves it nowhere. */
    protected restoreFocus(): void {
        if (this.#opener instanceof HTMLElement && document.activeElement === document.body) {
            this.#opener.focus();
        }
        this.#opener = null;
    }

    #start(): void {
        this.#opener = document.activeElement;
        this.$chosen.set(null);
        this.$templates.set(null);
        this.search('');
    }

    /**
     * Adds what a search found to the list, which filters by itself. The server only searches by
     * title, so replacing the list would lose the templates found by their site.
     */
    #keep(templates: DotTemplate[]): void {
        this.$templates.update((found) =>
            [
                ...new Map(
                    [...(found ?? []), ...templates].map((template) => [
                        template.identifier,
                        template
                    ])
                ).values()
            ].sort((a, b) => (a.title ?? '').localeCompare(b.title ?? ''))
        );
    }
}

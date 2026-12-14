import { patchState, signalState } from '@ngrx/signals';
import { EMPTY } from 'rxjs';

import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    computed,
    effect,
    inject,
    linkedSignal,
    signal,
    untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { CheckboxModule } from 'primeng/checkbox';
import { ListboxModule } from 'primeng/listbox';
import { PopoverModule } from 'primeng/popover';
import { RadioButtonModule } from 'primeng/radiobutton';

import { catchError, take } from 'rxjs/operators';

import { DotHttpErrorManagerService, DotWorkflowService } from '@dotcms/data-access';
import { DotCMSWorkflow, WorkflowStep } from '@dotcms/dotcms-models';
import {
    CHIP_FILTER_LISTBOX_PT,
    CHIP_FILTER_POPOVER_PT,
    DOT_FILTER_FACADE,
    DotChipFilterComponent,
    DotCloseOnFilterRequestDirective,
    DotFilterListItemComponent,
    DotMessagePipe
} from '@dotcms/ui';

import { PANEL_SCROLL_HEIGHT } from '../../../../shared/constants';
import { WorkflowFilterEntry } from '../../../../shared/models';
import { DotContentDriveStore } from '../../../../store/dot-content-drive.store';
import { parseWorkflowToken, workflowEntryToToken } from '../../../../utils/functions';

/**
 * One selected scheme, optionally pinned to a single step. `step` omitted means
 * "all steps of this scheme". The `schemeId[:stepId]` token encoding/decoding is
 * shared with the store via {@link parseWorkflowToken} / {@link workflowEntryToToken}.
 */
type WorkflowSelection = WorkflowFilterEntry;

interface State {
    steps: WorkflowStep[];
    loadingSteps: boolean;
}

/**
 * Two-column popover filter for the Content Drive toolbar: workflow schemes on
 * the left, steps of the focused scheme on the right. Mirrors the content-type
 * filter visually and in its focus-vs-selection split.
 *
 * Selection model:
 * - Schemes are MULTI-select (checkbox per row).
 * - Steps are SINGLE-select PER SCHEME: each selected scheme can pin one step;
 *   no pinned step means "all steps of that scheme".
 * - The selection is stored as ONE filter key, `workflow: string[]`, where each
 *   entry is `schemeId` or `schemeId:stepId`. Co-locating the step with its
 *   scheme keeps the pairing explicit (no need to infer a step's scheme), so
 *   reconcile and URL restore need no step lookups.
 * - Focus (which scheme's steps show on the right) is separate from selection,
 *   exactly like base-type focus vs its checkbox in the content-type filter.
 * - Cascade: pinning a step selects its (focused) scheme; deselecting a scheme
 *   removes its pinned step.
 *
 * The selection is serialized to the single `workflow` filter key as
 * `schemeId[:stepId]` tokens and round-trips through the URL. The drive-search
 * request applies them server-side as OR-combined SQL (scheme-only entries match
 * by content-type assignment; step-pinned entries match the current task).
 */
@Component({
    selector: 'dot-content-drive-workflow-filter',
    imports: [
        DotCloseOnFilterRequestDirective,
        FormsModule,
        CheckboxModule,
        ListboxModule,
        PopoverModule,
        RadioButtonModule,
        DotChipFilterComponent,
        DotFilterListItemComponent,
        DotMessagePipe
    ],
    templateUrl: './dot-content-drive-workflow-filter.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { 'data-filter-chip': 'workflow' }
})
export class DotContentDriveWorkflowFilterComponent {
    readonly #filters = inject(DOT_FILTER_FACADE);
    readonly #store = inject(DotContentDriveStore);
    readonly #destroyRef = inject(DestroyRef);
    readonly #workflowService = inject(DotWorkflowService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);

    protected readonly listboxPt = CHIP_FILTER_LISTBOX_PT;
    protected readonly popoverPt = CHIP_FILTER_POPOVER_PT;
    protected readonly LISTBOX_SCROLL_HEIGHT = PANEL_SCROLL_HEIGHT;

    readonly $state = signalState<State>({
        steps: [],
        loadingSteps: false
    });

    /**
     * The schemes to choose from, loaded by the store with the content types it checked, which
     * also drops the schemes in the filter that do not exist (#38089, FR-008c).
     */
    protected readonly $schemes = this.#store.workflowSchemes;

    /** Whether the schemes are still loading. */
    protected readonly $loadingSchemes = computed(() => {
        const status = this.#store.workflowSchemesStatus();

        return status === 'idle' || status === 'loading';
    });

    /** Monotonic id→scheme cache so the chip can resolve names across refetches. */
    readonly #schemeCache = signal<Record<string, DotCMSWorkflow>>({});
    /** Monotonic schemeId→steps cache; steps are loaded on demand per scheme. */
    readonly #stepCache = signal<Record<string, WorkflowStep[]>>({});

    /** Flat stepId→name lookup over every cached step, for chip labels. */
    readonly #stepNameById = computed(() => {
        const map = new Map<string, string>();
        Object.values(this.#stepCache()).forEach((steps) =>
            steps.forEach((step) => map.set(step.id, step.name))
        );
        return map;
    });

    /** Current selection, parsed from the single `workflow` filter key. */
    readonly $selection = linkedSignal<WorkflowSelection[]>(() => {
        // getFilterValue can return string | string[]; only an array is valid here.
        const raw = this.#filters.getFilterValue('workflow');
        return (Array.isArray(raw) ? raw : []).map(parseWorkflowToken);
    });

    /** Scheme whose steps are shown on the right. Separate from selection. */
    readonly $focusedScheme = signal<string | null>(null);

    /** Right-column radio value: the step pinned for the focused scheme, if any. */
    protected readonly $stepModel = computed(() => {
        const focused = this.$focusedScheme();
        if (!focused) return null;
        return this.$selection().find((entry) => entry.scheme === focused)?.step ?? null;
    });

    /**
     * Content-type filter value, read reactively. Returns the raw value (possibly
     * `undefined`) rather than normalizing to `[]`, so the equality check below
     * stays stable — normalizing would mint a new array on every unrelated filter
     * change and re-trigger the scheme reload effect in a loop.
     */
    readonly #contentTypeFilter = computed(() => {
        // Keep the raw array reference (stable identity) or undefined — never mint a
        // fresh `[]`, which would re-trigger the reload effect on every filter change.
        const raw = this.#filters.getFilterValue('contentType');
        return Array.isArray(raw) ? raw : undefined;
    });

    /**
     * Empty-schemes message key. With content type(s) selected, the schemes came
     * up empty because those types have no workflows (singular vs plural by
     * count). With none selected, it's the unfiltered "no schemes at all" case.
     */
    protected readonly $noSchemesMessageKey = computed(() => {
        const count = this.#contentTypeFilter()?.length ?? 0;
        if (count === 0) return 'content-drive.workflow-filter.no-schemes';
        return count === 1
            ? 'content-drive.workflow-filter.no-workflows'
            : 'content-drive.workflow-filter.no-workflows.plural';
    });

    /**
     * One chip entry per selected scheme: `<scheme>`, or `<scheme> — <step>` for
     * a scheme with a pinned step. The chip prepends the "Workflow" title.
     */
    readonly $chipSelections = computed<string[]>(() => {
        const schemeCache = this.#schemeCache();
        const stepNames = this.#stepNameById();

        return this.$selection().map(({ scheme, step }) => {
            const name = schemeCache[scheme]?.name ?? scheme;
            const stepName = step ? stepNames.get(step) : null;
            return stepName ? `${name} — ${stepName}` : name;
        });
    });

    constructor() {
        // Each time the store loads the schemes: cache them for the chip's names, and focus a
        // selected scheme so its steps show.
        effect(() => {
            const schemes = this.#store.workflowSchemes();

            if (this.#store.workflowSchemesStatus() !== 'loaded') {
                return;
            }

            untracked(() => {
                this.#cacheSchemes(schemes);
                this.#reconcileFocus(schemes);
            });
        });
    }

    protected isSchemeSelected(schemeId: string): boolean {
        return this.$selection().some((entry) => entry.scheme === schemeId);
    }

    /** Left-row click: focus the scheme so its steps load on the right. */
    protected onFocusChange(schemeId: string | null): void {
        if (!schemeId || schemeId === this.$focusedScheme()) return;
        this.#focusScheme(schemeId);
    }

    /** Left checkbox: toggle scheme membership; dropping a scheme drops its step. */
    protected onSchemeToggle(schemeId: string): void {
        const selection = this.$selection();
        const wasSelected = selection.some((entry) => entry.scheme === schemeId);
        const next = wasSelected
            ? selection.filter((entry) => entry.scheme !== schemeId)
            : [...selection, { scheme: schemeId }];

        this.$selection.set(next);
        this.#syncStore();

        if (!wasSelected) {
            // Checking a scheme focuses it, so its steps load on the right —
            // keeps the checkbox click consistent with a title click.
            this.#focusScheme(schemeId);
        } else if (this.$focusedScheme() === schemeId) {
            // Unchecking the scheme you're viewing clears the right column.
            // There's no "all steps" view (steps are per-scheme), so the
            // natural empty state is no focus and no steps. Unchecking a
            // scheme you're NOT viewing leaves the right column untouched.
            this.$focusedScheme.set(null);
            patchState(this.$state, { steps: [] });
        }
    }

    /** Right radio: pin/replace the step for the focused scheme (single per scheme). */
    protected onStepChange(stepId: string | null): void {
        const focused = this.$focusedScheme();
        if (!focused) return;

        const selection = this.$selection();
        const others = selection.filter((entry) => entry.scheme !== focused);
        // Pinning a step also selects its scheme; clearing it keeps the scheme.
        const focusedEntry: WorkflowSelection = stepId
            ? { scheme: focused, step: stepId }
            : { scheme: focused };

        this.$selection.set([...others, focusedEntry]);
        this.#syncStore();
    }

    protected onClearAll(): void {
        this.$selection.set([]);
        this.#syncStore();
    }

    /**
     * After the schemes load, focus the first selected scheme that exists, and load steps for any
     * pinned scheme so the chip can label the step even for schemes the user hasn't focused yet.
     * The store has already dropped the selected schemes that do not exist.
     */
    #reconcileFocus(schemes: DotCMSWorkflow[]): void {
        const available = new Set(schemes.map((scheme) => scheme.id));

        const kept = this.$selection().filter((entry) => available.has(entry.scheme));

        const focused = this.$focusedScheme();
        const nextFocus = focused && available.has(focused) ? focused : (kept[0]?.scheme ?? null);
        if (nextFocus) {
            this.#focusScheme(nextFocus);
        } else {
            this.$focusedScheme.set(null);
            patchState(this.$state, { steps: [] });
        }

        // Resolve step names for pinned schemes the user hasn't focused — the
        // focused scheme is already loaded by #focusScheme above, so exclude it
        // to avoid a duplicate getSteps request.
        this.#ensureStepsLoaded(
            kept
                .filter((entry) => entry.step && entry.scheme !== nextFocus)
                .map((entry) => entry.scheme)
        );
    }

    #focusScheme(schemeId: string): void {
        this.$focusedScheme.set(schemeId);

        const cached = this.#stepCache()[schemeId];
        if (cached) {
            patchState(this.$state, { steps: cached, loadingSteps: false });
            return;
        }

        patchState(this.$state, { steps: [], loadingSteps: true });
        this.#workflowService
            .getSteps(schemeId)
            .pipe(
                take(1),
                catchError((error) => {
                    this.#httpErrorManager.handle(error);
                    // Don't cache [] on error — leave the scheme uncached so
                    // re-focusing it retries the load instead of showing a
                    // permanently-empty column for the rest of the session.
                    if (this.$focusedScheme() === schemeId) {
                        patchState(this.$state, { loadingSteps: false });
                    }
                    return EMPTY;
                }),
                takeUntilDestroyed(this.#destroyRef)
            )
            .subscribe((steps) => {
                this.#cacheSteps(schemeId, steps);
                // A late response for a scheme the user moved away from must not
                // overwrite the current right column.
                if (this.$focusedScheme() === schemeId) {
                    patchState(this.$state, { steps, loadingSteps: false });
                }
            });
    }

    /** Loads (and caches) steps for the given schemes so chip labels can resolve. */
    #ensureStepsLoaded(schemeIds: string[]): void {
        schemeIds
            .filter((id) => !this.#stepCache()[id])
            .forEach((id) => {
                this.#workflowService
                    .getSteps(id)
                    .pipe(
                        take(1),
                        catchError((error) => {
                            this.#httpErrorManager.handle(error);
                            // Don't cache [] on error so a later focus retries.
                            return EMPTY;
                        }),
                        takeUntilDestroyed(this.#destroyRef)
                    )
                    .subscribe((steps) => {
                        this.#cacheSteps(id, steps);
                        if (this.$focusedScheme() === id) {
                            patchState(this.$state, { steps, loadingSteps: false });
                        }
                    });
            });
    }

    #syncStore(): void {
        const selection = this.$selection();
        if (selection.length) {
            this.#filters.patchFilters({ workflow: selection.map(workflowEntryToToken) });
        } else {
            this.#filters.removeFilter('workflow');
        }
    }

    #cacheSchemes(schemes: DotCMSWorkflow[]): void {
        if (!schemes.length) return;
        this.#schemeCache.update((cache) => {
            const next = { ...cache };
            schemes.forEach((scheme) => (next[scheme.id] = scheme));
            return next;
        });
    }

    #cacheSteps(schemeId: string, steps: WorkflowStep[]): void {
        this.#stepCache.update((cache) => ({ ...cache, [schemeId]: steps }));
    }
}

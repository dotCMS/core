import {
    EmptyFeatureResult,
    patchState,
    signalStoreFeature,
    SignalStoreFeature,
    StateSignals,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { defer, EMPTY, Observable, of, throwError, Subscription } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, DestroyRef, effect, inject, untracked } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';

import {
    catchError,
    defaultIfEmpty,
    filter,
    finalize,
    switchMap,
    takeUntil,
    tap
} from 'rxjs/operators';

import { DotPageLayoutService } from '@dotcms/data-access';
import {
    DotLayout,
    DotLayoutContainerInstance,
    DotLayoutReference,
    DotLayoutScope
} from '@dotcms/dotcms-models';
import {
    DotCMSColumnContainer,
    DotCMSLayout,
    DotCMSPageAsset,
    DotCMSTemplate,
    DotPageAssetLayoutRow
} from '@dotcms/types';

import { hasTarget, LayoutTarget } from '../../../utils/layout-operations';
import { PageAssetSource } from '../page/withPage';

/**
 * How the last layout change went. `stale`: someone else changed the layout first. `unloaded`: it was
 * saved, but the page could not be loaded again, so the editor still has the page from before.
 */
export type LayoutSaveStatus = 'idle' | 'saving' | 'saved' | 'failed' | 'stale' | 'unloaded';

/** What is needed to give a page back the template it had. */
export interface LayoutTemplateUndo {
    templateId: string;
    /** The name of the template the page uses now. */
    title: string;
}

/** The parts of a layout around its rows. */
export interface LayoutSettings {
    themeId?: string;
    header?: boolean;
    footer?: boolean;
    sidebar?: DotCMSLayout['sidebar'];
}

export interface LayoutEditingState {
    /** What layout changes apply to on this page; `null` until the user chooses. */
    layoutScope: DotLayoutScope | null;
    /** What the user can choose from, while they are asked. */
    layoutScopeQuestion: DotLayoutReference | null;
    /** The shared template of the page, to say what a layout change reaches. */
    layoutTemplate: DotLayoutReference | null;
    /** What a delete applies to, while the user is asked to confirm it. */
    layoutDeleteQuestion: DotLayoutScope | null;
    /** Whether the user is choosing a shared template for a page that has its own. */
    layoutTemplatePicker: boolean;
    /** The template the page had, right after the user chose another one for it. */
    layoutTemplateUndo: LayoutTemplateUndo | null;
    layoutSaveStatus: LayoutSaveStatus;
    /** The saved page, for one whose own query leaves out part of the layout. */
    layoutSavedPage: DotCMSPageAsset | null;
    /** The row or column the user works on. The page may no longer have it: see `$layoutItem`. */
    layoutSelected: LayoutTarget | null;
    /** How many times changes were called off or failed, for a form that shows one to go back. */
    layoutUndone: number;
}

/** What the feature needs from the rest of the store. */
export interface WithLayoutEditingDeps {
    pageAsset: () => (DotCMSPageAsset & { source?: PageAssetSource }) | null;
    /** Shows a layout in the editor without saving it. */
    updateLayout: (layout: DotCMSLayout) => void;
    /** Gets the page again after a save, as its site shows it. */
    reloadPage: () => Observable<unknown>;
    /** Gets the page with its whole layout, without showing it. */
    loadSavedPage: () => Observable<DotCMSPageAsset>;
    /** Whether content of the page is selected. Only content or a part of the layout can be. */
    hasSelectedContent: () => boolean;
    clearSelectedContent: () => void;
    /** Opens the panel with the properties of what is selected. */
    openEditPanel: () => void;
}

/** A change that waits for the user's answers, or for a retry. */
interface LayoutOperation {
    rows?: DotPageAssetLayoutRow[];
    settings?: LayoutSettings;
    /** Another template for the page, instead of a change to the one it has. */
    template?: { id: string; undo: LayoutTemplateUndo['title'] | null };
    /** The containers it takes out of the layout. */
    removed: readonly DotLayoutContainerInstance[];
    /** What is selected once the change shows; left out when it moves nothing. */
    selected?: LayoutTarget | null;
}

/** A change to the rows as they are when it is made. */
type LayoutEdit = (rows: DotPageAssetLayoutRow[]) => DotPageAssetLayoutRow[];

const initialState: LayoutEditingState = {
    layoutScope: null,
    layoutScopeQuestion: null,
    layoutTemplate: null,
    layoutDeleteQuestion: null,
    layoutTemplatePicker: false,
    layoutTemplateUndo: null,
    layoutSaveStatus: 'idle',
    layoutSavedPage: null,
    layoutSelected: null,
    layoutUndone: 0
};

const HTTP_CONFLICT = 409;

/** Tells pages apart, and the versions of a page in each experiment variant. */
export const pageKey = (asset: DotCMSPageAsset | null) =>
    asset?.page && `${asset.page.identifier}#${asset.viewAs?.variantId ?? ''}`;

/** Also tells the languages of a page apart. They share its layout, but not what the page shows. */
const shownKey = (asset: DotCMSPageAsset | null) =>
    asset?.page && `${pageKey(asset)}#${asset.viewAs?.language?.id ?? ''}`;

const conflict = () => new HttpErrorResponse({ status: HTTP_CONFLICT });

const containerKey = ({ identifier, uuid }: DotLayoutContainerInstance) => `${identifier}#${uuid}`;

const containersOf = (rows: DotPageAssetLayoutRow[]) =>
    rows.flatMap(({ columns }) =>
        (columns ?? []).flatMap(({ containers }) => (containers ?? []) as DotCMSColumnContainer[])
    );

/** The columns and containers of a layout as text, to tell whether two layouts are the same. */
const outlineOf = (layout: DotCMSLayout | undefined) =>
    JSON.stringify(
        (layout?.body?.rows ?? []).map(({ columns }) =>
            (columns ?? []).map(({ leftOffset, width, containers }) => [
                leftOffset,
                width,
                (containers ?? []).map(containerKey)
            ])
        )
    );

/** Rows as the server takes them, with the history of each container it already knows. */
const toSavedRows = (rows: DotPageAssetLayoutRow[], saved: DotPageAssetLayoutRow[]) => {
    const known = new Map(
        containersOf(saved).map((container) => [containerKey(container), container])
    );

    return rows.map((row) => ({
        ...row,
        columns: (row.columns ?? []).map(
            ({ leftOffset, styleClass, width, containers, metadata }) => ({
                leftOffset,
                styleClass,
                width,
                containers: (containers ?? []).map((container) => ({
                    ...container,
                    ...known.get(containerKey(container))
                })),
                metadata
            })
        )
    }));
};

/**
 * Changes the layout of the page being edited and saves each change at once.
 *
 * Before the first change on a page with a shared template, it asks whether changes apply to that
 * page or to every page on the template. It also asks before a delete that takes out containers, as
 * they can hold content that this page does not show, such as that of a persona. A change shows at
 * once, and goes back if it cannot be saved. No other change starts until the current one is saved and
 * the page is loaded again; changes to properties wait for it.
 *
 * A change belongs to the page it was made on. When the user leaves that page, a save that was sent
 * goes on, and all else about the change stops.
 *
 * It also holds which row or column is selected, for the page, Layers and the edit panel.
 */
export function withLayoutEditing(deps: WithLayoutEditingDeps) {
    return signalStoreFeature(
        withState<LayoutEditingState>(initialState),
        withComputed((store) => ({
            /** The selected row or column, while the page has it. */
            $layoutItem: computed(() => {
                const selected = store.layoutSelected();
                const rows = deps.pageAsset()?.layout?.body?.rows ?? [];

                return selected && hasTarget(rows, selected) ? selected : null;
            }),
            /**
             * Whether the layout cannot be changed for now. After a save the containers have other
             * numbers, so a change to the page from before it could misplace their content.
             */
            $layoutIsBusy: computed(() =>
                ['saving', 'unloaded'].includes(store.layoutSaveStatus())
            ),
            /** The theme, header, footer and sidebar of the page. */
            $layoutSettings: computed<LayoutSettings>(() => {
                const shown = deps.pageAsset();
                const { layout, template } = store.layoutSavedPage() ?? shown ?? {};

                return {
                    themeId: template?.theme,
                    header: shown?.layout?.header ?? layout?.header,
                    footer: shown?.layout?.footer ?? layout?.footer,
                    sidebar: shown?.layout?.sidebar ?? layout?.sidebar
                };
            })
        })),
        withMethods((store) => {
            const layoutService = inject(DotPageLayoutService);
            const destroyRef = inject(DestroyRef);

            let pending: LayoutOperation | null = null;
            /** Marks the step that runs now; the steps of a page the user left do not count. */
            let running: object | null = null;
            /** Loads the page again after a save, when that failed the first time. */
            let loadAgain: (() => Observable<unknown>) | null = null;
            /** Changes to properties that wait for the current change. */
            let waiting: LayoutEdit[] = [];
            let settingsLoad: Subscription | null = null;
            let templateLoad: Subscription | null = null;

            /** Whether the user is still on the page a change was made on. */
            const isOn = (page: string) => pageKey(deps.pageAsset()) === page;

            const shown$ = toObservable(computed(() => shownKey(deps.pageAsset())));

            /** Reads something for the page on screen, and stops when another one takes its place. */
            const whileShown = <T>(read: () => Observable<T>): Observable<T> =>
                defer(() => {
                    const key = shownKey(deps.pageAsset());

                    return read().pipe(
                        takeUntil(shown$.pipe(filter((shown) => !!shown && shown !== key)))
                    );
                });

            const hasOwnLayout = () => !!deps.pageAsset()?.template?.anonymous;

            const shownRows = () => deps.pageAsset()?.layout?.body?.rows ?? [];

            /** Says that the current change, and those that waited for it, will not happen. */
            const undo = () => {
                waiting = [];
                patchState(store, ({ layoutUndone }) => ({ layoutUndone: layoutUndone + 1 }));
            };

            const select = (layoutSelected: LayoutTarget | null) => {
                if (layoutSelected) {
                    deps.clearSelectedContent();
                }
                patchState(store, { layoutSelected });
            };

            const fail = (error: unknown) => {
                console.error(error);
                const isStale =
                    error instanceof HttpErrorResponse && error.status === HTTP_CONFLICT;

                if (isStale) {
                    pending = null;
                }
                patchState(store, { layoutSaveStatus: isStale ? 'stale' : 'failed' });
                undo();

                return EMPTY;
            };

            /** Runs one step at a time. */
            const run = (step: Observable<unknown>) => {
                const own = {};

                running = own;
                step.pipe(
                    catchError(fail),
                    finalize(() => {
                        if (running === own) {
                            running = null;
                            startWaiting();
                        }
                    }),
                    takeUntilDestroyed(destroyRef)
                ).subscribe();
            };

            /**
             * Gets the page from `deps.loadSavedPage`. The address may already name the next page
             * while this one still shows, and then there is nothing left to save here.
             */
            const savedPage = (shown: DotCMSPageAsset) =>
                whileShown(() => deps.loadSavedPage()).pipe(
                    filter(({ page }) => page?.identifier === shown.page.identifier)
                );

            /**
             * Loads the page again after a save, and then changes the state. The change is saved
             * whatever happens here, so a failure is not one of the change.
             */
            const showSaved = (
                page: string,
                state: Partial<LayoutEditingState>
            ): Observable<unknown> =>
                whileShown(() => deps.reloadPage()).pipe(
                    // It stops without an answer when the user goes to another language
                    defaultIfEmpty(undefined),
                    tap(() => {
                        if (isOn(page)) {
                            loadAgain = null;
                            patchState(store, state);
                        }
                    }),
                    catchError((error) => {
                        console.error(error);

                        if (isOn(page)) {
                            loadAgain = () => showSaved(page, state);
                            patchState(store, { layoutSaveStatus: 'unloaded' });
                        }

                        return EMPTY;
                    })
                );

            /**
             * Gets the page with everything a save needs. The query a site sends for its page leaves
             * out part of the layout, and saving without it would lose the sidebar and content.
             */
            const wholePage = (): Observable<DotCMSPageAsset> => {
                const shown = deps.pageAsset();

                if (!shown) {
                    return EMPTY;
                }

                if (shown.source !== 'graphql') {
                    return of(shown);
                }

                return savedPage(shown).pipe(
                    switchMap((saved) =>
                        outlineOf(saved.layout) === outlineOf(shown.layout)
                            ? of(saved)
                            : throwError(conflict)
                    )
                );
            };

            const save = ({ rows, settings, selected }: LayoutOperation, scope: DotLayoutScope) =>
                wholePage().pipe(
                    switchMap((whole) => {
                        const shown = deps.pageAsset()?.layout as DotCMSLayout;
                        const { themeId, ...layoutSettings } = settings ?? {};
                        const nextRows = rows ?? shown.body.rows;
                        const page = pageKey(deps.pageAsset()) as string;
                        const wasSelected = store.layoutSelected();

                        // Undoing the choice of a template would now lose this change
                        patchState(store, { layoutSaveStatus: 'saving', layoutTemplateUndo: null });
                        deps.updateLayout({
                            ...shown,
                            ...layoutSettings,
                            body: { ...shown.body, rows: nextRows }
                        });

                        if (selected !== undefined) {
                            select(selected);
                        }

                        return layoutService
                            .save(whole.page.identifier, {
                                layout: {
                                    ...whole.layout,
                                    ...layoutSettings,
                                    body: {
                                        ...whole.layout.body,
                                        rows: toSavedRows(nextRows, whole.layout.body.rows)
                                    }
                                } as unknown as DotLayout,
                                themeId: themeId ?? whole.template.theme,
                                title: null,
                                scope,
                                templateInode: (whole.template as Partial<DotCMSTemplate>).inode
                            })
                            .pipe(
                                catchError((error) => {
                                    if (!isOn(page)) {
                                        return EMPTY;
                                    }
                                    deps.updateLayout(shown);

                                    if (selected !== undefined) {
                                        select(wasSelected);
                                    }

                                    return throwError(() => error);
                                }),
                                // The answer to the save lacks what the editor needs to select content
                                switchMap(() => {
                                    if (!isOn(page)) {
                                        return EMPTY;
                                    }
                                    pending = null;

                                    return showSaved(page, {
                                        layoutSaveStatus: 'saved',
                                        layoutSavedPage: null
                                    });
                                })
                            );
                    })
                );

            /**
             * Gives the page another template. `undo` is the name of that template when the user can
             * go back to the one the page has now.
             */
            const saveTemplate = ({ id, undo }: NonNullable<LayoutOperation['template']>) => {
                const shown = deps.pageAsset();

                if (!shown) {
                    return EMPTY;
                }

                const page = pageKey(shown) as string;

                patchState(store, { layoutSaveStatus: 'saving' });

                // The query of a site may leave out which version of the page this is
                return (shown.source === 'graphql' ? savedPage(shown) : of(shown)).pipe(
                    switchMap(({ page: saved, template }) =>
                        layoutService.setTemplate(saved, id).pipe(
                            switchMap(() => {
                                if (!isOn(page)) {
                                    return EMPTY;
                                }
                                pending = null;

                                return showSaved(page, {
                                    // "Saved" would read as a change to the shared template
                                    layoutSaveStatus: 'idle',
                                    layoutSavedPage: null,
                                    // What the user chose was about the template before this one
                                    layoutScope: null,
                                    layoutTemplate: null,
                                    layoutSelected: null,
                                    layoutTemplateUndo: undo
                                        ? { templateId: template.identifier as string, title: undo }
                                        : null
                                });
                            })
                        )
                    )
                );
            };

            /** Takes a change through the questions it needs, up to the save. */
            const proceed = (operation: LayoutOperation): Observable<unknown> => {
                const pageId = deps.pageAsset()?.page?.identifier;
                const scope = hasOwnLayout() ? 'PAGE' : store.layoutScope();

                if (!pageId) {
                    return EMPTY;
                }

                if (operation.template) {
                    return saveTemplate(operation.template);
                }

                if (!scope) {
                    return whileShown(() => layoutService.getReference(pageId)).pipe(
                        tap((layoutScopeQuestion: DotLayoutReference) => {
                            patchState(store, { layoutScopeQuestion });
                        })
                    );
                }

                if (!operation.removed.length) {
                    return save(operation, scope);
                }

                patchState(store, { layoutDeleteQuestion: scope });

                return EMPTY;
            };

            const isBlocked = () =>
                !!running ||
                !!loadAgain ||
                !!store.layoutScopeQuestion() ||
                !!store.layoutDeleteQuestion();

            const start = (operation: LayoutOperation) => {
                if (isBlocked()) {
                    return;
                }
                pending = operation;
                run(proceed(operation));
            };

            /** Makes the changes to properties that waited, all in one save. */
            const startWaiting = () => {
                if (!waiting.length || isBlocked()) {
                    return;
                }

                const shown = shownRows();
                const rows = waiting.reduce((current, edit) => edit(current), shown);

                waiting = [];

                if (rows !== shown) {
                    start({ rows, removed: [] });
                }
            };

            return {
                /** Selects a row or column and shows its properties, or selects nothing. */
                layoutSelect: (target: LayoutTarget | null) => {
                    select(target);

                    if (target) {
                        deps.openEditPanel();
                    }
                },

                /**
                 * Changes the rows of the page.
                 *
                 * @param rows the rows after the change
                 * @param selected what is selected then, for a change that moves or adds rows or
                 * columns
                 */
                layoutChange: (rows: DotPageAssetLayoutRow[], selected?: LayoutTarget | null) =>
                    start({ rows, removed: [], selected }),

                /**
                 * Changes properties of a row or column. While another change is being saved, it
                 * waits for it instead of being ignored, as the user goes on in the form.
                 */
                layoutEdit: (edit: LayoutEdit) => {
                    waiting.push(edit);
                    startWaiting();
                },

                /** Changes the rows of the page in a way that takes out containers. */
                layoutRemove: (
                    rows: DotPageAssetLayoutRow[],
                    removed: readonly DotLayoutContainerInstance[],
                    selected?: LayoutTarget | null
                ) => start({ rows, removed, selected }),

                /** Changes the theme, header, footer or sidebar. */
                layoutChangeSettings: (
                    settings: LayoutSettings,
                    removed: readonly DotLayoutContainerInstance[] = []
                ) => start({ settings, removed }),

                /** Gets the settings that a page's own query leaves out. */
                layoutLoadSettings: () => {
                    const shown = deps.pageAsset();

                    if (shown?.source !== 'graphql') {
                        return;
                    }

                    const page = pageKey(shown) as string;

                    settingsLoad?.unsubscribe();
                    settingsLoad = deps
                        .loadSavedPage()
                        .pipe(takeUntilDestroyed(destroyRef))
                        .subscribe({
                            next: (layoutSavedPage) => {
                                if (isOn(page)) {
                                    patchState(store, { layoutSavedPage });
                                }
                            },
                            // The settings stay as the site's query gives them. A save gets the
                            // whole page again, and says so if it cannot.
                            error: (error) => console.error(error)
                        });
                },

                /** Gets the shared template of the page and how many pages use it. */
                layoutLoadTemplate: () => {
                    const shown = deps.pageAsset();

                    if (!shown?.page || hasOwnLayout()) {
                        return;
                    }

                    const page = pageKey(shown) as string;

                    templateLoad?.unsubscribe();
                    templateLoad = layoutService
                        .getReference(shown.page.identifier)
                        .pipe(takeUntilDestroyed(destroyRef))
                        .subscribe({
                            next: (layoutTemplate) => {
                                if (isOn(page)) {
                                    patchState(store, { layoutTemplate });
                                }
                            },
                            // The page is edited without it: the user is still asked before the
                            // first change to a shared layout
                            error: (error) => console.error(error)
                        });
                },

                /**
                 * Chooses what layout changes apply to, and goes on with the change that waited for
                 * it. A page changed on its own no longer follows the template, so it cannot go back
                 * to every page.
                 */
                layoutChooseScope: (scope: DotLayoutScope) => {
                    if (store.layoutScope() === 'PAGE') {
                        return;
                    }

                    const question = store.layoutScopeQuestion();
                    patchState(store, ({ layoutTemplate }) => ({
                        layoutScope: scope,
                        layoutScopeQuestion: null,
                        layoutTemplate: question ?? layoutTemplate
                    }));

                    if (question && pending) {
                        run(proceed(pending));
                    }
                },

                /** Drops the change that waited for the scope. */
                layoutCancelScope: () => {
                    // A dialog also reports that it closed after the user answered
                    if (!store.layoutScopeQuestion()) {
                        return;
                    }
                    pending = null;
                    patchState(store, { layoutScopeQuestion: null });
                    undo();
                },

                /** Goes on with a delete. */
                layoutConfirmDelete: () => {
                    const scope = store.layoutDeleteQuestion();

                    if (scope && pending) {
                        patchState(store, { layoutDeleteQuestion: null });
                        run(save(pending, scope));
                    }
                },

                /** Drops a delete. */
                layoutCancelDelete: () => {
                    if (!store.layoutDeleteQuestion()) {
                        return;
                    }
                    pending = null;
                    patchState(store, { layoutDeleteQuestion: null });
                    undo();
                },

                /** Lets the user choose a shared template for a page that has its own. */
                layoutPickTemplate: () => patchState(store, { layoutTemplatePicker: true }),

                /** Closes the list of templates without a change. */
                layoutCancelTemplate: () => patchState(store, { layoutTemplatePicker: false }),

                /**
                 * Makes the page use a shared template instead of its own. The page shows its
                 * content in the containers the new template has; the rest is hidden, not deleted.
                 */
                layoutUseTemplate: ({
                    identifier,
                    title
                }: {
                    identifier: string;
                    title: string;
                }) => {
                    patchState(store, { layoutTemplatePicker: false });
                    start({ template: { id: identifier, undo: title }, removed: [] });
                },

                /** Gives the page back the template it had, with all of its content in place. */
                layoutUndoTemplate: () => {
                    const undone = store.layoutTemplateUndo();

                    if (undone) {
                        start({ template: { id: undone.templateId, undo: null }, removed: [] });
                    }
                },

                /** Stops offering to undo the choice of a template. */
                layoutForgetTemplate: () => patchState(store, { layoutTemplateUndo: null }),

                /** Tries what failed once more: the change, or only the load of the page after it. */
                layoutRetry: () => {
                    if (loadAgain) {
                        if (!running) {
                            patchState(store, { layoutSaveStatus: 'saving' });
                            run(loadAgain());
                        }
                    } else if (pending) {
                        start(pending);
                    }
                },

                /** Forgets the choices and changes of the page the user left. */
                layoutReset: () => {
                    pending = null;
                    waiting = [];
                    running = null;
                    loadAgain = null;
                    patchState(store, initialState);
                }
            };
        }),
        withHooks((store) => ({
            onInit() {
                let editedPage: string | undefined;

                effect(() => {
                    const page = pageKey(deps.pageAsset());

                    if (page && page !== editedPage) {
                        if (editedPage) {
                            untracked(() => store.layoutReset());
                        }
                        editedPage = page;
                    }
                });

                effect(() => {
                    if (deps.hasSelectedContent()) {
                        untracked(() => store.layoutSelect(null));
                    }
                });
            }
        }))
    );
}

type LayoutEditingFeature =
    ReturnType<typeof withLayoutEditing> extends SignalStoreFeature<
        EmptyFeatureResult,
        infer Output
    >
        ? Output
        : never;

/** What `withLayoutEditing` adds to the store, for the parts of the editor that change the layout. */
export type WithLayoutEditingMembers = StateSignals<LayoutEditingFeature['state']> &
    LayoutEditingFeature['props'] &
    LayoutEditingFeature['methods'];

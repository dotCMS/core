import { tapResponse } from '@ngrx/operators';
import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withHooks,
    withMethods
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { forkJoin, of, pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, effect, inject, untracked } from '@angular/core';

import { DialogService } from 'primeng/dynamicdialog';

import { filter, map, switchMap, take, tap } from 'rxjs/operators';

import {
    DotContentletService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotMessageService,
    DotWorkflowsActionsService
} from '@dotcms/data-access';
import { ComponentStatus, DotCMSContentlet, DotLanguage } from '@dotcms/dotcms-models';
import {
    BINARY_OPTION,
    BinaryOptionDialogData,
    DotBinaryOptionSelectorComponent
} from '@dotcms/ui';

import { DotContentletState } from '../../../models/dot-edit-content.model';
import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import {
    prepareContentletForCopy,
    sortLocalesTranslatedFirst
} from '../../../utils/functions.util';
import {
    getRememberedWorkflowScheme,
    parseCurrentActions,
    parseWorkflowsWithDefault
} from '../../../utils/workflows.utils';
import { EditContentState } from '../../edit-content.store.model';

/**
 * Editor states with no saved version in the language on screen: new content, or a new translation
 * copied from another language. The URL keeps naming that language as pending.
 */
const UNSAVED_CONTENT_STATES: readonly DotContentletState[] = ['new', 'copy'];

export function withLocales() {
    return signalStoreFeature(
        {
            state: type<EditContentState>()
        },
        withComputed((store) => ({
            /**
             * Computed property that indicates whether the locales are currently being loaded.
             *
             * @param state The current state of the locales feature.
             * @returns `true` if the locales are being loaded, `false` otherwise.
             */
            isLoadingLocales: computed(
                () => store.localesStatus().status === ComponentStatus.LOADING
            ),

            isCopyingLocale: computed(() => store.initialContentletState() === 'copy')
        })),
        withMethods(
            (
                store,
                dotContentletService = inject(DotContentletService),
                dotEditContentService = inject(DotEditContentService),
                dotLanguagesService = inject(DotLanguagesService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService),
                dotMessageService = inject(DotMessageService),
                dialogService = inject(DialogService),
                host = inject(EDIT_CONTENT_HOST),
                workflowActionService = inject(DotWorkflowsActionsService)
            ) => ({
                /**
                 * Loads the locales based on a content identifier and updates the state accordingly.
                 *
                 * @param {DotCMSContentlet} contentlet - The contentlet to load the locales for.
                 */
                loadContentLocales: rxMethod<DotCMSContentlet>(
                    pipe(
                        switchMap((contentlet) => {
                            patchState(store, {
                                localesStatus: { status: ComponentStatus.LOADING, error: null }
                            });

                            return forkJoin({
                                locales: dotContentletService.getLanguages(contentlet.identifier),
                                systemDefaultLocale: dotLanguagesService.getDefault()
                            }).pipe(
                                take(1),
                                tapResponse({
                                    next: ({ locales, systemDefaultLocale }) => {
                                        patchState(store, {
                                            locales: sortLocalesTranslatedFirst(locales),
                                            systemDefaultLocale,
                                            currentLocale: locales.find(
                                                (x) => x.id === contentlet?.languageId
                                            ),
                                            currentIdentifier: contentlet?.identifier,
                                            localesStatus: {
                                                status: ComponentStatus.LOADED,
                                                error: null
                                            }
                                        });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        dotHttpErrorManagerService.handle(error);
                                        patchState(store, {
                                            localesStatus: {
                                                status: ComponentStatus.ERROR,
                                                error: error.message
                                            }
                                        });
                                    }
                                })
                            );
                        })
                    )
                ),

                /**
                 * Loads the system locales and updates the state accordingly.
                 *  This method is used when there is no contentlet in the store.
                 *  meaning that the user is creating a new content.
                 */
                loadSystemLocales: rxMethod<void>(
                    pipe(
                        switchMap(() => {
                            patchState(store, {
                                localesStatus: { status: ComponentStatus.LOADING, error: null }
                            });

                            return dotLanguagesService.get().pipe(
                                take(1),
                                tapResponse({
                                    next: (locales: DotLanguage[]) => {
                                        const defaultLocale = locales.find(
                                            (locale) => locale.defaultLanguage
                                        );
                                        // An opener may ask the new content to start in another
                                        // language (#37759); a language the system does not know
                                        // falls back to the default.
                                        const { languageId } = host.resolveIdentity();
                                        const startingLocale =
                                            locales.find((locale) => locale.id === languageId) ??
                                            defaultLocale;

                                        patchState(store, {
                                            locales,
                                            systemDefaultLocale: defaultLocale,
                                            currentLocale: startingLocale,
                                            localesStatus: {
                                                status: ComponentStatus.LOADED,
                                                error: null
                                            }
                                        });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        dotHttpErrorManagerService.handle(error);
                                        patchState(store, {
                                            localesStatus: {
                                                status: ComponentStatus.ERROR,
                                                error: error.message
                                            }
                                        });
                                    }
                                })
                            );
                        })
                    )
                ),

                /**
                 * Switches the editor to another language of the content.
                 *
                 * A language the content has is loaded by the host (`reloadContent`), which also
                 * names it in the URL. A language the content lacks asks the author whether to copy
                 * the current version or start from scratch; on confirm the form becomes the new,
                 * unsaved translation and the host names its language in the URL right away
                 * (`reportUrlLanguage`, pending). Dismissing the dialog keeps what is on screen and
                 * points the URL back at its language, which matters when the dialog was offered for
                 * a language the URL named (a refresh or a shared link). That language is still
                 * pending when it has no saved version yet: new content, or a new translation
                 * (#38655).
                 *
                 * @param {DotLanguage} locale - The locale to switch to.
                 */
                switchLocale: rxMethod<DotLanguage>(
                    pipe(
                        switchMap((locale: DotLanguage) => {
                            /**
                             * Checks if the locale is translated. If it is, retrieves the content
                             * by its identifier and locale id and reloads the editor for that inode.
                             */
                            if (locale.translated) {
                                return dotEditContentService
                                    .getContentById({
                                        id: store.currentIdentifier(),
                                        languageId: locale.id
                                    })
                                    .pipe(
                                        tapResponse({
                                            next: (contentlet) => {
                                                patchState(store, { isManualTranslation: false });

                                                // The host reloads the editor: a route change in
                                                // full-screen (guard handles the dirty check) or an
                                                // in-place reload in the dialog (layout handles it).
                                                host.reloadContent(
                                                    contentlet.inode,
                                                    contentlet.languageId
                                                );
                                            },
                                            error: (error: HttpErrorResponse) => {
                                                dotHttpErrorManagerService.handle(error);
                                                patchState(store, {
                                                    localesStatus: {
                                                        status: ComponentStatus.ERROR,
                                                        error: error.message
                                                    }
                                                });
                                            }
                                        })
                                    );
                            } else {
                                const currentLocale = store.currentLocale();
                                if (!currentLocale) return of(null);

                                const languageLabel = currentLocale.countryCode
                                    ? `${currentLocale.language} (${currentLocale.countryCode})`
                                    : currentLocale.language;

                                const options: BINARY_OPTION = {
                                    option1: {
                                        value: 'populate',
                                        label: dotMessageService.get(
                                            'edit.content.sidebar.locales.untranslated.populate',
                                            languageLabel
                                        ),
                                        message: dotMessageService.get(
                                            'edit.content.sidebar.locales.untranslated.populate.message',
                                            languageLabel
                                        ),
                                        buttonLabel: 'edit.content.sidebar.locales.continue'
                                    },
                                    option2: {
                                        value: 'manual',
                                        label: dotMessageService.get(
                                            'edit.content.sidebar.locales.untranslated.manually'
                                        ),
                                        message: dotMessageService.get(
                                            'edit.content.sidebar.locales.untranslated.manually.message'
                                        ),
                                        buttonLabel: 'edit.content.sidebar.locales.continue'
                                    }
                                };

                                const ref = dialogService.open(DotBinaryOptionSelectorComponent, {
                                    header: dotMessageService.get(
                                        'edit.content.sidebar.locales.untranslated.locale'
                                    ),
                                    width: '35rem',
                                    contentStyle: { padding: '0' },
                                    closable: true,
                                    closeOnEscape: true,
                                    modal: true,
                                    data: {
                                        options,
                                        description:
                                            'edit.content.sidebar.locales.untranslated.text'
                                    } satisfies BinaryOptionDialogData
                                });

                                ref.onClose
                                    .pipe(
                                        take(1),
                                        // Dismissed: the editor stays on what it shows, so the URL
                                        // names that language again, still pending when it has no
                                        // saved version (new content, or a new translation).
                                        tap((value) => {
                                            if (!value) {
                                                host.reportUrlLanguage?.(
                                                    currentLocale.id,
                                                    UNSAVED_CONTENT_STATES.includes(
                                                        store.initialContentletState()
                                                    )
                                                );
                                            }
                                        }),
                                        filter((value) => value),
                                        switchMap((copyType) => {
                                            return workflowActionService
                                                .getDefaultActions(store.contentType()?.variable)
                                                .pipe(map((schemes) => ({ copyType, schemes })));
                                        })
                                    )
                                    .subscribe(({ copyType, schemes }) => {
                                        const contentTypeId = store.contentType()?.id;
                                        const {
                                            schemes: parsedSchemes,
                                            defaultSchemeId,
                                            defaultScheme
                                        } = parseWorkflowsWithDefault(
                                            schemes,
                                            contentTypeId
                                                ? getRememberedWorkflowScheme(contentTypeId)
                                                : null
                                        );
                                        const parsedCurrentActions = parseCurrentActions(
                                            defaultScheme?.actions ?? []
                                        );
                                        // Remember the version we came from: the new translation has
                                        // no inode yet, so related-content navigation uses this as
                                        // the trail origin (see openRelated in the relationship field).
                                        const translationSourceInode =
                                            store.contentlet()?.inode ?? null;
                                        patchState(store, {
                                            currentLocale: locale,
                                            schemes: parsedSchemes,
                                            currentSchemeId: defaultSchemeId,
                                            currentContentActions: parsedCurrentActions,
                                            currentStep: null,
                                            lastTask: null,
                                            state: ComponentStatus.LOADED,
                                            initialContentletState: 'copy',
                                            isManualTranslation: copyType === 'manual',
                                            error: null,
                                            // A new translation starts on the first tab (#38858).
                                            activeTab: 0,
                                            translationSourceInode,
                                            contentlet:
                                                copyType === 'populate'
                                                    ? prepareContentletForCopy(
                                                          store.contentlet(),
                                                          store.contentType()?.fields
                                                      )
                                                    : null
                                        });

                                        // The URL names the new translation's language now, not on
                                        // its first save, so a refresh reopens it.
                                        host.reportUrlLanguage?.(locale.id, true);
                                    });

                                return of(null);
                            }
                        })
                    )
                )
            })
        ),
        withHooks({
            onInit(store) {
                /**
                 * Effect that loads content locales or system locales based on the current state.
                 *
                 * This effect checks if there is a contentlet or content type in the store. If a contentlet is present,
                 * it loads the content locales using the contentlet's identifier.
                 * If a contentType is present but no Contentlet ( new Content ), it loads the system locales.
                 */
                effect(() => {
                    const contentlet = store.contentlet();
                    const contentType = store.contentType();

                    untracked(() => {
                        if (store.initialContentletState() !== 'copy') {
                            if (contentlet) {
                                store.loadContentLocales(contentlet);
                            } else if (contentType) {
                                store.loadSystemLocales();
                            }
                        }
                    });
                });
            }
        })
    );
}

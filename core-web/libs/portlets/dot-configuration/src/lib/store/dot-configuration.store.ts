import {
    patchState,
    signalStore,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { EMPTY, Observable, forkJoin, from, throwError } from 'rxjs';

import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import { DOCUMENT, computed, inject } from '@angular/core';

import { MessageService } from 'primeng/api';

import { catchError, concatMap, finalize, take, tap } from 'rxjs/operators';

import {
    DEFAULT_COLORS,
    DotCompanyConfigurationService,
    DotHttpErrorManagerService,
    DotIframeService,
    DotMessageDisplayService,
    DotMessageService,
    DotNavLogoService,
    DotUiColorsService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCompanyAuthType,
    DotCompanyConfiguration,
    DotLoginLanguage,
    DotMessageSeverity,
    DotMessageType
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import {
    DOT_CONFIGURATION_AUTH_TYPE_DEFAULT,
    DOT_CONFIGURATION_DEFAULTS,
    DOT_CONFIGURATION_LOCALE_DEFAULTS,
    DOT_CONFIGURATION_OUTBOUND_DEFAULTS,
    DotConfigurationBranding,
    DotConfigurationDraft,
    DotConfigurationField,
    DotConfigurationLocale,
    DotConfigurationSection,
    FIELD_SECTION,
    SECTION_SAVE_ORDER,
    dirtySections,
    toBrandingForm,
    toDraft,
    toLocaleForm,
    validate
} from './dot-configuration.mappers';

/** What the action bar reports about the form. */
export const DotConfigurationSaveState = {
    SAVED: 'saved',
    UNSAVED: 'unsaved',
    SAVING: 'saving',
    FAILED: 'failed'
} as const;

export type DotConfigurationSaveState =
    (typeof DotConfigurationSaveState)[keyof typeof DotConfigurationSaveState];

interface DotConfigurationState {
    status: ComponentStatus;
    /** Values last stored on the server; `null` until the first load succeeds. */
    original: DotConfigurationDraft | null;
    draft: DotConfigurationDraft | null;
    adminSiteURL: string | null;
    keyDigest: string;
    regeneratingKey: boolean;
    adminLocales: DotLoginLanguage[];
    /** Section whose save failed last; cleared when a new save starts. */
    failedSection: DotConfigurationSection | null;
    /**
     * The navbar logo override was ticked before a logo was chosen. Kept with the form, so
     * Cancel and a fresh load untick it along with the rest of the edits.
     */
    navBarLogoOverride: boolean;
    /**
     * The navbar logo the last untick of the override cleared, put back if the override is ticked
     * again before anything else replaces it. Forgotten on load, Cancel and Restore Defaults.
     */
    clearedNavBarLogo: string;
    /**
     * The server refused the configuration to this user (no CMS Administrator role or no
     * Configuration portlet). Retrying cannot help, so the page says so instead of offering it.
     */
    accessDenied: boolean;
}

/** How long the save confirmation stays, as the Users portlet's success toasts. */
const SAVE_TOAST_LIFE = 4500;

const initialState: DotConfigurationState = {
    status: ComponentStatus.INIT,
    original: null,
    draft: null,
    adminSiteURL: null,
    keyDigest: '',
    regeneratingKey: false,
    adminLocales: [],
    failedSection: null,
    navBarLogoOverride: false,
    clearedNavBarLogo: '',
    accessDenied: false
};

/**
 * State of the Configuration page: the configuration as last stored on the server, the edits
 * made since, and the single Save that sends every modified section.
 *
 * Provided by the page shell, so every card on the page shares one instance.
 */
export const DotConfigurationStore = signalStore(
    withState<DotConfigurationState>(initialState),
    withComputed((store, globalStore = inject(GlobalStore)) => {
        const dirtyBySection = computed(() => {
            const original = store.original();
            const draft = store.draft();

            return original && draft
                ? dirtySections(original, draft)
                : { branding: false, authentication: false, locale: false };
        });
        const dirty = computed(() => Object.values(dirtyBySection()).some(Boolean));
        const errors = computed(() => {
            const draft = store.draft();

            return draft ? validate(draft, store.original()) : {};
        });
        const hasErrors = computed(() => Object.keys(errors()).length > 0);
        /** An invalid field in a section that Save would send; other sections do not block it. */
        const hasBlockingErrors = computed(() => {
            const sections = dirtyBySection();

            return (Object.keys(errors()) as DotConfigurationField[]).some(
                (field) => sections[FIELD_SECTION[field]]
            );
        });

        return {
            dirtyBySection,
            dirty,
            errors,
            hasErrors,
            /** True while a save is running; the form is read-only meanwhile. */
            saving: computed(() => store.status() === ComponentStatus.SAVING),
            canSave: computed(
                () => dirty() && !hasBlockingErrors() && store.status() !== ComponentStatus.SAVING
            ),
            saveState: computed<DotConfigurationSaveState>(() => {
                if (store.status() === ComponentStatus.SAVING) {
                    return DotConfigurationSaveState.SAVING;
                }

                if (store.failedSection() && dirty()) {
                    return DotConfigurationSaveState.FAILED;
                }

                return dirty()
                    ? DotConfigurationSaveState.UNSAVED
                    : DotConfigurationSaveState.SAVED;
            }),
            timezones: globalStore.systemTimezones,
            systemTimezone: globalStore.systemTimezone
        };
    }),
    withMethods((store, globalStore = inject(GlobalStore)) => {
        const service = inject(DotCompanyConfigurationService);
        const httpErrorManager = inject(DotHttpErrorManagerService);
        const messageDisplayService = inject(DotMessageDisplayService);
        // The page's own toast stream, rendered by `<dot-toast>` in the shell, as in Users.
        const toastService = inject(MessageService);
        const dotMessageService = inject(DotMessageService);
        const navLogoService = inject(DotNavLogoService);
        const uiColorsService = inject(DotUiColorsService);
        const iframeService = inject(DotIframeService);
        const document = inject(DOCUMENT);

        /**
         * Applies saved branding to the admin around the portlet without a page reload: the
         * navbar logo, the theme colors (also re-applied inside legacy iframes) and the system
         * configuration other screens read.
         */
        function refreshAdminChrome(view: DotCompanyConfiguration): void {
            navLogoService.setLogo(view.navBarLogo ?? '');
            uiColorsService.setColors(document.documentElement, {
                primary: view.primaryColor ?? DEFAULT_COLORS.primary,
                secondary: view.secondaryColor ?? DEFAULT_COLORS.secondary,
                background: view.backgroundColor ?? DEFAULT_COLORS.background
            });
            iframeService.reloadColors();
            globalStore.loadSystemConfig();
        }

        /**
         * Bumped whenever the form is replaced wholesale (load, Cancel, Restore Defaults), so a
         * late answer that belongs to an earlier version of the form can tell and be dropped.
         */
        let formVersion = 0;

        function updateDraft(patch: (draft: DotConfigurationDraft) => DotConfigurationDraft): void {
            const draft = store.draft();

            if (draft) {
                patchState(store, { draft: patch(draft) });
            }
        }

        function saveRequest(
            section: DotConfigurationSection,
            draft: DotConfigurationDraft
        ): Observable<DotCompanyConfiguration> {
            switch (section) {
                case DotConfigurationSection.BRANDING:
                    return service.saveBranding(toBrandingForm(draft.branding));
                case DotConfigurationSection.AUTHENTICATION:
                    return service.saveAuthType(draft.authType);
                case DotConfigurationSection.LOCALE:
                    return service.saveLocale(toLocaleForm(draft.locale));
            }
        }

        /**
         * Takes the server's answer as the new stored state, and replaces the saved section of
         * the draft with what the server actually kept, which may differ from what was sent.
         * Sections not saved yet keep their edits.
         */
        function applySaved(section: DotConfigurationSection, view: DotCompanyConfiguration): void {
            const saved = toDraft(view);
            const draft = store.draft() ?? saved;

            patchState(store, {
                original: saved,
                adminSiteURL: view.adminSiteURL ?? null,
                keyDigest: view.keyDigest ?? store.keyDigest(),
                draft: {
                    branding:
                        section === DotConfigurationSection.BRANDING
                            ? saved.branding
                            : draft.branding,
                    authType:
                        section === DotConfigurationSection.AUTHENTICATION
                            ? saved.authType
                            : draft.authType,
                    locale: section === DotConfigurationSection.LOCALE ? saved.locale : draft.locale
                }
            });
        }

        return {
            /**
             * Loads the configuration and the admin UI locales the language can be set to. A
             * user the server refuses gets an access-denied state and keeps their session.
             *
             * A signed-in user known not to be an admin gets that state right away, without the
             * request: waiting for the server's 403 would flash the loading placeholders first.
             */
            load(): void {
                if (globalStore.loggedUser()?.admin === false) {
                    patchState(store, {
                        status: ComponentStatus.ERROR,
                        failedSection: null,
                        accessDenied: true
                    });

                    return;
                }

                patchState(store, {
                    status: ComponentStatus.LOADING,
                    failedSection: null,
                    accessDenied: false
                });

                forkJoin({
                    configuration: service.getConfiguration(),
                    adminLocales: service.getAdminLocales()
                })
                    .pipe(
                        take(1),
                        catchError((error: HttpErrorResponse) => {
                            // The configuration endpoints answer 401 to a signed-in user without
                            // the CMS Administrator role or the Configuration portlet; the request
                            // asks the admin UI not to sign them out, so it arrives here. A known
                            // admin cannot lack access, so their 401 is an expired session and
                            // goes to the global handler, which sends them to the login page.
                            const knownAdmin = globalStore.loggedUser()?.admin === true;
                            const accessDenied =
                                !knownAdmin &&
                                (error.status === HttpStatusCode.Unauthorized ||
                                    error.status === HttpStatusCode.Forbidden);

                            if (!accessDenied) {
                                httpErrorManager.handle(error);
                            }

                            patchState(store, { status: ComponentStatus.ERROR, accessDenied });

                            return EMPTY;
                        })
                    )
                    .subscribe(({ configuration, adminLocales }) => {
                        const draft = toDraft(configuration);

                        formVersion++;
                        patchState(store, {
                            status: ComponentStatus.LOADED,
                            original: draft,
                            adminSiteURL: configuration.adminSiteURL ?? null,
                            draft,
                            navBarLogoOverride: false,
                            clearedNavBarLogo: '',
                            keyDigest: configuration.keyDigest ?? '',
                            adminLocales
                        });
                    });
            },

            /** Edits branding and outbound email values in the form. Nothing is saved. */
            patchBranding(patch: Partial<DotConfigurationBranding>): void {
                updateDraft((draft) => ({ ...draft, branding: { ...draft.branding, ...patch } }));
            },

            /**
             * Ticks or unticks the navbar logo override. Unticking clears the navbar logo, so
             * the admin top bar goes back to the dotCMS logo on save; ticking it again puts back
             * the logo the untick cleared. Nothing is saved.
             */
            setNavBarLogoOverride(override: boolean): void {
                const navBarLogo = store.draft()?.branding.navBarLogo ?? '';

                if (!override) {
                    patchState(store, {
                        navBarLogoOverride: false,
                        clearedNavBarLogo: navBarLogo || store.clearedNavBarLogo()
                    });
                    updateDraft((draft) => ({
                        ...draft,
                        branding: { ...draft.branding, navBarLogo: '' }
                    }));

                    return;
                }

                const cleared = store.clearedNavBarLogo();
                patchState(store, { navBarLogoOverride: true, clearedNavBarLogo: '' });
                if (!navBarLogo && cleared) {
                    updateDraft((draft) => ({
                        ...draft,
                        branding: { ...draft.branding, navBarLogo: cleared }
                    }));
                }
            },

            /** Edits the authentication type in the form. Nothing is saved. */
            setAuthType(authType: DotCompanyAuthType): void {
                updateDraft((draft) => ({ ...draft, authType }));
            },

            /** Edits the language or time zone in the form. Nothing is saved. */
            patchLocale(patch: Partial<DotConfigurationLocale>): void {
                updateDraft((draft) => ({ ...draft, locale: { ...draft.locale, ...patch } }));
            },

            /** Throws away every edit and goes back to the values last stored on the server. */
            discard(): void {
                formVersion++;
                patchState(store, {
                    draft: store.original(),
                    failedSection: null,
                    navBarLogoOverride: false,
                    clearedNavBarLogo: ''
                });
            },

            /**
             * Puts the dotCMS defaults back in the form: the starter colors and login background,
             * no navbar logo override, and the stock dotCMS login logo. Nothing is saved until
             * Save is clicked.
             *
             * The stock logo is looked up on the server. When the instance has none, the login
             * logo is kept (it cannot be left empty) and the user is told; any other failure is
             * reported as an error.
             */
            restoreDefaults(): void {
                const version = ++formVersion;

                patchState(store, { navBarLogoOverride: false, clearedNavBarLogo: '' });
                updateDraft((draft) => ({
                    ...draft,
                    branding: {
                        ...draft.branding,
                        ...DOT_CONFIGURATION_DEFAULTS,
                        emailAddress: DOT_CONFIGURATION_OUTBOUND_DEFAULTS.emailAddress,
                        portalURL: store.adminSiteURL()
                            ? draft.branding.portalURL
                            : DOT_CONFIGURATION_OUTBOUND_DEFAULTS.portalURL,
                        navBarLogo: ''
                    },
                    locale: { ...DOT_CONFIGURATION_LOCALE_DEFAULTS },
                    authType: DOT_CONFIGURATION_AUTH_TYPE_DEFAULT
                }));

                service
                    .getDotcmsLogo()
                    .pipe(
                        take(1),
                        catchError((error: HttpErrorResponse) => {
                            if (error.status === HttpStatusCode.NotFound) {
                                messageDisplayService.push({
                                    life: 5000,
                                    severity: DotMessageSeverity.INFO,
                                    message: dotMessageService.get(
                                        'configuration.restore-defaults.login-logo-kept'
                                    ),
                                    type: DotMessageType.SIMPLE_MESSAGE
                                });
                            } else {
                                httpErrorManager.handle(error);
                            }

                            return EMPTY;
                        })
                    )
                    .subscribe((loginScreenLogo) => {
                        // Cancel or a reload may have replaced the form while this was in flight.
                        if (version === formVersion) {
                            updateDraft((draft) => ({
                                ...draft,
                                branding: { ...draft.branding, loginScreenLogo }
                            }));
                        }
                    });
            },

            /**
             * Sends every modified section, one after another in {@link SECTION_SAVE_ORDER}.
             * They are never sent in parallel: branding and authentication each rewrite the whole
             * company record, so concurrent saves could overwrite each other. The first failure
             * stops the sequence; the sections already saved stay saved, and the failed one and
             * the rest keep their edits. A toast confirms the save once every section is saved.
             */
            save(): void {
                const draft = store.draft();

                if (!draft || !store.canSave()) {
                    return;
                }

                const sections = SECTION_SAVE_ORDER.filter(
                    (section) => store.dirtyBySection()[section]
                );

                patchState(store, { status: ComponentStatus.SAVING, failedSection: null });

                from(sections)
                    .pipe(
                        concatMap((section) =>
                            saveRequest(section, store.draft() ?? draft).pipe(
                                tap((view) => {
                                    applySaved(section, view);

                                    if (section === DotConfigurationSection.BRANDING) {
                                        refreshAdminChrome(view);
                                    }

                                    // The server changed its default time zone; screens such as
                                    // Edit Content's date fields read it from the system config.
                                    if (section === DotConfigurationSection.LOCALE) {
                                        globalStore.loadSystemConfig();
                                    }
                                }),
                                catchError((error) => {
                                    httpErrorManager.handle(error);
                                    patchState(store, { failedSection: section });

                                    return throwError(() => error);
                                })
                            )
                        ),
                        // Completes only when every section was saved: a failure errors first.
                        tap({
                            complete: () =>
                                toastService.add({
                                    severity: 'success',
                                    summary: dotMessageService.get('configuration.save.success'),
                                    detail: dotMessageService.get(
                                        'configuration.save.success.detail'
                                    ),
                                    life: SAVE_TOAST_LIFE
                                })
                        }),
                        catchError(() => EMPTY),
                        finalize(() => patchState(store, { status: ComponentStatus.LOADED }))
                    )
                    .subscribe();
            },

            /**
             * Replaces the company key right away; not part of Save. The caller must have
             * confirmed it: Apps secrets are reset and push-publishing endpoint keys are
             * re-encrypted.
             */
            regenerateKey(): void {
                // The key cannot be restored, so a second request while one is running is
                // dropped rather than rotating the key twice.
                if (store.regeneratingKey()) {
                    return;
                }

                patchState(store, { regeneratingKey: true });

                service
                    .regenerateKey()
                    .pipe(
                        take(1),
                        catchError((error) => {
                            httpErrorManager.handle(error);

                            return EMPTY;
                        }),
                        finalize(() => patchState(store, { regeneratingKey: false }))
                    )
                    .subscribe((keyDigest) => {
                        patchState(store, { keyDigest });
                        messageDisplayService.push({
                            life: 5000,
                            severity: DotMessageSeverity.SUCCESS,
                            message: dotMessageService.get('configuration.regenerate-key.success'),
                            type: DotMessageType.SIMPLE_MESSAGE
                        });
                    });
            }
        };
    }),
    withHooks({
        onInit(store) {
            store.load();
        }
    })
);

/* eslint-disable @typescript-eslint/no-explicit-any */
import {
    patchState,
    signalStore,
    signalStoreFeature,
    withMethods,
    withState,
    WritableStateSource
} from '@ngrx/signals';
import { createServiceFactory, SpectatorService, SpyObject } from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { afterEach, Mock, vi } from 'vitest';

import { fakeAsync, tick } from '@angular/core/testing';

import { DialogService, DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';

import {
    DotContentletService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotMessageService,
    DotWorkflowsActionsService,
    DotWorkflowService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentlet,
    DotCMSContentletWorkflowActions,
    DotCMSContentType,
    DotLanguage
} from '@dotcms/dotcms-models';
import { MOCK_SINGLE_WORKFLOW_ACTIONS } from '@dotcms/utils-testing';

import { withLocales } from './locales.feature';

import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EDIT_CONTENT_HOST, EditContentHost } from '../../../services/host/edit-content-host.model';
import { MOCK_WORKFLOW_DATA } from '../../../utils/edit-content.mock';
import { CONTENT_TYPE_MOCK } from '../../../utils/mocks';
import { rememberWorkflowScheme } from '../../../utils/workflows.utils';
import { initialRootState } from '../../edit-content.store';

const MOCK_LANGUAGES = [
    { id: 1, isoCode: 'en-us', translated: true },
    { id: 2, isoCode: 'es-es', translated: true },
    { id: 3, isoCode: 'it-it', translated: false }
] as DotLanguage[];

const SYSTEM_LANGUAGES = [
    { id: 1, isoCode: 'en-us', defaultLanguage: false },
    { id: 2, isoCode: 'it-it', defaultLanguage: true }
] as DotLanguage[];

const withTest = () =>
    signalStoreFeature(
        withState(initialRootState),
        withMethods((store) => ({
            updateContent: (content) => {
                patchState(store, { contentlet: content });
            },
            setContentType: (contentType: DotCMSContentType) => {
                patchState(store, { contentType });
            }
        }))
    );

const Store = signalStore({ providedIn: 'root' }, withTest(), withLocales());

/** One `vi.fn()` per host method; `Pick` fails to compile if a name is not on the host. */
type HostMocks = { [K in keyof EditContentHost]-?: Mock };

/**
 * The host methods these tests stub. `reportUrlLanguage` is optional, as on the host, so a test can
 * remove it to check a host that has no URL.
 */
type MockHost = Pick<
    HostMocks,
    | 'reloadContent'
    | 'resolveIdentity'
    | 'reportSaved'
    | 'setContentTitle'
    | 'addBreadcrumb'
    | 'goToSavedContent'
    | 'leaveDeletedContent'
    | 'goToRestoredVersion'
> &
    Partial<Pick<HostMocks, 'reportUrlLanguage'>>;

describe('LocalesFeature', () => {
    let spectator: SpectatorService<any>;

    let store: InstanceType<typeof Store>;
    let dotLanguagesService: SpyObject<DotLanguagesService>;
    let dotContentletService: SpyObject<DotContentletService>;
    let dotEditContentService: SpyObject<DotEditContentService>;
    let dialogService: SpyObject<DialogService>;
    let workflowActionService: SpyObject<DotWorkflowsActionsService>;

    // Locale reloads are delegated to the host (router vs in-place is its call).
    const mockHost: MockHost = {
        reloadContent: vi.fn(),
        reportUrlLanguage: vi.fn(),
        resolveIdentity: vi.fn().mockReturnValue({}),
        reportSaved: vi.fn(),
        setContentTitle: vi.fn(),
        addBreadcrumb: vi.fn(),
        goToSavedContent: vi.fn(),
        leaveDeletedContent: vi.fn(),
        goToRestoredVersion: vi.fn()
    };

    const createStore = createServiceFactory({
        service: Store,
        mocks: [
            DotLanguagesService,
            DotContentletService,
            DotHttpErrorManagerService,
            DotEditContentService,
            DotMessageService,
            DialogService,
            DynamicDialogConfig,
            DynamicDialogRef,
            DotWorkflowsActionsService,
            DotWorkflowService
        ],
        providers: [{ provide: EDIT_CONTENT_HOST, useValue: mockHost }]
    });

    beforeEach(() => {
        Object.values(mockHost).forEach((fn) => fn?.mockClear());
        mockHost.resolveIdentity.mockReturnValue({});
        spectator = createStore();
        store = spectator.service;
        dotLanguagesService = spectator.inject(DotLanguagesService);
        dotContentletService = spectator.inject(DotContentletService);
        dotEditContentService = spectator.inject(DotEditContentService);
        dialogService = spectator.inject(DialogService);
        workflowActionService = spectator.inject(DotWorkflowsActionsService);

        workflowActionService.getDefaultActions.mockReturnValue(of(MOCK_SINGLE_WORKFLOW_ACTIONS));
    });

    it('should load locales when a new contentlet is loaded', fakeAsync(() => {
        dotContentletService.getLanguages.mockReturnValue(of(MOCK_LANGUAGES));
        dotLanguagesService.getDefault.mockReturnValue(of(MOCK_LANGUAGES[1]));

        expect(store.localesStatus().status).toEqual(ComponentStatus.INIT);

        store.updateContent({ identifier: '123' } as DotCMSContentlet);

        spectator.flushEffects();

        expect(dotContentletService.getLanguages).toHaveBeenCalledWith('123');
        expect(dotLanguagesService.getDefault).toHaveBeenCalledTimes(1);
        expect(store.localesStatus().status).toEqual(ComponentStatus.LOADED);
        expect(store.locales()).toEqual(MOCK_LANGUAGES);
        // #38858 typing: "no error" is null, as in every other status slice, not ''.
        expect(store.localesStatus().error).toBeNull();
    }));

    it('should load system locales when there is no contentlet', fakeAsync(() => {
        dotLanguagesService.get.mockReturnValue(of(SYSTEM_LANGUAGES));

        store.loadSystemLocales();
        tick();

        expect(dotLanguagesService.get).toHaveBeenCalledTimes(1);
        expect(store.localesStatus().status).toEqual(ComponentStatus.LOADED);
        expect(store.locales()).toEqual(SYSTEM_LANGUAGES);
        expect(store.systemDefaultLocale()).toEqual(SYSTEM_LANGUAGES[1]);
        expect(store.currentLocale()).toEqual(SYSTEM_LANGUAGES[1]);
        expect(store.localesStatus().error).toBeNull();
    }));

    // A create opened from Content Drive starts in the language its list is filtered by, so the new
    // content shows in that list once saved (#37759, FR-003).
    describe('starting language of new content', () => {
        it('starts in the language the host asks for', fakeAsync(() => {
            mockHost.resolveIdentity.mockReturnValue({ contentTypeId: 'Blog', languageId: 1 });
            dotLanguagesService.get.mockReturnValue(of(SYSTEM_LANGUAGES));

            store.loadSystemLocales();
            tick();

            expect(store.currentLocale()).toEqual(SYSTEM_LANGUAGES[0]);
            // The system default is still known, for whatever compares against it.
            expect(store.systemDefaultLocale()).toEqual(SYSTEM_LANGUAGES[1]);
        }));

        it('falls back to the default when the asked-for language is not a system language', fakeAsync(() => {
            mockHost.resolveIdentity.mockReturnValue({ contentTypeId: 'Blog', languageId: 99 });
            dotLanguagesService.get.mockReturnValue(of(SYSTEM_LANGUAGES));

            store.loadSystemLocales();
            tick();

            expect(store.currentLocale()).toEqual(SYSTEM_LANGUAGES[1]);
        }));

        it('starts in the default when the host asks for no language', fakeAsync(() => {
            mockHost.resolveIdentity.mockReturnValue({ contentTypeId: 'Blog' });
            dotLanguagesService.get.mockReturnValue(of(SYSTEM_LANGUAGES));

            store.loadSystemLocales();
            tick();

            expect(store.currentLocale()).toEqual(SYSTEM_LANGUAGES[1]);
        }));
    });

    describe('when there is switch of locale', () => {
        beforeEach(() => {
            const mockContentlet = { inode: '456', languageId: 2 } as DotCMSContentlet;
            dotEditContentService.getContentById.mockReturnValue(of(mockContentlet));
            dotContentletService.getLanguages.mockReturnValue(of(MOCK_LANGUAGES));
            dotLanguagesService.getDefault.mockReturnValue(of(MOCK_LANGUAGES[0]));
            store.updateContent({ identifier: '123', languageId: 1 } as DotCMSContentlet);
        });

        // The remembered scheme lives in localStorage: clear it whatever a test does.
        afterEach(() => localStorage.clear());

        it('should delegate a translated-locale switch to the host', fakeAsync(() => {
            spectator.flushEffects();
            store.switchLocale(MOCK_LANGUAGES[1]);
            spectator.flushEffects();

            expect(dotEditContentService.getContentById).toHaveBeenCalledWith({
                id: '123',
                languageId: 2
            });

            // The host decides router vs in-place reload; the feature just states
            // the intent with the resolved inode and its language (#37759, T124).
            expect(mockHost.reloadContent).toHaveBeenCalledWith('456', 2);
        }));

        it('should open dialog and update state for untranslated locale doing populate copy', fakeAsync(() => {
            vi.spyOn(dialogService, 'open').mockReturnValue({
                onClose: of('populate')
            } as DynamicDialogRef);

            spectator.flushEffects();
            store.switchLocale(MOCK_LANGUAGES[2]);

            tick();

            expect(dialogService.open).toHaveBeenCalledTimes(1);

            const expectedContentlet = {
                identifier: '123',
                languageId: 1,
                inode: undefined,
                locked: false,
                lockedBy: undefined
            } as DotCMSContentlet;

            expect(store.currentLocale()).toEqual(MOCK_LANGUAGES[2]);
            expect(store.initialContentletState()).toEqual('copy');
            expect(store.contentlet()).toEqual(expectedContentlet);
            expect(store.lastTask()).toEqual(null);
            expect(store.isManualTranslation()).toBe(false);
        }));

        // The schemes assigned to the type come with the content type, so a translation copy
        // adds no request; the assign options load only when the type has none (#38648).
        it('should not load the workflow schemes of the type for a translation copy', fakeAsync(() => {
            vi.spyOn(dialogService, 'open').mockReturnValue({
                onClose: of('populate')
            } as DynamicDialogRef);

            spectator.flushEffects();
            store.switchLocale(MOCK_LANGUAGES[2]);
            tick();

            expect(store.initialContentletState()).toEqual('copy');
            expect(
                spectator.inject(DotWorkflowService).getSchemaContentType
            ).not.toHaveBeenCalled();
        }));

        // Developer review 2026-12-01 (AC-011): a translation copy pre-selects the remembered scheme.
        it('should pre-select the remembered scheme for a translation copy', fakeAsync(() => {
            const twoSchemes: DotCMSContentletWorkflowActions[] = MOCK_WORKFLOW_DATA.map(
                (data) => ({
                    ...data,
                    action: { ...data.action, owner: undefined, metadata: undefined }
                })
            );
            const blogsId = twoSchemes[1].scheme.id;
            rememberWorkflowScheme(CONTENT_TYPE_MOCK.id, blogsId);
            store.setContentType(CONTENT_TYPE_MOCK);
            workflowActionService.getDefaultActions.mockReturnValue(of(twoSchemes));
            vi.spyOn(dialogService, 'open').mockReturnValue({
                onClose: of('populate')
            } as DynamicDialogRef);

            spectator.flushEffects();
            store.switchLocale(MOCK_LANGUAGES[2]);
            tick();

            expect(store.initialContentletState()).toEqual('copy');
            expect(store.currentSchemeId()).toBe(blogsId);
        }));

        // #38858 defect 6: a new translation starts on the first tab, whichever tab was shown.
        it.each(['populate', 'manual'])(
            'should open the first tab for a %s copy to an untranslated locale',
            fakeAsync((copyType: string) => {
                vi.spyOn(dialogService, 'open').mockReturnValue({
                    onClose: of(copyType)
                } as DynamicDialogRef);
                patchState(store as unknown as WritableStateSource<object>, {
                    activeTab: 2
                });

                spectator.flushEffects();
                store.switchLocale(MOCK_LANGUAGES[2]);
                tick();

                expect(store.activeTab()).toBe(0);
            })
        );

        it('should open dialog, update state for untranslated locale doing manual copy', fakeAsync(() => {
            vi.spyOn(dialogService, 'open').mockReturnValue({
                onClose: of('manual')
            } as DynamicDialogRef);

            spectator.flushEffects();
            store.switchLocale(MOCK_LANGUAGES[2]);

            tick();

            expect(dialogService.open).toHaveBeenCalledTimes(1);

            expect(store.contentlet()).toEqual(null);
            expect(store.isManualTranslation()).toBe(true);
        }));

        // The URL names the new translation's language as soon as the author confirms, so a
        // refresh or a shared link reopens it instead of the source language.
        describe('the URL language', () => {
            it('names the new language when the author confirms a populate copy', fakeAsync(() => {
                vi.spyOn(dialogService, 'open').mockReturnValue({
                    onClose: of('populate')
                } as DynamicDialogRef);

                spectator.flushEffects();
                store.switchLocale(MOCK_LANGUAGES[2]);
                tick();

                expect(mockHost.reportUrlLanguage).toHaveBeenCalledTimes(1);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledWith(MOCK_LANGUAGES[2].id, true);
            }));

            it('names the new language when the author confirms a manual start', fakeAsync(() => {
                vi.spyOn(dialogService, 'open').mockReturnValue({
                    onClose: of('manual')
                } as DynamicDialogRef);

                spectator.flushEffects();
                store.switchLocale(MOCK_LANGUAGES[2]);
                tick();

                expect(mockHost.reportUrlLanguage).toHaveBeenCalledTimes(1);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledWith(MOCK_LANGUAGES[2].id, true);
            }));

            it('points the URL back at the language on screen when the dialog is dismissed', fakeAsync(() => {
                vi.spyOn(dialogService, 'open').mockReturnValue({
                    onClose: of(undefined)
                } as DynamicDialogRef);

                spectator.flushEffects();
                // An existing, saved version is on screen.
                patchState(store as unknown as WritableStateSource<object>, {
                    initialContentletState: 'existing'
                });
                const shownLocale = store.currentLocale();
                const shownContentlet = store.contentlet();
                store.switchLocale(MOCK_LANGUAGES[2]);
                tick();

                expect(shownLocale).toEqual(MOCK_LANGUAGES[0]);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledTimes(1);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledWith(shownLocale?.id, false);
                // Nothing else moves: the editor stays on the version it shows.
                expect(store.currentLocale()).toEqual(shownLocale);
                expect(store.contentlet()).toEqual(shownContentlet);
                expect(store.initialContentletState()).toEqual('existing');
                expect(workflowActionService.getDefaultActions).not.toHaveBeenCalled();
            }));

            // On screen is a new, unsaved translation: dismissing a second switch keeps its
            // language in the URL as pending, or a refresh would open the source language.
            it('keeps an unsaved translation pending in the URL when a second switch is dismissed', fakeAsync(() => {
                const onClose = new Subject<string | undefined>();
                vi.spyOn(dialogService, 'open').mockReturnValue({
                    onClose: onClose.asObservable()
                } as DynamicDialogRef);
                const otherUntranslated = {
                    id: 4,
                    isoCode: 'ja-jp',
                    translated: false
                } as DotLanguage;

                spectator.flushEffects();
                store.switchLocale(MOCK_LANGUAGES[2]);
                onClose.next('populate');
                tick();
                store.switchLocale(otherUntranslated);
                onClose.next(undefined);
                tick();

                expect(store.currentLocale()).toEqual(MOCK_LANGUAGES[2]);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledTimes(2);
                expect(mockHost.reportUrlLanguage).toHaveBeenLastCalledWith(
                    MOCK_LANGUAGES[2].id,
                    true
                );
            }));

            // New content has no saved version in any language, so its language stays pending.
            it('keeps the language of new content pending when the dialog is dismissed', fakeAsync(() => {
                vi.spyOn(dialogService, 'open').mockReturnValue({
                    onClose: of(undefined)
                } as DynamicDialogRef);

                spectator.flushEffects();
                patchState(store as unknown as WritableStateSource<object>, {
                    initialContentletState: 'new'
                });
                const shownLocale = store.currentLocale();
                store.switchLocale(MOCK_LANGUAGES[2]);
                tick();

                expect(shownLocale).toEqual(MOCK_LANGUAGES[0]);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledTimes(1);
                expect(mockHost.reportUrlLanguage).toHaveBeenCalledWith(shownLocale?.id, true);
            }));

            it('still switches when the host has no URL to report to', fakeAsync(() => {
                const reportUrlLanguage = mockHost.reportUrlLanguage;
                delete mockHost.reportUrlLanguage;

                try {
                    vi.spyOn(dialogService, 'open').mockReturnValue({
                        onClose: of('manual')
                    } as DynamicDialogRef);

                    spectator.flushEffects();
                    expect(() => {
                        store.switchLocale(MOCK_LANGUAGES[2]);
                        tick();
                    }).not.toThrow();

                    expect(store.currentLocale()).toEqual(MOCK_LANGUAGES[2]);
                    expect(store.isManualTranslation()).toBe(true);
                } finally {
                    mockHost.reportUrlLanguage = reportUrlLanguage;
                }
            }));

            it('leaves a translated switch to the host reload', fakeAsync(() => {
                spectator.flushEffects();
                store.switchLocale(MOCK_LANGUAGES[1]);
                spectator.flushEffects();
                tick();

                expect(mockHost.reloadContent).toHaveBeenCalledWith('456', 2);
                expect(mockHost.reportUrlLanguage).not.toHaveBeenCalled();
            }));
        });

        it('should reset isManualTranslation to false when switching to a translated locale', fakeAsync(() => {
            vi.spyOn(dialogService, 'open').mockReturnValue({
                onClose: of('manual')
            } as DynamicDialogRef);

            spectator.flushEffects();
            store.switchLocale(MOCK_LANGUAGES[2]);
            tick();

            expect(store.isManualTranslation()).toBe(true);

            store.switchLocale(MOCK_LANGUAGES[1]);
            tick();

            expect(store.isManualTranslation()).toBe(false);
        }));
    });
});

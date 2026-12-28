import {
    patchState,
    signalStore,
    withFeature,
    withState,
    WritableStateSource
} from '@ngrx/signals';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { ActivatedRoute, Router } from '@angular/router';

import {
    DotExperimentsService,
    DotLanguagesService,
    DotPageLayoutService,
    DotPropertiesService,
    DotWorkflowActionsFireService
} from '@dotcms/data-access';
import {
    DEFAULT_VARIANT_ID,
    DotExperiment,
    DotLanguage,
    EXPERIMENT_RETURN_PARAM
} from '@dotcms/dotcms-models';
import { withFlags } from '@dotcms/store';
import { UVE_MODE } from '@dotcms/types';
import { WINDOW } from '@dotcms/utils';

import { withPageApi } from './withPageApi';

import {
    DotPageApiParams,
    DotPageApiService
} from '../../../services/dot-page-api/dot-page-api.service';
import { UveIframeMessengerService } from '../../../services/iframe-messenger/uve-iframe-messenger.service';
import { PERSONA_KEY } from '../../../shared/consts';
import { UVE_STATUS } from '../../../shared/enums';
import { MOCK_RESPONSE_HEADLESS, ACTION_PAYLOAD_MOCK } from '../../../shared/mocks';
import { SaveStylePropertiesPayload } from '../../../shared/models';
import { IframeAccessMode, UVEState } from '../../models';
import { createInitialUVEState } from '../../testing/mocks';
import { withPage } from '../page/withPage';

const pageParamsBase = {
    url: 'test-url',
    language_id: '1',
    [PERSONA_KEY]: 'dot:persona',
    mode: UVE_MODE.EDIT
};

// Deliberately omits a `url` variable: exercises the legacy-client branch where
// pageLoad assumes the stored request belongs to the page currently loaded
// (falls back to comparing against the previous pageParams.url).
const graphqlRequestWithoutUrl = {
    query: '{ page { url } }',
    variables: { depth: '1', language_id: '1' }
};

function buildTestStore() {
    return signalStore(
        { protectedState: false },
        withState<UVEState>(createInitialUVEState({ pageParams: pageParamsBase })),
        withFlags([]),
        withPage(),
        withFeature((store) =>
            withPageApi({
                resetClientConfiguration: () => store.resetClientConfiguration(),
                markPageLoading: () => store.markPageLoading(),
                resetRequestMetadata: () => store.resetRequestMetadata(),
                requestMetadata: () => store.requestMetadata(),
                $requestWithParams: store.$requestWithParams,
                setPageAsset: (payload) => store.setPageAsset(payload),
                rollbackPageAssetResponse: () => store.rollbackPageAssetResponse(),
                addHistory: (response) => store.addToHistory(response),
                resetHistoryToCurrent: () => store.resetHistoryToCurrent(),
                pageAsset: () => store.pageAsset()
            })
        )
    );
}

describe('withPageApi', () => {
    let spectator: SpectatorService<InstanceType<ReturnType<typeof buildTestStore>>>;
    let store: InstanceType<ReturnType<typeof buildTestStore>>;

    const getSpy = vi.fn((_params?: unknown) => of(MOCK_RESPONSE_HEADLESS));
    const getGraphQLPageSpy = vi.fn((_params?: unknown) =>
        of({
            pageAsset: MOCK_RESPONSE_HEADLESS,
            content: { source: 'graphql' }
        })
    );

    /** The system languages: 1 and 2. */
    const listLanguagesSpy = vi.fn(() => of([{ id: 1 }, { id: 2 }] as DotLanguage[]));

    const createService = createServiceFactory({
        service: buildTestStore(),
        providers: [
            mockProvider(Router),
            mockProvider(ActivatedRoute),
            mockProvider(DotPropertiesService, {
                getFeatureFlags: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotExperimentsService, {
                getById: vi.fn().mockReturnValue(of(null))
            }),
            mockProvider(DotLanguagesService, {
                list: listLanguagesSpy,
                getLanguagesUsedPage: vi.fn().mockReturnValue(of([]))
            }),
            mockProvider(DotPageLayoutService, {
                save: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(UveIframeMessengerService, {
                sendPageData: vi.fn(),
                reloadPage: vi.fn()
            }),
            {
                provide: WINDOW,
                useValue: {
                    location: {
                        origin: 'https://editor.dotcms.com'
                    }
                }
            },
            mockProvider(DotWorkflowActionsFireService, {
                saveContentlet: vi.fn().mockReturnValue(of({}))
            }),
            {
                provide: DotPageApiService,
                useValue: {
                    get: getSpy,
                    getGraphQLPage: getGraphQLPageSpy,
                    save: vi.fn().mockReturnValue(of({})),
                    saveStyleProperties: vi.fn().mockReturnValue(of({}))
                }
            }
        ]
    });

    beforeEach(() => {
        vi.clearAllMocks();
        spectator = createService();
        store = spectator.service;
        spectator.flushEffects();
    });

    /**
     * The merge is what makes this editor feel like one screen: language, persona and mode follow
     * the editor from page to page. The experiment params are not the editor's, they are the
     * page's, and they were following too.
     */
    describe('pageLoad – what a different page keeps', () => {
        const onAVariant = () =>
            patchState(store as unknown as WritableStateSource<UVEState>, {
                pageParams: {
                    ...pageParamsBase,
                    variantName: 'variant-b',
                    experimentId: 'exp-1',
                    [EXPERIMENT_RETURN_PARAM]: 'portlet'
                }
            });

        /** What the Page API was actually asked for, typed so the assertions can read it. */
        const askedFor = () => getSpy.mock.calls.at(-1)?.[0] as DotPageApiParams;

        it('should drop the experiment params when the page changes', () => {
            onAVariant();

            store.pageLoad({ url: 'another-page' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['url']).toBe('another-page');
            expect(asked['variantName']).toBeUndefined();
            expect(asked['experimentId']).toBeUndefined();
            expect(asked[EXPERIMENT_RETURN_PARAM]).toBeUndefined();
        });

        /**
         * The variant round trip reloads the *same* page to take the variant off, and the panel's
         * own screens reload it to change language. Dropping on every load would make the editor
         * unable to stay on a variant at all.
         */
        it('should keep them when the same page is loaded again', () => {
            onAVariant();

            store.pageLoad({ language_id: '2' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['variantName']).toBe('variant-b');
            expect(asked['experimentId']).toBe('exp-1');
        });

        it("should still carry the editor's own params to the new page", () => {
            onAVariant();

            store.pageLoad({ url: 'another-page' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('1');
            expect(asked['mode']).toBe(UVE_MODE.EDIT);
        });
    });

    /**
     * Sites built before `language_id` switch language with `?com.dotmarketing.htmlpage.language=`
     * links. The server reads that parameter before `language_id`, so while it sits in the editor's
     * params every load renders its language, whatever language the editor asks for (#38902).
     */
    describe('pageLoad – the legacy language parameter', () => {
        const LEGACY_LANGUAGE = 'com.dotmarketing.htmlpage.language';

        const askedFor = () => getSpy.mock.calls.at(-1)?.[0] as DotPageApiParams;

        const fromNothing = () =>
            patchState(store as unknown as WritableStateSource<UVEState>, { pageParams: null });

        it('should switch to the language of a site link that carries it', () => {
            store.pageLoad({ url: 'another-page', [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('2');
            expect(asked[LEGACY_LANGUAGE]).toBeUndefined();
        });

        it('should take precedence over language_id on a first load from the editor URL', () => {
            fromNothing();

            store.pageLoad({ ...pageParamsBase, language_id: '1', [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('2');
            expect(asked[LEGACY_LANGUAGE]).toBeUndefined();
            expect(store.pageParams()?.[LEGACY_LANGUAGE]).toBeUndefined();
        });

        it('should not bring it back when the page is reloaded in another language', () => {
            fromNothing();
            store.pageLoad({ ...pageParamsBase, language_id: '1', [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            // What picking another language in the toolbar does.
            store.pageLoad({ language_id: '1' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('1');
            expect(asked[LEGACY_LANGUAGE]).toBeUndefined();
        });

        it('should drop an empty one and keep the current language', () => {
            store.pageLoad({ [LEGACY_LANGUAGE]: '' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('1');
            expect(LEGACY_LANGUAGE in asked).toBe(false);
        });

        it.each(['abc', '0', '-1', '2.5'])(
            'should drop an invalid one (%s) and keep the current language',
            (value) => {
                store.pageLoad({ [LEGACY_LANGUAGE]: value });
                spectator.flushEffects();

                const asked = askedFor();
                expect(asked['language_id']).toBe('1');
                expect(LEGACY_LANGUAGE in asked).toBe(false);
            }
        );

        /**
         * The server ignores a legacy id that is not a language and renders the current one, but
         * answers an unknown `language_id` with an error, so such an id must not become one.
         */
        it('should drop one that is not a language and keep the current language', () => {
            store.pageLoad({ [LEGACY_LANGUAGE]: '99' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('1');
            expect(LEGACY_LANGUAGE in asked).toBe(false);
        });

        it('should drop it and still load the page when the languages cannot be read', () => {
            listLanguagesSpy.mockReturnValueOnce(throwError(() => new Error('languages down')));

            store.pageLoad({ [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('1');
            expect(LEGACY_LANGUAGE in asked).toBe(false);
        });

        /**
         * The editor's toolbar reads the page params as soon as the editor opens. Reading the
         * languages must not leave a first load without them.
         */
        it('should hold the params, with only the language the request names, while the languages are read on a first load', () => {
            const languages$ = new Subject<DotLanguage[]>();
            listLanguagesSpy.mockReturnValueOnce(languages$);
            fromNothing();

            store.pageLoad({ ...pageParamsBase, language_id: '1', [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            // Not the legacy id yet: it is unchecked, and a load that interrupts this one would
            // send it to the Page API.
            expect(store.pageParams()).toEqual(expect.objectContaining({ language_id: '1' }));
            expect(store.pageParams()?.[LEGACY_LANGUAGE]).toBeUndefined();

            languages$.next([{ id: 1 }, { id: 2 }] as DotLanguage[]);
            spectator.flushEffects();

            expect(askedFor()['language_id']).toBe('2');
        });

        /**
         * A first load holds the id it asks for while the languages are read. When that id turns
         * out not to be a language, the guess must go too, or the Page API is asked for it.
         */
        it('should not keep the id it asked for on a first load when it is not a language', () => {
            fromNothing();

            store.pageLoad({ url: 'test-url', mode: UVE_MODE.EDIT, [LEGACY_LANGUAGE]: '99' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBeUndefined();
            expect(LEGACY_LANGUAGE in asked).toBe(false);
            expect(store.pageParams()?.language_id).toBeUndefined();
        });

        it('should not keep the id it asked for on a first load when the languages cannot be read', () => {
            listLanguagesSpy.mockReturnValueOnce(throwError(() => new Error('languages down')));
            fromNothing();

            store.pageLoad({ url: 'test-url', mode: UVE_MODE.EDIT, [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            expect(askedFor()['language_id']).toBeUndefined();
        });

        it('should not send an unchecked id when a later load interrupts a first load', () => {
            const languages$ = new Subject<DotLanguage[]>();
            listLanguagesSpy.mockReturnValueOnce(languages$);
            fromNothing();

            store.pageLoad({ ...pageParamsBase, language_id: '1', [LEGACY_LANGUAGE]: '99' });
            store.pageLoad({ [PERSONA_KEY]: 'other-persona' });
            spectator.flushEffects();

            expect(askedFor()['language_id']).toBe('1');
        });

        /**
         * A first load decides whether a stored client request is this page's from the stored
         * params. Holding them early must not make another page's request look like this one's.
         */
        it("should drop another page's client request on a first load that carries it", () => {
            store.setCustomClient(graphqlRequestWithoutUrl);
            fromNothing();

            store.pageLoad({ ...pageParamsBase, [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            expect(store.requestMetadata()).toBeNull();
            expect(getGraphQLPageSpy).not.toHaveBeenCalled();
            expect(askedFor()['language_id']).toBe('2');
        });

        it.each(['02', '+2', ' 2 '])(
            'should read %s as language 2, as the server does',
            (value) => {
                store.pageLoad({ [LEGACY_LANGUAGE]: value });
                spectator.flushEffects();

                expect(askedFor()['language_id']).toBe('2');
            }
        );

        it('should let a later load win while the languages are still being read', () => {
            const languages$ = new Subject<DotLanguage[]>();
            listLanguagesSpy.mockReturnValueOnce(languages$);

            store.pageLoad({ [LEGACY_LANGUAGE]: '2' });
            store.pageLoad({ url: 'another-page' });
            spectator.flushEffects();
            languages$.next([{ id: 1 }, { id: 2 }] as DotLanguage[]);
            spectator.flushEffects();

            expect(getSpy).toHaveBeenCalledTimes(1);
            expect(askedFor()['url']).toBe('another-page');
            expect(askedFor()['language_id']).toBe('1');
        });

        it('should take precedence over language_id on a page already loaded', () => {
            store.pageLoad({ url: 'another-page', language_id: '1', [LEGACY_LANGUAGE]: '2' });
            spectator.flushEffects();

            const asked = askedFor();
            expect(asked['language_id']).toBe('2');
            expect(asked[LEGACY_LANGUAGE]).toBeUndefined();
        });

        it('should not read the languages when a load does not carry it', () => {
            store.pageLoad({ language_id: '2' });
            spectator.flushEffects();

            expect(listLanguagesSpy).not.toHaveBeenCalled();
        });
    });

    describe('pageLoad – fetch vs GraphQL', () => {
        it('should use the injected window origin when computing iframe access mode in pageUpdateParams', () => {
            store.pageUpdateParams({
                clientHost: 'https://editor.dotcms.com/headless'
            });

            expect(store.iframeAccessMode()).toBe(IframeAccessMode.LOCAL);
        });

        it('should use regular get(pageParams) when requestMetadata is null', () => {
            expect(store.requestMetadata()).toBeNull();

            store.pageLoad({ language_id: '1' });
            spectator.flushEffects();

            expect(getSpy).toHaveBeenCalledWith(
                expect.objectContaining({
                    ...pageParamsBase,
                    language_id: '1'
                })
            );
            expect(getGraphQLPageSpy).not.toHaveBeenCalled();
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should use getGraphQLPage when requestMetadata is set', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);
            expect(store.requestMetadata()).toEqual(graphqlRequestWithoutUrl);

            store.pageLoad({ language_id: '2' });
            spectator.flushEffects();

            expect(getGraphQLPageSpy).toHaveBeenCalled();
            expect(getSpy).not.toHaveBeenCalled();
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should pass merged params to getGraphQLPage via $requestWithParams', () => {
            store.setCustomClient({ query: 'query', variables: { depth: '1' } });
            store.pageUpdateParams({ language_id: '3' });

            store.pageLoad({});
            spectator.flushEffects();

            expect(getGraphQLPageSpy).toHaveBeenCalledWith(
                expect.objectContaining({
                    query: 'query',
                    variables: expect.objectContaining({
                        depth: '1',
                        // $requestWithParams merges pageParams into variables (friendly keys)
                        languageId: '3',
                        url: 'test-url'
                    })
                })
            );
        });

        it('should set page asset with content when GraphQL response includes content', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);

            store.pageLoad({});
            spectator.flushEffects();

            const response = store.pageAssetResponse();
            expect(response?.pageAsset).toEqual(MOCK_RESPONSE_HEADLESS);
            expect(response?.content).toEqual({ source: 'graphql' });
        });

        it('should drop the stored client request and use get() when navigating to a different page', () => {
            // Page One's CLIENT_READY installed its GraphQL request
            store.setCustomClient(graphqlRequestWithoutUrl);
            expect(store.requestMetadata()).toEqual(graphqlRequestWithoutUrl);

            // The stored request belongs to the current page ('test-url'):
            // navigating to another page must NOT reuse its query/variables
            store.pageLoad({ url: 'another-page' });
            spectator.flushEffects();

            expect(store.requestMetadata()).toBeNull();
            expect(getGraphQLPageSpy).not.toHaveBeenCalled();
            expect(getSpy).toHaveBeenCalledWith(expect.objectContaining({ url: 'another-page' }));
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should drop a stored request explicitly captured for another page (NAVIGATION_UPDATE before CLIENT_READY)', () => {
            // The stored request declares the page it belongs to via its own
            // url variable (current page, '/test-url'). If NAVIGATION_UPDATE
            // arrives before the new page's CLIENT_READY, pageLoad must not
            // reuse it — it falls back to the standard Page API (first-load flow)
            store.setCustomClient({
                query: 'query',
                variables: { url: '/test-url', depth: '1' }
            });

            store.pageLoad({ url: 'another-page' });
            spectator.flushEffects();

            expect(store.requestMetadata()).toBeNull();
            expect(getGraphQLPageSpy).not.toHaveBeenCalled();
            expect(getSpy).toHaveBeenCalledWith(expect.objectContaining({ url: 'another-page' }));
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should keep the stored client request when it was captured for the target page', () => {
            // Client-side navigation: the new page's CLIENT_READY already
            // installed its own request (variables.url points to the target)
            store.setCustomClient({
                query: 'query',
                variables: { url: '/another-page', depth: '1' }
            });

            store.pageLoad({ url: 'another-page' });
            spectator.flushEffects();

            expect(store.requestMetadata()).not.toBeNull();
            expect(getGraphQLPageSpy).toHaveBeenCalledWith(
                expect.objectContaining({
                    variables: expect.objectContaining({ url: 'another-page' })
                })
            );
            expect(getSpy).not.toHaveBeenCalled();
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should keep the stored client request when navigating to the same page (other params)', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);

            // Same pathname, leading-slash variant — still the same page
            store.pageLoad({ url: '/test-url', language_id: '2' });
            spectator.flushEffects();

            expect(store.requestMetadata()).toEqual(graphqlRequestWithoutUrl);
            expect(getGraphQLPageSpy).toHaveBeenCalled();
            expect(getSpy).not.toHaveBeenCalled();
        });

        it('should drop the stored client request when there are no previous pageParams', () => {
            patchState(store, { pageParams: null });
            store.setCustomClient(graphqlRequestWithoutUrl);

            // Fresh load (e.g. shell re-created after leaving the portlet):
            // stale metadata from a previous visit must not leak into the new page
            store.pageLoad({ ...pageParamsBase, url: 'fresh-page' });
            spectator.flushEffects();

            expect(store.requestMetadata()).toBeNull();
            expect(getGraphQLPageSpy).not.toHaveBeenCalled();
            expect(getSpy).toHaveBeenCalled();
        });

        it('should tag pageAssetResponse.source as rest when using get()', () => {
            store.pageLoad({ language_id: '1' });
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('rest');
        });

        it('should tag pageAssetResponse.source as graphql when using getGraphQLPage()', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);

            store.pageLoad({});
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('graphql');
        });

        it('should reset editorSelected when loading a new page', () => {
            patchState(store, {
                editorSelected: {
                    bounds: { x: 0, y: 0, width: 0, height: 0 },
                    payload: ACTION_PAYLOAD_MOCK
                }
            });
            expect(store.editorSelected()).not.toBeNull();

            store.pageLoad({ language_id: '1' });

            expect(store.editorSelected()).toBeNull();
        });
    });

    describe('pageLoad – what the page waits for', () => {
        const LANGUAGES = [
            { id: 1, language: 'English', languageCode: 'en', translated: true }
        ] as DotLanguage[];

        // The spies replace methods of mocks that every test shares
        afterEach(() => {
            vi.spyOn(spectator.inject(DotLanguagesService), 'getLanguagesUsedPage').mockReturnValue(
                of([])
            );
            vi.spyOn(spectator.inject(DotExperimentsService), 'getById').mockReturnValue(
                of(undefined)
            );
        });

        /** Holds the page's languages back until the test sends them. */
        const holdLanguages = () => {
            const languages = new Subject<DotLanguage[]>();
            vi.spyOn(spectator.inject(DotLanguagesService), 'getLanguagesUsedPage').mockReturnValue(
                languages
            );

            return languages;
        };

        it('should show the first page before its languages arrive', () => {
            const languages = holdLanguages();

            store.pageLoad({ url: '/first' });
            spectator.flushEffects();

            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
            expect(store.pageAsset()?.page).toBeTruthy();
            expect(store.$pageMissingLanguage()).toBeNull();

            languages.next(LANGUAGES);
            languages.complete();

            expect(store.pageLanguages()).toEqual(LANGUAGES);
        });

        it('should show the first page when its languages cannot be read', () => {
            const languages = holdLanguages();

            store.pageLoad({ url: '/first' });
            languages.error({ status: 500 });
            spectator.flushEffects();

            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
            expect(store.pageAsset()?.page).toBeTruthy();
        });

        it('should show the first page and its experiment together', () => {
            const experiment = new Subject<DotExperiment>();
            vi.spyOn(spectator.inject(DotExperimentsService), 'getById').mockReturnValue(
                experiment
            );

            store.pageLoad({ url: '/first', experimentId: 'exp-1' });
            expect(store.pageAsset()).toBeNull();

            experiment.next({ id: 'exp-1' } as DotExperiment);
            experiment.complete();

            expect(store.pageAsset()?.page).toBeTruthy();
            expect(store.pageExperiment()?.id).toBe('exp-1');
        });

        it('should show another page together with its languages', () => {
            patchState(store as unknown as WritableStateSource<UVEState>, {
                pageLanguages: LANGUAGES
            });
            const languages = holdLanguages();

            store.pageLoad({ url: '/second' });
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADING);

            languages.next(LANGUAGES);
            languages.complete();

            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should not ask for an experiment when the page has none', () => {
            store.pageLoad({ url: '/first' });

            expect(spectator.inject(DotExperimentsService).getById).toHaveBeenCalledWith(undefined);
        });
    });

    describe('pageRefetch', () => {
        it('should show the page again from the Page API', () => {
            store.pageRefetch().subscribe();

            expect(store.pageAssetResponse()?.source).toBe('rest');
        });

        it('should show the page again from the query of its site', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);

            store.pageRefetch().subscribe();

            expect(store.pageAssetResponse()?.source).toBe('graphql');
        });
    });

    describe('pageGetWhole', () => {
        it('should get the page from the Page API without showing it', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS, source: 'graphql' });
            const received = vi.fn();

            store.pageGetWhole().subscribe(received);

            expect(received).toHaveBeenCalledTimes(1);
            expect(store.pageAssetResponse()?.source).toBe('graphql');
        });
    });

    describe('editorSave', () => {
        it('should tag pageAssetResponse.source as rest when reloading via REST after save', () => {
            store.editorSave([]);
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('rest');
        });

        it('should tag pageAssetResponse.source as graphql when reloading via GraphQL after save', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);

            store.editorSave([]);
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('graphql');
        });
    });

    describe('saveStyleEditor — rollback provenance gate (#37097)', () => {
        // The rollback path bypasses #handleReloadContent entirely, calling
        // iframeMessenger.sendPageData directly — it needs its own source check.
        const setupHistory = (sourceOfPreviousSnapshot: 'rest' | 'graphql') => {
            store.setPageAsset({
                pageAsset: MOCK_RESPONSE_HEADLESS,
                source: sourceOfPreviousSnapshot
            });
            // undo() requires historyPointer > 0, i.e. at least two entries — one to land on,
            // one to move back from — so the "previous" snapshot must be pushed BEFORE the
            // optimistic update, not just once overall.
            store.addCurrentPageToHistory();
            // Simulate the optimistic update that preceded the save attempt
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
            store.addCurrentPageToHistory();
        };

        it('should not push (send UVE_RELOAD_PAGE instead) when the rolled-back asset is REST-sourced', () => {
            setupHistory('rest');
            vi.spyOn(spectator.inject(DotPageApiService), 'saveStyleProperties').mockReturnValue(
                throwError(() => new Error('save failed'))
            );
            const iframeMessenger = spectator.inject(UveIframeMessengerService);

            store
                .saveStyleEditor({} as SaveStylePropertiesPayload)
                .subscribe({ error: () => undefined });

            expect(iframeMessenger.sendPageData).not.toHaveBeenCalled();
            expect(iframeMessenger.reloadPage).toHaveBeenCalled();
        });

        it('should push the rolled-back asset when it is GraphQL-sourced', () => {
            setupHistory('graphql');
            vi.spyOn(spectator.inject(DotPageApiService), 'saveStyleProperties').mockReturnValue(
                throwError(() => new Error('save failed'))
            );
            const iframeMessenger = spectator.inject(UveIframeMessengerService);

            store
                .saveStyleEditor({} as SaveStylePropertiesPayload)
                .subscribe({ error: () => undefined });

            expect(iframeMessenger.sendPageData).toHaveBeenCalled();
            expect(iframeMessenger.reloadPage).not.toHaveBeenCalled();
        });
    });

    describe('saveQuickEditFields', () => {
        it('should include DEFAULT variantName when pageParams has no variantName', () => {
            const saveContentletSpy = vi.spyOn(
                spectator.inject(DotWorkflowActionsFireService),
                'saveContentlet'
            );

            store.saveQuickEditFields({ inode: 'test-inode', title: 'New Title' });

            expect(saveContentletSpy).toHaveBeenCalledWith(
                expect.objectContaining({ variantName: DEFAULT_VARIANT_ID })
            );
        });

        it('should include the active variantName from pageParams when set', () => {
            const saveContentletSpy = vi.spyOn(
                spectator.inject(DotWorkflowActionsFireService),
                'saveContentlet'
            );
            store.pageUpdateParams({ variantName: 'my-experiment-variant' });

            store.saveQuickEditFields({ inode: 'test-inode', title: 'New Title' });

            expect(saveContentletSpy).toHaveBeenCalledWith(
                expect.objectContaining({ variantName: 'my-experiment-variant' })
            );
        });

        describe('rollback provenance gate (#37097)', () => {
            const setupHistory = (sourceOfPreviousSnapshot: 'rest' | 'graphql') => {
                store.setPageAsset({
                    pageAsset: MOCK_RESPONSE_HEADLESS,
                    source: sourceOfPreviousSnapshot
                });
                store.addCurrentPageToHistory();
                store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
                store.addCurrentPageToHistory();
            };

            it('should not push (send UVE_RELOAD_PAGE instead) when the rolled-back asset is REST-sourced', () => {
                setupHistory('rest');
                vi.spyOn(
                    spectator.inject(DotWorkflowActionsFireService),
                    'saveContentlet'
                ).mockReturnValue(throwError(() => new Error('save failed')));
                const iframeMessenger = spectator.inject(UveIframeMessengerService);

                store
                    .saveQuickEditFields({ inode: 'test-inode' })
                    .subscribe({ error: () => undefined });

                expect(iframeMessenger.sendPageData).not.toHaveBeenCalled();
                expect(iframeMessenger.reloadPage).toHaveBeenCalled();
            });

            it('should push the rolled-back asset when it is GraphQL-sourced', () => {
                setupHistory('graphql');
                vi.spyOn(
                    spectator.inject(DotWorkflowActionsFireService),
                    'saveContentlet'
                ).mockReturnValue(throwError(() => new Error('save failed')));
                const iframeMessenger = spectator.inject(UveIframeMessengerService);

                store
                    .saveQuickEditFields({ inode: 'test-inode' })
                    .subscribe({ error: () => undefined });

                expect(iframeMessenger.sendPageData).toHaveBeenCalled();
                expect(iframeMessenger.reloadPage).not.toHaveBeenCalled();
            });
        });
    });

    describe('pageReload – fetch vs GraphQL', () => {
        it('should call get when reloading without GraphQL metadata', () => {
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
            vi.clearAllMocks();

            store.pageReload();
            spectator.flushEffects();

            expect(getSpy).toHaveBeenCalled();
            expect(getGraphQLPageSpy).not.toHaveBeenCalled();
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should call getGraphQLPage when reloading with GraphQL metadata', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
            vi.clearAllMocks();

            store.pageReload();
            spectator.flushEffects();

            expect(getGraphQLPageSpy).toHaveBeenCalled();
            expect(getSpy).not.toHaveBeenCalled();
            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
        });

        it('should have pageLanguages already updated when setPageAsset is called during reload', () => {
            // Regression test for #35647. The pre-fix code called setPageAsset BEFORE
            // getLanguagesUsedPage responded, so pageTranslateProps (which reacts to
            // pageAsset but reads pageLanguages via untracked()) saw stale data.
            // We verify atomicity by holding getLanguagesUsedPage open with a Subject:
            // the page asset must NOT be updated until the Subject emits, proving both
            // writes happen in the same tap (after languages resolve).
            const freshPage = {
                ...MOCK_RESPONSE_HEADLESS,
                page: { ...MOCK_RESPONSE_HEADLESS.page, title: 'Reloaded' }
            };
            const languagesSubject = new Subject<DotLanguage[]>();

            getSpy.mockReturnValueOnce(of(freshPage));
            vi.spyOn(spectator.inject(DotLanguagesService), 'getLanguagesUsedPage').mockReturnValue(
                languagesSubject
            );

            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

            store.pageReload();
            spectator.flushEffects();

            // Languages haven't resolved yet — page asset must still show the original title.
            // Pre-fix code would have already swapped to 'Reloaded' here.
            expect(store.pageAssetResponse()?.pageAsset.page.title).toBe('Test Page');

            languagesSubject.next([
                { id: 1, language: 'English', languageCode: 'en', translated: true }
            ]);
            languagesSubject.complete();
            spectator.flushEffects();

            // After languages resolve, both pageAsset and pageLanguages are updated atomically.
            expect(store.pageAssetResponse()?.pageAsset.page.title).toBe('Reloaded');
            expect(store.pageLanguages()[0].translated).toBe(true);
        });

        it('should apply the page asset and set status to LOADED when getLanguagesUsedPage fails', () => {
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

            vi.spyOn(spectator.inject(DotLanguagesService), 'getLanguagesUsedPage').mockReturnValue(
                throwError(() => ({ status: 500 }))
            );

            store.pageReload();
            spectator.flushEffects();

            expect(store.uveStatus()).toBe(UVE_STATUS.LOADED);
            expect(store.pageAssetResponse()?.pageAsset).toEqual(MOCK_RESPONSE_HEADLESS);
        });

        it('should tag pageAssetResponse.source as rest when reloading without GraphQL metadata', () => {
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
            vi.clearAllMocks();

            store.pageReload();
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('rest');
        });

        it('should tag pageAssetResponse.source as graphql when reloading with GraphQL metadata', () => {
            store.setCustomClient(graphqlRequestWithoutUrl);
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
            vi.clearAllMocks();

            store.pageReload();
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('graphql');
        });

        it('should still tag pageAssetResponse.source as rest when getLanguagesUsedPage fails on a REST reload', () => {
            store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

            vi.spyOn(spectator.inject(DotLanguagesService), 'getLanguagesUsedPage').mockReturnValue(
                throwError(() => ({ status: 500 }))
            );

            store.pageReload();
            spectator.flushEffects();

            expect(store.pageAssetResponse()?.source).toBe('rest');
        });
    });
});

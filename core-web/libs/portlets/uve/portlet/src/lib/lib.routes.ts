import { inject } from '@angular/core';
import { Route } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { DialogService } from 'primeng/dynamicdialog';

import {
    DotActionUrlService,
    DotAnalyticsTrackerService,
    DotContentletLockerService,
    DotESContentService,
    DotExperimentsService,
    DotFavoritePageService,
    DotLanguagesService,
    DotLicenseService,
    DotPageLayoutService,
    DotPropertiesService,
    DotSeoMetaTagsService,
    DotSeoMetaTagsUtilService,
    DotWorkflowsActionsService
} from '@dotcms/data-access';
import {
    DotExperimentExperimentResolver,
    DotExperimentsConfigResolver,
    DotExperimentsPanelStore
} from '@dotcms/portlets/dot-experiments/data-access';
import {
    DotEnterpriseLicenseResolver,
    DotPushPublishEnvironmentsResolver,
    providePrimeNGStylesFix
} from '@dotcms/ui';
import { WINDOW } from '@dotcms/utils';

import { DotEmaShellComponent } from './dot-ema-shell/dot-ema-shell.component';
import { DotPageApiService } from './services/dot-page-api/dot-page-api.service';
import { editEmaGuard } from './services/guards/edit-ema.guard';
import { UVEStore } from './store/dot-uve.store';

export const dotUveRoutes: Route[] = [
    {
        path: '',
        canActivate: [editEmaGuard],
        component: DotEmaShellComponent,
        providers: [
            // Here, and not for the whole admin, so that it is behind the editor's feature flag
            providePrimeNGStylesFix(),
            // UVEStore and its direct dependencies (needed for store to persist across child routes)
            UVEStore,
            /**
             * Route level, not on the shell component — and that difference is the whole feature
             * (#37478).
             *
             * The shell is destroyed and rebuilt when the editor leaves for a variant, so a store
             * provided by the component dies with it, taking the panel's memory of which
             * experiment and which screen the editor was on. The return then had nothing to return
             * to. Same reason UVEStore is here, and #37005 found it first.
             */
            DotExperimentsPanelStore,
            DotPageApiService,
            DotActionUrlService,
            DotLanguagesService,
            DotWorkflowsActionsService,
            DotPageLayoutService,
            DotAnalyticsTrackerService,
            DotPropertiesService,
            DotLicenseService,
            MessageService,
            ConfirmationService,
            DialogService,
            DotContentletLockerService,
            DotESContentService,
            DotExperimentsService,
            DotFavoritePageService,
            DotSeoMetaTagsService,
            DotSeoMetaTagsUtilService,
            {
                provide: WINDOW,
                useValue: window
            }
        ],
        children: [
            {
                path: 'content',
                loadComponent: () =>
                    import('./edit-ema-editor/edit-ema-editor.component').then(
                        (mod) => mod.EditEmaEditorComponent
                    )
            },
            {
                path: 'rules/:pageId',
                loadChildren: () => import('@dotcms/dot-rules').then((m) => m.DotRulesModule)
            },
            {
                path: 'experiments',
                resolve: {
                    content: () => {
                        const uveStore = inject(UVEStore);
                        const pageAsset = uveStore.pageAsset();
                        const lockOptions = uveStore.$lockOptions();

                        return {
                            page: pageAsset?.page,
                            state: {
                                lockedByAnotherUser: !!(
                                    lockOptions?.isLocked && !lockOptions?.isLockedByCurrentUser
                                )
                            }
                        };
                    }
                },
                providers: [
                    DotEnterpriseLicenseResolver,
                    DotExperimentExperimentResolver,
                    DotPushPublishEnvironmentsResolver,
                    DotExperimentsConfigResolver
                ],
                loadChildren: async () =>
                    (await import('@dotcms/portlets/dot-experiments/portlet')).dotExperimentsRoutes
            },

            {
                path: '**',
                redirectTo: 'content',
                pathMatch: 'full'
            },
            {
                path: '',
                redirectTo: 'content',
                pathMatch: 'full'
            }
        ]
    }
];

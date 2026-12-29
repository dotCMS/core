/* eslint-disable @nx/enforce-module-boundaries */

import { inject } from '@angular/core';
import { ActivatedRouteSnapshot, Route, Routes } from '@angular/router';

import { DotExperimentsService, EmaAppConfigurationService } from '@dotcms/data-access';
import { DotEnterpriseLicenseResolver } from '@dotcms/ui';

import { AuthGuardService } from './api/services/guards/auth-guard.service';
import { ContentletGuardService } from './api/services/guards/contentlet-guard.service';
import { DefaultGuardService } from './api/services/guards/default-guard.service';
import { editContentGuard } from './api/services/guards/edit-content.guard';
import { MenuGuardService } from './api/services/guards/menu-guard.service';
import { PagesGuardService } from './api/services/guards/pages-guard.service';
import { PublicAuthGuardService } from './api/services/guards/public-auth-guard.service';
import { IframePortletLegacyComponent } from './view/components/_common/iframe/iframe-porlet-legacy/iframe-porlet-legacy.component';
import { DotIframePortletLegacyResolver } from './view/components/_common/iframe/service/dot-iframe-porlet-legacy-resolver.service';
import { DotLoginPageResolver } from './view/components/login/dot-login-page-resolver.service';
import { DotLogOutContainerComponent } from './view/components/login/dot-logout-container-component/dot-log-out-container';
import { DotLoginPageComponent } from './view/components/login/main/dot-login-page.component';
import { MainCoreLegacyComponent } from './view/components/main-core-legacy/main-core-legacy-component';
import { MainComponentLegacyComponent } from './view/components/main-legacy/main-legacy.component';

const PORTLETS_ANGULAR: Route[] = [
    {
        path: 'containers',
        loadChildren: () =>
            import('@portlets/dot-containers/dot-containers.routes').then(
                (m) => m.dotContainersRoutes
            )
    },
    {
        path: 'categories',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-categories/portlet').then((m) => m.dotCategoriesRoutes)
    },
    {
        path: 'templates',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () =>
            import('@portlets/dot-templates/dot-templates.routes').then((m) => m.dotTemplatesRoutes)
    },
    {
        path: 'content-types-angular',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () =>
            import('@portlets/dot-content-types/dot-content-types.routes').then(
                (m) => m.dotContentTypesRoutes
            )
    },
    {
        path: 'locales',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: {
            reuseRoute: false
        },
        loadChildren: () =>
            import('@dotcms/portlets/dot-locales/portlet').then((m) => m.dotLocalesRoutes)
    },
    // TODO: We need a fix from BE to remove those redirects
    {
        path: 'analytics-search',
        redirectTo: 'analytics/search'
    },
    {
        path: 'analytics-dashboard',
        redirectTo: 'analytics/dashboard'
    },
    {
        path: 'analytics',
        providers: [DotEnterpriseLicenseResolver, DotExperimentsService],
        resolve: {
            isEnterprise: DotEnterpriseLicenseResolver
        },
        data: {
            reuseRoute: false
        },
        loadChildren: () =>
            import('@dotcms/portlets/dot-analytics/portlet').then((m) => m.dotAnalyticsRoutes)
    },
    {
        path: 'forms',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () =>
            import('@portlets/dot-form-builder/dot-form-builder.routes').then(
                (m) => m.dotFormBuilderRoutes
            ),
        data: {
            filterBy: 'FORM'
        }
    },
    {
        path: 'rules',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () => import('@dotcms/dot-rules').then((m) => m.DotRulesModule)
    },
    {
        path: 'starter',
        loadChildren: () =>
            import('@portlets/dot-starter/dot-starter.routes').then((m) => m.dotStarterRoutes)
    },
    {
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        path: 'apps',
        loadChildren: () =>
            import('@portlets/dot-apps/dot-apps.routes').then((m) => m.dotAppsRoutes)
    },
    {
        path: 'edit-page',
        data: {
            reuseRoute: false
        },
        resolve: {
            uveConfig: (route: ActivatedRouteSnapshot) => {
                return inject(EmaAppConfigurationService).get(route.queryParams.url);
            }
        },
        loadChildren: () => import('@dotcms/portlets/dot-ema').then((m) => m.dotEmaRoutes)
    },
    {
        canActivate: [editContentGuard],
        path: 'content',
        // No `reuseRoute: false` here: the editor REUSES its component subtree across
        // `content/:id → content/:id` navigations (breadcrumb, locale switch, version
        // restore, related content) so the previous content stays on screen until the
        // new one loads instead of blanking. `shouldReuseRoute` is evaluated per level,
        // and route `data` is inherited by children, so this flag on the parent would
        // otherwise force the whole subtree (shell + :id + store) to be recreated —
        // overriding the child route's own setting. Leaving the /content portlet (a
        // different route config) is still not reused, so `canDeactivate` fires on exit.
        loadChildren: () => import('@dotcms/edit-content').then((m) => m.dotEditContentRoutes)
    },
    {
        canActivate: [MenuGuardService, PagesGuardService],
        path: 'pages',
        loadChildren: () =>
            import('@portlets/dot-pages/dot-pages.routes').then((m) => m.dotPagesRoutes)
    },
    {
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        path: 'content-drive',
        loadChildren: () =>
            import('@dotcms/portlets/content-drive/portlet').then((m) => m.dotContentDriveRoutes)
    },
    {
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        path: 'usage',
        loadChildren: () => import('@dotcms/portlets/dot-usage').then((m) => m.dotUsageRoutes)
    },
    {
        path: 'es-search',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        providers: [DotEnterpriseLicenseResolver],
        resolve: { isEnterprise: DotEnterpriseLicenseResolver },
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-es-search/portlet').then((m) => m.dotEsSearchRoutes)
    },
    {
        path: 'dotAuth',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () => import('@dotcms/portlets/dot-auth/portlet').then((m) => m.dotAuthRoutes)
    },
    {
        // Must stay literally `dotai`: DotRouterService.getPortletId takes the first URL
        // segment (after filtering '', '#' and 'c') and matches it against /api/v1/menu,
        // where the portlet id is `dotai`. Renaming the path breaks MenuGuardService.
        //
        // No DotEnterpriseLicenseResolver, unlike es-search and velocity-playground:
        // nothing in com.dotcms.ai.rest checks license level. Access is gated on
        // configuration and role, in the store, so Config Values stays reachable while
        // unconfigured — which is exactly when it is needed.
        //
        // Deliberately NO `data: { reuseRoute: false }`. Route data is inherited, and
        // DotCustomReuseStrategyService reuses a route only when `data.reuseRoute !== false`,
        // so that flag would tear down the shell — and the store hung off it — on every tab
        // change. Measured with it set: three tab switches fired three config requests and
        // the chat draft did not survive a round trip.
        path: 'dotai',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () => import('@dotcms/portlets/dot-ai/portlet').then((m) => m.dotAiRoutes)
    },
    {
        path: 'experiments',
        // No `MenuGuardService`, deliberately — same as `/analytics` above.
        //
        // The guard validates the first URL segment against `/api/v1/menu`, and the Experiments
        // portlet is opt-in: it is declared in `portlet.xml` but no UpgradeTask adds it to a
        // layout, so an operator who wants it registers it themselves. With the guard in place,
        // every instance that has not registered it answered the UVE Experiments entry point by
        // ejecting the editor out of UVE to the first portlet in the menu (#37005) — a switch that
        // is on but unusable, with nothing on screen to explain it.
        //
        // No `reuseRoute: false` here, same reasoning as `/content` above: the Configure screen
        // REUSES its component across the `experiments/new → experiments/:id/configuration` swap
        // that follows creation, so the in-flight autosaves and the just-created experiment
        // survive it. `shouldReuseRoute` is evaluated per level and route `data` is inherited, so
        // this flag on the parent would recreate the whole subtree regardless of what the child
        // route asks for. Moving between the list and Configure is still not reused — they are
        // different route configs.
        loadChildren: () =>
            import('@dotcms/portlets/dot-experiments/portlet').then(
                (m) => m.dotExperimentsPortletRoutes
            )
    },
    {
        path: 'tags',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () => import('@dotcms/portlets/dot-tags/portlet').then((m) => m.dotTagsRoutes)
    },
    {
        // Deliberately NO `data: { reuseRoute: false }`, as for the Query Tool below: no path
        // params, so the flag only ever rebuilt the page on browser Back, which the router answers
        // with a navigation (`onSameUrlNavigation: 'reload'`), discarding the side panel open over
        // the list and its unsaved-changes prompt (#38303).
        path: 'publishing-queue-beta',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () =>
            import('@dotcms/portlets/dot-publishing-queue/portlet').then(
                (m) => m.dotPublishingQueueRoutes
            )
    },
    {
        path: 'agents',
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-agents/portlet').then((m) => m.dotAgentsRoutes)
    },
    {
        // A browser-side tool-calling agent over /api/inference/v1.
        //
        // Must stay literally `dot-agent`: DotRouterService.getPortletId matches the first URL
        // segment against /api/v1/menu, where the portlet id is `dot-agent`.
        //
        // Opt-in, like `experiments` below: declared in portlet.xml, but no UpgradeTask adds it
        // to a layout. Unlike `experiments` it keeps MenuGuardService, so the screen opens only
        // for users whose menu has it; an admin adds it to a layout in Roles & Tools. Until
        // then the guard sends the URL to the first portlet in the menu.
        //
        // loadChildren rather than loadComponent, so the AI SDK stays out of the chunk the
        // dotAI portlet above loads (see dotAgentRoutes).
        path: 'dot-agent',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () => import('@dotcms/portlets/dot-ai/portlet').then((m) => m.dotAgentRoutes)
    },
    {
        path: 'users',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-users/portlet').then((m) => m.dotUsersRoutes)
    },
    {
        path: 'configuration-beta',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-configuration/portlet').then(
                (m) => m.dotConfigurationRoutes
            )
    },
    {
        path: 'roles',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-roles/portlet').then((m) => m.dotRolesRoutes)
    },
    {
        path: 'tools',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-tools/portlet').then((m) => m.dotToolsRoutes)
    },
    {
        path: 'network-beta',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-network/portlet').then((m) => m.dotNetworkRoutes)
    },
    {
        // No `data: { reuseRoute: false }`: route data is inherited, so the flag would rebuild the
        // shell and its store, and reload every area, on each section switch.
        path: 'observability-beta',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () =>
            import('@dotcms/portlets/dot-observability/portlet').then(
                (m) => m.dotObservabilityRoutes
            )
    },
    {
        // Deliberately NO `data: { reuseRoute: false }`. The route has no path params, so the flag
        // only ever rebuilt the page on a navigation to the Query Tool itself, which in practice is
        // browser Back: the router answers every Back with a navigation (`onSameUrlNavigation:
        // 'reload'`). Rebuilt, the page lost the side panel open over it, its unsaved changes, and
        // the URL DotPanelUrlStateService had just restored for the panel's prompt (#38303).
        path: 'query-tool',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        loadChildren: () =>
            import('@dotcms/portlets/dot-query-tool/portlet').then((m) => m.dotQueryToolRoutes)
    },
    {
        path: 'velocity-playground',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        providers: [DotEnterpriseLicenseResolver],
        resolve: { isEnterprise: DotEnterpriseLicenseResolver },
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-velocity-playground/portlet').then(
                (m) => m.dotVelocityPlaygroundRoutes
            )
    },
    {
        path: 'plugins',
        canActivate: [MenuGuardService],
        canActivateChild: [MenuGuardService],
        data: { reuseRoute: false },
        loadChildren: () =>
            import('@dotcms/portlets/dot-plugins/portlet').then((m) => m.dotPluginsRoutes)
    },
    {
        path: '',
        canActivate: [MenuGuardService],
        children: []
    }
];

const PORTLETS_IFRAME = [
    {
        canActivateChild: [MenuGuardService],
        path: 'c',
        children: [
            {
                component: IframePortletLegacyComponent,
                path: ':id',
                children: [
                    {
                        // A create deep link redirects to the portlet's URL with `createContent`,
                        // and the portlet opens the side panel (#38303).
                        loadComponent: () =>
                            import('@portlets/dot-porlet-detail/dot-edit-content-deep-link/dot-edit-content-deep-link.component').then(
                                (m) => m.DotEditContentDeepLinkComponent
                            ),
                        path: 'new/:contentType'
                    },
                    {
                        path: 'new',
                        redirectTo: '/c/content',
                        pathMatch: 'full' as const
                    },
                    {
                        // No `reuseRoute: false`: `/c/workflow/<task>` keeps its side panel in the
                        // URL (#38303, FR-025a), and Back with that panel open is a query-only
                        // navigation that the flag would answer by rebuilding the task dialog
                        // under the panel. The task and the portlet detail follow their params.
                        loadComponent: () =>
                            import('@portlets/dot-porlet-detail/dot-portlet-detail.component').then(
                                (m) => m.DotPortletDetailComponent
                            ),
                        path: ':asset'
                    }
                ],
                resolve: {
                    canAccessPortlet: DotIframePortletLegacyResolver
                }
            },
            {
                path: '',
                children: []
            }
        ]
    },
    {
        canActivateChild: [ContentletGuardService],
        path: 'add',
        children: [
            {
                component: IframePortletLegacyComponent,
                path: ':id'
            },
            {
                path: '',
                children: []
            }
        ]
    }
];

export const appRoutes: Routes = [
    {
        path: 'public',
        canActivate: [PublicAuthGuardService],
        component: DotLoginPageComponent,
        resolve: {
            loginFormInfo: DotLoginPageResolver
        },
        loadChildren: () =>
            import('@components/login/dot-login-page.routes').then((m) => m.dotLoginPageRoutes)
    },
    {
        path: 'fromCore',
        canActivate: [AuthGuardService],
        canActivateChild: [AuthGuardService],
        children: [
            {
                path: 'rules',
                loadChildren: () => import('@dotcms/dot-rules').then((m) => m.DotRulesModule),
                canActivate: [AuthGuardService]
            }
        ],
        component: MainCoreLegacyComponent
    },
    {
        path: 'logout',
        component: DotLogOutContainerComponent
    },
    {
        path: '',
        canActivate: [AuthGuardService],
        canActivateChild: [AuthGuardService],
        component: MainComponentLegacyComponent,
        children: [...PORTLETS_IFRAME, ...PORTLETS_ANGULAR]
    },
    {
        canActivate: [DefaultGuardService],
        path: '**',
        children: []
    }
];

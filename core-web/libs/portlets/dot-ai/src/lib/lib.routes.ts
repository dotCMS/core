import { Route } from '@angular/router';

import { DOT_AI_TABS } from './models/dot-ai-portlet.models';

/**
 * Routes for the dotAI portlet.
 *
 * Every tab is its own route so it is bookmarkable and shareable (FR-005). The tab list is
 * generated from `DOT_AI_TABS`, so the tab bar and the routes cannot drift apart.
 *
 * Mounted in `app.routes.ts` under the path `dotai`, which must match the portlet id exactly:
 * `DotRouterService.getPortletId` takes the first URL segment after filtering `''`/`'#'`/`'c'`
 * and matches it against `/api/v1/menu`.
 */
export const dotAiRoutes: Route[] = [
    {
        path: '',
        loadComponent: () => import('./dot-ai-shell/dot-ai-shell.component'),
        children: [
            {
                path: '',
                redirectTo: DOT_AI_TABS[0].id,
                pathMatch: 'full'
            },
            {
                path: 'search',
                loadComponent: () => import('./tabs/dot-ai-search/dot-ai-search.component')
            },
            {
                path: 'chat',
                loadComponent: () => import('./tabs/dot-ai-chat/dot-ai-chat.component')
            },
            {
                path: 'image',
                loadComponent: () => import('./tabs/dot-ai-image/dot-ai-image.component')
            },
            {
                path: 'embeddings',
                loadComponent: () => import('./tabs/dot-ai-embeddings/dot-ai-embeddings.component')
            },
            {
                path: 'config',
                loadComponent: () =>
                    import('./tabs/dot-ai-config-values/dot-ai-config-values.component')
            }
        ]
    }
];

/**
 * Route for the browser-side agent prototype, mounted in `app.routes.ts` under `ai-agent`.
 *
 * Lazy on purpose: the component pulls in the Vercel AI SDK (about 870 kB). Exporting the
 * component itself from this barrel would put the SDK in the same chunk as `dotAiRoutes`, so
 * every visit to the dotAI portlet would download it.
 */
export const dotAiAgentRoutes: Route[] = [
    {
        path: '',
        loadComponent: () =>
            import('./agent-prototype/dot-ai-agent.component').then((m) => m.DotAiAgentComponent)
    }
];

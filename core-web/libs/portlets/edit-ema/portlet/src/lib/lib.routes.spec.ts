import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Route, Router, Routes } from '@angular/router';

import { dotEmaRoutes } from './lib.routes';

/**
 * Guards the coexistence half of #37005 (FR-019, FR-025).
 *
 * The entry-point switch selects which experiments experience the UVE Experiments navigation item
 * leads to; it does **not** remove either set of screens. So the legacy per-page experiments routes
 * have to stay mounted under `edit-page/experiments` for as long as the switch exists — retiring
 * them is #37008's job, not this work's.
 *
 * Why assert it here rather than trust it: nothing else fails if this mount disappears. With the
 * switch off, the navigation item would route to a path with no route behind it, and the symptom
 * would be a blank screen on the default configuration — the exact regression the switch exists to
 * prevent.
 */
describe('dotEmaRoutes', () => {
    const flatten = (routes: Routes): Route[] =>
        routes.flatMap((route) => [route, ...flatten(route.children ?? [])]);

    const allRoutes = flatten(dotEmaRoutes);

    describe('legacy per-page experiments screens', () => {
        const experimentsRoutes = allRoutes.filter((route) => route.path === 'experiments');

        it('should still be mounted exactly once under edit-page', () => {
            expect(experimentsRoutes).toHaveLength(1);
        });

        it('should still lazily load the legacy route array', () => {
            // `dotExperimentsRoutes` from `./old/` — distinct from the new portlet's
            // `dotExperimentsPortletRoutes`, which is mounted at `/experiments` by app.routes.ts.
            // Both are present in the same build (FR-025).
            expect(experimentsRoutes[0].loadChildren).toBeDefined();
        });
    });

    describe('sibling routes the navigation bar depends on', () => {
        // `EditEmaNavigationBarComponent.navigate()` prefixes `edit-page` for every relative href,
        // so each of these has to exist under this route array or the item leads nowhere. They are
        // listed because #37005 makes that prefix conditional, and a mistake there would show up
        // as one of these no longer resolving.
        it('should keep the `content` route', () => {
            expect(allRoutes.some((route) => route.path === 'content')).toBe(true);
        });

        it('should keep the parameterised rules route', () => {
            expect(allRoutes.some((route) => route.path === 'rules/:pageId')).toBe(true);
        });
    });

    describe('the old Layout screen', () => {
        @Component({ template: '' })
        class EmptyComponent {}

        it('should no longer exist', () => {
            expect(allRoutes.some((route) => route.path === 'layout')).toBe(false);
        });

        it('should open the same page for editing from an old link, with its parameters', async () => {
            // Only the redirects are under test: the real screens need the whole editor.
            const children = dotEmaRoutes[0].children?.map(({ path, redirectTo, pathMatch }) =>
                redirectTo === undefined
                    ? { path, component: EmptyComponent }
                    : { path, redirectTo, pathMatch }
            ) as Routes;
            TestBed.configureTestingModule({
                providers: [provideRouter([{ path: 'edit-page', children }])]
            });
            const router = TestBed.inject(Router);

            await router.navigateByUrl(
                '/edit-page/layout?url=/about&language_id=2&host_id=site&variantName=blue'
            );

            expect(router.url).toBe(
                '/edit-page/content?url=%2Fabout&language_id=2&host_id=site&variantName=blue'
            );
        });
    });
});

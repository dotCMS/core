import { Observable, Subject, defer, merge } from 'rxjs';

import { ErrorHandler, Injectable, Injector, OnDestroy, inject } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { NavigationEnd, NavigationExtras, Router } from '@angular/router';

import { distinctUntilChanged, filter, map, skip, startWith } from 'rxjs/operators';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { EditContentHost, EditContentIdentity } from './edit-content-host.model';

import { DotOpenContentEvent } from '../../models/dot-open-content-event.model';
import { DotEditContentOpenerService } from '../../opener/dot-edit-content-opener.service';
import {
    DotRelatedContentCrumb,
    DotRelatedContentNavigationStore,
    RELATED_TRAIL_PARAM
} from '../../store/dot-related-content-navigation.store';

/** Message key for the platform title suffix appended to the document title. */
const DEFAULT_TITLE_PLATFORM = 'dotcms.content.management.platform.title';

/**
 * Query param naming the language the editor is in when the route alone does not: a new, unsaved
 * translation of the content at `:id` (#38655). The same name as the page editor's language param.
 */
export const EDIT_CONTENT_LANGUAGE_PARAM = 'language_id';

/**
 * Reads a language id from the URL: a positive integer, or `undefined` for anything else, so a
 * malformed value never reaches a REST call.
 *
 * @param value The raw query param.
 * @returns The language id, or `undefined`.
 */
const readLanguageId = (value: unknown): number | undefined => {
    if (typeof value !== 'string' || value.trim() === '') {
        return undefined;
    }

    const languageId = Number(value);

    return Number.isInteger(languageId) && languageId > 0 ? languageId : undefined;
};

/**
 * Full-screen {@link EditContentHost}: navigation goes through the Angular
 * router (so the `unsavedChangesGuard` still fires), the document title and the
 * global shell breadcrumb are kept in sync, and post-save navigation reconciles
 * the related-content trail (`rc` query param).
 *
 * The `language_id` query param names a new, unsaved translation's language, so a refresh or a
 * shared link reopens the translation dialog for it (#38655). It is written by
 * {@link reportUrlLanguage} and cleared on every navigation to another content version.
 *
 * Provided by the edit-content shell so it is inherited by the layout component
 * and its store.
 */
@Injectable()
export class RouterEditContentHost implements EditContentHost, OnDestroy {
    readonly #router = inject(Router);
    readonly #title = inject(Title);
    readonly #globalStore = inject(GlobalStore);
    readonly #relatedNav = inject(DotRelatedContentNavigationStore);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #opener = inject(DotEditContentOpenerService);
    /** The shell's injector: a panel this host opens closes when the shell is destroyed. */
    readonly #injector = inject(Injector);
    readonly #errorHandler = inject(ErrorHandler);

    /** Full-screen navigates through the router, not in place. */
    readonly inPlaceNavigation = false;

    /**
     * A content navigation landed on the inode that was already open, which the inode
     * de-duplication of {@link identityChanges$} would swallow.
     */
    readonly #reloadSameContent$ = new Subject<void>();

    /** URL-derived trail (the `rc` query param), owned by the shared nav store. */
    readonly trail = this.#relatedNav.trail;

    /**
     * Emits when the edited inode changes in the URL, AFTER the initial load. The
     * editor's route is reused, so the layout listens here to re-initialize on
     * subsequent navigations instead of relying on a fresh component. The first
     * load is done by the layout's constructor `initialize()`; this stream only
     * carries later changes. Driven off `NavigationEnd` (not the route param
     * stream) so it also covers browser back/forward, and de-duplicated on the
     * inode so query-param-only changes (the `rc` trail, `language_id`) don't
     * reload. The de-duplication starts from the inode open when the layout
     * subscribes: without it, the first navigation after a load would always
     * re-initialize, and writing `language_id` for a new translation would reload
     * the editor over it (#38655).
     *
     * A content navigation this host makes to the inode already in the URL also
     * emits, once it lands: leaving a new translation for the version it was
     * copied from keeps the inode, yet the editor must load that version over the
     * draft (see {@link #navigateTo}).
     */
    readonly identityChanges$: Observable<void> = merge(
        defer(() =>
            this.#router.events.pipe(
                filter((event): event is NavigationEnd => event instanceof NavigationEnd),
                map(() => this.resolveIdentity().inode),
                startWith(this.resolveIdentity().inode),
                distinctUntilChanged(),
                skip(1),
                map(() => undefined)
            )
        ),
        this.#reloadSameContent$
    );

    /**
     * Dirty-navigation guard registered by the layout. Defaults to a pass-through
     * so navigation still works before the layout wires it up. Replaced via
     * {@link setNavigationGuard} with a check that prompts on unsaved changes.
     */
    #navigationGuard: (proceed: () => void) => void = (proceed) => proceed();

    setNavigationGuard(guard: (proceed: () => void) => void): void {
        this.#navigationGuard = guard;
    }

    setTrail(_inodes: string[]): void {
        // no-op: the full-screen trail lives in the URL, which this host's own
        // navigation already updates via the `rc` query param.
    }

    /**
     * The content to open, read from the current URL: the inode (`:id`) or the content type to
     * create (`:contentType`), the folder (`folderPath`) and the language (`language_id`), a
     * positive integer or nothing.
     */
    resolveIdentity(): EditContentIdentity {
        // Read the current leaf route so this works regardless of where the host
        // is provided (the shell) versus where the `:id` param lives (the child).
        let route = this.#router.routerState.snapshot.root;
        while (route.firstChild) {
            route = route.firstChild;
        }

        return {
            inode: route.params['id'],
            contentTypeId: route.params['contentType'],
            folderPath: route.queryParams['folderPath'],
            languageId: readLanguageId(route.queryParams[EDIT_CONTENT_LANGUAGE_PARAM])
        };
    }

    /**
     * Writes `language_id` for a new, unsaved translation (`pending`), or clears it when the editor
     * went back to the version it shows. Query only and replacing the history entry: the inode is
     * unchanged, so the editor is not re-initialized and no unsaved-changes guard is needed. Skipped
     * when the URL already says so, since the app re-runs same-URL navigations.
     *
     * @param languageId The language the editor is in.
     * @param pending Whether it is a new translation not saved yet.
     */
    reportUrlLanguage(languageId: number, pending: boolean): void {
        const wanted = pending ? languageId : undefined;

        if (this.resolveIdentity().languageId === wanted) {
            return;
        }

        this.#router.navigate([], {
            queryParams: { [EDIT_CONTENT_LANGUAGE_PARAM]: wanted ?? null },
            queryParamsHandling: 'merge',
            replaceUrl: true
        });
    }

    reportSaved(_contentlet: DotCMSContentlet): void {
        // no-op: in full-screen the URL is the source of truth; there is no
        // separate opener to notify.
    }

    reportLockChanged(_contentlet: DotCMSContentlet): void {
        // no-op: full-screen has no opener listing the content.
    }

    reloadContent(inode: string): void {
        // Locale switch mints a new inode; repoint the trail's current crumb to it
        // so the breadcrumb keeps labeling the content actually being edited (AC-B4).
        this.#navigationGuard(() => this.#navigateRepointingCurrentCrumb(inode));
    }

    setContentTitle(label: string): void {
        this.#title.setTitle(`${label} - ${this.#dotMessageService.get(DEFAULT_TITLE_PLATFORM)}`);
    }

    addBreadcrumb(crumb: { label: string; url: string }): void {
        this.#globalStore.addNewBreadcrumb({
            label: crumb.label,
            target: '_self',
            url: crumb.url
        });
    }

    goToSavedContent(
        contentlet: { inode: string; title: string },
        previousInode: string | undefined
    ): void {
        // Nothing to navigate to when the save did not mint a new inode.
        if (contentlet.inode === previousInode) {
            return;
        }

        // Saving created a new inode. Register its title and repoint the trail's
        // current crumb to it so the breadcrumb stays consistent.
        this.#relatedNav.registerTitle(contentlet.inode, contentlet.title);
        this.#navigateRepointingCurrentCrumb(contentlet.inode);
    }

    goToRestoredVersion(inode: string, previousInode: string | undefined): void {
        if (inode === previousInode) {
            return;
        }

        // Restore mints a new inode; repoint the trail's current crumb to it so the
        // breadcrumb keeps labeling the content actually being edited (AC-B4).
        this.#navigationGuard(() => this.#navigateRepointingCurrentCrumb(inode));
    }

    leaveDeletedContent(contentType: string): void {
        // No unsaved-changes guard: the content is gone, so there is nothing to keep.
        this.#router.navigate(['/c/content'], {
            replaceUrl: true,
            queryParams: { filter: contentType }
        });
    }

    goToRelatedContent(current: DotRelatedContentCrumb, target: DotRelatedContentCrumb): void {
        const trail = this.#relatedNav.appendToTrail(
            this.#relatedNav.trailInodes(),
            current,
            target
        );
        this.#navigationGuard(() => this.#navigateToTrail(target.inode, trail));
    }

    goToCrumb(inode: string, trailInodes: string[]): void {
        this.#navigationGuard(() => this.#navigateToTrail(inode, trailInodes));
    }

    /**
     * Opens whatever a field asks for in a panel over the full-screen editor, which stays mounted
     * with its unsaved edits: a create made from this form, then opened, lives only in that form.
     * No router navigation and no trail write; the panel closes with the shell, and each of its
     * saves goes back to the field through `onSaved`.
     */
    openContent({ request, onSaved }: DotOpenContentEvent): void {
        this.#opener.open(request, {
            injector: this.#injector,
            saved: (contentlet) => onSaved?.(contentlet)
        });
    }

    /**
     * Navigates to `inode`, writing the trail to the `rc` query param (cleared when
     * the trail collapses to a single content). The trail store re-derives from the
     * URL after navigation, so there is no in-memory copy to keep in sync. A new
     * translation's `language_id` is cleared: the target is an existing version.
     */
    #navigateToTrail(inode: string, trailInodes: string[]): void {
        const rc = trailInodes.length >= 2 ? trailInodes.join(',') : null;

        this.#navigateTo(inode, {
            queryParams: { [RELATED_TRAIL_PARAM]: rc, [EDIT_CONTENT_LANGUAGE_PARAM]: null },
            queryParamsHandling: 'merge'
        });
    }

    /**
     * Navigates to `inode` while repointing the trail's current (last) crumb to it,
     * so the breadcrumb keeps labeling the content actually being edited when the
     * inode changes in place (save, locale switch, version restore — AC-B4).
     * `buildTrailForSavedInode` returns null when no trail is active, which clears
     * `rc` via the merge. The new inode's title is (re)registered when the editor
     * reloads, so the crumb label follows. A new translation's `language_id` is cleared: the
     * target is an existing version (a save of the translation lands on its own inode).
     */
    #navigateRepointingCurrentCrumb(inode: string): void {
        const rc = this.#relatedNav.buildTrailForSavedInode(inode);

        this.#navigateTo(inode, {
            replaceUrl: true,
            queryParams: { [RELATED_TRAIL_PARAM]: rc, [EDIT_CONTENT_LANGUAGE_PARAM]: null },
            queryParamsHandling: 'merge'
        });
    }

    /**
     * Navigates to a content version. When it is the inode already in the URL (back from a new,
     * unsaved translation to the version it was copied from), the navigation alone would not
     * re-initialize the editor, so it asks {@link identityChanges$} to, once the navigation lands.
     *
     * @param inode The version to open.
     * @param extras The query params and history behaviour of the navigation.
     */
    #navigateTo(inode: string, extras: NavigationExtras): void {
        const sameContent = this.resolveIdentity().inode === inode;

        this.#router
            .navigate(['/content', inode], extras)
            .then((navigated) => {
                if (navigated && sameContent) {
                    this.#reloadSameContent$.next();
                }
            })
            // A guard or resolver that throws rejects the navigation: report it like any other
            // app error instead of leaving an unhandled rejection. Nothing is reloaded.
            .catch((error: unknown) => this.#errorHandler.handleError(error));
    }

    /** Completes {@link identityChanges$} when the shell that provides this host is destroyed. */
    ngOnDestroy(): void {
        this.#reloadSameContent$.complete();
    }
}

import { Observable } from 'rxjs';

import { InjectionToken, Signal } from '@angular/core';

import { DotCMSContentlet } from '@dotcms/dotcms-models';

import { DotOpenContentEvent } from '../../models/dot-open-content-event.model';
import { DotRelatedContentCrumb } from '../../store/dot-related-content-navigation.store';

/**
 * A request to reload the editor in place (in-place hosts only). `trail`, when
 * present, is the related-content trail to commit **once the navigation is
 * confirmed** (i.e. after the unsaved-changes check) — so cancelling never leaves
 * a stale breadcrumb. It is absent for a locale reload, which keeps the current
 * trail untouched.
 */
export interface InPlaceNavigationRequest {
    inode: string;
    trail?: string[];
    /**
     * The language of the version to load, for a locale switch. Reported back through
     * {@link EditContentHost.reportLanguage} once the reload actually runs (#37759, FR-020).
     */
    languageId?: number;
}

/**
 * The content the editor should open, resolved by the host from wherever its
 * identity lives: the route params (full-screen) or the dialog config (overlay).
 * `inode` opens existing content; `contentTypeId` starts new content.
 */
export interface EditContentIdentity {
    /** Inode of existing content to edit. */
    inode?: string;
    /**
     * Identifier of the content to edit. A surface that asked for it by identifier alone (a link)
     * knows its panel by this, since the opener found the inode (#38303, FR-050).
     */
    identifier?: string;
    /** Content type id/variable to create new content for. */
    contentTypeId?: string;
    /** Optional pre-fill path for a Host-or-Folder field. */
    folderPath?: string;
    /**
     * Language new content starts in. Set by an opener that knows which language the author is
     * working in (Content Drive's language filter, #37759); new content starts in the system
     * default language when it is unset.
     */
    languageId?: number;
    /**
     * The experiment variant to edit or create in, set by an overlay opened on a variant page
     * (#38303). The editor fires every workflow action in it; absent means the default variant.
     */
    variantName?: string;
}

/**
 * Presentation-agnostic port for the Edit Content editor.
 *
 * The editor and its store features depend on this abstraction instead of the
 * Angular `Router`, `Title`, `ActivatedRoute` or the global breadcrumb store
 * directly. The host that mounts the editor decides how each intent is
 * fulfilled:
 *
 * - **Full-screen** ({@link RouterEditContentHost}) — identity from the route,
 *   real router navigation, document title and shell breadcrumb updates.
 * - **Dialog / overlay** ({@link OverlayEditContentHost}) — identity from the
 *   dialog config, in-place reloads, and chrome updates are no-ops.
 *
 * This is the seam that removes the scattered `isDialogMode` conditionals: the
 * editor stops asking "what mode am I in?" and simply states its intent.
 */
export interface EditContentHost {
    /**
     * Resolves which content the editor should open. Called once by the store on
     * initialization; the host reads it from the route or the dialog config.
     */
    resolveIdentity(): EditContentIdentity;

    /**
     * Reports a successful save to the opener. Full-screen ignores it (the URL is
     * the source of truth); the dialog forwards it to whoever opened the editor.
     */
    reportSaved(contentlet: DotCMSContentlet): void;

    /**
     * Reports that the content was locked or unlocked. A lock is not a save, but a listing shows
     * it (#38379). Full-screen ignores it; the overlay forwards it to whoever opened the editor.
     */
    reportLockChanged(contentlet: DotCMSContentlet): void;

    /**
     * Reloads the editor with a different content (locale switch, etc.). Full-screen
     * navigates via the router (guard handles dirty state); the dialog reloads in
     * place (the layout handles the dirty check).
     *
     * @param inode The version to load.
     * @param languageId The language of that version, when the reload is a locale switch. An
     * overlay carries it on the reload request, and the layout reports it once the reload runs
     * (#37759, FR-020).
     */
    reloadContent(inode: string, languageId?: number): void;

    /**
     * Sets the browser document title to reflect the content being edited.
     * @param label Human-readable content label (the host adds any suffix).
     */
    setContentTitle(label: string): void;

    /**
     * Contributes a breadcrumb entry to the global shell trail.
     * @param crumb Label and target URL for the breadcrumb.
     */
    addBreadcrumb(crumb: { label: string; url: string }): void;

    /**
     * Navigates to the content produced by a successful save. A save can mint a
     * new inode; the host reconciles the URL/breadcrumb trail and only acts when
     * the inode actually changed.
     *
     * @param contentlet The freshly-saved content (inode + title).
     * @param previousInode The inode being edited before the save, if any.
     */
    goToSavedContent(
        contentlet: { inode: string; title: string },
        previousInode: string | undefined
    ): void;

    /**
     * Navigates to a restored historical version. Only acts when the restored
     * inode differs from the one currently being edited.
     *
     * @param inode The inode of the restored version.
     * @param previousInode The inode being edited before the restore, if any.
     */
    goToRestoredVersion(inode: string, previousInode: string | undefined): void;

    /**
     * Leaves the editor after a workflow action deleted the content being edited.
     * The content no longer exists, so there is nothing left to show: full-screen
     * goes back to the content listing for that type; the overlay closes itself.
     *
     * @param contentType Variable of the deleted content's type, used to filter the listing.
     */
    leaveDeletedContent(contentType: string): void;

    /**
     * Whether this host navigates the editor in place (dialog/overlay) rather than
     * through the router. Consumers use it to decide, e.g., whether a breadcrumb
     * crumb is a `routerLink` (full-screen) or a `command` (in-place).
     */
    readonly inPlaceNavigation: boolean;

    /**
     * Emits a reload request the host wants the editor to perform in place. Only
     * defined for in-place hosts (dialog); the full-screen host navigates via the
     * router and leaves this undefined. The layout subscribes, runs the dirty check,
     * and — only if the user proceeds — reloads and commits the request's trail.
     */
    readonly inPlaceNavigation$?: Observable<InPlaceNavigationRequest>;

    /**
     * Emits after the editor's identity changes in a host that owns navigation via
     * the URL (full-screen). The editor's route is reused across `:id → :id`
     * navigations, so initialization no longer re-runs on its own; the layout
     * re-runs it on each emission, keeping the URL the source of truth for the
     * breadcrumb, browser back/forward and deep links while the previous content
     * stays on screen until the new one loads. Undefined for in-place hosts, which
     * reload via {@link inPlaceNavigation$} instead.
     */
    readonly identityChanges$?: Observable<void>;

    /**
     * Registers a guard the host runs before a URL navigation it initiates. A
     * reused route no longer fires `canDeactivate` on same-route (`:id → :id`)
     * navigation, so the unsaved-changes prompt for in-editor moves (breadcrumb,
     * locale switch, version restore, related content) is enforced here instead.
     * The host calls the guard, which invokes `proceed()` only when the form is
     * clean or the user chose to discard. In-place hosts do not implement this —
     * the layout guards their reloads directly.
     *
     * @param guard Receives a `proceed` callback to run the actual navigation.
     */
    setNavigationGuard?(guard: (proceed: () => void) => void): void;

    /**
     * An in-place reload for a locale switch ran: the editor now shows that language. Called by
     * the layout after the unsaved-changes prompt, never before, so a "keep editing" reports
     * nothing. The overlay reports it to its opener, whose URL names the language (#37759,
     * FR-020). Full-screen hosts do not implement it: their route already names it.
     *
     * @param languageId The language the editor now shows.
     */
    reportLanguage?(languageId: number): void;

    /**
     * Names in the URL the language the editor is in, for a refresh or a shared link: `pending`
     * when what is on screen has no saved version in that language yet (a new translation, or new
     * content); not pending when it shows a saved version (the translation dialog was dismissed
     * over existing content). Unlike
     * {@link reportLanguage}, it never reaches the opener's `languageChanged`, because the editor
     * shows no version in that language yet (#38655). A host with no URL leaves it undefined.
     *
     * @param languageId The language the URL should name.
     * @param pending Whether that language has no saved version yet.
     */
    reportUrlLanguage?(languageId: number, pending: boolean): void;

    /**
     * The related-content breadcrumb trail for this editor's presentation. URL-derived
     * for the router host (shared, reflects the `rc` param); a per-instance in-memory
     * signal for the dialog host (so an overlay never disturbs a full-screen editor's
     * trail behind it).
     */
    readonly trail: Signal<DotRelatedContentCrumb[]>;

    /**
     * Commits a trail as the editor's current trail. In-place hosts store it; the
     * router host is a no-op because its trail is derived from the URL, which its
     * own navigation already updated.
     */
    setTrail(inodes: string[]): void;

    /**
     * Navigates into a related content, extending the navigation trail. The host
     * decides the mechanism: router URL (full-screen) or in-place reload (dialog).
     *
     * @param current The content currently open (trail origin when starting fresh).
     * @param target The related content to open.
     */
    goToRelatedContent(current: DotRelatedContentCrumb, target: DotRelatedContentCrumb): void;

    /**
     * Navigates back to an earlier crumb in the trail, trimmed to that crumb.
     *
     * @param inode The crumb's content inode.
     * @param trailInodes The trail trimmed to (and including) that crumb.
     */
    goToCrumb(inode: string, trailInodes: string[]): void;

    /**
     * A field (Relationship, a block editor) wants other content opened. The host decides whether
     * to open a new panel, stack one over itself, or replace its own content in place with a
     * breadcrumb. Fields never open panels or navigate themselves (#38303).
     *
     * @param event What to open, who asked, and the field's reply to each save.
     */
    openContent(event: DotOpenContentEvent): void;
}

/**
 * DI token for the {@link EditContentHost}. Provided by whichever component
 * mounts the editor (the shell for full-screen, the dialog component for
 * overlay mode).
 */
export const EDIT_CONTENT_HOST = new InjectionToken<EditContentHost>('EDIT_CONTENT_HOST');

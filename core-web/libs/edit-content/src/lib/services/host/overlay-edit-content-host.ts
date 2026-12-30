import { Subject } from 'rxjs';

import { Injectable, OnDestroy, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { DynamicDialogConfig } from 'primeng/dynamicdialog';

import { exhaustMap, map } from 'rxjs/operators';

import { DotContentEditorChoice, DotContentletEditUrlService } from '@dotcms/data-access';
import { DotCMSContentlet } from '@dotcms/dotcms-models';

import {
    EditContentHost,
    EditContentIdentity,
    InPlaceNavigationRequest
} from './edit-content-host.model';

import { DotEditContentRequest } from '../../models/dot-edit-content-request.model';
import { DotOpenContentEvent } from '../../models/dot-open-content-event.model';
import {
    DotRelatedContentCrumb,
    DotRelatedContentNavigationStore,
    toRelatedContentCrumbs
} from '../../store/dot-related-content-navigation.store';

/**
 * Overlay {@link EditContentHost}: the editor is mounted in a side panel on top of another
 * route context (e.g. UVE or a "create related content" flow). It must not touch the router,
 * the document title, or the shell breadcrumb — doing so would navigate the host page away or
 * stack duplicate trails.
 *
 * - **Identity** comes from the panel's request, which it reads from the dialog config, not the
 *   route.
 * - **Navigation** (related content, locale switch) reloads the editor **in
 *   place** via {@link inPlaceNavigation$} instead of a route change. The trail is
 *   emitted with the request and committed by the layout only after the
 *   unsaved-changes check passes — so cancelling never leaves a stale breadcrumb.
 * - **The trail** is a per-instance signal (not the shared root store), so an open
 *   overlay never blanks the breadcrumb of a full-screen editor behind it.
 * - **The save result** is forwarded to the opener via {@link saved$}.
 * - **The language** goes to the opener's URL: on {@link languageChanged$} when the editor loaded
 *   another version, on {@link urlLanguage$} for a new, unsaved translation (#38655).
 * - **Content a field stacks** goes to the panel via {@link openContent$}, which hands it to the
 *   opener.
 *
 * Provided by `DotEditContentSidePanelComponent`, the only overlay that mounts the editor since
 * the centered dialog was removed (#38303).
 */
@Injectable()
export class OverlayEditContentHost implements EditContentHost, OnDestroy {
    readonly #relatedNav = inject(DotRelatedContentNavigationStore);
    readonly #editUrl = inject(DotContentletEditUrlService);
    /** Carries the request the side panel shows (see {@link resolveIdentity}). */
    readonly #config = inject(DynamicDialogConfig, { optional: true });
    readonly #navigation$ = new Subject<InPlaceNavigationRequest>();
    readonly #saved$ = new Subject<DotCMSContentlet>();
    readonly #left$ = new Subject<void>();
    readonly #lockChanged$ = new Subject<DotCMSContentlet>();
    readonly #openContent$ = new Subject<DotOpenContentEvent>();
    /** Relationship edits waiting for their content type's editor (see {@link openContent}). */
    readonly #relatedEdits$ = new Subject<DotOpenContentEvent>();

    /** Set once the edited content is deleted; later save reports would point at content that is gone. */
    #contentDeleted = false;

    /** Per-instance trail; starts empty and never touches the shared root store. */
    readonly #trailInodes = signal<string[]>([]);

    /** The dialog reloads the editor in place rather than via the router. */
    readonly inPlaceNavigation = true;

    readonly inPlaceNavigation$ = this.#navigation$.asObservable();

    /** Emits each successful save so the dialog can notify its opener. */
    readonly saved$ = this.#saved$.asObservable();

    /** Emits each lock or unlock, so the opener can announce it to a listing that shows the lock. */
    readonly lockChanged$ = this.#lockChanged$.asObservable();

    /** Emits when the edited content was deleted and the side panel must close. */
    readonly left$ = this.#left$.asObservable();

    /**
     * Content a field asked to stack over this panel, with the field's `onSaved`. The panel hands
     * it to the opener (see {@link openContent}).
     */
    readonly openContent$ = this.#openContent$.asObservable();

    readonly trail = computed<DotRelatedContentCrumb[]>(() =>
        toRelatedContentCrumbs(this.#trailInodes(), this.#relatedNav.titleCache())
    );

    constructor() {
        // One lookup at a time: a click while one is pending is ignored, so a double click never
        // stacks two panels or navigates twice. A failed lookup resolves to 'legacy', which stacks.
        this.#relatedEdits$
            .pipe(
                exhaustMap((event) =>
                    this.#editUrl
                        .resolveEditor(event.request.contentType as string)
                        .pipe(map((choice) => ({ event, choice })))
                ),
                takeUntilDestroyed()
            )
            .subscribe(({ event, choice }) => this.#openRelated(event, choice));
    }

    /**
     * The content to open, read from the request the side panel puts on the dialog config
     * (#38303): an inode to edit, or a content type to create, with the folder and the language a
     * new content starts in, and the experiment variant, when the request names them.
     */
    resolveIdentity(): EditContentIdentity {
        const request = this.#config?.data as DotEditContentRequest | null | undefined;

        return {
            inode: request?.mode === 'edit' ? request.inode : undefined,
            identifier: request?.mode === 'edit' ? request.identifier : undefined,
            contentTypeId: request?.contentType,
            folderPath: request?.folderPath,
            languageId: request?.languageId,
            variantName: request?.variantName
        };
    }

    reportLockChanged(contentlet: DotCMSContentlet): void {
        this.#lockChanged$.next(contentlet);
    }

    reportSaved(contentlet: DotCMSContentlet): void {
        // A delete also flags a successful action; it must not reach the opener as a save.
        if (this.#contentDeleted) {
            return;
        }

        this.#saved$.next(contentlet);
    }

    /**
     * A switch to a language the content has: reloads the editor in place on that version, keeping
     * the trail. The language is reported once the layout has run the reload ({@link reportLanguage}),
     * never before, so a "keep editing" at the unsaved-changes prompt reports nothing. A language
     * the content lacks never comes here; it is reported by {@link reportUrlLanguage}.
     *
     * @param inode The version to load.
     * @param languageId Its language.
     */
    reloadContent(inode: string, languageId?: number): void {
        this.#navigation$.next(languageId ? { inode, languageId } : { inode });
    }

    /** Reports the language on {@link languageChanged$}. */
    reportLanguage(languageId: number): void {
        this.#languageChanged$.next(languageId);
    }

    /**
     * Reports the language on {@link urlLanguage$} only. The panel's URL param names the language
     * either way, so `pending` makes no difference here (#38655).
     *
     * @param languageId The language the URL should name.
     * @param _pending Whether it has no saved version yet; the panel's param names it either way.
     */
    reportUrlLanguage(languageId: number, _pending: boolean): void {
        this.#urlLanguage$.next(languageId);
    }

    setTrail(inodes: string[]): void {
        this.#trailInodes.set(inodes);
    }

    setContentTitle(_label: string): void {
        // no-op: the dialog must not overwrite the host page title.
    }

    addBreadcrumb(_crumb: { label: string; url: string }): void {
        // no-op: the dialog must not stack a trail onto the shell breadcrumb.
    }

    goToSavedContent(
        contentlet: { inode: string; title: string },
        previousInode: string | undefined
    ): void {
        // The dialog does not navigate, but a save mints a NEW inode. Repoint the
        // current (last) crumb of the in-memory trail from the pre-save inode to the
        // new one — otherwise the breadcrumb keeps labeling the stale inode and a
        // title change made in the dialog never shows. Mirrors RouterEditContentHost,
        // which does the same via the `rc` query param.
        if (contentlet.inode === previousInode) {
            return;
        }

        this.#relatedNav.registerTitle(contentlet.inode, contentlet.title);

        const trail = this.#trailInodes();
        if (trail.length) {
            this.#trailInodes.set([...trail.slice(0, -1), contentlet.inode]);
        }
    }

    goToRestoredVersion(inode: string): void {
        // Reload the editor in place so the restored version is reflected. The router
        // host re-navigates; the overlay has no route, so it reloads via the in-place
        // navigation stream (mirrors reloadContent). The trail is left untouched.
        this.#navigation$.next({ inode });
    }

    readonly #languageChanged$ = new Subject<number>();

    /**
     * A locale switch loaded another language of the content. The opener can name it in its URL,
     * so a refresh reopens that language (#37759, FR-020).
     */
    readonly languageChanged$ = this.#languageChanged$.asObservable();

    readonly #urlLanguage$ = new Subject<number>();

    /**
     * The language the opener's URL should name when the editor shows no version in it yet: a new,
     * unsaved translation, or back to the shown language when its dialog was dismissed. Kept apart
     * from {@link languageChanged$}, on which a surface such as UVE reloads its page (#38655).
     */
    readonly urlLanguage$ = this.#urlLanguage$.asObservable();

    leaveDeletedContent(_contentType: string): void {
        // The side panel has no listing to return to; it closes on `left$`.
        this.#contentDeleted = true;
        this.#left$.next();
    }

    goToRelatedContent(current: DotRelatedContentCrumb, target: DotRelatedContentCrumb): void {
        // Compute the next trail from THIS host's current trail but do not commit it
        // yet — the layout commits it (setTrail) only after the dirty check passes.
        const trail = this.#relatedNav.appendToTrail(this.#trailInodes(), current, target);
        this.#navigation$.next({ inode: target.inode, trail });
    }

    goToCrumb(inode: string, trailInodes: string[]): void {
        this.#navigation$.next({ inode, trail: trailInodes });
    }

    /**
     * An edit from a Relationship field whose content type uses the new editor replaces this
     * panel's content in place, with a breadcrumb: from the content the field names as `from`, or
     * on a fresh trail when it names none. The field's row refreshes when the author navigates
     * back, so `onSaved` is not called for it. This panel only holds the new editor, so related
     * content whose type uses the legacy editor, or whose type the field did not name, is stacked
     * instead and the opener picks its editor (#38664). A legacy item stacked from a named origin
     * carries the trail on its request, so its panel shows the same breadcrumb.
     *
     * Everything else (any create, a block editor's edit, an edit naming no source) stacks a panel
     * over this one: it goes out on {@link openContent$}, and the panel hands it to the opener with
     * its own injector, as the legacy editor panel does. The host never opens it itself: only the
     * opener knows whether this panel is written to the URL, and the stacked one is written exactly
     * when this one is (#38303, FR-044).
     */
    openContent({ request, source, from, onSaved }: DotOpenContentEvent): void {
        if (
            source === 'relationship' &&
            request.mode === 'edit' &&
            request.inode &&
            request.contentType
        ) {
            this.#relatedEdits$.next({ request, from, onSaved });

            return;
        }

        this.#openContent$.next({ request, onSaved });
    }

    /**
     * Opens related content once its editor is known: in place when it uses the new editor, the
     * only one this panel holds; stacked otherwise, with the breadcrumb and the choice, so the
     * opener does not look the type up again.
     *
     * @param event What the Relationship field asked for.
     * @param choice The editor the content type uses.
     */
    #openRelated(
        { request, from, onSaved }: DotOpenContentEvent,
        choice: DotContentEditorChoice
    ): void {
        const target = { inode: request.inode as string, title: request.title ?? '' };

        if (choice.editor !== 'new') {
            this.#openContent$.next({
                request: from ? { ...request, relatedTrail: this.#trailTo(from, target) } : request,
                onSaved,
                resolved: choice
            });

            return;
        }

        if (from) {
            this.goToRelatedContent(from, target);
        } else {
            this.goToCrumb(target.inode, [target.inode]);
        }
    }

    /**
     * The breadcrumb a stacked panel shows for related content: this panel's trail, or `from` when
     * it has none, followed by `target`. This panel's own trail is left as it is.
     *
     * @param from The content open in this panel.
     * @param target The related content being stacked.
     * @returns The trail as crumbs, oldest first.
     */
    #trailTo(
        from: DotRelatedContentCrumb,
        target: DotRelatedContentCrumb
    ): DotRelatedContentCrumb[] {
        const inodes = this.#relatedNav.appendToTrail(this.#trailInodes(), from, target);

        return toRelatedContentCrumbs(inodes, this.#relatedNav.titleCache());
    }

    ngOnDestroy(): void {
        this.#navigation$.complete();
        this.#saved$.complete();
        this.#left$.complete();
        this.#lockChanged$.complete();
        this.#openContent$.complete();
        this.#relatedEdits$.complete();
        this.#languageChanged$.complete();
        this.#urlLanguage$.complete();
    }
}

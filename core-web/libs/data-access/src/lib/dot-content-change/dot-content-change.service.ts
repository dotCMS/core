import { Observable, Subject } from 'rxjs';

import { Injectable } from '@angular/core';

import { filter } from 'rxjs/operators';

import { DotCMSContentlet } from '@dotcms/dotcms-models';

/**
 * The kinds of {@link DotContentChange}. Compare a change's `kind` against these rather than a
 * string, so a new kind is one entry here.
 */
export const DotContentChangeKind = {
    /** Every save and restored version, except the first save of a create. */
    SAVED: 'saved',
    /**
     * The first save of a panel opened to create content: the save that made it. A surface reads
     * it to say where new content went, or to open a new page in the page editor (#38089).
     */
    CREATED: 'created',
    /** The content was removed. */
    DELETED: 'deleted',
    /** The content was locked or unlocked, which is not a save (#38379). */
    LOCKED: 'locked'
} as const;

export type DotContentChangeKind = (typeof DotContentChangeKind)[keyof typeof DotContentChangeKind];

/** A save, a delete or a lock change in a side panel, at any depth (#38303, T174; #38379). */
export interface DotContentChange {
    /**
     * `created` for the first save of a create; `saved` for every other save and restored version;
     * `deleted` when the content was removed; `locked` when it was locked or unlocked, which is
     * not a save (#38379).
     */
    kind: DotContentChangeKind;
    /**
     * The saved contentlet, in full; for a delete, the content the panel had; for a lock change,
     * the content with its new lock.
     */
    contentlet: DotCMSContentlet;
    /**
     * How deep the panel was: `0` for a panel a surface opened, `1` for one stacked from inside it
     * (a relationship's "New", a block editor's "Edit contentlet"), and so on.
     */
    depth: number;
}

/**
 * How a surface learns that content changed in a side panel, at any depth (#38303, T174). The
 * opener announces every save and delete of every panel it opens, stacked ones included, after the
 * panel's own handlers ran; a listing surface subscribes once, for as long as it lives, and
 * refreshes. A panel's per-open handlers are for what only its opener can do (UVE's insert, the
 * page editor request); refreshing a listing is this notification's job.
 *
 * In `@dotcms/data-access` rather than beside the opener in `@dotcms/edit-content`, so the admin
 * app's screens, which load the editor library on demand only, can listen without loading it.
 */
@Injectable({ providedIn: 'root' })
export class DotContentChangeService {
    readonly #changes = new Subject<DotContentChange>();

    /** Every change, as it happens. */
    readonly changes$: Observable<DotContentChange> = this.#changes.asObservable();

    /**
     * The saves and deletes of {@link changes$}: what a listing refreshes on. A lock change is
     * not an edit, so it is left out (#38379).
     */
    readonly edits$: Observable<DotContentChange> = this.changes$.pipe(
        filter(({ kind }) => kind !== DotContentChangeKind.LOCKED)
    );

    /**
     * Announces a change. Called by the opener only.
     *
     * @param change What changed, and in how deep a panel.
     */
    notify(change: DotContentChange): void {
        this.#changes.next(change);
    }
}

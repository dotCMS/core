import {
    DotCMSContentlet,
    DotCMSWorkflowAction,
    DotCMSWorkflowStatus,
    DotCMSContentletVersion
} from '@dotcms/dotcms-models';

/**
 * Interface for workflow action parameters.
 *
 * @export
 * @interface DotWorkflowActionParams
 */
export interface DotWorkflowActionParams {
    workflow: DotCMSWorkflowAction;
    inode: string;
    contentType: string;
    languageId: string;
    identifier: string;
}

/**
 * What the content in the editor is, independent of any request status:
 * - `create`: new content, not saved yet.
 * - `translate`: a new translation, not saved yet, created from another locale; populated or
 *   empty per `TranslationMode`.
 * - `edit`: saved content. Whether it is in a workflow step is `hasWorkflowStep`.
 */
export type EditMode = 'create' | 'translate' | 'edit';

/**
 * How the translation being created was started, as the author picked it:
 * - `populate`: prefilled from the version in the locale we came from.
 * - `manual`: started empty.
 *
 * `null` unless a translation is being created (`editMode` is `'translate'`).
 */
export type TranslationMode = 'populate' | 'manual' | null;

/**
 * What the workflow area of the sidebar Actions tab shows (#38648). The store resolves it in
 * this order, first match wins:
 *
 * - `loading`: the editor or the content's lock permission is still loading (a skeleton).
 * - `ok`: a current scheme with actions (the workflow action buttons).
 * - `none`: read-only content, a historical version, or no content type (nothing).
 * - `no-scheme`: the content type has no workflow scheme assigned (a message; users who can open
 *   the Workflows portlet get a link to it).
 * - `select`: no current scheme and two or more usable ones; the user picks one.
 * - `no-actions`: schemes are assigned but none offers an action in this state.
 */
export type WorkflowAreaStatus = 'loading' | 'ok' | 'none' | 'no-scheme' | 'select' | 'no-actions';

/**
 * A contentlet as the lock and unlock endpoints return it. They add `lockedOn`, which the shared
 * `DotCMSContentlet` type (in `@dotcms/dotcms-models`) does not declare. The backend serializes
 * a `Date`, so it may arrive as an epoch number or a date string; it is absent when unlocked.
 */
export type LockedContentlet = DotCMSContentlet & { lockedOn?: string | number };

export interface DotWorkflowState extends DotCMSWorkflowStatus {
    resetAction?: DotCMSWorkflowAction;
}

/**
 * UIState interface
 *
 * @export
 * @interface UIState
 */
export type LocaleTab = 'all' | 'translated' | 'pending';

/**
 * The tab a contentlet was last shown on, kept in sessionStorage so reopening that same
 * contentlet opens on it (#38858). Only one contentlet is remembered: opening any other one
 * replaces it.
 */
export interface RememberedTab {
    /** Identifier of the contentlet the tab belongs to. */
    identifier: string;
    /**
     * Title of the tab (its Tab Divider field's name, or "Content" for the first tab). It is the
     * stable key: tabs carry no field id, and an index alone would point at another tab once the
     * content type's tabs are reordered.
     */
    title: string;
    /** Position of the tab when it was remembered; tells apart two tabs with the same title. */
    index: number;
}

export interface UIState {
    view: 'form' | 'compare';
    /** The tab to reopen the last shown contentlet on; `null` when there is none. */
    lastTab: RememberedTab | null;
    isSidebarOpen: boolean;
    activeSidebarTab: number;
    isBetaMessageVisible: boolean;
    localeSelectorTab: LocaleTab;
}

/**
 * Interface representing an activity in the content sidebar
 *
 * @export
 * @interface Activity
 */
export interface Activity {
    commentDescription: string;
    createdDate: number;
    email: string;
    postedBy: string;
    roleId: string;
    taskId: string;
    type: string;
}

/**
 * Constants for timeline item action types in the history sidebar.
 * Defines the available actions that can be performed on a timeline item.
 *
 * @export
 * @const
 */
export const DotHistoryTimelineItemActionType = {
    PREVIEW: 'preview',
    RESTORE: 'restore',
    COMPARE: 'compare',
    DELETE: 'delete',
    VIEW: 'view'
} as const;

/**
 * Type for timeline item action types in the history sidebar.
 * Derived from the constants object for type safety.
 *
 * @export
 * @type
 */
export type DotHistoryTimelineItemActionType =
    (typeof DotHistoryTimelineItemActionType)[keyof typeof DotHistoryTimelineItemActionType];

/**
 * Interface for timeline item actions in the history sidebar.
 * Represents an action triggered on a specific timeline item.
 *
 * @export
 * @interface DotHistoryTimelineItemAction
 */
export interface DotHistoryTimelineItemAction {
    /** The type of action being performed */
    type: DotHistoryTimelineItemActionType;
    /** The content version item the action is performed on */
    item: DotCMSContentletVersion;
}

/**
 * Represents a single page reference for a contentlet.
 */
export interface DotContentReference {
    page: {
        title: string;
        uri: string;
        hostName: string;
        ownerUserName: string;
        identifier: string;
    };
    container: {
        name: string;
        identifier: string;
    };
    personaName: string | null;
}

/**
 * Data passed to the references dialog via DynamicDialogConfig.
 */
export interface DotReferencesDialogData {
    identifier: string;
}

/**
 * Interface for push publish timeline items.
 * Represents a push publish operation with bundle and environment information.
 *
 * @export
 * @interface DotPushPublishHistoryItem
 */
export interface DotPushPublishHistoryItem {
    /** Unique identifier for the push publish bundle */
    bundleId: string;
    /** Target environment for the push publish operation */
    environment: string;
    /** Timestamp when the content was pushed (in milliseconds) */
    pushDate: number;
    /** User who performed the push publish operation */
    pushedBy: string;
}

import type { TreeNode } from 'primeng/api';

import { DotFolder } from './dot-folder.model';

/** `node.type` / `node.data.type` value for the synthetic "Load more" sentinel. */
export const LOAD_MORE_NODE_TYPE = 'load-more' as const;

/**
 * Shared page size for folder-tree levels (Content Drive sidebar, Host Folder Field, etc.).
 * Keep consumers on this single limit so load-more behavior stays consistent.
 */
export const DOT_FOLDER_TREE_PAGE_SIZE = 40;

/**
 * Data payload for site or folder nodes in the browser selector and shared folder tree.
 */
export type TreeNodeContentData = {
    type: 'site' | 'folder';
    path: string;
    hostname: string;
    id: string;
    /** Folder inode — used by Content Drive / AssetPicker to open the content editor pre-selected. */
    inode?: string;
    /**
     * Folder upload preference (`DOTASSET`/`FILEASSET`, or `null`/absent for "ask each time").
     * Drives folder-aware Upload behavior in Content Drive.
     */
    defaultBaseType?: string | null;
    /** True when the node was selected from the folder list/table rather than the tree. */
    fromTable?: boolean;
};

/**
 * Data payload for synthetic load-more sentinel nodes.
 * Pagination fields and parent context are optional (Content Drive uses them; Host Folder does not).
 */
export type TreeNodeLoadMoreData = {
    type: typeof LOAD_MORE_NODE_TYPE;
    id: string;
    nextPage?: number;
    remaining?: number;
    /** Parent path for pagination (Content Drive). */
    path?: string;
    hostname?: string;
};

/**
 * Discriminated data payload for tree nodes in the browser selector and shared folder tree.
 */
export type TreeNodeData = TreeNodeContentData | TreeNodeLoadMoreData;

/**
 * Options for {@link createLoadMoreTreeNode}.
 * Always sets both `node.type` and `node.data.type` to {@link LOAD_MORE_NODE_TYPE}.
 */
export type CreateLoadMoreTreeNodeOptions = {
    /** Suffix used in `load-more:{levelKey}` for `key` and `data.id`. */
    levelKey: string;
    label?: string;
    nextPage?: number;
    remaining?: number;
    path?: string;
    hostname?: string;
};

/**
 * Creates a synthetic "Load more" tree node with dual-type enforcement:
 * PrimeNG templates match `node.type`, consumers filter on `node.data.type`.
 */
export function createLoadMoreTreeNode(options: CreateLoadMoreTreeNodeOptions): TreeNodeItem {
    const key = `${LOAD_MORE_NODE_TYPE}:${options.levelKey}`;

    const data: TreeNodeLoadMoreData = {
        type: LOAD_MORE_NODE_TYPE,
        id: key
    };

    if (options.nextPage !== undefined) {
        data.nextPage = options.nextPage;
    }

    if (options.remaining !== undefined) {
        data.remaining = options.remaining;
    }

    if (options.path !== undefined) {
        data.path = options.path;
    }

    if (options.hostname !== undefined) {
        data.hostname = options.hostname;
    }

    return {
        key,
        label: options.label ?? '',
        type: LOAD_MORE_NODE_TYPE,
        selectable: false,
        leaf: true,
        data
    };
}

/**
 * Type guard for content (site/folder) tree node data.
 */
export function isTreeNodeContentData(data: TreeNodeData): data is TreeNodeContentData {
    return data.type === 'site' || data.type === 'folder';
}

/**
 * Type guard for load-more tree node data.
 */
export function isTreeNodeLoadMoreData(data: TreeNodeData): data is TreeNodeLoadMoreData {
    return data.type === LOAD_MORE_NODE_TYPE;
}

/**
 * PrimeNG tree node wrapping TreeNodeData.
 * Used for rendering the site/folder browser tree structure.
 *
 * @type TreeNodeItem
 */
export type TreeNodeItem = TreeNode<TreeNodeData>;

/**
 * Event payload when a tree node is selected in the browser selector.
 *
 * @type TreeNodeSelectItem
 */
export type TreeNodeSelectItem = TreeNodeSelectEvent<TreeNodeData>;

/**
 * Per-level pagination metadata returned by {@link CustomTreeNode} when a
 * preselected path is resolved across one or more pages of siblings.
 *
 * @type TreeLevelPagination
 * @property {number} page - Last page that was loaded for this level (1-based)
 * @property {boolean} hasMore - Whether additional pages remain beyond `page`
 */
export type TreeLevelPagination = {
    page: number;
    hasMore: boolean;
};

/**
 * Custom tree node structure with optional parent context and child folders.
 * Used when navigating or expanding nodes in the browser selector.
 *
 * @type CustomTreeNode
 * @property {TreeNodeItem | null} node - The selected tree node, or null if none
 * @property {object | null} tree - Tree context with parent folder and children, or null
 * @property {DotFolder} [tree.parent] - Parent folder of the current tree level
 * @property {string} tree.path - Path of the current tree level
 * @property {TreeNodeItem[]} tree.folders - Child folder nodes at this level
 * @property {Record<string, TreeLevelPagination>} [pagination] - Per-level page/hasMore
 *   state keyed by node key (`'root'` for the site root). Present when the tree was
 *   built by paginating until a preselected path was found.
 */
export type CustomTreeNode = {
    node: null | TreeNodeItem;
    tree: {
        parent?: DotFolder;
        path: string;
        folders: TreeNodeItem[];
    } | null;
    pagination?: Record<string, TreeLevelPagination>;
};

/**
 * Generic event emitted when a tree node is selected.
 *
 * @interface TreeNodeSelectEvent
 * @template T - The type of data held by the tree node
 * @property {Event} originalEvent - The original DOM event that triggered the selection
 * @property {TreeNode<T>} node - The selected tree node with its data
 */
export interface TreeNodeSelectEvent<T> {
    originalEvent: Event;
    node: TreeNode<T>;
}

/**
 * Where the AssetPicker was last browsing.
 *
 * The site is part of it, not just the path: the picker browses every site, so `/images/` on its
 * own could name a different folder, or none, on the site the picker opens on next.
 */
export interface DotAssetPickerLocation {
    /** Site identifier, needed to load the site's folders. */
    siteId: string;
    hostname: string;
    /** Folder path within the site. Absent means the site root. */
    path?: string;
}

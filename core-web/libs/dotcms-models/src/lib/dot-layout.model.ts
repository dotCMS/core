import { DotLayoutBody } from './dot-layout-body.model';
import { DotLayoutSideBar } from './dot-layout-sidebar.model';

export interface DotLayout {
    body: DotLayoutBody;
    footer: boolean;
    header: boolean;
    sidebar: DotLayoutSideBar;
    title: string;
    themeId?: string;
    width: string;
}

export interface DotTemplateDesigner {
    layout: DotLayout;
    title?: string | null;
    themeId: string;
    /** What the change applies to. The server applies it to the page alone when it is left out. */
    scope?: DotLayoutScope;
    /** Inode of the template version that was loaded. Needed to change every page. */
    templateInode?: string;
}

/** What a layout change applies to: the page alone, or every page that uses its template. */
export type DotLayoutScope = 'PAGE' | 'TEMPLATE';

/** Why a layout change cannot apply to the page alone, or to every page. */
export type DotLayoutScopeReason =
    | 'NO_TEMPLATE_PERMISSION'
    | 'OWN_LAYOUT'
    | 'SYSTEM_TEMPLATE'
    | 'ADVANCED_TEMPLATE'
    | 'VARIANT';

/** Whether a layout change can apply to the page alone, or to every page, and why not. */
export interface DotLayoutScopeAvailability {
    available: boolean;
    reason?: DotLayoutScopeReason;
}

/** The template behind a page, and what a layout change on the page can apply to. */
export interface DotLayoutScopeInfo {
    templateId: string;
    templateTitle: string;
    templateInode: string;
    /** The template has changes that are not live yet. Saving for every page publishes them too. */
    templateHasDraft: boolean;
    /** Pages that use the template, including those the user cannot see. */
    pageCount: number;
    page: DotLayoutScopeAvailability;
    everyPage: DotLayoutScopeAvailability;
}

/** One use of a container in a layout. */
export interface DotLayoutContainerInstance {
    identifier: string;
    uuid: string;
}

/** Containers about to be removed from a layout, and what the change applies to. */
export interface DotLayoutImpactRequest {
    scope: DotLayoutScope;
    containers: readonly DotLayoutContainerInstance[];
}

/** How many content items leave how many pages when containers are removed. */
export interface DotLayoutImpact {
    pages: number;
    contents: number;
}

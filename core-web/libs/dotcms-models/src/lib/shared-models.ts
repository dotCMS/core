/**
 * Standard Components statuses enum
 * INIT = Initial/clean status of the component
 * LOADING = When you are waiting for a response of data necessary to render the  component
 *      |-> LOADED = Finished LOADING (Could use IDLE)
 *      |-> IDLE = Finished Loading or Saving
 * SAVING = Status of an action of the component loaded (delete, saving, editing)
 *      |-> IDLE = Finished delete, saving, editing
 * ERROR = Error state for the component
 **/
export const ComponentStatus = {
    INIT: 'INIT',
    LOADING: 'LOADING',
    LOADED: 'LOADED',
    SAVING: 'SAVING',
    IDLE: 'IDLE',
    ERROR: 'ERROR'
} as const;

/**
 * Union of the status values, so a plain `'LOADING'` is assignable where a status is expected —
 * an enum member's type would not have been. `as const` over `enum` per TYPESCRIPT_STANDARDS;
 * same shape as `HealthStatusTypes`. `ComponentStatus.LOADING` keeps working unchanged.
 */
export type ComponentStatus = (typeof ComponentStatus)[keyof typeof ComponentStatus];

export const enum FeaturedFlags {
    LOAD_FRONTEND_EXPERIMENTS = 'FEATURE_FLAG_EXPERIMENTS',
    DOTFAVORITEPAGE_FEATURE_ENABLE = 'DOTFAVORITEPAGE_FEATURE_ENABLE',
    FEATURE_FLAG_TEMPLATE_BUILDER = 'FEATURE_FLAG_TEMPLATE_BUILDER_2',
    FEATURE_FLAG_SEO_IMPROVEMENTS = 'FEATURE_FLAG_SEO_IMPROVEMENTS',
    FEATURE_FLAG_SEO_PAGE_TOOLS = 'FEATURE_FLAG_SEO_PAGE_TOOLS',
    FEATURE_FLAG_EDIT_URL_CONTENT_MAP = 'FEATURE_FLAG_EDIT_URL_CONTENT_MAP',
    FEATURE_FLAG_CONTENT_EDITOR2_ENABLED = 'CONTENT_EDITOR2_ENABLED',
    FEATURE_FLAG_CONTENT_EDITOR2_CONTENT_TYPE = 'CONTENT_EDITOR2_CONTENT_TYPE',
    FEATURE_FLAG_CONTENT_EDITOR2_RENDER_MODE_DEFAULT = 'CONTENT_EDITOR2_RENDER_MODE_DEFAULT',
    FEATURE_FLAG_ANNOUNCEMENTS = 'FEATURE_FLAG_ANNOUNCEMENTS',
    FEATURE_FLAG_NEW_EDIT_PAGE = 'FEATURE_FLAG_NEW_EDIT_PAGE',
    FEATURE_FLAG_UVE_PREVIEW_MODE = 'FEATURE_FLAG_UVE_PREVIEW_MODE',
    FEATURE_FLAG_UVE_TOGGLE_LOCK = 'FEATURE_FLAG_UVE_TOGGLE_LOCK',
    FEATURE_FLAG_UVE_STYLE_EDITOR = 'FEATURE_FLAG_UVE_STYLE_EDITOR',
    FEATURE_FLAG_PAGE_SCANNER = 'FEATURE_FLAG_PAGE_SCANNER',
    FEATURE_FLAG_NEW_BLOCK_EDITOR = 'FEATURE_FLAG_NEW_BLOCK_EDITOR',
    FEATURE_FLAG_REPORT_ISSUE_ENABLED = 'FEATURE_FLAG_REPORT_ISSUE_ENABLED',
    FEATURE_FLAG_DOTAI_CONFIG_UI = 'FEATURE_FLAG_DOTAI_CONFIG_UI',
    /**
     * Selects which experiments experience the UVE Experiments navigation item leads to: the new
     * site-wide portlet when on, the legacy per-page screens when off. Off by default. Distinct
     * from `LOAD_FRONTEND_EXPERIMENTS` above, which names the backend kill-switch for the whole
     * Experiments feature and has no consumers here. Retired by #37008.
     */
    FEATURE_FLAG_EXPERIMENTS_PORTLET = 'FEATURE_FLAG_EXPERIMENTS_PORTLET',
    /**
     * Turns on the backend of the Observability (Beta) portlet. Off by default; the portlet shows
     * a notice instead of loading data until an operator turns it on and restarts dotCMS.
     */
    FEATURE_FLAG_OBSERVABILITY_PORTLET = 'FEATURE_FLAG_OBSERVABILITY_PORTLET',
    /**
     * Loads the page editor that changes the layout on the page itself, instead of the one with a
     * separate Layout screen. Off by default.
     */
    FEATURE_FLAG_UVE_CANVAS = 'FEATURE_FLAG_UVE_CANVAS'
}

export const enum DotConfigurationVariables {
    CONTENT_PALETTE_HIDDEN_CONTENT_TYPES = 'CONTENT_PALETTE_HIDDEN_CONTENT_TYPES',
    WYSIWYG_IMAGE_URL_PATTERN = 'WYSIWYG_IMAGE_URL_PATTERN',
    DEFAULT_CONTAINER = 'DEFAULT_CONTAINER'
}

export const FEATURE_FLAG_NOT_FOUND = 'NOT_FOUND';

export type DotDropdownGroupSelectOption<T> = {
    label: string;
    items: DotDropdownSelectOption<T>[];
};

export type DotDropdownSelectOption<T> = {
    label: string;
    value: T;
    inactive?: boolean;
    description?: string;
};

export enum DialogStatus {
    HIDE = 'HIDE',
    SHOW = 'SHOW'
}

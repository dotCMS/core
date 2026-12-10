/**
 * The tab a contentlet was last shown on in the Edit Content editor, kept in sessionStorage
 * (`DOT_STORAGE.editContent.lastTab`) so reopening that same contentlet opens on it (#38858).
 * Only one contentlet is remembered: opening any other one replaces it.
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

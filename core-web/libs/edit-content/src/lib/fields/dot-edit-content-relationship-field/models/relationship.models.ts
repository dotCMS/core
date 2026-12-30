import { DotCMSContentlet } from '@dotcms/dotcms-models';

/**
 * Constants defining the different types of relationships that can exist between content types.
 * These represent the cardinality of relationships in dotCMS.
 */
export const RelationshipTypes = {
    ONE_TO_ONE: '1-1',
    ONE_TO_MANY: '1-n',
    MANY_TO_ONE: 'n-1',
    MANY_TO_MANY: 'n-n'
} as const;

/**
 * TypeScript type representing the valid relationship type values.
 * Extracted from the RelationshipTypes constant to ensure type safety.
 */
export type RelationshipType = (typeof RelationshipTypes)[keyof typeof RelationshipTypes];

/**
 * Constants defining the selection modes available for relationship fields.
 * These determine how users can interact with relationship field inputs.
 */
export const SelectionModes = {
    SINGLE: 'single',
    MULTIPLE: 'multiple'
} as const;

/**
 * TypeScript type representing the valid selection mode values.
 * Extracted from the SelectionModes constant to ensure type safety.
 */
export type SelectionMode = (typeof SelectionModes)[keyof typeof SelectionModes];

/**
 * Context from the contentlet being edited, used to pre-populate search filters.
 */
export interface ContentletContext {
    languageId?: number;
    host?: string;
    hostName?: string;
    folder?: string;
    url?: string;
}

/**
 * Resolved filter context for pre-populating search filters.
 * Built from ContentletContext when the dialog opens.
 */
export interface ContentletFilterContext {
    hostId: string | null;
    hostName: string | null;
    languageId: number | null;
    folderId: string | null;
    folderPath: string | null;
}

/**
 * Parameters for initializing the existing content dialog store.
 */
export interface InitLoadParams {
    contentTypeId: string;
    selectionMode: SelectionMode;
    selectedItemsIds: string[];
    showFields?: string[] | null;
    cardinality?: number;
    parentContentTypeId?: string;
    fieldVariable?: string;
    isParentField?: boolean;
    currentContentIdentifier?: string;
    contentletContext?: ContentletContext;
}

/**
 * The kinds of column the relationship field table renders; each gets its own cell and skeleton.
 */
export const TableColumnType = {
    TEXT: 'text',
    TITLE: 'title',
    LANGUAGE: 'language',
    STATUS: 'status',
    IMAGE: 'image'
} as const;

export type TableColumnType = (typeof TableColumnType)[keyof typeof TableColumnType];

/**
 * Interface representing a table column configuration for the relationship field table.
 *
 * @property nameField - The name of the field to display in the column.
 * @property header - The display header for the column.
 * @property type - The kind of data in the column, one of {@link TableColumnType}.
 */
export interface TableColumn {
    nameField: string;
    header: string;
    type: TableColumnType;
}

/**
 * The relationship settings the editor actually runs on, established once when the field loads.
 *
 * `ContentTypeRelationshipField.relationships` is required by the type but arrives as raw HTTP
 * JSON, so `getRelationshipSettings` validates it and returns this instead.
 * Consumers read it from the component's state rather than reaching back into the field, which is
 * what makes the non-optional access safe: without a usable descriptor nothing can be added to the
 * field.
 */
export interface RelationshipDescriptor {
    cardinality: number;
    isParentField: boolean;
}

/**
 * What a relationship field's own definition says about it, without any request.
 */
export interface RelationshipFieldSettings {
    /** The related content type, by the variable the field names it with. */
    contentTypeId: string;
    relationships: RelationshipDescriptor;
    selectionMode: SelectionMode;
}

/**
 * The state of the relationship field component.
 */
export interface RelationshipFieldState {
    /** Every related item, in order. What is saved comes from here, never from the rows on screen. */
    data: DotCMSContentlet[];
    /** The field's validated settings. Null until they are read, or when they are not usable. */
    settings: RelationshipFieldSettings | null;
    /**
     * Whether the settings were read and are not usable. Not the same as `settings` being null: the
     * wrapper reads the field's error before the field has its inputs.
     */
    isInvalid: boolean;
    /**
     * Whether the list shows every related item or only the first `RELATED_PAGE_SIZE`.
     *
     * Kept as state on purpose: derived from `data`, the table would collapse back to the first page
     * whenever an item is added, removed or reordered.
     */
    showingAll: boolean;
}

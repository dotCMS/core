import { RelationshipTypes, TableColumn, TableColumnType } from './models/relationship.models';

/**
 * Maps cardinality numbers to RelationshipTypes enum values.
 * Used to determine the type of relationship between content types.
 *
 * @constant
 * @type {Record<number, RelationshipTypes>}
 *
 * @property {RelationshipTypes} 0 - One-to-Many relationship type
 * @property {RelationshipTypes} 1 - Many-to-Many relationship type
 * @property {RelationshipTypes} 2 - One-to-One relationship type
 * @property {RelationshipTypes} 3 - Many-to-One relationship type
 */
export const RELATIONSHIP_OPTIONS = {
    0: RelationshipTypes.ONE_TO_MANY,
    1: RelationshipTypes.MANY_TO_MANY,
    2: RelationshipTypes.ONE_TO_ONE,
    3: RelationshipTypes.MANY_TO_ONE
};

/**
 * Key for the showFields variable in field variables
 */
export const SHOW_FIELDS_VARIABLE_KEY = 'showFields';

export const DEFAULT_RELATIONSHIP_COLUMNS: TableColumn[] = [
    { nameField: 'title', header: 'Title', type: TableColumnType.TITLE },
    { nameField: 'language', header: 'Language', type: TableColumnType.LANGUAGE },
    { nameField: 'status', header: 'Status', type: TableColumnType.STATUS }
];

export const SPECIAL_FIELDS: Record<string, TableColumnType | undefined> = {
    title: TableColumnType.TITLE,
    language: TableColumnType.LANGUAGE,
    status: TableColumnType.STATUS
};

export const STATIC_COLUMNS = 2;

/**
 * Related items shown before the author asks for all of them. The Key/Value field and the
 * site/folder selector use the same number.
 */
export const RELATED_PAGE_SIZE = 40;

/** Shown under the field when its definition does not say what it relates. */
export const RELATIONSHIP_FIELD_INVALID = 'dot.edit.content.field.relationship.invalid';

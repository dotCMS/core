import {
    DotCMSClazz,
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSClazzes,
    FeaturedFlags
} from '@dotcms/dotcms-models';

import {
    DEFAULT_RELATIONSHIP_COLUMNS,
    RELATIONSHIP_OPTIONS,
    SHOW_FIELDS_VARIABLE_KEY,
    SPECIAL_FIELDS
} from '../dot-edit-content-relationship-field.constants';
import { RelationshipTypes, TableColumn, TableColumnType } from '../models/relationship.models';
import { RelationshipFieldState } from '../store/relationship-field.store';

/**
 * Get the selection mode by cardinality and parent/child role.
 *
 * Mirrors the backend logic in ContentletRelationshipRecords.doesAllowOnlyOne():
 *   - Child side (isParentField=false): only MANY_TO_MANY allows multiple
 *   - Parent side (isParentField=true): only ONE_TO_ONE allows single
 *
 * @param cardinality - The cardinality of the relationship (0-3).
 * @param isParentField - Whether this content type is the parent in the relationship.
 * @returns The selection mode.
 */
export function getSelectionModeByCardinality(
    cardinality: number,
    isParentField?: boolean
): RelationshipFieldState['selectionMode'] {
    const relationshipType = RELATIONSHIP_OPTIONS[cardinality];

    if (!relationshipType) {
        throw new Error(`Invalid relationship type for cardinality: ${cardinality}`);
    }

    if (isParentField === false) {
        // Child side: only MANY_TO_MANY allows multiple selection
        return relationshipType === RelationshipTypes.MANY_TO_MANY ? 'multiple' : 'single';
    }

    // Parent side (or isParentField not provided - backward compatible)
    const isSingleMode =
        relationshipType === RelationshipTypes.ONE_TO_ONE ||
        relationshipType === RelationshipTypes.MANY_TO_ONE;

    return isSingleMode ? 'single' : 'multiple';
}

// Moved to `@dotcms/ui` alongside the shared field filter, which derives the same id to open a
// relationship picker. Re-exported so this library's own callers are untouched.
export { getContentTypeIdFromRelationship } from '@dotcms/ui';

/**
 * Get the header for a field.
 *
 * @param fieldName - The name of the field.
 * @returns The header for the field.
 */
export const getFieldHeader = (fieldName: string): string => {
    return (
        fieldName
            // Insert space before capital letters that are followed by lowercase letters (e.g., "APIResponse" -> "API Response")
            .replace(/([A-Z]+)([A-Z][a-z])/g, '$1 $2')
            // Insert space between lowercase and uppercase (e.g., "fieldName" -> "field Name")
            .replace(/([a-z\d])([A-Z])/g, '$1 $2')
            // Insert space between letters and numbers (e.g., "field1Name" -> "field 1 Name")
            .replace(/([a-zA-Z])(\d)/g, '$1 $2')
            .replace(/(\d)([a-zA-Z])/g, '$1 $2')
            .trim()
    );
};

/**
 * Extracts the show fields from a field.
 *
 * @param field - The field to extract the show fields from.
 * @returns The show fields.
 */
export const extractShowFields = (field: DotCMSContentTypeField | null): string[] | null => {
    if (!field?.fieldVariables) {
        return null;
    }

    const showFieldsVar = field.fieldVariables.find(({ key }) => key === SHOW_FIELDS_VARIABLE_KEY);

    if (!showFieldsVar?.value) {
        return null;
    }

    return showFieldsVar.value
        .split(',')
        .map((field) => field.trim())
        .filter((field) => field.length > 0);
};

/**
 * Get the type of a field.
 *
 * @param fieldName - The name of the field.
 * @param dataColumns - The data columns.
 * @returns The type of the field.
 */
export const getTypeField = (
    fieldName: string,
    dataColumns: DotCMSContentTypeField[]
): TableColumnType => {
    const isSpecialField = SPECIAL_FIELDS[fieldName];

    if (isSpecialField) {
        return isSpecialField;
    }

    if (dataColumns.length > 0) {
        const field = dataColumns.find((field) => field.variable === fieldName);
        return field && isImageField(field.clazz) ? TableColumnType.IMAGE : TableColumnType.TEXT;
    }

    return TableColumnType.TEXT;
};

/**
 * Check if a field is an image field.
 *
 * @param clazz - The class of the field.
 * @returns True if the field is an image field, false otherwise.
 */
export const isImageField = (clazz: DotCMSClazz): boolean => {
    return (
        clazz === DotCMSClazzes.IMAGE ||
        clazz === DotCMSClazzes.FILE ||
        clazz === DotCMSClazzes.BINARY
    );
};

/**
 * Whether a field of a related item holds a file, going by what the server sends for it: a set
 * image or file field is an object with the file's `mimeType`; a set binary field is a path, next
 * to a `<field>ContentAsset` property.
 *
 * @param item - The related item.
 * @param nameField - The variable of the field.
 * @returns True if the field holds a file.
 */
const holdsFile = (item: DotCMSContentlet, nameField: string): boolean => {
    const value: unknown = item[nameField];

    return (
        `${nameField}ContentAsset` in item ||
        (typeof value === 'object' && value !== null && 'mimeType' in value)
    );
};

/**
 * Builds the table columns of a relationship field: the ones its `showFields` variable lists, or
 * the default ones. The related content type says which columns are images; until it is loaded the
 * related items' own values do, so the table never waits for it.
 *
 * @param params.field - The relationship field.
 * @param params.contentType - The related content type, or null while it is not loaded.
 * @param params.data - The related items.
 * @returns The columns to render.
 */
export function buildRelationshipColumns(params: {
    field: DotCMSContentTypeField | null;
    contentType: DotCMSContentType | null;
    data: DotCMSContentlet[];
}): TableColumn[] {
    const { field, contentType, data } = params;
    const showFields = extractShowFields(field);

    if (!showFields?.length) {
        return DEFAULT_RELATIONSHIP_COLUMNS;
    }

    return showFields.map((nameField) => {
        const type = getTypeField(nameField, contentType?.fields ?? []);
        const isUntypedFile =
            !contentType &&
            type === TableColumnType.TEXT &&
            data.some((item) => holdsFile(item, nameField));

        return {
            nameField,
            header: getFieldHeader(nameField),
            type: isUntypedFile ? TableColumnType.IMAGE : type
        };
    });
}

/**
 * Check if the new editor is enabled for a content type.
 *
 * @param contentType - The content type to check.
 * @returns True if the new editor is enabled, false otherwise.
 */
export const isNewEditorEnabled = (contentType: DotCMSContentType): boolean => {
    return contentType.metadata?.[FeaturedFlags.FEATURE_FLAG_CONTENT_EDITOR2_ENABLED] === true;
};

/**
 * Determines if the relationship field requires a cardinality constraint check
 * in the "Select Existing Content" dialog.
 *
 * This is needed when the current content is the parent side of a ONE_TO_ONE
 * or ONE_TO_MANY relationship, because each child can only belong to one parent.
 *
 * @param cardinality - The cardinality value of the relationship (0-3).
 * @param isParentField - Whether the current content type is the parent in the relationship.
 * @returns True if constraint check is needed, false otherwise.
 */
export function needsCardinalityConstraintCheck(
    cardinality: number,
    isParentField: boolean
): boolean {
    if (!isParentField) {
        return false;
    }

    const type = RELATIONSHIP_OPTIONS[cardinality];

    return type === RelationshipTypes.ONE_TO_ONE || type === RelationshipTypes.ONE_TO_MANY;
}

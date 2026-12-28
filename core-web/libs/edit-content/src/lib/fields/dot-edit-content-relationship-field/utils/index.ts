import {
    ContentTypeRelationshipField,
    DotCMSContentlet,
    DotCMSContentTypeField
} from '@dotcms/dotcms-models';
import { getContentTypeIdFromRelationship } from '@dotcms/ui';

import {
    DEFAULT_RELATIONSHIP_COLUMNS,
    RELATIONSHIP_OPTIONS,
    SHOW_FIELDS_VARIABLE_KEY,
    SPECIAL_FIELDS
} from '../dot-edit-content-relationship-field.constants';
import {
    RelationshipDescriptor,
    RelationshipFieldSettings,
    RelationshipTypes,
    SelectionMode,
    TableColumn,
    TableColumnType
} from '../models/relationship.models';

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
): SelectionMode {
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
export { getContentTypeIdFromRelationship };

/**
 * Validates a relationship field and reads its settings from its own definition, with no request.
 *
 * @param field - The relationship field.
 * @returns The related content type's variable, the relationship descriptor and the selection mode.
 * @throws Error when the field is missing its cardinality, variable or content type.
 */
export function getRelationshipSettings(
    field: ContentTypeRelationshipField
): RelationshipFieldSettings {
    const cardinality = field?.relationships?.cardinality ?? null;
    const contentTypeId = getContentTypeIdFromRelationship(field);

    if (cardinality === null) {
        throw new Error('Invalid field: missing cardinality');
    }
    if (!field?.variable) {
        throw new Error('Invalid field: missing variable');
    }
    if (!contentTypeId) {
        throw new Error('Invalid field: missing contentTypeId');
    }

    // Normalized once, here. The type makes `relationships` required on a relationship field, but
    // it arrives as raw HTTP JSON: the guards above are what actually establish it, so everything
    // downstream reads this descriptor instead of the field again. `isParentField` keeps the
    // long-standing parent-side default for a payload that omits it.
    const relationships: RelationshipDescriptor = {
        cardinality,
        isParentField: field.relationships?.isParentField ?? true
    };

    return {
        contentTypeId,
        relationships,
        selectionMode: getSelectionModeByCardinality(
            relationships.cardinality,
            relationships.isParentField
        )
    };
}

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
 * Whether a field of a related item holds a file, going by what the server sends for it. A set
 * binary field is a path, next to a `<field>ContentAsset` property. A set image or file field is an
 * object with the file's `mimeType`, or, in an item just picked, only an identifier: then the item
 * says so just for its title image. Any other image of that item reads as text until the save.
 *
 * @param item - The related item.
 * @param nameField - The variable of the field.
 * @returns True if the field holds a file.
 */
const holdsFile = (item: DotCMSContentlet, nameField: string): boolean => {
    const value: unknown = item[nameField];

    return (
        item.titleImage === nameField ||
        `${nameField}ContentAsset` in item ||
        (typeof value === 'object' && value !== null && 'mimeType' in value)
    );
};

/**
 * Builds the table columns of a relationship field: the ones its `showFields` variable lists, or
 * the default ones. The related items' own values say which columns are images, so the related
 * content type, which can be very large, is never requested.
 *
 * @param params.field - The relationship field.
 * @param params.data - The related items.
 * @returns The columns to render.
 */
export function buildRelationshipColumns(params: {
    field: DotCMSContentTypeField | null;
    data: DotCMSContentlet[];
}): TableColumn[] {
    const { field, data } = params;
    const showFields = extractShowFields(field);

    if (!showFields?.length) {
        return DEFAULT_RELATIONSHIP_COLUMNS;
    }

    return showFields.map((nameField) => ({
        nameField,
        header: getFieldHeader(nameField),
        type:
            SPECIAL_FIELDS[nameField] ??
            (data.some((item) => holdsFile(item, nameField))
                ? TableColumnType.IMAGE
                : TableColumnType.TEXT)
    }));
}

/**
 * The related items a form value names, in its order.
 *
 * @param value - The identifiers, separated by commas, as the form holds them.
 * @param sources - Lists to take the items from. The first list that has an item wins.
 * @returns The items. An identifier that no list has is left out.
 */
export function relatedItemsOf(
    value: string,
    ...sources: DotCMSContentlet[][]
): DotCMSContentlet[] {
    const items = sources.flat();

    return value
        .split(',')
        .map((identifier) => items.find((item) => item.identifier === identifier))
        .filter((item): item is DotCMSContentlet => !!item);
}

/**
 * The identifiers a form value names that a list does not have.
 *
 * @param value - The identifiers, separated by commas, as the form holds them.
 * @param items - The list.
 * @returns The identifiers, in the value's order.
 */
export function unseenIdsOf(value: string, items: DotCMSContentlet[]): string[] {
    return value
        .split(',')
        .filter((id) => id && !items.some(({ identifier }) => identifier === id));
}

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

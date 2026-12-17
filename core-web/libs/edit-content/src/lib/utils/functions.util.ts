import { FormGroup } from '@angular/forms';

import {
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSContentTypeFieldVariable,
    DotCMSContentTypeLayoutRow,
    DotCMSContentTypeLayoutTab,
    DotCMSFieldTypes,
    DotLanguage,
    UI_STORAGE_KEY
} from '@dotcms/dotcms-models';
import { UVE_MODE } from '@dotcms/types';

import { CustomFieldConfig } from '../models/dot-edit-content-custom-field.interface';
import {
    CALENDAR_FIELD_TYPES,
    DEFAULT_CUSTOM_FIELD_CONFIG,
    FLATTENED_FIELD_TYPES,
    TAB_FIELD_CLAZZ
} from '../models/dot-edit-content-field.constant';
import { NON_FORM_CONTROL_FIELD_TYPES } from '../models/dot-edit-content-form.enum';
import { Tab } from '../models/dot-edit-content-form.interface';
import { RememberedTab, UIState } from '../models/dot-edit-content.model';

// Moved to `@dotcms/ui` so the shared field-filter chip can parse a Select/Radio/Checkbox field's
// options without importing this library — that dependency runs the other way, in ~98 files, and
// `@dotcms/ui` is bundled into a legacy host that must not pull `edit-content` in. Pure functions
// with no Angular surface, re-exported here so every caller in this library is untouched.
export { castSingleSelectableValue, getSingleSelectableFieldOptions } from '@dotcms/ui';

/**
 * This function is used to cast the value to a correct type for the Angular Form
 *
 * @param value
 * @param field
 * @returns
 */
export const transformLayoutToTabs = (
    firstTabTitle: string,
    layout: DotCMSContentTypeLayoutRow[]
): DotCMSContentTypeLayoutTab[] => {
    // Reduce the layout into tabs
    const tabs = layout.reduce((acc, row) => {
        const { clazz, name } = row.divider || {};
        const lastTabIndex = acc.length - 1;

        // If the class indicates a tab field, create a new tab
        if (clazz === TAB_FIELD_CLAZZ) {
            acc.push({
                title: name,
                layout: []
            });
        } else if (lastTabIndex >= 0) {
            // Otherwise, add the row to the layout of the last tab
            acc[lastTabIndex].layout.push(row);
        } else {
            // If there's no tab yet, create the initial tab
            acc.push({
                title: firstTabTitle,
                layout: [row]
            });
        }

        return acc;
    }, [] as DotCMSContentTypeLayoutTab[]);

    return tabs;
};

/**
 * Checks if a given value is a valid JSON string
 *
 * @param {string} value - The value to be checked
 * @returns {boolean} - True if the value is a valid JSON string, false otherwise
 */
export const isValidJson = (value: string): boolean => {
    try {
        const json = JSON.parse(value);

        return json !== null && typeof json === 'object' && !Array.isArray(json);
    } catch {
        console.warn(`${value} is not a valid JSON`);

        return false;
    }
};

/**
 * Escapes HTML special characters so an API-provided value (e.g. a user display name) can be
 * safely interpolated into a string that is rendered via `[innerHTML]`. Angular already
 * sanitizes `[innerHTML]`, but escaping at the source neutralizes the markup entirely and
 * keeps the value rendering as plain text.
 *
 * @param {string} value - The raw value to escape.
 * @returns {string} - The value with `& < > " '` replaced by their HTML entities.
 */
export const escapeHtml = (value: string): string =>
    value.replace(/[&<>"']/g, (char) => {
        switch (char) {
            case '&':
                return '&amp;';
            case '<':
                return '&lt;';
            case '>':
                return '&gt;';
            case '"':
                return '&quot;';
            default:
                return '&#39;';
        }
    });

/**
 * Resolves the user that holds the lock on a contentlet.
 *
 * The `lockedBy` field has two shapes depending on the API endpoint: a plain string (userId)
 * with the display name in `lockedByName`, or a `{ userId, firstName, lastName }` object.
 * TODO: remove this branching once the backend normalizes the shape across content types.
 *
 * @param {DotCMSContentlet | null | undefined} contentlet - The contentlet to inspect.
 * @returns `{ userId, displayName }`, or null when the content is not locked.
 */
export const resolveLocker = (
    contentlet: DotCMSContentlet | null | undefined
): { userId: string; displayName: string } | null => {
    const lockedBy = contentlet?.lockedBy;

    if (!lockedBy) {
        return null;
    }

    const isLockedByString = typeof lockedBy === 'string';
    const userId = isLockedByString ? lockedBy : lockedBy.userId;
    const displayName = (
        isLockedByString
            ? (contentlet?.lockedByName ?? '')
            : [lockedBy.firstName, lockedBy.lastName].filter(Boolean).join(' ')
    ).trim();

    return { userId, displayName };
};

/**
 * Parses an array of `DotCMSContentTypeFieldVariable` objects and returns a new object
 * with key-value pairs.
 *
 * @template T - The type of the resulting object.
 * @param {DotCMSContentTypeFieldVariable[]} fieldVariables - The array of field variables to be parsed.
 * @return {T} - The parsed object with key-value pairs.
 */
export const getFieldVariablesParsed = <T extends Record<string, string | boolean>>(
    fieldVariables: DotCMSContentTypeFieldVariable[]
): T => {
    if (!fieldVariables) {
        return {} as T;
    }

    const result = {};
    fieldVariables.forEach(({ key, value }) => {
        // If the value is a boolean string, convert it to a boolean
        if (value === 'true' || value === 'false') {
            (result as Record<string, string | boolean>)[key] = value === 'true';

            return;
        }

        (result as Record<string, string | boolean>)[key] = value;
    });

    return result as T;
};

/**
 * Converts a JSON string into a JavaScript object.
 *
 * @param {string} value - The JSON string to be converted.
 * @return {Object} - The converted JavaScript object. If the input string is
 *       not valid JSON, an empty object will be returned.
 */
export const stringToJson = (value: string) => {
    if (!value) {
        return {};
    }

    return isValidJson(value) ? JSON.parse(value) : {};
};

/**
 * Checks if a given content type field is of a filtered type.
 *
 * This function determines whether the provided DotCMSContentTypeField's fieldType
 * is included in the FILTERED_TYPES enum. It's used to identify fields that require
 * special handling or filtering in the content management system.
 *
 * @param {DotCMSContentTypeField} field - The content type field to check.
 * @returns {boolean} True if the field's type is in FILTERED_TYPES, false otherwise.
 */

export const isFilteredType = (field: DotCMSContentTypeField): boolean => {
    return NON_FORM_CONTROL_FIELD_TYPES.includes(field.fieldType);
};

/**
 * Determines whether a tab's layout is single-column, i.e. every row has exactly one column.
 * Used to pick the form's max-width: single-column tabs cap at 720px, multi-column tabs cap
 * at 1000px. An empty layout (e.g. an empty tab) is treated as multi-column since `every`
 * would otherwise be vacuously true and there's nothing to render anyway.
 *
 * @param {Tab['layout']} layout - The layout rows of a tab.
 * @returns {boolean} True when every row has exactly one column.
 */
export const isSingleColumnLayout = (layout: Tab['layout']): boolean =>
    layout.length > 0 && layout.every((row) => row.columns.length === 1);

/**
 * Counts the errors the author can see on each tab.
 *
 * Every validation rule a field breaks counts once, so a field that is both too short and not a
 * number adds 2. A control that is invalid without errors of its own (a group whose children
 * fail) adds 1. Fields hidden by a custom field script (`hiddenFields`) and fields without a
 * control (filtered types) are skipped, and a disabled control is never invalid. Used after a
 * failed save to put a count badge on the tabs and to pick the one to open.
 *
 * @param tabs The form tabs, in display order.
 * @param form The edit content form.
 * @param hiddenFields Field variables hidden by a custom field script.
 * @returns The error count of every tab that has errors, keyed by tab index in ascending order.
 */
export const getTabErrorCounts = (
    tabs: Tab[],
    form: FormGroup,
    hiddenFields: Record<string, boolean>
): Map<number, number> =>
    tabs.reduce((counts, tab, index) => {
        const count = tab.layout
            .flatMap((row) => row.columns)
            .flatMap((column) => column.fields)
            .reduce((sum, { variable }) => {
                const control = form.get(variable);
                if (hiddenFields[variable] || !control?.invalid) {
                    return sum;
                }

                return sum + Math.max(Object.keys(control.errors ?? {}).length, 1);
            }, 0);

        return count ? counts.set(index, count) : counts;
    }, new Map<number, number>());

/**
 * Transforms the form data by filtering out specific field types and organizing the content into tabs.
 *
 * @param contentType - The content type whose layout is turned into tabs; `null` (not loaded yet) gives no tabs.
 * @returns The transformed form data with filtered fields and organized tabs.
 */
export const transformFormDataFn = (contentType: DotCMSContentType | null): Tab[] => {
    if (!contentType) {
        return [];
    }

    const tabs = transformLayoutToTabs('Content', contentType.layout);

    const renderedMap = new Map<string, string>();
    contentType.fields.forEach((field) => {
        // `rendered` belongs to the Custom field arm alone — it is the server-rendered markup a
        // custom field ships with. `in` narrows to it without a cast.
        if ('rendered' in field && field.rendered) {
            renderedMap.set(field.id, field.rendered);
        }
    });

    return tabs.map((tab) => ({
        ...tab,
        layout: tab.layout.map((row) => ({
            ...row,
            columns: row.columns.map((column) => ({
                ...column,
                fields: column.fields
                    .filter((field) => !isFilteredType(field))
                    .map((field) => {
                        if (renderedMap.has(field.id)) {
                            return {
                                ...field,
                                rendered: renderedMap.get(field.id)
                            };
                        }
                        return field;
                    })
            }))
        }))
    }));
};

/**
 * Sorts an array of locales, placing translated locales first.
 *
 * @param {DotLanguage[]} locales - The array of locales to be sorted.
 * @returns {DotLanguage[]} The sorted array with translated locales first, followed by untranslated locales.
 */
export const sortLocalesTranslatedFirst = (locales: DotLanguage[]): DotLanguage[] => {
    const translatedLocales = locales.filter((locale) => locale.translated);
    const untranslatedLocales = locales.filter((locale) => !locale.translated);

    return [...translatedLocales, ...untranslatedLocales];
};

/* Generates a preview URL for a given contentlet.
 *
 * @param {DotCMSContentlet} contentlet - The contentlet object containing the necessary data.
 * @returns {string} The generated preview URL.
 */
export const generatePreviewUrl = (contentlet: DotCMSContentlet): string => {
    if (
        !contentlet.URL_MAP_FOR_CONTENT ||
        !contentlet.host ||
        contentlet.languageId === undefined
    ) {
        console.warn('Missing required contentlet attributes to generate preview URL');

        return '';
    }

    const baseUrl = `${window.location.origin}/dotAdmin/#/edit-page/content`;
    const params = new URLSearchParams();

    params.set('url', `${contentlet.URL_MAP_FOR_CONTENT}?host_id=${contentlet.host}`);
    params.set('language_id', contentlet.languageId.toString());
    params.set('com.dotmarketing.persona.id', 'modes.persona.no.persona');
    params.set('mode', UVE_MODE.EDIT);

    return `${baseUrl}?${params.toString()}`;
};

/**
 * Generates an edit-page URL for a given page contentlet.
 *
 * @param {DotCMSContentlet} contentlet - The contentlet object containing the necessary data.
 * @returns {string} The generated edit-page URL.
 */
export const generatePageEditUrl = (contentlet: DotCMSContentlet): string => {
    if (!contentlet.url || !contentlet.host || contentlet.languageId === undefined) {
        console.warn('Missing required contentlet attributes to generate edit page URL');

        return '';
    }

    const baseUrl = `${window.location.origin}/dotAdmin/#/edit-page/content`;
    const params = new URLSearchParams();

    params.set('url', `${contentlet.url}?host_id=${contentlet.host}`);
    params.set('language_id', contentlet.languageId.toString());
    params.set('com.dotmarketing.persona.id', 'modes.persona.no.persona');
    params.set('mode', UVE_MODE.EDIT);

    return `${baseUrl}?${params.toString()}`;
};

/**
 * Whether a value read from sessionStorage is a well-formed {@link RememberedTab}.
 *
 * @param value The stored `lastTab`, whatever it holds.
 * @returns True when it has an identifier, a title and a non-negative whole index.
 */
const isRememberedTab = (value: unknown): value is RememberedTab => {
    if (!value || typeof value !== 'object') {
        return false;
    }

    const { identifier, title, index } = value as Partial<Record<keyof RememberedTab, unknown>>;

    return (
        typeof identifier === 'string' &&
        identifier.length > 0 &&
        typeof title === 'string' &&
        Number.isInteger(index) &&
        (index as number) >= 0
    );
};

/**
 * Gets the UI state from sessionStorage, or the initial state when nothing usable is stored.
 *
 * Data saved before #38858 still carries one `activeTab` shared by every contentlet: it is
 * dropped, so no contentlet reopens on another one's tab. A malformed `lastTab` is forgotten.
 *
 * @returns The stored UI state merged over the defaults.
 */
export const getStoredUIState = (): UIState => {
    const defaults: UIState = {
        view: 'form',
        lastTab: null,
        isSidebarOpen: true,
        activeSidebarTab: 0,
        isBetaMessageVisible: true,
        localeSelectorTab: 'all'
    };

    try {
        const storedState = sessionStorage.getItem(UI_STORAGE_KEY);
        if (storedState) {
            const stored: Partial<UIState> & { activeTab?: unknown } = JSON.parse(storedState);
            // Saved before #38858: one tab for every contentlet. Never reopen on it.
            delete stored.activeTab;

            return {
                ...defaults,
                ...stored,
                lastTab: isRememberedTab(stored.lastTab) ? stored.lastTab : null
            };
        }
    } catch (e) {
        console.warn('Error reading UI state from sessionStorage:', e);
    }

    return defaults;
};

/**
 * Saves the UI state to sessionStorage
 */
export const saveStoreUIState = (state: UIState): void => {
    try {
        sessionStorage.setItem(UI_STORAGE_KEY, JSON.stringify(state));
    } catch (e) {
        console.warn('Error saving UI state to sessionStorage:', e);
    }
};

/**
 * Prepares a contentlet for copying by ensuring it's not locked and clearing binary fields.
 * Binary assets live on the filesystem and must be re-uploaded per locale, so they are nulled out.
 *
 * @param contentlet - The original contentlet to be copied
 * @param fields - The content type fields used to identify binary fields to clear
 * @returns The contentlet ready to populate a new locale version
 */
export const prepareContentletForCopy = (
    contentlet: DotCMSContentlet,
    fields?: DotCMSContentTypeField[]
): DotCMSContentlet => {
    const clearedBinaryFields = (fields ?? [])
        .filter((f) => f.fieldType === DotCMSFieldTypes.BINARY)
        .reduce((acc, f) => ({ ...acc, [f.variable]: null }), {});

    return {
        ...contentlet,
        inode: undefined,
        locked: false,
        lockedBy: undefined,
        ...clearedBinaryFields
    };
};

/**
 * Extracts and parses custom field options from field variables.
 * Looks for 'customFieldOptions' key and parses its JSON value.
 *
 * @param fieldVariables - Array of field variables
 * @returns Parsed custom field options object
 *
 * @example
 * ```ts
 * const options = getCustomFieldOptions(field.fieldVariables);
 * console.log(options.showAsModal); // true
 * ```
 */
export const getCustomFieldOptions = (
    fieldVariables: DotCMSContentTypeFieldVariable[]
): Partial<CustomFieldConfig> => {
    const parsedVars = getFieldVariablesParsed<Record<string, string | boolean>>(fieldVariables);
    const { customFieldOptions } = parsedVars;

    return stringToJson(customFieldOptions as string);
};

/**
 * Creates a complete custom field configuration by merging custom options with defaults
 * and applying individual field variable overrides.
 *
 * @param fieldVariables - Array of field variables
 * @returns Complete custom field configuration with defaults applied
 *
 * @example
 * ```ts
 * const config = createCustomFieldConfig(field.fieldVariables);
 * console.log(config.width); // "90vw" or default "500px"
 * ```
 */
export const createCustomFieldConfig = (
    fieldVariables: DotCMSContentTypeFieldVariable[]
): CustomFieldConfig => {
    const customOptions = getCustomFieldOptions(fieldVariables);

    const individualVars =
        getFieldVariablesParsed<Record<string, string | boolean>>(fieldVariables);

    // Use the default configuration from constants
    const defaults: CustomFieldConfig = { ...DEFAULT_CUSTOM_FIELD_CONFIG };

    // Merge with custom options from JSON
    const mergedConfig: CustomFieldConfig = {
        ...defaults,
        ...customOptions
    };

    // Override with individual field variables (highest priority)
    if (individualVars.showAsModal !== undefined) {
        mergedConfig.showAsModal = individualVars.showAsModal as boolean;
    }

    if (individualVars.width) {
        mergedConfig.width = individualVars.width as string;
    }

    if (individualVars.height) {
        mergedConfig.height = individualVars.height as string;
    }

    return mergedConfig;
};

/**
 * Checks if a field should be flattened (array values joined with commas).
 * Used for multi-select fields that need to be converted to comma-separated strings.
 *
 * @param fieldValue - The field value to check
 * @param field - The field configuration
 * @returns True if the field should be flattened
 */
export const isFlattenedField = (
    fieldValue: unknown,
    field: DotCMSContentTypeField
): fieldValue is string[] => {
    return Array.isArray(fieldValue) && FLATTENED_FIELD_TYPES.includes(field.fieldType);
};

/**
 * Checks if a field is a calendar field (date, datetime, time).
 * Used to determine if special timestamp processing is needed.
 *
 * @param field - The field configuration
 * @returns True if the field is a calendar field
 */
export const isCalendarField = (field: DotCMSContentTypeField): boolean => {
    return CALENDAR_FIELD_TYPES.includes(field.fieldType);
};

/**
 * Parses a calendar value from the backend or form into a numeric UTC timestamp.
 * Accepts numbers, numeric strings, ISO/formatted date strings, and Date objects.
 *
 * @param value - Raw calendar field value
 * @returns Numeric timestamp, null for empty/invalid, or undefined when value is undefined
 */
export const parseCalendarTimestamp = (value: unknown): number | null | undefined => {
    if (value === null || value === undefined) {
        return value as null | undefined;
    }

    if (value === '') {
        return null;
    }

    if (typeof value === 'number') {
        return isNaN(value) || !isFinite(value) ? null : value;
    }

    if (value instanceof Date) {
        const timestamp = value.getTime();

        return isNaN(timestamp) ? null : timestamp;
    }

    if (typeof value === 'string') {
        const trimmedValue = value.trim();

        if (trimmedValue === '') {
            return null;
        }

        const numericValue = Number(trimmedValue);

        if (!isNaN(numericValue) && isFinite(numericValue)) {
            return numericValue;
        }

        const parsed = Date.parse(trimmedValue);

        return isNaN(parsed) ? null : parsed;
    }

    return null;
};

/**
 * Processes calendar field values to ensure they are always numeric timestamps.
 * Handles conversion from Date objects, strings, and validates numeric values.
 *
 * @param fieldValue - The calendar field value (Date, number, string, or null/undefined)
 * @param fieldName - The field name (for logging purposes)
 * @returns Numeric timestamp or null/undefined
 */
export const processCalendarFieldValue = (
    fieldValue: unknown,
    fieldName: string
): number | null | undefined => {
    const parsed = parseCalendarTimestamp(fieldValue);

    if (parsed === null && fieldValue !== null && fieldValue !== undefined && fieldValue !== '') {
        if (typeof fieldValue === 'string') {
            console.warn(`Calendar field ${fieldName} has invalid timestamp string:`, fieldValue);
        } else if (typeof fieldValue !== 'number' && !(fieldValue instanceof Date)) {
            console.error(`Calendar field ${fieldName} received unexpected value:`, {
                value: fieldValue,
                type: typeof fieldValue
            });
        }
    }

    return parsed;
};

/**
 * Processes a single field value based on its field type.
 * Applies appropriate transformations for different field types:
 * - Flattened fields: Joins arrays with commas
 * - Calendar fields: Converts to numeric timestamps
 * - Block Editor: Stringifies object values (see details below)
 * - Other fields: Returns as-is
 *
 * @param fieldValue - The raw field value
 * @param field - The field configuration
 * @returns The processed field value
 */
export const processFieldValue = (
    fieldValue: string | string[] | Date | number | Record<string, unknown> | null | undefined,
    field: DotCMSContentTypeField
): string | number | null | undefined => {
    // Handle flattened fields (multi-select, etc.)
    if (isFlattenedField(fieldValue, field)) {
        return fieldValue.join(',');
    }

    // Handle category fields: join inode array into comma-separated string for the API
    if (field.fieldType === DotCMSFieldTypes.CATEGORY && Array.isArray(fieldValue)) {
        return fieldValue.join(',');
    }

    // Handle calendar fields (date, datetime, time)
    if (isCalendarField(field)) {
        return processCalendarFieldValue(fieldValue, field.variable);
    }

    // Handle Block Editor: the FormControl may hold an object when the form is
    // initialized from a translated contentlet (blockEditorResolutionFn parses
    // the JSON string to an object so the editor can render it). The backend
    // expects a JSON string — sending an object causes it to be stored as
    // Map.toString(), corrupting the field on save.
    if (
        field.fieldType === DotCMSFieldTypes.BLOCK_EDITOR &&
        fieldValue &&
        typeof fieldValue === 'object'
    ) {
        return JSON.stringify(fieldValue);
    }

    // For all other fields, return as-is
    return fieldValue as string | number | null | undefined;
};

/**
 * Whether the sidebar is open for the current item: the override set for that item when there is
 * one, otherwise the user's saved preference (#38655).
 *
 * @param override The per-item override, or `null` when there is none.
 * @param saved The saved preference (`uiState.isSidebarOpen`).
 * @returns True when the sidebar is open.
 */
export function resolveSidebarOpen(override: boolean | null, saved: boolean): boolean {
    return override ?? saved;
}

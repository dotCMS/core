import { DotCMSContentlet, DotCMSContentType } from '@dotcms/dotcms-models';

/** Parts of the editor a content type can go without. */
export type EditorSection = 'workflow' | 'locales' | 'references' | 'comments';

/**
 * An action the editor offers on its own, with no workflow behind it. `id` is the backend's system
 * action it fires and `nameKey` the message key of its label.
 */
export interface StaticAction {
    id: 'EDIT' | 'PUBLISH';
    nameKey: string;
}

/** What the editor does differently for a content type. */
export interface ContentTypeOverrides {
    /** Offered instead of the workflow actions. */
    actions: readonly StaticAction[];
    hiddenSections: readonly EditorSection[];
    /** Whether the type has rules, as pages do. */
    hasRules: boolean;
    /** Variables of the fields that cannot change once they have a saved value. */
    fixedOnceSaved: readonly string[];
}

/**
 * The content types the editor treats differently, by variable. This is the only place that names
 * them: everything else reads the result.
 */
const CONTENT_TYPE_OVERRIDES: Readonly<Record<string, ContentTypeOverrides>> = {
    // Sites take no part in workflows (the backend never returns an action for them), are not
    // multilingual, and have no references. Comments need a workflow task (#39145).
    Host: {
        actions: [
            { id: 'EDIT', nameKey: 'Save' },
            { id: 'PUBLISH', nameKey: 'Save-Activate' }
        ],
        hiddenSections: ['workflow', 'locales', 'references', 'comments'],
        hasRules: true,
        // Saving a new key here does not update the container and template paths that use it.
        fixedOnceSaved: ['hostName']
    }
};

/**
 * What the editor does differently for a content type.
 *
 * @param contentType The content type on screen.
 * @returns Its overrides, or `undefined` for a regular content type.
 */
export const getContentTypeOverrides = (
    contentType: DotCMSContentType | null | undefined
): ContentTypeOverrides | undefined => CONTENT_TYPE_OVERRIDES[contentType?.variable ?? ''];

/**
 * Whether the editor leaves out a section for a content type, and so must not request its data.
 *
 * @param contentType The content type on screen.
 * @param section The section to check.
 * @returns True when the section is hidden.
 */
export const isSectionHidden = (
    contentType: DotCMSContentType | null | undefined,
    section: EditorSection
): boolean => getContentTypeOverrides(contentType)?.hiddenSections.includes(section) ?? false;

/**
 * Whether a field holds a saved value that cannot change, such as the key of a saved site.
 *
 * @param contentlet The saved content, if any.
 * @param variable The field's variable.
 * @returns True when the field must be read-only.
 */
export const isFixedOnceSaved = (
    contentlet: DotCMSContentlet | null | undefined,
    variable: string
): boolean =>
    !!contentlet?.[variable] &&
    !!CONTENT_TYPE_OVERRIDES[contentlet.contentType]?.fixedOnceSaved.includes(variable);

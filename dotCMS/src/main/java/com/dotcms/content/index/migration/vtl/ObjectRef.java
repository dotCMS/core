package com.dotcms.content.index.migration.vtl;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Identifies one object that holds Velocity code, in terms an operator can find in the admin UI
 * without database access (FR-004).
 *
 * @param store      where the object lives
 * @param objectType what kind of object it is, e.g. {@code template}, {@code fileAsset},
 *                   {@code widgetCode} or the simple name of a workflow actionlet class
 * @param objectId   the identifier of a template, container or content item; the inode of a
 *                   content type field; the id of a workflow action class
 * @param language   the language id of a file asset or DotAsset; {@code null} for the other stores
 * @param name       a human-readable name: the title, or {@code //site/path} for a file — never a
 *                   location on disk
 */
public record ObjectRef(
        Store store,
        String objectType,
        String objectId,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long language,
        String name) {
}

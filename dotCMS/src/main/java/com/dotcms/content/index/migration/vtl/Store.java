package com.dotcms.content.index.migration.vtl;

/**
 * The places where Velocity code is kept, each read by its own source in the VTL audit (issue
 * #37520). The store decides how an object is versioned: templates, containers, file assets and
 * DotAssets have a draft (working) and a published (live) version; content type fields and
 * workflow step parameters have neither, so saving them changes the live site at once.
 */
public enum Store {

    /** Templates kept in the database ({@code template} table). */
    DB_TEMPLATE(true),

    /** Containers kept in the database ({@code dot_containers} and {@code container_structures}). */
    DB_CONTAINER(true),

    /** Files stored as file assets, including file templates, file containers and scripting endpoints. */
    FILE_ASSET(true),

    /** Binaries of DotAssets, and any binary field reached through a {@code /dA/} include. */
    DOT_ASSET(true),

    /** Velocity kept in a content type field definition (widget code, pre-execute, custom fields). */
    CONTENT_TYPE_FIELD(false),

    /** Velocity kept in the parameters of a workflow action step. */
    WORKFLOW_STEP(false);

    private final boolean versioned;

    Store(final boolean versioned) {
        this.versioned = versioned;
    }

    /**
     * Whether objects in this store have a separate draft and published version.
     *
     * @return {@code true} for templates, containers, file assets and DotAssets
     */
    public boolean isVersioned() {
        return versioned;
    }
}

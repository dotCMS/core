package com.dotcms.rest.api.v1.page;

import com.dotcms.annotations.Nullable;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What the editor shows before a layout change is saved: the template behind the page, how many pages
 * use it, and which scopes the user can choose.
 */
@Schema(description = "The template behind a page, how many pages use it, and what a layout change can apply to")
public record LayoutReferenceView(
        @Schema(description = "Identifier of the page's template", requiredMode = Schema.RequiredMode.REQUIRED)
        String templateId,

        @Schema(description = "Title of the page's template", requiredMode = Schema.RequiredMode.REQUIRED)
        String templateTitle,

        @Schema(description = "Inode of the template's working version. Send it back as 'templateInode' when saving "
                + "for every page.", requiredMode = Schema.RequiredMode.REQUIRED)
        String templateInode,

        @Schema(description = "Whether the template has changes that are not live. Saving for every page publishes "
                + "them too.", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean templateHasDraft,

        @Schema(description = "How many pages use the template, including pages the user cannot see",
                example = "12", requiredMode = Schema.RequiredMode.REQUIRED)
        int pageCount,

        @Schema(description = "Whether the change can apply to this page only",
                requiredMode = Schema.RequiredMode.REQUIRED)
        Availability page,

        @Schema(description = "Whether the change can apply to every page that uses the template",
                requiredMode = Schema.RequiredMode.REQUIRED)
        Availability everyPage) {

    /**
     * Whether a scope can be chosen, and why not.
     */
    @Schema(name = "LayoutScopeAvailability", description = "Whether a scope can be chosen, and why not")
    public record Availability(
            @Schema(description = "Whether the scope can be chosen", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean available,

            @Nullable
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(description = "Why the scope cannot be chosen. Absent when it can.")
            Reason reason) {

        /** The scope can be chosen when there is no reason against it. */
        static Availability of(@Nullable final Reason reason) {
            return new Availability(reason == null, reason);
        }
    }

    /**
     * Why a scope cannot be chosen.
     */
    public enum Reason {
        /** The user may not both edit and publish the template. */
        NO_TEMPLATE_PERMISSION,
        /** The page already has a layout of its own, so no other page follows it. */
        OWN_LAYOUT,
        /** The built-in template cannot be changed. */
        SYSTEM_TEMPLATE,
        /** The template is hand-coded, so it has no rows and columns. */
        ADVANCED_TEMPLATE,
        /** An experiment variant must not change the original page or other variants. */
        VARIANT
    }
}

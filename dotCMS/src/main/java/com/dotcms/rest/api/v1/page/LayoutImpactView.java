package com.dotcms.rest.api.v1.page;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How much content leaves the pages when some Containers are removed from the layout. It gives numbers
 * only, because they include pages the user may not see.
 *
 * @param pages    how many pages lose content
 * @param contents how many different content items leave them
 */
@Schema(description = "How much content leaves the pages when some Containers are removed from the layout. Includes "
        + "pages the user cannot see.")
public record LayoutImpactView(
        @Schema(description = "How many pages lose content", example = "3",
                requiredMode = Schema.RequiredMode.REQUIRED)
        int pages,

        @Schema(description = "How many different content items leave them", example = "7",
                requiredMode = Schema.RequiredMode.REQUIRED)
        int contents) {
}

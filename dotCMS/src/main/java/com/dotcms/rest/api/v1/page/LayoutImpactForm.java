package com.dotcms.rest.api.v1.page;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Asks how much content would leave the pages if some Containers were removed from the layout.
 */
@Schema(description = "The Containers about to be removed from a layout, and what the change applies to")
public record LayoutImpactForm(
        @Schema(description = "What the change applies to. Defaults to PAGE.")
        LayoutScope scope,

        @Schema(description = "The Container instances about to be removed",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<ContainerInstance> containers) {

    /** Fills in what the request left out. */
    public LayoutImpactForm {
        scope = scope == null ? LayoutScope.PAGE : scope;
        containers = containers == null ? List.of() : List.copyOf(containers);
    }

    /**
     * One use of a Container in a layout.
     */
    @Schema(name = "LayoutContainerInstance", description = "One use of a Container in a layout")
    public record ContainerInstance(
            @Schema(description = "Container identifier or path, as it appears in the layout",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String identifier,

            @Schema(description = "The instance of the Container in the layout", example = "1",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String uuid) {
    }
}

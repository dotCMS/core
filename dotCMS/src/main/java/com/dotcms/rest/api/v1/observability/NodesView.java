package com.dotcms.rest.api.v1.observability;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The running nodes, this one first ({@code GET /v1/observability/nodes}).
 *
 * @param generatedAt when the answer was built, ISO-8601
 * @param nodes       the running nodes, the answering node first
 */
@Schema(description = "The running nodes, the answering node first")
public record NodesView(
        @Schema(description = "When the answer was built, ISO-8601", example = "2026-12-30T10:00:00Z")
        String generatedAt,
        @Schema(description = "The running nodes, the answering node first") List<NodeOptionView> nodes) {
}

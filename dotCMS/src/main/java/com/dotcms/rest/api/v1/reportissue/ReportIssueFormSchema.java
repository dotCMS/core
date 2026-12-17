package com.dotcms.rest.api.v1.reportissue;

import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;

/**
 * OpenAPI schema for a UI issue report.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "A UI issue report. description is required. screenshot is an optional PNG, JPEG, or WebP image.")
public class ReportIssueFormSchema {

    /**
     * Request-body description for reporting a UI issue.
     */
    public static final String DESCRIPTION =
            "The issue description, optional client metadata, and an optional screenshot. "
                    + "Send description, metadata, and anonymous as text parts. "
                    + "Send at most one image, as a part named screenshot (a part named file is accepted as the same image). "
                    + "The image must be PNG, JPEG, or WebP.";

    @FormParam("description")
    @Schema(description = "What went wrong.", required = true)
    public String description;

    @FormParam("metadata")
    @Schema(
            description = "Optional JSON object of client context, sent as text.",
            example = "{\"url\":\"/dotAdmin/\"}")
    public String metadata;

    @FormParam("anonymous")
    @Schema(
            description = "When true, the report omits the signed-in user's identity. "
                    + "Ignored when the server is configured not to include that identity.",
            example = "false")
    public String anonymous;

    @FormParam("screenshot")
    @Schema(
            description = "Optional screenshot. PNG, JPEG, or WebP. A part named file is treated as this same image. "
                    + "Only one image is accepted.",
            type = "string",
            format = "binary")
    public String screenshot;
}

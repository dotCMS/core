package com.dotcms.rest;

import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;

/**
 * OpenAPI schema for a publishing-bundle upload.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Publishing bundle upload. Send one .tar.gz file as a part named file.")
public class PublishingBundleUploadSchema {

    /**
     * Request-body description shared by the sync and background bundle uploads.
     */
    public static final String DESCRIPTION =
            "A .tar.gz publishing bundle. Send it as a part named file, and include a filename "
                    + "that contains .tar.gz. The first part that has a filename is the one imported.";

    @FormParam("file")
    @Schema(
            description = "The .tar.gz publishing bundle. The filename must contain .tar.gz.",
            type = "string",
            format = "binary",
            required = true)
    public String file;
}

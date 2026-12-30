package com.dotcms.rest.tag;

import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;

/**
 * OpenAPI schema for a tag CSV import.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Tag import. One CSV file, sent as a part named file.")
public class TagImportFileSchema {

    /**
     * Request-body description shared by the v1 and v2 tag imports.
     */
    public static final String DESCRIPTION =
            "A CSV file of tags, sent as a part named file. Each line is a tag name, then a site id. "
                    + "An optional header line Tag Name,Host ID is skipped. Only that part is read.";

    @FormParam("file")
    @Schema(
            description = "CSV file: each line is a tag name, then a site id. "
                    + "An optional header line Tag Name,Host ID is skipped.",
            type = "string",
            format = "binary",
            required = true)
    public String file;
}

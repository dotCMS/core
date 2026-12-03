package com.dotcms.rest.api.v1.asset.bulkupload;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;
import java.util.List;

/**
 * OpenAPI schema for a bulk asset upload.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Bulk asset upload. A JSON form part names the target, and one or more files parts carry the binaries.")
public class BulkUploadMultipartSchema {

    /**
     * Request-body description for the bulk asset upload.
     */
    public static final String DESCRIPTION =
            "One JSON part named form, plus one or more parts named files. "
                    + "The form names the target folder or site and the base type. "
                    + "The files are created in the order they are sent.";

    @FormParam("form")
    @Schema(
            description = "JSON object naming the target. baseType is DOTASSET or FILEASSET. "
                    + "Set exactly one of folderId or siteId.",
            required = true,
            example = "{\n  \"baseType\": \"FILEASSET\",\n  \"siteId\": \"8a7d5e23-da1e-420a-b4f0-471e7da8ea2d\",\n  \"totalSizeBytes\": 1024\n}")
    public String form;

    @FormParam("files")
    @ArraySchema(
            arraySchema = @Schema(
                    description = "Files to create as assets, in the order they should be reported.",
                    required = true),
            schema = @Schema(type = "string", format = "binary")
    )
    public List<Object> files;
}

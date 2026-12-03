package com.dotcms.rest.api.v1.apps;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;
import java.util.List;

/**
 * OpenAPI schema for uploading YAML app descriptors.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Upload of one or more YAML app descriptors. Repeat the part named file for each descriptor.")
public class AppDescriptorUploadSchema {

    /**
     * Request-body description for creating app descriptors from uploaded YAML.
     */
    public static final String DESCRIPTION =
            "One or more YAML app descriptors. Repeat the part named file for each file. "
                    + "Only parts named file are read.";

    @FormParam("file")
    @ArraySchema(
            arraySchema = @Schema(
                    description = "YAML app descriptor files.",
                    required = true),
            schema = @Schema(type = "string", format = "binary")
    )
    public List<Object> file;
}

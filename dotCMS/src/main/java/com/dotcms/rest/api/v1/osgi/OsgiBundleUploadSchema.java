package com.dotcms.rest.api.v1.osgi;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;
import java.util.List;

/**
 * OpenAPI schema for an OSGi plugin upload.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "OSGi plugin upload. Repeat the part named file once per JAR. "
        + "Only that part name is read, and only files whose names end in .jar are kept.")
public class OsgiBundleUploadSchema {

    /**
     * Request-body description shared by the legacy and v1 upload operations.
     */
    public static final String DESCRIPTION =
            "One or more plugin JAR files. Repeat the part named file once per JAR. "
                    + "Only parts named file are read, and only files whose names end in .jar are kept. "
                    + "A different part name is ignored, and the call can still return 200 with an empty list.";

    @FormParam("file")
    @ArraySchema(
            arraySchema = @Schema(
                    description = "Plugin JAR files. Repeat this part for each JAR.",
                    required = true),
            schema = @Schema(type = "string", format = "binary")
    )
    public List<Object> file;
}

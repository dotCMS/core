package com.dotcms.rest.api;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;
import java.util.List;

/**
 * OpenAPI schema for the multipart form accepted by the JavaScript and Velocity endpoints.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Multipart body for a scripted endpoint. A JSON part is passed to the script "
        + "as its body, and file parts are passed as uploads.")
public class ScriptingMultipartSchema {

    /**
     * Request-body description shared by the JavaScript and Velocity multipart operations.
     */
    public static final String DESCRIPTION =
            "Optional JSON body and uploaded files for the script. A part named json, or any part "
                    + "with media type application/json, is parsed and passed to the script as the request body. "
                    + "Parts named file are passed as uploaded files. Any other part name is ignored.";

    @FormParam("json")
    @Schema(
            description = "JSON object the script receives as its request body. Send it as a part named json, "
                    + "or as a part with media type application/json.",
            example = "{\"title\":\"Hello\"}")
    public String json;

    @FormParam("file")
    @ArraySchema(
            arraySchema = @Schema(description = "Files the script receives. Repeat the part named file for each file."),
            schema = @Schema(type = "string", format = "binary")
    )
    public List<Object> file;
}

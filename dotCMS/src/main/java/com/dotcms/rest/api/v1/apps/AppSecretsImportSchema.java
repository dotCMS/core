package com.dotcms.rest.api.v1.apps;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;
import java.util.List;

/**
 * OpenAPI schema for importing an encrypted app-secrets export.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Import of an encrypted app-secrets export. The password is a JSON part named json, "
        + "and the export is a part named file.")
public class AppSecretsImportSchema {

    /**
     * Request-body description for the app-secrets import.
     */
    public static final String DESCRIPTION =
            "An encrypted app-secrets export and the password it was encrypted with. "
                    + "Send the password as a part named json whose value is a JSON object, "
                    + "and the export as a part named file.";

    @FormParam("json")
    @Schema(
            description = "JSON object carrying the password the export was encrypted with.",
            example = "{\"password\":\"the-export-password\"}",
            required = true)
    public String json;

    @FormParam("file")
    @ArraySchema(
            arraySchema = @Schema(
                    description = "Encrypted app-secrets export files.",
                    required = true),
            schema = @Schema(type = "string", format = "binary")
    )
    public List<Object> file;
}

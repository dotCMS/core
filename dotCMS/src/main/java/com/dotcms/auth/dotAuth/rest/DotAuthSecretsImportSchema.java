package com.dotcms.auth.dotAuth.rest;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import javax.ws.rs.FormParam;
import java.util.List;

/**
 * OpenAPI schema for importing an encrypted dotAuth secrets export.
 * The resource method still binds {@code FormDataMultiPart}; this class only describes the form.
 */
@Schema(description = "Import of an encrypted dotAuth secrets export. The password is a JSON part named json, "
        + "and the export is a part named file.")
public class DotAuthSecretsImportSchema {

    /**
     * Request-body description for the dotAuth secrets import.
     */
    public static final String DESCRIPTION =
            "An encrypted export containing only OAuth, OIDC, SAML, and headless dotAuth secrets, "
                    + "plus the password it was encrypted with. Send the password as a part named json "
                    + "whose value is a JSON object. The password must be 14 to 32 characters. "
                    + "Send the export as a part named file.";

    @FormParam("json")
    @Schema(
            description = "JSON object carrying the export password. The password must be 14 to 32 characters.",
            example = "{\"password\":\"the-export-password\"}",
            required = true)
    public String json;

    @FormParam("file")
    @ArraySchema(
            arraySchema = @Schema(
                    description = "Encrypted dotAuth secrets export files.",
                    required = true),
            schema = @Schema(type = "string", format = "binary")
    )
    public List<Object> file;
}

package com.dotcms.rest.api.v1.drive.export;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;
import org.immutables.value.Value;

/**
 * The folders and contentlets selected in Content Drive for an export.
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
@JsonSerialize(as = ExportSelectionForm.class)
@JsonDeserialize(as = ExportSelectionForm.class)
@Schema(description = "Folders and contentlets selected in Drive. Folders and contentlets "
        + "together count toward `CONTENT_DRIVE_EXPORT_MAX_SELECTED_ITEMS`; a folder counts as one.")
@JsonIgnoreProperties(ignoreUnknown = true)
public interface AbstractExportSelectionForm {

    /**
     * Site-qualified folder paths, {@code //host/path/}, as Drive sends them for bulk duplicate.
     * Each folder brings every contentlet below it.
     *
     * @return the selected folders; empty when none
     */
    @Schema(description = "Selected folders as asset paths on the browsed site. Each exports "
            + "every contentlet below it, at any depth, in every language, archived included.",
            example = "[\"//demo.dotcms.com/blog/\"]")
    @JsonProperty("folders")
    List<String> folders();

    /**
     * The selected contentlets, each in the language that was selected.
     *
     * @return the selected contentlets; empty when none
     */
    @Schema(description = "Selected contentlets, one entry per selected language version.")
    @JsonProperty("contentlets")
    List<ExportContentletRefForm> contentlets();
}

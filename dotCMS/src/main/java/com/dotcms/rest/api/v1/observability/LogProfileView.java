package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logging.LogProfile;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * A shipped log profile, with its name and description in the user's language.
 *
 * @param id             the profile id
 * @param nameKey        the message key of the name
 * @param descriptionKey the message key of the description
 * @param name           the name
 * @param description    the description
 * @param volume         LOW, MODERATE or HIGH
 * @param loggerCount    how many names it changes
 * @param packages       the packages it changes
 * @param classes        the classes it changes
 * @param activeChangeId the id of its ACTIVE change, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LogProfileView(String id, String nameKey, String descriptionKey, String name, String description,
        String volume, int loggerCount, List<String> packages, List<String> classes, String activeChangeId) {

    /**
     * Maps a profile.
     *
     * @param profile        the profile
     * @param name           its translated name
     * @param description    its translated description
     * @param activeChangeId the id of its ACTIVE change, or {@code null}
     * @return the view
     */
    public static LogProfileView from(final LogProfile profile, final String name, final String description,
            final String activeChangeId) {
        return new LogProfileView(profile.id(), profile.nameKey(), profile.descriptionKey(), name, description,
                profile.volume().name(), profile.loggerCount(), profile.packages(), profile.classes(),
                activeChangeId);
    }
}

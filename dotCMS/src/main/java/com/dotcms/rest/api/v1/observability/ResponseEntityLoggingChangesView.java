package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Response envelope of the active logging changes: the standard {@link ResponseEntityView} around
 * {@code List<LoggingChangeView>}, plus {@code generatedAt}, the server time the answer was built. The portlet counts
 * each change's time remaining from that time, so a browser whose clock is off still shows the right minutes.
 */
public class ResponseEntityLoggingChangesView extends ResponseEntityView<List<LoggingChangeView>> {

    private final Instant generatedAt;

    /**
     * Wraps the active changes with the time the answer was built.
     *
     * @param entity      the active changes
     * @param generatedAt the server time the answer was built
     */
    public ResponseEntityLoggingChangesView(final List<LoggingChangeView> entity, final Instant generatedAt) {
        super(entity, List.of(), List.of(), Map.of(), List.of(), null);
        this.generatedAt = generatedAt;
    }

    /**
     * The server time the answer was built, as an ISO-8601 string.
     *
     * @return the time the answer was built
     */
    @JsonSerialize(using = ToStringSerializer.class)
    public Instant getGeneratedAt() {
        return generatedAt;
    }
}

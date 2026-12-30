package com.dotcms.rest.api.v1.system.logger;

import com.dotcms.observability.ObservabilityFeature;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;

/**
 * The body of {@code PUT /v1/logger}. It holds the form this deployment accepts: {@link ChangeLoggerForm}, which is
 * main's, while the Observability feature is off, and {@link TimedChangeLoggerForm} while it is on. The form is bound
 * straight from the request's own parser, so a body main would refuse (wrong shape, unknown field such as
 * {@code durationMinutes} even when {@code null}, truncated text) fails with the same exception, message and source
 * location as on main. The OpenAPI request body schema is
 * {@link TimedChangeLoggerForm}, set on the resource method, so it lists {@code durationMinutes} for the flag-on mode.
 */
@JsonDeserialize(using = ChangeLoggerRequest.Deserializer.class)
public class ChangeLoggerRequest {

    private final ChangeLoggerForm form;

    /**
     * @param form the form read from the body
     */
    public ChangeLoggerRequest(final ChangeLoggerForm form) {
        this.form = form;
    }

    /**
     * Returns the form read from the body.
     *
     * @return {@link ChangeLoggerForm}, or {@link TimedChangeLoggerForm} while the Observability feature is on
     */
    public ChangeLoggerForm getForm() {
        return form;
    }

    /** Binds the live parser to the form type the feature flag selects. */
    static class Deserializer extends JsonDeserializer<ChangeLoggerRequest> {

        /**
         * Reads the form the flag selects from the parser, without building a tree first.
         *
         * @param parser  the request body parser
         * @param context the deserialization context
         * @return the request holding the form
         * @throws IOException when the body does not bind to that form
         */
        @Override
        public ChangeLoggerRequest deserialize(final JsonParser parser, final DeserializationContext context)
                throws IOException {

            final Class<? extends ChangeLoggerForm> formType = ObservabilityFeature.isEnabled()
                    ? TimedChangeLoggerForm.class : ChangeLoggerForm.class;
            return new ChangeLoggerRequest(context.readValue(parser, formType));
        }
    }
}

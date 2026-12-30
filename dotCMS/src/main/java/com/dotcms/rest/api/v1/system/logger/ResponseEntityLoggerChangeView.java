package com.dotcms.rest.api.v1.system.logger;

import com.dotcms.rest.MessageEntity;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.api.v1.observability.ConfirmationView;
import java.util.List;
import java.util.Map;

/**
 * The answer of {@code PUT /api/v1/logger}: the names and their new level, as before, plus which running nodes
 * confirmed the change. Clients must treat {@code confirmation} as optional, because older releases do not send it.
 */
public class ResponseEntityLoggerChangeView extends ResponseEntityView<List<LoggerView>> {

    private final ConfirmationView confirmation;

    /**
     * @param entity       the names given and their new level
     * @param messages     the notes of the change, or an empty list
     * @param confirmation which running nodes applied the change, or {@code null}
     */
    public ResponseEntityLoggerChangeView(final List<LoggerView> entity, final List<MessageEntity> messages,
            final ConfirmationView confirmation) {
        super(entity, List.of(), messages, Map.of());
        this.confirmation = confirmation;
    }

    /**
     * Returns which running nodes applied the change.
     *
     * @return the confirmation, or {@code null}
     */
    public ConfirmationView getConfirmation() {
        return confirmation;
    }
}

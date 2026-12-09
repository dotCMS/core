package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.MessageEntity;
import com.dotcms.rest.Pagination;
import com.dotcms.rest.ResponseEntityView;
import java.util.List;
import java.util.Map;

/**
 * Response envelope of the observability logging endpoints: the standard {@link ResponseEntityView} around
 * {@code List<ChangeRecordEntryView>}.
 */
public class ResponseEntityChangeRecordEntriesView extends ResponseEntityView<List<ChangeRecordEntryView>> {

    /**
     * Wraps the entity with messages and, for a list, its page.
     *
     * @param entity     the entity
     * @param messages   the notes of a write, or an empty list
     * @param pagination the page of a list, or {@code null}
     */
    public ResponseEntityChangeRecordEntriesView(final List<ChangeRecordEntryView> entity, final List<MessageEntity> messages,
            final Pagination pagination) {
        super(entity, List.of(), messages, Map.of(), List.of(), pagination);
    }
}

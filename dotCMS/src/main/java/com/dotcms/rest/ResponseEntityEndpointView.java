package com.dotcms.rest;

import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import java.util.List;

/**
 * View class for Environment/Endpoint
 * @author jsanca
 */
public class ResponseEntityEndpointView extends ResponseEntityView<PublishingEndPoint> {

    public ResponseEntityEndpointView(final PublishingEndPoint entity) {
        super(entity);
    }

    /**
     * Wraps a saved endpoint together with any warning its validation left, so the caller can show
     * it with the endpoint. See {@link PublishingEndPoint#getValidationWarning()}.
     *
     * @param entity the saved {@link PublishingEndPoint}
     * @return the view, with the warning in {@code messages} when there is one
     */
    public static ResponseEntityEndpointView withValidationWarning(final PublishingEndPoint entity) {
        return new ResponseEntityEndpointView(entity, entity.getValidationWarning()
                .map(warning -> List.of(new MessageEntity(warning)))
                .orElse(List.of()));
    }

    private ResponseEntityEndpointView(final PublishingEndPoint entity, final List<MessageEntity> messages) {
        super(entity, messages);
    }
}

package com.dotcms.rest.api.v1.health;

import com.dotcms.rest.ResponseEntityView;
import java.util.List;

/**
 * Response envelope for {@code GET /api/v1/health/settings}: one entry per registered health check.
 */
public class ResponseEntityHealthCheckSettingsView extends ResponseEntityView<List<HealthCheckSettingsView>> {

    /**
     * Wraps the settings.
     *
     * @param entity one entry per registered health check
     */
    public ResponseEntityHealthCheckSettingsView(final List<HealthCheckSettingsView> entity) {
        super(entity);
    }
}

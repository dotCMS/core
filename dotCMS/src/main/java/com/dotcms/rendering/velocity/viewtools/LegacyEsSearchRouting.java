package com.dotcms.rendering.velocity.viewtools;

import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotmarketing.util.Config;

/**
 * Decides who answers the deprecated {@code $estool.esSearch()} / {@code $estool.esRaw()}: the old
 * Elasticsearch-only path, or the vendor-neutral search, whose types keep the Elasticsearch member
 * names templates use (#38914).
 */
final class LegacyEsSearchRouting {

    private LegacyEsSearchRouting() {
    }

    /**
     * Whether the deprecated methods are served by the neutral search. Read on every call, so a
     * change to the flag or to the migration phase applies to the next render, without a restart.
     *
     * <ul>
     *   <li>Phase 3: always, since Elasticsearch no longer receives writes. The flag is ignored.</li>
     *   <li>Before Phase 3: an explicit value of
     *       {@link FeatureFlagName#FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT} wins. Only
     *       {@code true} (any case) turns it on; any other non-blank value, such as {@code 1},
     *       {@code yes} or {@code on}, counts as an explicit {@code false}.</li>
     *   <li>Not set: on in Phase 2 (reads already come from OpenSearch), off in Phases 0 and 1.</li>
     * </ul>
     *
     * @return {@code true} when the neutral search must serve the call
     */
    static boolean useNeutralSearch() {
        final MigrationPhase phase = MigrationPhase.current();
        if (phase.isMigrationComplete()) {
            return true;
        }
        final String explicit = Config.getStringProperty(
                FeatureFlagName.FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT, null);
        if (explicit != null && !explicit.isBlank()) {
            return Boolean.parseBoolean(explicit.trim());
        }
        return phase.isReadEnabled();
    }
}

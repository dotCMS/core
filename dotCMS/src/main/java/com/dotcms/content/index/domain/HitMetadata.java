package com.dotcms.content.index.domain;

import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * Per-hit values that exist only when the query asks for them: the document version, sequence
 * number and primary term, the score explanation, inner hits, the named queries that matched and
 * the requested field values. Captured from both engines for the Velocity compatibility wrapper
 * (#38766, #38914).
 *
 * <p>A value the engine did not return is {@code null} (scalars) or empty (collections). The
 * "not set" values Elasticsearch printed (version -1, sequence number -2, primary term 0) are not
 * stored here; the wrapper prints them.</p>
 *
 * @param getVersion        the document version, or {@code null}
 * @param getSeqNo          the sequence number, or {@code null}
 * @param getPrimaryTerm    the primary term, or {@code null}
 * @param getExplanation    the score explanation, or {@code null}
 * @param getInnerHits      inner hits by name; empty, never {@code null}
 * @param getMatchedQueries names of the queries that matched; empty, never {@code null}
 * @param getFieldValues    requested field values by field name; empty, never {@code null}
 */
public record HitMetadata(
        @Nullable Long getVersion,
        @Nullable Long getSeqNo,
        @Nullable Long getPrimaryTerm,
        @Nullable HitExplanation getExplanation,
        Map<String, SearchHits> getInnerHits,
        List<String> getMatchedQueries,
        Map<String, List<Object>> getFieldValues) {

    /** Canonical constructor; {@code null} collections become empty. */
    public HitMetadata {
        getInnerHits = getInnerHits == null ? Map.of() : getInnerHits;
        getMatchedQueries = getMatchedQueries == null ? List.of() : getMatchedQueries;
        getFieldValues = getFieldValues == null ? Map.of() : getFieldValues;
    }
}

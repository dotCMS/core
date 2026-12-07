package com.dotcms.content.index.migration.drift;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * The body of one drift report call: the rows found in the windows this call walked, and where the
 * next call has to resume.
 *
 * @param slot                     {@code working} or {@code live}
 * @param engine                   always {@code OS}: the report compares against OpenSearch only
 * @param index                    the physical OpenSearch index that was walked
 * @param phase                    the migration phase the call ran in
 * @param notices                  fixed caveats that explain how to read the rows
 * @param orphansWithoutIdentifier how many documents have no {@code identifier_dotraw} in total;
 *                                 present only when more exist than this call reported
 * @param rows                     the drifting documents, at most the requested {@code limit}
 * @param stoppedOnDeadline        true when the call returned because its time budget ran out
 * @param cursor                   where the next call resumes; absent when the walk is complete
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IndexDriftPage(
        String slot,
        String engine,
        String index,
        Phase phase,
        List<String> notices,
        Long orphansWithoutIdentifier,
        List<IndexDriftRow> rows,
        boolean stoppedOnDeadline,
        String cursor) {

    /** The engine the report compares the database against. */
    public static final String ENGINE = "OS";

    /**
     * The migration phase a call ran in.
     *
     * @param current the phase number, 0 to 3
     * @param name    the phase constant name, e.g. {@code PHASE_1_DUAL_WRITE_ES_READS}
     */
    public record Phase(int current, String name) {}
}

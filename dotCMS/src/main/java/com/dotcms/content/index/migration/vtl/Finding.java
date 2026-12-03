package com.dotcms.content.index.migration.vtl;

import java.util.List;

/**
 * One occurrence of a rule in one place: a deprecated call, a member read from its result, or a
 * pattern that blocks the rewrite. It carries enough to find the place in the admin UI (FR-004) and
 * never carries the code itself.
 *
 * @param store           where the object lives
 * @param objectType      what kind of object it is
 * @param objectId        the object's identifier
 * @param language        the language id for file assets and DotAssets, otherwise {@code null}
 * @param name            the title, or {@code //site/path} for files
 * @param part            the part of the object holding the code (see {@link CodePiece#part()})
 * @param line            1-based line within that part
 * @param column          1-based column within that line
 * @param rule            the id of the equivalence entry or of the fixed rule that produced it
 * @param classification  whether the tool can rewrite it, a person must, or it is only informational
 * @param severity        {@link Severity#HIGHEST} for findings that fail silently and cannot be
 *                        rewritten, such as {@code toString()} used as JSON
 * @param affects         which versions contain the occurrence
 * @param status          whether the finding is still open, or converted in the draft and waiting
 *                        for the draft to be published (FR-003a)
 * @param reason          for manual findings, the member involved and why it has no equivalent
 * @param lock            the edit lock on the object, if any (FR-004)
 * @param includedBy      every object that includes the file holding this finding (FR-003)
 * @param goesLiveOnApply the include that makes this never-published file render from its draft on
 *                        the live site, if any (FR-011a); filled by the rewrite modes
 */
public record Finding(
        Store store,
        String objectType,
        String objectId,
        Long language,
        String name,
        String part,
        int line,
        int column,
        String rule,
        Classification classification,
        Severity severity,
        Affects affects,
        Status status,
        String reason,
        LockInfo lock,
        List<ObjectRef> includedBy,
        String goesLiveOnApply) {

    /** What can be done about a finding. */
    public enum Classification {
        /** Every member involved has a neutral equivalent and the code is provably local. */
        AUTO_REWRITABLE,
        /** A person must change it; {@code reason} says why. */
        MANUAL,
        /** Reported for completeness only, e.g. a call inside a Velocity comment. */
        INFORMATIONAL,
        /**
         * An include whose path is computed at render time: the files it reaches cannot be
         * attributed to the includer. Always reported, counted apart from the manual work.
         */
        UNRESOLVED_INCLUDE
    }

    /** How urgent a finding is. */
    public enum Severity {
        /** Fails silently after the migration and cannot be rewritten automatically. */
        HIGHEST,
        /** Every other finding. */
        NORMAL
    }

    /** Which versions of an object contain the occurrence. */
    public enum Affects {
        /** Only the draft. */
        WORKING,
        /** Only the published version. */
        LIVE,
        /** Both, or the store has no versions. */
        BOTH
    }

    /** Where a finding stands. */
    public enum Status {
        /** Still present in the draft. */
        OPEN,
        /** Gone from the draft but still present in the published version: publishing is pending. */
        CONVERTED_PUBLISH_PENDING
    }
}

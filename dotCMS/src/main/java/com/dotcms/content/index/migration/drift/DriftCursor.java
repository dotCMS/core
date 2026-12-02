package com.dotcms.content.index.migration.drift;

/**
 * Where a drift walk stopped, handed to the caller as an opaque string and handed back on the next
 * call. Nothing is kept on the server between calls.
 *
 * <p>Encoded as base64url of a compact JSON object, at most {@value #MAX_ENCODED_LENGTH} characters.
 * Every field is checked when it comes back: a cursor that does not decode, is too long, names
 * another slot or carries out-of-range values is rejected as a bad request. The window size is not
 * part of the cursor, so a caller cannot use it to widen a step.</p>
 *
 * @param version     format version, always {@value #VERSION}
 * @param slot        the slot being walked; must equal the request's {@code index}
 * @param index       the physical OpenSearch index being walked; a call fails with a conflict when
 *                    it is no longer the slot's active index
 * @param step        which direction the walk is in
 * @param db          the last database key scanned or returned; null before the first window
 * @param os          the sort values of the last document scanned or returned; null before the
 *                    first reverse page
 * @param orphansDone whether the documents without {@code identifier_dotraw} were already reported
 */
public record DriftCursor(
        int version,
        DriftSlot slot,
        String index,
        Step step,
        DbKey db,
        OsKey os,
        boolean orphansDone) {

    /** The only cursor format version. */
    public static final int VERSION = 1;

    /** Longest encoded cursor accepted, in characters (2 KiB). */
    public static final int MAX_ENCODED_LENGTH = 2048;

    /** Length of {@code contentlet_version_info.identifier} and of an inode column. */
    public static final int MAX_ID_LENGTH = 36;

    /** Length of {@code contentlet_version_info.variant_id}. */
    public static final int MAX_VARIANT_LENGTH = 255;

    /** Longest physical index name accepted in a cursor. */
    public static final int MAX_INDEX_LENGTH = 255;

    /** The two directions of a walk. */
    public enum Step {
        /** Database rows looked up in the index: finds MISSING and STALE. */
        PAGE,
        /** Index documents looked up in the database: finds EXTRA. */
        REVERSE
    }

    /**
     * A {@code contentlet_version_info} primary key.
     *
     * @param identifier the identifier
     * @param lang       the language id
     * @param variantId  the variant id
     */
    public record DbKey(String identifier, long lang, String variantId) {}

    /**
     * The four values the reverse step sorts the index on, as OpenSearch returns them in a hit's
     * {@code sort} array.
     *
     * @param identifier the {@code identifier_dotraw} value (lower case)
     * @param languageId the {@code languageid} value
     * @param variant    the {@code variant} value
     * @param inode      the {@code inode_dotraw} value (lower case)
     */
    public record OsKey(String identifier, long languageId, String variant, String inode) {}

    /**
     * The cursor of a walk that has not started yet.
     *
     * @param slot  the slot to walk
     * @param index the slot's active OpenSearch index
     * @return a cursor positioned before the first database window
     */
    public static DriftCursor start(final DriftSlot slot, final String index) {
        return new DriftCursor(VERSION, slot, index, Step.PAGE, null, null, false);
    }

    /**
     * Encodes this cursor for the response.
     *
     * @return the base64url string
     */
    public String encode() {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Decodes and validates a cursor sent back by the caller.
     *
     * @param encoded     the value of the {@code cursor} request parameter
     * @param requestSlot the slot named by the request's {@code index} parameter
     * @return the decoded cursor
     * @throws DriftException of kind {@link DriftException.Kind#BAD_REQUEST} when the value is
     *                        malformed, too long, out of range or names another slot
     */
    public static DriftCursor decode(final String encoded, final DriftSlot requestSlot) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}

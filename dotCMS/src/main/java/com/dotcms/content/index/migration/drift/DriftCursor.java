package com.dotcms.content.index.migration.drift;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;
import java.util.Optional;
import java.util.Set;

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

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String F_VERSION = "v";
    private static final String F_SLOT = "slot";
    private static final String F_INDEX = "index";
    private static final String F_STEP = "step";
    private static final String F_DB = "db";
    private static final String F_OS = "os";
    private static final String F_ORPHANS_DONE = "orphansDone";
    private static final Set<String> FIELDS =
            Set.of(F_VERSION, F_SLOT, F_INDEX, F_STEP, F_DB, F_OS, F_ORPHANS_DONE);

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
        final ObjectNode json = MAPPER.createObjectNode();
        json.put(F_VERSION, version);
        json.put(F_SLOT, slot.wireName());
        json.put(F_INDEX, index);
        json.put(F_STEP, step.name());
        if (db == null) {
            json.putNull(F_DB);
        } else {
            json.putArray(F_DB).add(db.identifier()).add(db.lang()).add(db.variantId());
        }
        if (os == null) {
            json.putNull(F_OS);
        } else {
            json.putArray(F_OS).add(os.identifier()).add(os.languageId()).add(os.variant())
                    .add(os.inode());
        }
        json.put(F_ORPHANS_DONE, orphansDone);
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.toString().getBytes(StandardCharsets.UTF_8));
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
        if (encoded == null || encoded.isEmpty()) {
            throw invalid("it is empty");
        }
        if (encoded.length() > MAX_ENCODED_LENGTH) {
            throw invalid("it is longer than " + MAX_ENCODED_LENGTH + " characters");
        }
        final JsonNode json;
        try {
            json = MAPPER.readTree(Base64.getUrlDecoder().decode(encoded));
        } catch (Exception e) {
            throw invalid("it does not decode");
        }
        if (json == null || !json.isObject()) {
            throw invalid("it does not decode");
        }
        for (final Iterator<String> names = json.fieldNames(); names.hasNext(); ) {
            final String name = names.next();
            if (!FIELDS.contains(name)) {
                throw invalid("it has an unknown field");
            }
        }

        final JsonNode version = json.get(F_VERSION);
        if (version == null || !version.isInt() || version.intValue() != VERSION) {
            throw invalid("its version is not supported");
        }
        final DriftSlot slot = DriftSlot.parse(text(json.get(F_SLOT), MAX_INDEX_LENGTH, F_SLOT))
                .orElseThrow(() -> invalid("its slot is unknown"));
        if (slot != requestSlot) {
            throw invalid("it was issued for the " + slot.wireName() + " index");
        }
        final String index = text(json.get(F_INDEX), MAX_INDEX_LENGTH, F_INDEX);
        final Step step = parseStep(text(json.get(F_STEP), MAX_INDEX_LENGTH, F_STEP));
        final JsonNode orphansDone = json.get(F_ORPHANS_DONE);
        if (orphansDone == null || !orphansDone.isBoolean()) {
            throw invalid("its orphansDone value is not a boolean");
        }
        return new DriftCursor(VERSION, slot, index, step, dbKey(json.get(F_DB)),
                osKey(json.get(F_OS)), orphansDone.booleanValue());
    }

    private static Step parseStep(final String value) {
        for (final Step candidate : Step.values()) {
            if (candidate.name().equals(value)) {
                return candidate;
            }
        }
        throw invalid("its step is unknown");
    }

    private static DbKey dbKey(final JsonNode node) {
        final Optional<ArrayNode> values = tuple(node, 3, F_DB);
        return values.map(a -> new DbKey(text(a.get(0), MAX_ID_LENGTH, F_DB),
                        number(a.get(1), F_DB), text(a.get(2), MAX_VARIANT_LENGTH, F_DB)))
                .orElse(null);
    }

    private static OsKey osKey(final JsonNode node) {
        final Optional<ArrayNode> values = tuple(node, 4, F_OS);
        return values.map(a -> new OsKey(text(a.get(0), MAX_ID_LENGTH, F_OS),
                        number(a.get(1), F_OS), text(a.get(2), MAX_VARIANT_LENGTH, F_OS),
                        text(a.get(3), MAX_ID_LENGTH, F_OS)))
                .orElse(null);
    }

    /** An absent or null key, or an array of exactly {@code arity} elements. */
    private static Optional<ArrayNode> tuple(final JsonNode node, final int arity, final String field) {
        if (node == null || node.isNull()) {
            return Optional.empty();
        }
        if (!node.isArray() || node.size() != arity) {
            throw invalid("its " + field + " key is malformed");
        }
        return Optional.of((ArrayNode) node);
    }

    /** A non-empty string no longer than {@code maxLength}. */
    private static String text(final JsonNode node, final int maxLength, final String field) {
        if (node == null || !node.isTextual() || node.textValue().isEmpty()
                || node.textValue().length() > maxLength) {
            throw invalid("its " + field + " value is missing or out of range");
        }
        return node.textValue();
    }

    /** A non-negative integral number that fits a long. */
    private static long number(final JsonNode node, final String field) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()
                || node.longValue() < 0) {
            throw invalid("its " + field + " language is not a valid number");
        }
        return node.longValue();
    }

    private static DriftException invalid(final String why) {
        return new DriftException(DriftException.Kind.BAD_REQUEST,
                "The cursor is not valid: " + why + ". Start a new walk without a cursor.");
    }
}

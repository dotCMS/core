package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotcms.content.index.migration.drift.DriftCursor.Step;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/**
 * The cursor is the only state a walk keeps between calls, and it comes back from the caller, so
 * every value in it is untrusted. These tests prove it survives a round trip and that anything
 * malformed, oversized or aimed at another slot is rejected as a bad request. The cursor also records
 * the filters it was issued for, so a caller cannot resume a walk with different ones.
 */
class DriftCursorTest {

    private static final String INDEX = "cluster_abc.working_20261127.os";

    private static String b64(final String json) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertBadRequest(final String encoded, final DriftSlot slot) {
        final DriftException e = assertThrows(DriftException.class,
                () -> DriftCursor.decode(encoded, slot));
        assertEquals(DriftException.Kind.BAD_REQUEST, e.kind());
    }

    /** A cursor in the page step, with a database key, comes back equal. */
    @Test
    void roundTrip_pageStep() {
        final DriftCursor cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE,
                new DbKey("SYSTEM_HOST", 1, "DEFAULT"), null, false);
        assertEquals(cursor, DriftCursor.decode(cursor.encode(), DriftSlot.WORKING));
    }

    /** A cursor in the reverse step, with sort values and orphans done, comes back equal. */
    @Test
    void roundTrip_reverseStep() {
        final DriftCursor cursor = new DriftCursor(1, DriftSlot.LIVE, INDEX, Step.REVERSE,
                new DbKey("f0e1d2c3-0000-4000-8000-000000000001", 10, "my_variant"),
                new OsKey("f0e1d2c3-0000-4000-8000-000000000001", 10, "my_variant",
                        "0b2c0000-0000-4000-8000-000000000002"), true);
        assertEquals(cursor, DriftCursor.decode(cursor.encode(), DriftSlot.LIVE));
    }

    /** The encoded form is URL-safe base64 that fits the limit. */
    @Test
    void encode_isUrlSafeAndBounded() {
        final String encoded = DriftCursor.start(DriftSlot.WORKING, INDEX).encode();
        assertTrue(encoded.matches("[A-Za-z0-9_-]+"), encoded);
        assertTrue(encoded.length() <= DriftCursor.MAX_ENCODED_LENGTH);
    }

    /** A cursor issued for the working slot cannot be replayed against the live slot. */
    @Test
    void decode_otherSlot_rejected() {
        final String encoded = DriftCursor.start(DriftSlot.WORKING, INDEX).encode();
        assertBadRequest(encoded, DriftSlot.LIVE);
    }

    /** Anything over 2 KiB is rejected before it is decoded. */
    @Test
    void decode_tooLong_rejected() {
        assertBadRequest("A".repeat(DriftCursor.MAX_ENCODED_LENGTH + 1), DriftSlot.WORKING);
    }

    /** Not base64. */
    @Test
    void decode_notBase64_rejected() {
        assertBadRequest("***not base64***", DriftSlot.WORKING);
    }

    /** Base64 of something that is not JSON. */
    @Test
    void decode_notJson_rejected() {
        assertBadRequest(b64("hello"), DriftSlot.WORKING);
    }

    /** An unknown version. */
    @Test
    void decode_unknownVersion_rejected() {
        assertBadRequest(b64("{\"v\":2,\"slot\":\"working\",\"index\":\"" + INDEX
                + "\",\"step\":\"PAGE\",\"db\":null,\"os\":null,\"orphansDone\":false}"), DriftSlot.WORKING);
    }

    /** An unknown step. */
    @Test
    void decode_unknownStep_rejected() {
        assertBadRequest(b64("{\"v\":1,\"slot\":\"working\",\"index\":\"" + INDEX
                + "\",\"step\":\"SIDEWAYS\",\"db\":null,\"os\":null,\"orphansDone\":false}"), DriftSlot.WORKING);
    }

    /** A missing index name. */
    @Test
    void decode_missingIndex_rejected() {
        assertBadRequest(b64("{\"v\":1,\"slot\":\"working\",\"step\":\"PAGE\",\"db\":null,"
                + "\"os\":null,\"orphansDone\":false}"), DriftSlot.WORKING);
    }

    /** An identifier longer than the column it comes from. */
    @Test
    void decode_identifierTooLong_rejected() {
        final DriftCursor cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE,
                new DbKey("x".repeat(DriftCursor.MAX_ID_LENGTH + 1), 1, "DEFAULT"), null, false);
        assertBadRequest(cursor.encode(), DriftSlot.WORKING);
    }

    /** A variant longer than the column it comes from. */
    @Test
    void decode_variantTooLong_rejected() {
        final DriftCursor cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE,
                new DbKey("abc", 1, "v".repeat(DriftCursor.MAX_VARIANT_LENGTH + 1)), null, false);
        assertBadRequest(cursor.encode(), DriftSlot.WORKING);
    }

    /** A language id of the wrong type. */
    @Test
    void decode_wrongTypeInKey_rejected() {
        assertBadRequest(b64("{\"v\":1,\"slot\":\"working\",\"index\":\"" + INDEX
                + "\",\"step\":\"PAGE\",\"db\":[\"abc\",\"one\",\"DEFAULT\"],\"os\":null,"
                + "\"orphansDone\":false}"), DriftSlot.WORKING);
    }

    /** Sort values with the wrong number of elements. */
    @Test
    void decode_wrongSortArity_rejected() {
        assertBadRequest(b64("{\"v\":1,\"slot\":\"working\",\"index\":\"" + INDEX
                + "\",\"step\":\"REVERSE\",\"db\":null,\"os\":[\"abc\",1],"
                + "\"orphansDone\":false}"), DriftSlot.WORKING);
    }

    /** The window size is never part of the cursor, so it cannot be widened by editing one. */
    @Test
    void encode_carriesNoWindowSize() {
        final String json = new String(Base64.getUrlDecoder()
                .decode(DriftCursor.start(DriftSlot.WORKING, INDEX).encode()), StandardCharsets.UTF_8);
        assertFalse(json.contains("size"), json);
        assertFalse(json.contains("limit"), json);
        assertFalse(json.contains("window"), json);
    }

    /** A null or empty cursor parameter is not a cursor. */
    @Test
    void decode_empty_rejected() {
        assertBadRequest("", DriftSlot.WORKING);
    }

    /** The filters the walk was issued for come back with the cursor. */
    @Test
    void roundTrip_carriesFilters() {
        final DriftCursor cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE,
                new DbKey("abc", 1, "DEFAULT"), null, false,
                new DriftFilters("Blog", Instant.parse("2026-11-01T00:00:00Z")));
        assertEquals(cursor, DriftCursor.decode(cursor.encode(), DriftSlot.WORKING));
    }

    /** A cursor without filter fields was issued for a walk without filters. */
    @Test
    void decode_withoutFilterFields_noFilters() {
        final String encoded = b64("{\"v\":1,\"slot\":\"working\",\"index\":\"" + INDEX
                + "\",\"step\":\"PAGE\",\"db\":null,\"os\":null,\"orphansDone\":false}");
        assertEquals(DriftFilters.NONE, DriftCursor.decode(encoded, DriftSlot.WORKING).filters());
    }

    /** A {@code since} that is not an instant is rejected like any other malformed value. */
    @Test
    void decode_malformedSince_rejected() {
        assertBadRequest(b64("{\"v\":1,\"slot\":\"working\",\"index\":\"" + INDEX
                + "\",\"step\":\"PAGE\",\"db\":null,\"os\":null,\"orphansDone\":false,"
                + "\"since\":\"yesterday\"}"), DriftSlot.WORKING);
    }
}

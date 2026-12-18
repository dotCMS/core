package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.content.index.migration.drift.IndexDocumentId.Key;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The document id joins identifier, language and variant with {@code _}, and both {@code SYSTEM_HOST}
 * and some variant ids contain {@code _} themselves. These tests prove the id is read using the
 * document's own fields as anchors, keeps the original case, and refuses an id that does not match
 * its fields instead of guessing.
 */
class IndexDocumentIdTest {

    /** The id is identifier, language and variant joined by underscores, in the given case. */
    @Test
    void of_joinsTheThreeParts() {
        assertEquals("9f1eAbC_1_DEFAULT", IndexDocumentId.of("9f1eAbC", 1, "DEFAULT"));
    }

    /** A plain UUID document. */
    @Test
    void split_uuid() {
        final String id = "9f1e2d3c-0000-4000-8000-000000000001";
        assertEquals(Optional.of(new Key(id, 1, "DEFAULT")),
                IndexDocumentId.split(id + "_1_DEFAULT", id, 1));
    }

    /** The system host: its identifier itself contains an underscore. */
    @Test
    void split_systemHost() {
        assertEquals(Optional.of(new Key("SYSTEM_HOST", 1, "DEFAULT")),
                IndexDocumentId.split("SYSTEM_HOST_1_DEFAULT", "system_host", 1));
    }

    /** A variant id with underscores is kept whole. */
    @Test
    void split_variantWithUnderscores() {
        assertEquals(Optional.of(new Key("abc", 1, "my_spring_variant")),
                IndexDocumentId.split("abc_1_my_spring_variant", "abc", 1));
    }

    /** A language id of several digits. */
    @Test
    void split_multiDigitLanguage() {
        assertEquals(Optional.of(new Key("abc", 10, "DEFAULT")),
                IndexDocumentId.split("abc_10_DEFAULT", "abc", 10));
    }

    /** Identifier and variant come back in the case of the id, not the lower case of the keyword. */
    @Test
    void split_keepsOriginalCase() {
        assertEquals(Optional.of(new Key("AbCdEf", 2, "Spring_Sale")),
                IndexDocumentId.split("AbCdEf_2_Spring_Sale", "abcdef", 2));
    }

    /** The identifier part does not match the document's identifier field. */
    @Test
    void split_identifierMismatch_empty() {
        assertTrue(IndexDocumentId.split("zzz_1_DEFAULT", "abc", 1).isEmpty());
    }

    /** The language part does not match the document's language field. */
    @Test
    void split_languageMismatch_empty() {
        assertTrue(IndexDocumentId.split("abc_2_DEFAULT", "abc", 1).isEmpty());
    }

    /** Language digits followed by something other than an underscore. */
    @Test
    void split_languageNotDelimited_empty() {
        assertTrue(IndexDocumentId.split("abc_12DEFAULT", "abc", 1).isEmpty());
    }

    /** No variant part at all. */
    @Test
    void split_missingVariant_empty() {
        assertTrue(IndexDocumentId.split("abc_1_", "abc", 1).isEmpty());
        assertTrue(IndexDocumentId.split("abc_1", "abc", 1).isEmpty());
    }

    /** An id shorter than the identifier field. */
    @Test
    void split_tooShort_empty() {
        assertTrue(IndexDocumentId.split("ab", "abc", 1).isEmpty());
    }

    /** Building and reading back are inverse. */
    @Test
    void ofThenSplit_roundTrip() {
        final String id = IndexDocumentId.of("SYSTEM_HOST", 4, "a_b_c");
        assertEquals(Optional.of(new Key("SYSTEM_HOST", 4, "a_b_c")),
                IndexDocumentId.split(id, "system_host", 4));
    }
}

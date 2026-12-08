package com.dotcms.content.index.migration.drift;

import java.util.Optional;

/**
 * Builds and reads the {@code _id} of a content document: {@code {identifier}_{languageId}_{variantId}}.
 *
 * <p>The id cannot be split on {@code _} alone: {@code SYSTEM_HOST} and some variant ids contain
 * underscores. Reading is therefore anchored on the document's own fields. The identifier is as many
 * characters as {@code identifier_dotraw} has, and must equal it ignoring case; then come the decimal
 * digits of {@code languageid}; the rest is the variant. A document whose {@code _id} does not match
 * its own fields cannot belong to any database row.</p>
 */
public final class IndexDocumentId {

    private static final String SEPARATOR = "_";

    private IndexDocumentId() {
    }

    /**
     * The key read back from a document id, in the case the id carries it.
     *
     * @param identifier the identifier, original case
     * @param languageId the language id
     * @param variantId  the variant id, original case
     */
    public record Key(String identifier, long languageId, String variantId) {}

    /**
     * Builds the document id of a database row.
     *
     * @param identifier the identifier
     * @param languageId the language id
     * @param variantId  the variant id
     * @return the {@code _id} the index uses for that row
     */
    public static String of(final String identifier, final long languageId, final String variantId) {
        return identifier + SEPARATOR + languageId + SEPARATOR + variantId;
    }

    /**
     * Reads a document id using the document's own key fields as anchors.
     *
     * @param documentId       the document {@code _id}
     * @param identifierDotraw the document's {@code identifier_dotraw}
     * @param languageId       the document's {@code languageid}
     * @return the key in original case, or empty when the id does not match the fields
     */
    public static Optional<Key> split(final String documentId, final String identifierDotraw,
            final long languageId) {
        if (documentId == null || identifierDotraw == null || identifierDotraw.isEmpty()) {
            return Optional.empty();
        }
        final int idEnd = identifierDotraw.length();
        final String languagePart = SEPARATOR + languageId + SEPARATOR;
        final int variantStart = idEnd + languagePart.length();
        if (documentId.length() <= variantStart
                || !documentId.regionMatches(true, 0, identifierDotraw, 0, idEnd)
                || !documentId.startsWith(languagePart, idEnd)) {
            return Optional.empty();
        }
        return Optional.of(new Key(documentId.substring(0, idEnd), languageId,
                documentId.substring(variantStart)));
    }
}

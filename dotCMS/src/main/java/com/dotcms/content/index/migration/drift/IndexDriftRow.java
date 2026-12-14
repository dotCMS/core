package com.dotcms.content.index.migration.drift;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * One document on which the database and the slot's OpenSearch index disagree.
 *
 * <p>Carries keys and inodes only, never a content field value. The one exception is
 * {@code journalReason}, the cause the reindex queue recorded for the document, which is returned to
 * the caller but never written to a log.</p>
 *
 * @param identifier    the content identifier. For {@link Status#EXTRA} it is parsed from the
 *                      document {@code _id}, in its original case. Null when the document has no
 *                      {@code identifier_dotraw}.
 * @param languageId    the language id; null in the same case as {@code identifier}
 * @param variantId     the variant id in its original case; null in the same case as
 *                      {@code identifier}
 * @param documentId    the OpenSearch {@code _id}; always set for {@link Status#EXTRA}, null otherwise
 * @param inode         the inode the database holds for the slot; null for {@link Status#EXTRA}
 * @param indexedInode  the inode the index holds; null for {@link Status#MISSING}
 * @param status        how the two sides disagree
 * @param journal       what the reindex queue knows about the identifier
 * @param journalReason the {@code index_val} of the queue row that decided {@code journal}, as
 *                      stored; only for {@link Journal#RETRYING} and {@link Journal#PARKED}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IndexDriftRow(
        String identifier,
        Long languageId,
        String variantId,
        String documentId,
        String inode,
        String indexedInode,
        Status status,
        Journal journal,
        String journalReason) {

    /** How the database and the index disagree about one document. */
    public enum Status {
        /** The database has the row; the index has no document for it. */
        MISSING,
        /** The index has a document whose key has no database row (or, on the live slot, no live version). */
        EXTRA,
        /** Both sides have it, but the index holds another inode than the database. */
        STALE
    }

    /** What the reindex queue ({@code dist_reindex_journal}) holds for the identifier. */
    public enum Journal {
        /** A row waits at a base priority. */
        QUEUED("queued"),
        /** A row failed at least once and is being retried. */
        RETRYING("retrying"),
        /** A row exhausted its retries and was set aside. */
        PARKED("parked"),
        /** No row for the identifier. */
        NONE("none");

        private final String wireName;

        Journal(final String wireName) {
            this.wireName = wireName;
        }

        /**
         * The lower-case name used on the wire.
         *
         * @return the name the JSON response carries
         */
        @JsonValue
        public String wireName() {
            return wireName;
        }
    }

    /**
     * Returns a copy of this row with the queue annotation set.
     *
     * @param newJournal the queue state for the identifier
     * @param reason     the recorded cause, or null when the state carries none
     * @return the annotated row
     */
    public IndexDriftRow withJournal(final Journal newJournal, final String reason) {
        return new IndexDriftRow(identifier, languageId, variantId, documentId, inode, indexedInode,
                status, newJournal, reason);
    }
}

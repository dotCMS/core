package com.dotcms.content.index.migration.vtl;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.apache.commons.codec.digest.DigestUtils;

/**
 * One unit of Velocity code that the audit analyses on its own: one part of one version of one
 * object, such as the header of a template's published version or the {@code script} parameter of
 * a workflow step. Whether a rewrite is "provably local" is always judged within a single piece.
 *
 * @param object      the object the code belongs to
 * @param part        which part of the object holds the code: a template or container column
 *                    ({@code body}, {@code header}, {@code code}, {@code pre_loop}, ...),
 *                    {@code structure:<contentTypeVar>} for a container's per-type code, a binary
 *                    field variable, a field variable or a workflow parameter key
 * @param version     which version of the object was read
 * @param inode       the inode of the version read; {@code null} for unversioned stores
 * @param author      the user id recorded as the last editor of that version; {@code null} for
 *                    unversioned stores
 * @param fingerprint SHA-256 of {@code code}, used later to tell whether the object changed since it
 *                    was read
 * @param code        the Velocity source; never serialized and never logged
 * @param lock        the edit lock on the object, or {@code null} when it is not locked or the store
 *                    has no locks
 * @param unreadable  why the version's file could not be read, or {@code null} when it was read;
 *                    an unreadable piece has no code and is reported as {@link VtlRules#NOT_READABLE}
 */
public record CodePiece(
        ObjectRef object,
        String part,
        Version version,
        String inode,
        String author,
        String fingerprint,
        @JsonIgnore String code,
        LockInfo lock,
        String unreadable) {

    /** Which version of an object a piece was read from. */
    public enum Version {
        /** The draft (working) version. */
        WORKING,
        /** The published (live) version. */
        LIVE,
        /** The store has no versions (content type fields, workflow steps). */
        NONE
    }

    /**
     * Builds a piece and fingerprints its code, so equal code is analysed once and a later
     * rewrite can tell whether the object changed in the meantime (research R6).
     *
     * @param object  the object the code belongs to
     * @param part    the column, field or parameter holding the code
     * @param version which version was read
     * @param inode   the inode of that version, or {@code null} for unversioned stores
     * @param author  the user who last saved that version, or {@code null}
     * @param code    the code
     * @param lock    who holds the object's lock, or {@code null}
     * @return the piece
     */
    public static CodePiece of(final ObjectRef object, final String part, final Version version,
            final String inode, final String author, final String code, final LockInfo lock) {
        return new CodePiece(object, part, version, inode, author,
                DigestUtils.sha256Hex(code == null ? "" : code), code, lock, null);
    }

    /**
     * Builds a piece for a version whose file exists but could not be read, so the report can say
     * the version was not audited instead of leaving it out.
     *
     * @param object  the object the file belongs to
     * @param part    the binary field
     * @param version which version was read
     * @param inode   the inode of that version
     * @param author  the user id of its last editor
     * @param lock    the edit lock on the object, or {@code null}
     * @param reason  why it was not read, in words shown to the operator; never the file's content
     * @return the piece, with no code
     */
    public static CodePiece unreadable(final ObjectRef object, final String part, final Version version,
            final String inode, final String author, final LockInfo lock, final String reason) {
        return new CodePiece(object, part, version, inode, author, null, null, lock, reason);
    }

    /**
     * Hides the code from {@link #toString()}, so a piece can never leak customer code into a log
     * line by accident.
     *
     * @return a description of the piece without its code
     */
    @Override
    public String toString() {
        return "CodePiece[object=" + object + ", part=" + part + ", version=" + version
                + ", inode=" + inode + ", fingerprint=" + fingerprint + "]";
    }
}

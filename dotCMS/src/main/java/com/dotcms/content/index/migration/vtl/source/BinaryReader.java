package com.dotcms.content.index.migration.vtl.source;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.Logger;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Predicate;

/**
 * Reads the text of one version's binary field (a file asset's file, a DotAsset's asset) through
 * the content API, so the audit sees the same bytes the CMS serves and never builds a disk path
 * itself.
 */
class BinaryReader {

    /** Files larger than this are not Velocity anyone edits by hand; they are not audited. */
    static final long MAX_BYTES = 2L * 1024 * 1024;

    /** Shown to the operator for a file over {@link #MAX_BYTES}. */
    static final String TOO_LARGE = "The file is larger than 2 MB, so it was not audited; review it by hand.";

    /** Shown to the operator when the storage fails to return a file that exists. */
    static final String READ_FAILED = "The file could not be read from storage, so it was not audited.";

    /**
     * What reading one binary field found.
     *
     * @param text       the file's text, or {@code null} when there is nothing to audit
     * @param unreadable why a file that exists was not read, or {@code null}
     */
    record Content(String text, String unreadable) {

        /** No version, no field, no file, or a file name that was not asked for. */
        static final Content MISSING = new Content(null, null);

        /**
         * @return whether there is a file that was not read and must be reported
         */
        boolean isUnreadable() {
            return unreadable != null;
        }

        /**
         * @return whether there is text worth analysing
         */
        boolean hasText() {
            return text != null && !text.isBlank();
        }
    }

    /**
     * Reads a binary field as text.
     *
     * @param inode the version's inode
     * @param field the binary field's variable name
     * @return the text, {@link Content#MISSING} when the version, the field or the file is missing,
     *         or why an existing file was not read
     */
    Content read(final String inode, final String field) {
        return read(inode, field, name -> true);
    }

    /**
     * Reads a binary field as text when its file name passes a filter, without reading the bytes of
     * files that do not. The bytes are decoded as UTF-8 leniently: a file saved in another encoding
     * still yields its Velocity, with only the invalid characters replaced.
     *
     * @param inode    the version's inode
     * @param field    the binary field's variable name
     * @param fileName which file names to read
     * @return the text, {@link Content#MISSING} when there is nothing to read or the name is
     *         rejected, or why an existing file was not read
     */
    Content read(final String inode, final String field, final Predicate<String> fileName) {
        final Contentlet version;
        try {
            version = APILocator.getContentletAPI().find(inode, APILocator.systemUser(), false);
        } catch (final DotDataException | DotSecurityException e) {
            // the version itself cannot be loaded, so there is no file to report
            Logger.debug(BinaryReader.class, () -> "VTL audit could not load version " + inode
                    + ": " + e.getMessage());
            return Content.MISSING;
        }
        final File file;
        try {
            file = version == null ? null : version.getBinary(field);
        } catch (final IOException e) {
            // the version has the field but the storage failed to hand over its file
            Logger.debug(BinaryReader.class, () -> "VTL audit could not open version " + inode
                    + " field " + field + ": " + e.getMessage());
            return new Content(null, READ_FAILED);
        }
        if (file == null || !fileName.test(file.getName()) || !file.isFile()) {
            return Content.MISSING;
        }
        if (file.length() > MAX_BYTES) {
            Logger.debug(BinaryReader.class, () -> "VTL audit did not read version " + inode
                    + ": its " + field + " is larger than " + MAX_BYTES + " bytes");
            return new Content(null, TOO_LARGE);
        }
        try {
            // lenient on purpose: Files.readString rejects bytes that are not valid UTF-8
            return new Content(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8), null);
        } catch (final IOException e) {
            // damaged storage is expected; the version is reported as not audited
            Logger.debug(BinaryReader.class, () -> "VTL audit could not read version " + inode
                    + " field " + field + ": " + e.getMessage());
            return new Content(null, READ_FAILED);
        }
    }
}

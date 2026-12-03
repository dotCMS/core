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

    /** Files larger than this are not Velocity anyone edits by hand; they are skipped. */
    static final long MAX_BYTES = 2L * 1024 * 1024;

    /**
     * Reads a binary field as UTF-8 text.
     *
     * @param inode the version's inode
     * @param field the binary field's variable name
     * @return the text, or {@code null} when the version, the field or the file is missing,
     *         unreadable or larger than {@link #MAX_BYTES}
     */
    String read(final String inode, final String field) {
        return read(inode, field, name -> true);
    }

    /**
     * Reads a binary field as UTF-8 text when its file name passes a filter, without reading the
     * bytes of files that do not.
     *
     * @param inode      the version's inode
     * @param field      the binary field's variable name
     * @param fileName   which file names to read
     * @return the text, or {@code null} when the name is rejected or the file cannot be read
     */
    String read(final String inode, final String field, final Predicate<String> fileName) {
        try {
            final Contentlet version = APILocator.getContentletAPI()
                    .find(inode, APILocator.systemUser(), false);
            final File file = version == null ? null : version.getBinary(field);
            if (file == null || !fileName.test(file.getName()) || !file.isFile()) {
                return null;
            }
            if (file.length() > MAX_BYTES) {
                Logger.debug(BinaryReader.class, () -> "VTL audit skipped version " + inode
                        + ": its " + field + " is larger than " + MAX_BYTES + " bytes");
                return null;
            }
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (final DotDataException | DotSecurityException | IOException e) {
            // an unreadable version is expected on damaged storage; it is left out of the report
            Logger.debug(BinaryReader.class, () -> "VTL audit could not read version " + inode
                    + " field " + field + ": " + e.getMessage());
            return null;
        }
    }
}

package com.dotcms.content.index.migration.vtl.source;

import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.LockInfo;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Helpers shared by the versioned sources, which read a {@code *_version_info} row joined to one
 * row per version.
 */
final class VersionRows {

    private VersionRows() {
    }

    /**
     * The versions a joined row stands for: working, live, or both when the same inode is both.
     *
     * @param row the row, with {@code inode}, {@code working_inode} and {@code live_inode}
     * @return the versions, working first
     */
    static List<Version> versionsOf(final Map<String, Object> row) {
        final String inode = string(row, "inode");
        final List<Version> versions = new ArrayList<>(2);
        if (inode.equals(string(row, "working_inode"))) {
            versions.add(Version.WORKING);
        }
        if (inode.equals(string(row, "live_inode"))) {
            versions.add(Version.LIVE);
        }
        return versions;
    }

    /**
     * The lock recorded on the version row, or {@code null} when nobody holds it.
     *
     * @param row the row, with {@code locked_by} and {@code locked_on}
     * @return the lock
     */
    static LockInfo lockOf(final Map<String, Object> row) {
        final String lockedBy = string(row, "locked_by");
        if (lockedBy.isEmpty()) {
            return null;
        }
        final Object lockedOn = row.get("locked_on");
        return new LockInfo(lockedBy, lockedOn instanceof Date date ? new Date(date.getTime()) : null);
    }

    /**
     * A column as a string, empty when it is null.
     *
     * @param row    the row
     * @param column the column name
     * @return the value
     */
    static String string(final Map<String, Object> row, final String column) {
        final Object value = row.get(column);
        return value == null ? "" : value.toString();
    }
}

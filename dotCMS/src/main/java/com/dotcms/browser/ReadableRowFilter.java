package com.dotcms.browser;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Keeps the export rows a user can read.
 * <p>
 * Readability is decided by the Drive listing's own permission step
 * ({@link BrowserAPI#loadReadableContentlets}): the rows' contentlets are loaded in parallel
 * and filtered with {@code PermissionAPI.filterCollection}. That covers individual and inherited
 * permissions, inheritance that was never computed, and the CMS Owner, so an export keeps exactly
 * what the listing shows for the same user.
 */
public class ReadableRowFilter {

    /** Rows per call to the listing's permission step. */
    static final int CHUNK_SIZE = 500;

    private final BrowserAPI listing;

    /**
     * Creates a filter that uses the permission step of the registered {@link BrowserAPI}.
     */
    public ReadableRowFilter() {
        this(APILocator.getBrowserAPI());
    }

    /**
     * Creates a filter over the given listing. The export passes the listing it runs in; tests
     * pass a spy to observe the permission step.
     *
     * @param listing the listing whose permission step decides readability
     */
    ReadableRowFilter(final BrowserAPI listing) {
        this.listing = listing;
    }

    /**
     * Returns the rows {@code user} can read, in their input order. A CMS Administrator and the
     * system user read everything, so no permission check is made for them.
     *
     * @param rows the candidate rows
     * @param user the {@link User} the export runs as
     * @return the readable rows
     * @throws DotDataException if the permissions cannot be read
     */
    public List<ExportRow> filter(final List<ExportRow> rows, final User user)
            throws DotDataException {
        if (rows.isEmpty() || readsEverything(user)) {
            return new ArrayList<>(rows);
        }
        final List<ExportRow> readable = new ArrayList<>(rows.size());
        for (int start = 0; start < rows.size(); start += CHUNK_SIZE) {
            final List<ExportRow> chunk = rows.subList(start, Math.min(start + CHUNK_SIZE, rows.size()));
            final Set<String> allowed = readableInodes(chunk, user);
            for (final ExportRow row : chunk) {
                if (allowed.contains(row.inode())) {
                    readable.add(row);
                }
            }
        }
        return readable;
    }

    /**
     * Whether the user reads every row without a check: the system user or a CMS Administrator.
     *
     * @param user the {@link User} the export runs as
     * @return {@code true} when no permission check is needed
     */
    private static boolean readsEverything(final User user) {
        return APILocator.systemUser().getUserId().equals(user.getUserId()) || user.isAdmin();
    }

    /**
     * Checks one chunk with the listing's permission step. An export is a back-end request, so
     * front-end roles do not apply.
     *
     * @param chunk the rows to check
     * @param user  the {@link User} the export runs as
     * @return the inodes of the readable rows of the chunk
     * @throws DotDataException if the permissions cannot be read
     */
    private Set<String> readableInodes(final List<ExportRow> chunk, final User user)
            throws DotDataException {
        final List<String> inodes = chunk.stream().map(ExportRow::inode)
                .collect(Collectors.toList());
        try {
            // failOnError: a batch that fails to load fails the export instead of leaving its
            // rows out of a file reported as complete (FR-020a)
            return listing.loadReadableContentlets(inodes, user, false, true).stream()
                    .map(Contentlet::getInode).collect(Collectors.toSet());
        } catch (final DotSecurityException e) {
            throw new DotDataException(e.getMessage(), e);
        }
    }
}

package com.dotcms.content.index.migration.vtl.source;

import static com.dotcms.content.index.migration.vtl.source.VersionRows.lockOf;
import static com.dotcms.content.index.migration.vtl.source.VersionRows.string;
import static com.dotcms.content.index.migration.vtl.source.VersionRows.versionsOf;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.index.migration.vtl.CodePiece;
import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.ObjectRef;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * File assets that hold Velocity: every {@code .vtl} and {@code .vm} file of every site and
 * folder, which covers file templates, file containers, theme files, scripting endpoints and shared
 * includes, plus any other file an include resolves to, such as an {@code .html} partial
 * (FR-001c). One piece per language and per version. Files are named by {@code //site/path},
 * never by a disk path (FR-004).
 */
public class FileAssetSource implements CodeSource {

    private static final String DEFAULT_VARIANT = "DEFAULT";
    private static final int ID_CHUNK = 500;

    private static final String BASE_SQL = "select i.id, i.parent_path, i.asset_name, i.host_inode,"
            + " cvi.lang, cvi.working_inode, cvi.live_inode, cvi.locked_by, cvi.locked_on,"
            + " c.inode, c.mod_user"
            + " from identifier i"
            + " join contentlet_version_info cvi on cvi.identifier = i.id"
            + " and cvi.variant_id = ? and cvi.deleted = ?"
            + " join contentlet c on c.identifier = i.id and c.language_id = cvi.lang"
            + " and (c.inode = cvi.working_inode or c.inode = cvi.live_inode)"
            + " join structure s on s.inode = c.structure_inode"
            // the structure type, not identifier.base_type, which can be NULL on upgraded databases
            + " where s.structuretype = ?";

    private static final String BY_EXTENSION_SQL = BASE_SQL
            + " and (lower(i.asset_name) like ? or lower(i.asset_name) like ?)";

    private static final String BY_PATH_SQL =
            "select id, host_inode from identifier where parent_path = ? and asset_name = ?";

    private final BinaryReader binaries;
    private final Map<String, String> siteNames = new HashMap<>();

    /** Reads file contents through the content API. */
    public FileAssetSource() {
        this(new BinaryReader());
    }

    /**
     * @param binaries reads the bytes of a version's binary field
     */
    FileAssetSource(final BinaryReader binaries) {
        this.binaries = binaries;
    }

    /** {@inheritDoc} */
    @Override
    public Store store() {
        return Store.FILE_ASSET;
    }

    /**
     * Reads every {@code .vtl} and {@code .vm} file.
     *
     * @return the pieces
     * @throws DotDataException when the database cannot be read
     */
    @Override
    @CloseDBIfOpened
    public List<CodePiece> read() throws DotDataException {
        return pieces(new DotConnect().setSQL(BY_EXTENSION_SQL)
                .addParam(DEFAULT_VARIANT).addParam(false)
                .addParam(BaseContentType.FILEASSET.getType())
                .addParam("%.vtl").addParam("%.vm")
                .loadObjectResults());
    }

    /**
     * Reads the files with the given identifiers, whatever their extension, for include targets.
     *
     * @param identifiers file identifiers
     * @return the pieces
     * @throws DotDataException when the database cannot be read
     */
    @CloseDBIfOpened
    public List<CodePiece> readIdentifiers(final Collection<String> identifiers) throws DotDataException {
        final List<String> ids = List.copyOf(identifiers);
        final List<Map<String, Object>> rows = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += ID_CHUNK) {
            final List<String> chunk = ids.subList(from, Math.min(ids.size(), from + ID_CHUNK));
            final DotConnect dotConnect = new DotConnect().setSQL(BASE_SQL + " and i.id in ("
                    + String.join(",", Collections.nCopies(chunk.size(), "?")) + ")");
            dotConnect.addParam(DEFAULT_VARIANT).addParam(false)
                    .addParam(BaseContentType.FILEASSET.getType());
            chunk.forEach(dotConnect::addParam);
            rows.addAll(dotConnect.loadObjectResults());
        }
        return pieces(rows);
    }

    /**
     * Finds the files a path include can point to. A path that names a site ({@code //site/path})
     * resolves on that site only; otherwise it resolves on the includer's site, or on every site
     * when the includer belongs to none (content type fields, workflow steps).
     *
     * @param siteName      the site named in the include, or {@code null}
     * @param path          the path, starting with {@code /}
     * @param includerSiteId the includer's site identifier, or {@code null}
     * @return the file identifiers
     * @throws DotDataException when the database cannot be read
     */
    @CloseDBIfOpened
    public Set<String> identifiersOf(final String siteName, final String path, final String includerSiteId)
            throws DotDataException {
        final int slash = path.lastIndexOf('/');
        if (slash < 0 || slash == path.length() - 1) {
            return Set.of();
        }
        final String siteId = siteName != null ? siteIdOf(siteName) : includerSiteId;
        if (siteName != null && siteId == null) {
            return Set.of();
        }
        final Set<String> found = new LinkedHashSet<>();
        for (final Map<String, Object> row : new DotConnect().setSQL(BY_PATH_SQL)
                .addParam(path.substring(0, slash + 1)).addParam(path.substring(slash + 1))
                .loadObjectResults()) {
            if (siteId == null || siteId.equals(string(row, "host_inode"))) {
                found.add(string(row, "id"));
            }
        }
        return found;
    }

    /**
     * The site an object's identifier belongs to.
     *
     * @param identifier an identifier of a template, container or file
     * @return the site identifier, or {@code null} when the identifier has no row
     * @throws DotDataException when the database cannot be read
     */
    @CloseDBIfOpened
    public String siteOf(final String identifier) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("select host_inode from identifier where id = ?").addParam(identifier)
                .loadObjectResults();
        return rows.isEmpty() ? null : string(rows.get(0), "host_inode");
    }

    /**
     * Turns version rows into pieces, reading each version's file once.
     *
     * @param rows the version rows
     * @return the pieces; empty files are left out, and a file that exists but cannot be read
     *         becomes an unreadable piece so the report says it was not audited
     */
    private List<CodePiece> pieces(final List<Map<String, Object>> rows) {
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : rows) {
            final String inode = string(row, "inode");
            final BinaryReader.Content content = binaries.read(inode, FileAssetAPI.BINARY_FIELD);
            if (!content.hasText() && !content.isUnreadable()) {
                continue;
            }
            final ObjectRef object = new ObjectRef(Store.FILE_ASSET, "fileAsset", string(row, "id"),
                    Long.valueOf(string(row, "lang")),
                    "//" + siteName(string(row, "host_inode")) + string(row, "parent_path")
                            + string(row, "asset_name"));
            for (final Version version : versionsOf(row)) {
                pieces.add(content.isUnreadable()
                        ? CodePiece.unreadable(object, FileAssetAPI.BINARY_FIELD, version, inode,
                                string(row, "mod_user"), lockOf(row), content.unreadable())
                        : CodePiece.of(object, FileAssetAPI.BINARY_FIELD, version, inode,
                                string(row, "mod_user"), content.text(), lockOf(row)));
            }
        }
        return pieces;
    }

    /**
     * @param siteId a site identifier
     * @return its host name, or the identifier itself when the site cannot be loaded
     */
    private String siteName(final String siteId) {
        return siteNames.computeIfAbsent(siteId, id -> {
            try {
                final Host site = APILocator.getHostAPI().find(id, APILocator.systemUser(), false);
                return site == null ? id : site.getHostname();
            } catch (final DotDataException | DotSecurityException e) {
                return id;
            }
        });
    }

    /**
     * @param siteName a host name or alias
     * @return the site identifier, or {@code null} when no site has that name
     */
    private static String siteIdOf(final String siteName) {
        try {
            final Host site = APILocator.getHostAPI().resolveHostName(siteName, APILocator.systemUser(), false);
            return site == null ? null : site.getIdentifier();
        } catch (final DotDataException | DotSecurityException e) {
            return null;
        }
    }
}

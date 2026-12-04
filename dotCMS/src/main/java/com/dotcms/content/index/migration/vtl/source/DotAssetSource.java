package com.dotcms.content.index.migration.vtl.source;

import static com.dotcms.content.index.migration.vtl.source.VersionRows.lockOf;
import static com.dotcms.content.index.migration.vtl.source.VersionRows.string;
import static com.dotcms.content.index.migration.vtl.source.VersionRows.versionsOf;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.index.migration.vtl.CodePiece;
import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.IncludeGraph.DotAssetTarget;
import com.dotcms.content.index.migration.vtl.ObjectRef;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.DotAssetContentType;
import com.dotcms.uuid.shorty.ShortType;
import com.dotcms.uuid.shorty.ShortyId;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Velocity kept as a binary: every DotAsset whose file is a {@code .vtl} or {@code .vm}, and the
 * binary field of any content that a {@code /dA/} include names by identifier or inode, shortened
 * or not, whatever its type and file name (FR-001f). Pieces are named by the content title and
 * identified by content id and field, since a DotAsset has no folder path.
 */
public class DotAssetSource implements CodeSource {

    private static final String DEFAULT_VARIANT = "DEFAULT";

    private static final String VERSIONS_SQL = "select i.id, cvi.lang, cvi.working_inode,"
            + " cvi.live_inode, cvi.locked_by, cvi.locked_on, c.inode, c.mod_user, c.title,"
            + " s.structuretype"
            + " from identifier i"
            + " join contentlet_version_info cvi on cvi.identifier = i.id"
            + " and cvi.variant_id = ? and cvi.deleted = ?"
            + " join contentlet c on c.identifier = i.id and c.language_id = cvi.lang"
            + " and (c.inode = cvi.working_inode or c.inode = cvi.live_inode)"
            + " join structure s on s.inode = c.structure_inode"
            + " where i.id = ?";

    private static final String DOT_ASSETS_SQL = "select distinct c.identifier from contentlet c"
            + " join structure s on s.inode = c.structure_inode where s.structuretype = ?";

    private final BinaryReader binaries;

    /** Reads binaries through the content API. */
    public DotAssetSource() {
        this(new BinaryReader());
    }

    /**
     * @param binaries reads the bytes of a version's binary field
     */
    DotAssetSource(final BinaryReader binaries) {
        this.binaries = binaries;
    }

    /** {@inheritDoc} */
    @Override
    public Store store() {
        return Store.DOT_ASSET;
    }

    /**
     * Reads every DotAsset whose file is a {@code .vtl} or {@code .vm}. Other DotAssets (images,
     * documents) are filtered by file name before their bytes are read.
     *
     * @return the pieces
     * @throws DotDataException when the database cannot be read
     */
    @Override
    @CloseDBIfOpened
    public List<CodePiece> read() throws DotDataException {
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : new DotConnect().setSQL(DOT_ASSETS_SQL)
                .addParam(BaseContentType.DOTASSET.getType()).loadObjectResults()) {
            pieces.addAll(read(string(row, "identifier"), DotAssetContentType.ASSET_FIELD_VAR,
                    DotAssetSource::isVelocityFile));
        }
        return pieces;
    }

    /**
     * Reads the versions the given {@code /dA/} targets point to.
     *
     * @param targets the targets found by the include graph
     * @return the pieces, one per language, version and target field
     * @throws DotDataException when the database cannot be read
     */
    @CloseDBIfOpened
    public List<CodePiece> readTargets(final Collection<DotAssetTarget> targets) throws DotDataException {
        final List<CodePiece> pieces = new ArrayList<>();
        for (final DotAssetTarget target : targets) {
            final Optional<String> identifier = identifierOf(target.idOrInode());
            if (identifier.isPresent()) {
                pieces.addAll(read(identifier.get(), target.field(), name -> true));
            }
        }
        return pieces;
    }

    /**
     * Resolves what a {@code /dA/} path names to an identifier: a full or shortened identifier,
     * or a full or shortened inode of one of its versions.
     *
     * @param idOrInode the path segment after {@code /dA/}
     * @return the identifier, or empty when it names nothing
     * @throws DotDataException when the database cannot be read
     */
    @CloseDBIfOpened
    public Optional<String> identifierOf(final String idOrInode) throws DotDataException {
        final Optional<ShortyId> shorty = APILocator.getShortyAPI().getShorty(idOrInode);
        if (shorty.isEmpty()) {
            return Optional.empty();
        }
        if (shorty.get().type == ShortType.IDENTIFIER) {
            return Optional.of(shorty.get().longId);
        }
        if (shorty.get().type == ShortType.CONTENTLET) {
            final List<Map<String, Object>> rows = new DotConnect()
                    .setSQL("select identifier from contentlet where inode = ?")
                    .addParam(shorty.get().longId).loadObjectResults();
            return rows.isEmpty() ? Optional.empty() : Optional.of(string(rows.get(0), "identifier"));
        }
        return Optional.empty();
    }

    /**
     * Reads the binary of every version of one content.
     *
     * @param identifier    the content identifier
     * @param explicitField the binary field to read, or {@code null} for the default one
     * @param fileName      which file names to read; checked before any bytes are read
     * @return the pieces, one per language and version; a file that exists but cannot be read
     *         becomes an unreadable piece so the report says it was not audited
     * @throws DotDataException when the database cannot be read
     */
    private List<CodePiece> read(final String identifier, final String explicitField,
            final Predicate<String> fileName) throws DotDataException {
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : new DotConnect().setSQL(VERSIONS_SQL)
                .addParam(DEFAULT_VARIANT).addParam(false).addParam(identifier)
                .loadObjectResults()) {
            final String field = explicitField != null ? explicitField : defaultField(row);
            final String inode = string(row, "inode");
            final BinaryReader.Content content = binaries.read(inode, field, fileName);
            if (!content.hasText() && !content.isUnreadable()) {
                continue;
            }
            final ObjectRef object = new ObjectRef(Store.DOT_ASSET, "dotAsset", identifier,
                    Long.valueOf(string(row, "lang")),
                    string(row, "title").isBlank() ? identifier : string(row, "title"));
            for (final Version version : versionsOf(row)) {
                pieces.add(content.isUnreadable()
                        ? CodePiece.unreadable(object, field, version, inode, string(row, "mod_user"),
                                lockOf(row), content.unreadable())
                        : CodePiece.of(object, field, version, inode, string(row, "mod_user"),
                                content.text(), lockOf(row)));
            }
        }
        return pieces;
    }

    /**
     * @param fileName a file name
     * @return whether it ends in {@code .vtl} or {@code .vm}, ignoring case
     */
    private static boolean isVelocityFile(final String fileName) {
        final String lower = fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".vtl") || lower.endsWith(".vm");
    }

    /** The field {@code DotParse} reads when the path names none. */
    private static String defaultField(final Map<String, Object> row) {
        return String.valueOf(BaseContentType.FILEASSET.getType()).equals(string(row, "structuretype"))
                ? FileAssetAPI.BINARY_FIELD
                : DotAssetContentType.ASSET_FIELD_VAR;
    }
}

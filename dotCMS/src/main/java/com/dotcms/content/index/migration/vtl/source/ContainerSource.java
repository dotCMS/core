package com.dotcms.content.index.migration.vtl.source;

import static com.dotcms.content.index.migration.vtl.source.VersionRows.lockOf;
import static com.dotcms.content.index.migration.vtl.source.VersionRows.string;
import static com.dotcms.content.index.migration.vtl.source.VersionRows.versionsOf;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.index.migration.vtl.CodePiece;
import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.ObjectRef;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Containers stored in the database: code, pre-loop and post-loop of the working and the live
 * version, and the code each version has per content type (FR-001b). The content query
 * ({@code lucene_query}) is not code and is never read (FR-002). Reads the database directly
 * (ADR-0018).
 */
public class ContainerSource implements CodeSource {

    private static final List<String> PARTS = List.of("pre_loop", "code", "post_loop");

    private static final String VERSIONS = " from container_version_info cvi"
            + " join dot_containers c on c.identifier = cvi.identifier"
            + " and (c.inode = cvi.working_inode or c.inode = cvi.live_inode)";

    private static final String CONTAINER_SQL = "select cvi.identifier, cvi.working_inode,"
            + " cvi.live_inode, cvi.locked_by, cvi.locked_on, c.inode, c.title, c.mod_user,"
            + " c.pre_loop, c.code, c.post_loop" + VERSIONS + " where cvi.deleted = ?";

    private static final String PER_TYPE_SQL = "select cvi.identifier, cvi.working_inode,"
            + " cvi.live_inode, cvi.locked_by, cvi.locked_on, c.inode, c.title, c.mod_user,"
            + " cs.code, s.velocity_var_name" + VERSIONS
            + " join container_structures cs on cs.container_inode = c.inode"
            + " join structure s on s.inode = cs.structure_id"
            + " where cvi.deleted = ?";

    /** {@inheritDoc} */
    @Override
    public Store store() {
        return Store.DB_CONTAINER;
    }

    /** {@inheritDoc} */
    @Override
    @CloseDBIfOpened
    public List<CodePiece> read() throws DotDataException {
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : new DotConnect().setSQL(CONTAINER_SQL).addParam(false)
                .loadObjectResults()) {
            for (final Version version : versionsOf(row)) {
                for (final String part : PARTS) {
                    add(pieces, row, part, string(row, part), version);
                }
            }
        }
        for (final Map<String, Object> row : new DotConnect().setSQL(PER_TYPE_SQL).addParam(false)
                .loadObjectResults()) {
            for (final Version version : versionsOf(row)) {
                add(pieces, row, "structure:" + string(row, "velocity_var_name"),
                        string(row, "code"), version);
            }
        }
        return pieces;
    }

    /**
     * Adds one container column as a piece, unless it is blank.
     *
     * @param pieces  where the piece is added
     * @param row     the container version row
     * @param part    the column, or {@code structure:<variable>} for per-type code
     * @param code    the code in that column
     * @param version the version the row is
     */
    private static void add(final List<CodePiece> pieces, final Map<String, Object> row,
            final String part, final String code, final Version version) {
        if (code.isBlank()) {
            return;
        }
        final ObjectRef object = new ObjectRef(Store.DB_CONTAINER, "container",
                string(row, "identifier"), null, string(row, "title"));
        pieces.add(CodePiece.of(object, part, version, string(row, "inode"),
                string(row, "mod_user"), code, lockOf(row)));
    }
}

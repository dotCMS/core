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
 * Templates stored in the database: body, header, footer and head code of the working and the
 * live version (FR-001a). The visual layout ({@code drawed_body}) is not code and is never read
 * (FR-002). Reads the database directly, which is authoritative for templates (ADR-0018).
 */
public class TemplateSource implements CodeSource {

    /** The code columns, in the order a template renders them. */
    private static final List<String> PARTS = List.of("head_code", "header", "body", "footer");

    private static final String SQL = "select tvi.identifier, tvi.working_inode, tvi.live_inode,"
            + " tvi.locked_by, tvi.locked_on, t.inode, t.title, t.mod_user,"
            + " t.head_code, t.header, t.body, t.footer"
            + " from template_version_info tvi"
            + " join template t on t.identifier = tvi.identifier"
            + " and (t.inode = tvi.working_inode or t.inode = tvi.live_inode)"
            + " where tvi.deleted = ?";

    /** {@inheritDoc} */
    @Override
    public Store store() {
        return Store.DB_TEMPLATE;
    }

    /** {@inheritDoc} */
    @Override
    @CloseDBIfOpened
    public List<CodePiece> read() throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect().setSQL(SQL).addParam(false)
                .loadObjectResults();
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : rows) {
            final ObjectRef object = new ObjectRef(Store.DB_TEMPLATE, "template",
                    string(row, "identifier"), null, string(row, "title"));
            for (final Version version : versionsOf(row)) {
                for (final String part : PARTS) {
                    final String code = string(row, part);
                    if (!code.isBlank()) {
                        pieces.add(CodePiece.of(object, part, version, string(row, "inode"),
                                string(row, "mod_user"), code, lockOf(row)));
                    }
                }
            }
        }
        return pieces;
    }
}

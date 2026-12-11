package com.dotcms.content.index.migration.vtl.source;

import com.dotcms.content.index.migration.vtl.CodePiece;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotmarketing.exception.DotDataException;
import java.util.List;

/**
 * One place where Velocity code is stored. A source only reads: it returns every piece of code it
 * holds, one per part and per version, and never writes, locks or creates anything (FR-005).
 */
public interface CodeSource {

    /**
     * The store this source reads.
     *
     * @return the store
     */
    Store store();

    /**
     * Reads every piece of code in this store.
     *
     * @return the pieces, working and live versions separately when they differ
     * @throws DotDataException when the database cannot be read
     */
    List<CodePiece> read() throws DotDataException;
}

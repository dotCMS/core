package com.dotcms.content.index.migration.vtl;

import java.util.Date;

/**
 * Who holds the edit lock on a template, container, file asset or DotAsset, and since when. The
 * audit reports it so the operator knows, before applying, which objects a rewrite will skip
 * (FR-004, FR-004a). Content type fields and workflow steps have no lock.
 *
 * @param lockedBy the user id holding the lock
 * @param lockedOn when the lock was taken
 */
public record LockInfo(String lockedBy, Date lockedOn) {
}

package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;

/**
 * One document of a reverse page: its {@code _id} and the four values the page is sorted on.
 *
 * @param documentId the document {@code _id}
 * @param key        the sort values returned with the hit
 */
public record OsHit(String documentId, OsKey key) {}

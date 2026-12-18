package com.dotcms.observability.logging;

import java.util.List;
import org.immutables.value.Value;

/**
 * What a reconcile reads in one go: the ACTIVE changes ordered by sequence, the highest version in the whole change
 * table and the highest record id. The two highs tell a node whether its copy of the record is current.
 */
@Value.Immutable
public interface LoggingStateSnapshot {

    List<LoggingChange> activeChanges();

    long maxVersion();

    long maxRecordId();
}

package com.dotcms.observability.logging;

import java.util.List;
import java.util.Optional;
import org.immutables.value.Value;

/** What a write returns: the change as stored, the confirmations collected and the notes for the person. */
@Value.Immutable
public interface LoggingChangeResult {

    LoggingChange change();

    Optional<Confirmation> confirmation();

    List<LoggingChangeNote> notes();
}

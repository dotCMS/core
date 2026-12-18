package com.dotcms.observability.logging;

import com.dotmarketing.exception.DotDataException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Reads and writes the stored logging state: {@code logging_change}, {@code logging_change_record} and
 * {@code logging_node_state}. The write methods used by the change service ({@link #lock()},
 * {@link #nextVersion()}, {@link #insert}, {@link #update}, {@link #insertRecord}) must run inside the caller's
 * transaction, with {@link #lock()} first, so that versions and record ids become visible in commit order.
 */
public interface LoggingChangeFactory {

    /**
     * Takes the transaction-scoped advisory lock that serialises every write to the logging tables.
     *
     * @throws DotDataException when the database cannot be reached
     */
    void lock() throws DotDataException;

    /**
     * Takes the next number from {@code logging_change_version_seq}.
     *
     * @return the number
     * @throws DotDataException when the database cannot be reached
     */
    long nextVersion() throws DotDataException;

    /**
     * Stores a new change.
     *
     * @param change the change
     * @throws DotDataException when the database cannot be reached
     */
    void insert(LoggingChange change) throws DotDataException;

    /**
     * Stores the end time, status, end details and version of an existing change.
     *
     * @param change the change as it is after the write
     * @throws DotDataException when the database cannot be reached
     */
    void update(LoggingChange change) throws DotDataException;

    /**
     * Stores a record entry; its {@code id} is ignored and assigned by the database.
     *
     * @param entry the entry
     * @return the entry with its assigned id
     * @throws DotDataException when the database cannot be reached
     */
    LoggingChangeRecord insertRecord(LoggingChangeRecord entry) throws DotDataException;

    /**
     * Finds a change in any state.
     *
     * @param changeId the change id
     * @return the change, or empty when there is none
     * @throws DotDataException when the database cannot be reached
     */
    Optional<LoggingChange> find(String changeId) throws DotDataException;

    /**
     * Finds the ACTIVE change of a profile.
     *
     * @param profileId the profile id
     * @return the active change, or empty when the profile is off
     * @throws DotDataException when the database cannot be reached
     */
    Optional<LoggingChange> findActiveProfile(String profileId) throws DotDataException;

    /**
     * Reads the ACTIVE changes, by sequence, with the table-wide highest version and the highest record id. The
     * watermarks are read first, so they never claim a write the list does not contain.
     *
     * @return the snapshot
     * @throws DotDataException when the database cannot be reached
     */
    LoggingStateSnapshot readSnapshot() throws DotDataException;

    /**
     * Reads the record entries at or after a time, newest first.
     *
     * @param since the earliest time
     * @return the entries
     * @throws DotDataException when the database cannot be reached
     */
    List<LoggingChangeRecord> readRecords(Instant since) throws DotDataException;

    /**
     * Ends a change by time if it is still ACTIVE and its end time has passed, writing the single ENDED_BY_TIME
     * record entry in the same transaction, under the advisory lock. The change gets a new version, so a node's
     * confirmation counts only once it has applied the end. The entry is handed to the audit sink once the
     * transaction has committed, as for every other write.
     *
     * @param changeId the change id
     * @param serverId the node that saw the end
     * @return {@code true} when this call ended it
     * @throws DotDataException when the database cannot be reached
     */
    boolean endByTime(String changeId, String serverId) throws DotDataException;

    /**
     * Moves an untimed ACTIVE change to ENDED_BY_RESTART, with no record entry, under the advisory lock and with a
     * new version, as for an end by time.
     *
     * @param changeId the change id
     * @throws DotDataException when the database cannot be reached
     */
    void endByRestart(String changeId) throws DotDataException;

    /**
     * Stores the version a node applied and its last error.
     *
     * @param serverId       the node
     * @param appliedVersion the highest version it applied
     * @param appliedAt      when
     * @param lastError      the exception class and message from the engine, if applying failed
     * @throws DotDataException when the database cannot be reached
     */
    void upsertNodeState(String serverId, long appliedVersion, Instant appliedAt, Optional<String> lastError)
            throws DotDataException;

    /**
     * Reads every node's state.
     *
     * @return the states
     * @throws DotDataException when the database cannot be reached
     */
    List<NodeState> readNodeStates() throws DotDataException;

    /**
     * Deletes record entries and ended changes older than the retention
     * ({@code OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS}, default and minimum 30 days), and the node states of
     * servers no longer registered.
     *
     * @param now the current time
     * @throws DotDataException when the database cannot be reached
     */
    void purge(Instant now) throws DotDataException;
}

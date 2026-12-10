package com.dotcms.observability.logging;

import com.liferay.portal.model.User;
import java.util.List;
import java.util.Optional;

/**
 * Makes, extends and turns off logging changes. Every write validates, takes the advisory lock, stores the change and
 * its record entry in one transaction, prompts the other nodes to re-read, applies the change on this node and waits
 * for the running nodes to confirm. Refusals are thrown as the unchecked {@link LoggingChangeException}.
 */
public interface LoggingChangeService {

    /** The longest a change may last, counted from its first turn-on. */
    int MAX_DURATION_MINUTES = 240;

    /** The duration of a profile, or of a detailed level set in the portlet, when none is given. */
    int DEFAULT_DURATION_MINUTES = 30;

    /**
     * Turns a shipped profile on at DEBUG, from the portlet. An earlier change for the profile whose end time has
     * passed but that no reconcile has ended yet is ended by time in the same write.
     *
     * @param profileId       the profile id
     * @param durationMinutes 1 to 240; 30 when empty
     * @param user            the administrator
     * @return the change, its confirmation and notes
     * @throws LoggingChangeException UNKNOWN_PROFILE, DURATION_OUT_OF_RANGE or PROFILE_ALREADY_ACTIVE
     */
    LoggingChangeResult turnOnProfile(String profileId, Optional<Integer> durationMinutes, User user);

    /**
     * Sets a level on one or more names. From the portlet a level more detailed than INFO needs a duration (30 when
     * empty) and INFO or less detailed refuses one; through the API the duration is optional.
     *
     * @param names           logger, package or class names; {@code ROOT} is the root logger
     * @param level           the level
     * @param durationMinutes 1 to 240, or empty
     * @param origin          PORTLET or API
     * @param user            the administrator
     * @return the change, its confirmation and notes
     * @throws LoggingChangeException INVALID_LOGGER_NAME, PROTECTED_LOGGER, INVALID_LEVEL, DURATION_OUT_OF_RANGE or
     *                                DURATION_NOT_ALLOWED; nothing is applied
     */
    LoggingChangeResult setLevel(List<String> names, String level, Optional<Integer> durationMinutes,
            ChangeOrigin origin, User user);

    /**
     * Moves the end of a timed ACTIVE change later.
     *
     * @param changeId the change id
     * @param minutes  1 to 240, added to the current end time
     * @param user     the administrator
     * @return the change with its new end time and a fresh confirmation
     * @throws LoggingChangeException DURATION_OUT_OF_RANGE, CHANGE_NOT_FOUND, CHANGE_NOT_ACTIVE, NOT_EXTENDABLE or
     *                                END_TIME_BEYOND_MAXIMUM
     */
    LoggingChangeResult extend(String changeId, int minutes, User user);

    /**
     * Turns an ACTIVE change off; for a level change this is the Undo.
     *
     * @param changeId the change id
     * @param user     the administrator
     * @return the TURNED_OFF change and a fresh confirmation
     * @throws LoggingChangeException CHANGE_NOT_FOUND or CHANGE_NOT_ACTIVE
     */
    LoggingChangeResult turnOff(String changeId, User user);

    /**
     * Reads a change in any state from the store.
     *
     * @param changeId the change id
     * @return the change, or empty
     */
    Optional<LoggingChange> find(String changeId);

    /**
     * Reports which running nodes have applied the last write to a change, without waiting.
     *
     * @param change the change
     * @return the confirmation as it stands now
     */
    Confirmation confirmation(LoggingChange change);
}

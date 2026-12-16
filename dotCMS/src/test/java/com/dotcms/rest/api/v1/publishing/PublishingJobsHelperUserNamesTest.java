package com.dotcms.rest.api.v1.publishing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotmarketing.business.NoSuchUserException;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.exception.DotDataException;
import com.liferay.portal.model.User;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;

/**
 * {@link PublishingJobsHelper.UserNames} names the users of the Publishing Queue. A value that is not
 * a user id (a sender's host) is expected and stays quiet; a failure to read users is not, and must
 * not pass for "this user has no name".
 */
class PublishingJobsHelperUserNamesTest {

    /**
     * Given: an id no user has, such as the host a bundle was received from
     * When:  its name is asked for
     * Then:  there is none, and nothing is logged at WARN or above.
     */
    @Test
    void nameOf_whenNoSuchUser_isNullAndQuiet() throws Exception {
        final UserAPI userAPI = mock(UserAPI.class);
        when(userAPI.loadUserById("sender.example.com")).thenThrow(new NoSuchUserException("sender.example.com"));

        final Captured captured = capture(() -> new PublishingJobsHelper.UserNames(userAPI).nameOf("sender.example.com"));

        assertNull(captured.name);
        assertEquals(List.of(), captured.atLeast(Level.WARN));
    }

    /**
     * Given: users cannot be read, because the database fails
     * When:  a name is asked for
     * Then:  there is none, and the failure is logged once at WARN with its cause, the stack at DEBUG.
     */
    @Test
    void nameOf_whenUsersCannotBeRead_isNullAndWarns() throws Exception {
        final UserAPI userAPI = mock(UserAPI.class);
        final DotDataException failure = new DotDataException("connection refused");
        when(userAPI.loadUserById("user-1")).thenThrow(failure);

        final Captured captured = capture(() -> {
            final PublishingJobsHelper.UserNames names = new PublishingJobsHelper.UserNames(userAPI);
            names.nameOf("user-1");
            return names.nameOf("user-1");
        });

        assertNull(captured.name);
        final List<String> warnings = captured.atLeast(Level.WARN).stream()
                .map(event -> event.getMessage().getFormattedMessage()).collect(Collectors.toList());
        assertEquals(1, warnings.stream().filter(message -> message.contains("user-1")).count(),
                "warned once for the page, naming the user: " + warnings);
        assertTrue(warnings.contains("connection refused"), "the cause is at WARN: " + warnings);
        assertTrue(captured.events.stream().anyMatch(event -> event.getThrown() == failure),
                "the stack trace is kept at DEBUG");
    }

    /**
     * Given: a user with a full name
     * When:  their name is asked for
     * Then:  it is their full name.
     */
    @Test
    void nameOf_whenTheUserExists_isTheirFullName() throws Exception {
        final UserAPI userAPI = mock(UserAPI.class);
        final User user = mock(User.class);
        when(user.getFullName()).thenReturn("Ana Pérez");
        when(userAPI.loadUserById("user-1")).thenReturn(user);

        assertEquals("Ana Pérez", new PublishingJobsHelper.UserNames(userAPI).nameOf("user-1"));
    }

    private static Captured capture(final NameLookup lookup) {
        final Logger logger = (Logger) LogManager.getLogger(PublishingJobsHelper.class);
        final Level previousLevel = logger.getLevel();
        final CapturingAppender appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            return new Captured(lookup.name(), appender.events());
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
    }

    @FunctionalInterface
    private interface NameLookup {
        String name();
    }

    private static final class Captured {

        private final String name;
        private final List<LogEvent> events;

        private Captured(final String name, final List<LogEvent> events) {
            this.name = name;
            this.events = events;
        }

        private List<LogEvent> atLeast(final Level level) {
            return events.stream()
                    .filter(event -> event.getLevel().isMoreSpecificThan(level))
                    .collect(Collectors.toList());
        }
    }

    private static final class CapturingAppender extends AbstractAppender {

        private final List<LogEvent> events = new ArrayList<>();

        private CapturingAppender() {
            super("PublishingJobsHelperUserNamesTest-appender", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public synchronized void append(final LogEvent event) {
            events.add(event.toImmutable());
        }

        private synchronized List<LogEvent> events() {
            return new ArrayList<>(events);
        }
    }
}

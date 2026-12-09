package com.dotcms.observability.logging;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** Builds {@link LoggingChange} values and a settable clock for the logging tests. */
final class TestChanges {

    private TestChanges() {
    }

    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(final Instant start) {
            this.now = start;
        }

        void advance(final Duration duration) {
            now = now.plus(duration);
        }

        void set(final Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /**
     * A profile change at DEBUG, timed.
     *
     * @param id        the change id, also used as the profile id
     * @param sequence  its precedence
     * @param createdAt when it was turned on
     * @param endsAt    when it ends
     * @param names     the names it holds
     * @return the ACTIVE change
     */
    static LoggingChange profile(final String id, final long sequence, final Instant createdAt, final Instant endsAt,
            final String... names) {
        return base(id, sequence, createdAt, Optional.of(endsAt), names)
                .kind(ChangeKind.PROFILE).profileId(id).level("DEBUG").origin(ChangeOrigin.PORTLET).build();
    }

    /**
     * A level change set by a person.
     *
     * @param id        the change id
     * @param sequence  its precedence
     * @param level     the level
     * @param createdAt when it was made
     * @param endsAt    when it ends, empty for until restart
     * @param names     the names it holds
     * @return the ACTIVE change
     */
    static LoggingChange level(final String id, final long sequence, final String level, final Instant createdAt,
            final Optional<Instant> endsAt, final String... names) {
        return base(id, sequence, createdAt, endsAt, names)
                .kind(ChangeKind.LEVEL).level(level).origin(ChangeOrigin.PORTLET).build();
    }

    private static ImmutableLoggingChange.Builder base(final String id, final long sequence, final Instant createdAt,
            final Optional<Instant> endsAt, final String... names) {
        return ImmutableLoggingChange.builder()
                .id(id).sequence(sequence).version(sequence).names(List.of(names))
                .createdBy("dotcms.org.1").createdByName("Admin User").createdAt(createdAt).endsAt(endsAt)
                .status(ChangeStatus.ACTIVE);
    }

    /** Thirty minutes after the given instant, the default profile duration. */
    static Instant plus30(final Instant from) {
        return from.plus(Duration.ofMinutes(30));
    }
}

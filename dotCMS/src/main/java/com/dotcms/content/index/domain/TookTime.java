package com.dotcms.content.index.domain;

import java.util.concurrent.TimeUnit;

/**
 * How long a search took, read in templates written for Elasticsearch as {@code $resp.took}. It
 * answers the members of Elasticsearch's {@code TimeValue} that templates use ({@code millis},
 * {@code seconds}, ...) and prints the same way ({@code 15ms}, {@code 1.5s}), without any
 * Elasticsearch class (#38914).
 *
 * @param millis the duration, in milliseconds
 */
public record TookTime(long millis) {

    private static final long SECOND = 1000L;
    private static final long MINUTE = 60 * SECOND;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;

    /** @return the duration in milliseconds */
    public long getMillis() {
        return millis;
    }

    /** @return the duration in whole seconds, truncated */
    public long getSeconds() {
        return TimeUnit.MILLISECONDS.toSeconds(millis);
    }

    /** @return the duration in whole seconds, truncated */
    public long seconds() {
        return getSeconds();
    }

    /** @return the duration in whole minutes, truncated */
    public long getMinutes() {
        return TimeUnit.MILLISECONDS.toMinutes(millis);
    }

    /** @return the duration in whole minutes, truncated */
    public long minutes() {
        return getMinutes();
    }

    /** @return the duration in whole hours, truncated */
    public long getHours() {
        return TimeUnit.MILLISECONDS.toHours(millis);
    }

    /** @return the duration in whole hours, truncated */
    public long hours() {
        return getHours();
    }

    /** @return the duration in whole days, truncated */
    public long getDays() {
        return TimeUnit.MILLISECONDS.toDays(millis);
    }

    /** @return the duration in whole days, truncated */
    public long days() {
        return getDays();
    }

    /** @return the duration in microseconds */
    public long getMicros() {
        return TimeUnit.MILLISECONDS.toMicros(millis);
    }

    /** @return the duration in nanoseconds */
    public long getNanos() {
        return TimeUnit.MILLISECONDS.toNanos(millis);
    }

    /** @return the duration in nanoseconds */
    public long nanos() {
        return getNanos();
    }

    /** @return the duration in milliseconds, as a fraction */
    public double getMillisFrac() {
        return millis;
    }

    /** @return the duration in seconds, as a fraction */
    public double getSecondsFrac() {
        return (double) millis / SECOND;
    }

    /** @return the duration in minutes, as a fraction */
    public double getMinutesFrac() {
        return (double) millis / MINUTE;
    }

    /** @return the duration in hours, as a fraction */
    public double getHoursFrac() {
        return (double) millis / HOUR;
    }

    /** @return the duration in days, as a fraction */
    public double getDaysFrac() {
        return (double) millis / DAY;
    }

    /** @return the same text as {@link #toString()} */
    public String getStringRep() {
        return toString();
    }

    /**
     * The duration in its largest whole unit with at most one decimal, truncated, as Elasticsearch
     * printed it: {@code 0s}, {@code 15ms}, {@code 1.5s}, {@code 2m}, {@code 1.2h}, {@code 3d}.
     */
    @Override
    public String toString() {
        if (millis < 0) {
            return Long.toString(millis);
        }
        if (millis == 0) {
            return "0s";
        }
        if (millis >= DAY) {
            return oneDecimal(getDaysFrac()) + "d";
        }
        if (millis >= HOUR) {
            return oneDecimal(getHoursFrac()) + "h";
        }
        if (millis >= MINUTE) {
            return oneDecimal(getMinutesFrac()) + "m";
        }
        if (millis >= SECOND) {
            return oneDecimal(getSecondsFrac()) + "s";
        }
        return millis + "ms";
    }

    /** Keeps one decimal, truncated, and drops it when it is zero ({@code 2.0} prints {@code 2}). */
    private static String oneDecimal(final double value) {
        final String text = String.valueOf(value);
        final int dot = text.indexOf('.');
        if (dot < 0 || dot + 1 >= text.length() || text.indexOf('E') >= 0) {
            return text;
        }
        final char first = text.charAt(dot + 1);
        return first == '0' ? text.substring(0, dot) : text.substring(0, dot + 2);
    }
}

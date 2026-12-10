package com.dotcms.observability.logviewer;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.logging.log4j.Level;

/**
 * The Log viewer's filters, parsed and validated from the request parameters (FR-048). Every filter that is set must
 * match; a logger matches the name filter when it contains any {@link #loggerParts()} term, without regard to case,
 * or is one of the {@link #scopedNames()} or lies below one after {@code .} or {@code $}.
 */
public final class LogFilter {

    /** The six levels an entry can have, from the most detailed to the most serious. */
    public static final List<String> LEVELS = List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");

    static final int MAX_LOGGER_TERMS = 50;
    static final int MAX_NAMES = 200;
    static final int MAX_TERM_CHARS = 300;
    static final int MAX_TEXT_CHARS = 500;

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.$]+");
    private static final LogFilter ALL = new LogFilter(null, List.of(), List.of(), null, null, null);

    private final String level;
    /** Log4j's weight of the minimum level; a lower weight is more serious. */
    private final int maxWeight;
    private final List<String> loggerParts;
    private final List<String> lowerLoggerParts;
    private final List<String> scopedNames;
    private final String lowerText;
    private final Long fromMillis;
    private final Long toMillis;

    private LogFilter(final String level, final List<String> loggerParts, final List<String> scopedNames,
            final String text, final Long fromMillis, final Long toMillis) {
        this.level = level;
        this.maxWeight = level == null ? Integer.MAX_VALUE : Level.getLevel(level).intLevel();
        this.loggerParts = loggerParts;
        this.lowerLoggerParts = loggerParts.stream().map(p -> p.toLowerCase(Locale.ROOT)).collect(Collectors.toList());
        this.scopedNames = scopedNames;
        this.lowerText = text == null ? null : text.toLowerCase(Locale.ROOT);
        this.fromMillis = fromMillis;
        this.toMillis = toMillis;
    }

    /**
     * Returns the filter that matches every entry.
     *
     * @return the empty filter
     */
    public static LogFilter all() {
        return ALL;
    }

    /**
     * Parses and validates the filter parameters. A parameter that is {@code null} or empty is not set.
     *
     * @param level the minimum level, one of {@link #LEVELS} in any letter case
     * @param logger comma-separated parts of names, at most 50 of at most 300 characters
     * @param names comma-separated scoped names, at most 200 of at most 300 characters of {@code [A-Za-z0-9_.$]}
     * @param text literal text to find in the message or stack trace, at most 500 characters
     * @param from the inclusive start of the time range, an ISO-8601 instant
     * @param to the inclusive end of the time range, an ISO-8601 instant
     * @return the filter
     * @throws InvalidLogFilterException when a parameter is not valid
     */
    public static LogFilter parse(final String level, final String logger, final String names, final String text,
            final String from, final String to) {
        final String parsedLevel = parseLevel(level);
        final List<String> parts = split(logger);
        if (parts.size() > MAX_LOGGER_TERMS || parts.stream().anyMatch(p -> p.length() > MAX_TERM_CHARS)) {
            throw new InvalidLogFilterException("INVALID_LOGGER_FILTER", "logger");
        }
        final List<String> scoped = split(names);
        if (scoped.size() > MAX_NAMES
                || scoped.stream().anyMatch(n -> n.length() > MAX_TERM_CHARS || !NAME.matcher(n).matches())) {
            throw new InvalidLogFilterException("INVALID_NAMES_FILTER", "names");
        }
        if (text != null && text.length() > MAX_TEXT_CHARS) {
            throw new InvalidLogFilterException("INVALID_TEXT_FILTER", "text");
        }
        final Long fromMillis = parseTime(from, "from");
        final Long toMillis = parseTime(to, "to");
        if (fromMillis != null && toMillis != null && fromMillis > toMillis) {
            throw new InvalidLogFilterException("INVALID_RANGE", "from");
        }
        return new LogFilter(parsedLevel, parts, scoped, text == null || text.isEmpty() ? null : text, fromMillis,
                toMillis);
    }

    /**
     * Tells whether an entry meets every filter that is set.
     *
     * @param entry the entry
     * @return {@code true} when it matches
     */
    public boolean matches(final LogEntry entry) {
        if (level != null && weight(entry.level()) > maxWeight) {
            return false;
        }
        if (fromMillis != null && entry.timeMillis() < fromMillis
                || toMillis != null && entry.timeMillis() > toMillis) {
            return false;
        }
        if (!(loggerParts.isEmpty() && scopedNames.isEmpty()) && !matchesName(entry.logger())) {
            return false;
        }
        return lowerText == null || contains(entry.message(), lowerText) || contains(entry.thrown(), lowerText);
    }

    /**
     * Returns Log4j's weight of a level name, so a custom level is compared like the six standard ones. A name Log4j
     * does not know is treated as the most serious, so a level filter never hides it.
     *
     * @param levelName the entry's level name
     * @return the weight; lower is more serious
     */
    private static int weight(final String levelName) {
        final Level known = Level.getLevel(levelName);
        return known == null ? Level.OFF.intLevel() : known.intLevel();
    }

    /**
     * Returns the minimum level, or {@code null} when it is not set.
     *
     * @return the upper-case level name or {@code null}
     */
    public String level() {
        return level;
    }

    /**
     * Returns the parts of names, without empty terms.
     *
     * @return the parts, as given
     */
    public List<String> loggerParts() {
        return loggerParts;
    }

    /**
     * Returns the scoped names, without empty terms.
     *
     * @return the names
     */
    public List<String> scopedNames() {
        return scopedNames;
    }

    /**
     * Tells whether a logger name contains one of the parts or lies at or below one of the scoped names.
     *
     * @param logger the logger name
     * @return {@code true} when it matches
     */
    private boolean matchesName(final String logger) {
        final String lower = logger.toLowerCase(Locale.ROOT);
        for (final String part : lowerLoggerParts) {
            if (lower.contains(part)) {
                return true;
            }
        }
        for (final String name : scopedNames) {
            if (logger.equals(name) || logger.length() > name.length() && logger.startsWith(name)
                    && (logger.charAt(name.length()) == '.' || logger.charAt(name.length()) == '$')) {
                return true;
            }
        }
        return false;
    }

    /**
     * Tells whether text contains a lower-case needle without regard to case.
     *
     * @param text the text, possibly {@code null}
     * @param lowerNeedle the needle in lower case
     * @return {@code true} when found
     */
    private static boolean contains(final String text, final String lowerNeedle) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    /**
     * Normalises the level to upper case and checks it is one of the six.
     *
     * @param level the level parameter
     * @return the upper-case level, or {@code null} when not set
     */
    private static String parseLevel(final String level) {
        if (level == null) {
            return null;
        }
        final String upper = level.trim().toUpperCase(Locale.ROOT);
        if (!LEVELS.contains(upper)) {
            throw new InvalidLogFilterException("INVALID_LOG_LEVEL", "level");
        }
        return upper;
    }

    /**
     * Splits a comma-separated parameter, trimming each term and dropping empty ones.
     *
     * @param value the parameter
     * @return the terms
     */
    private static List<String> split(final String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(t -> !t.isEmpty())
                .collect(Collectors.toUnmodifiableList());
    }

    /**
     * Parses an ISO-8601 instant, refusing one that is not ISO-8601 or is too far from 1970 to count in milliseconds.
     *
     * @param value the parameter
     * @param field the parameter name, for the refusal
     * @return the epoch milliseconds, or {@code null} when not set
     */
    private static Long parseTime(final String value, final String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim()).toEpochMilli();
        } catch (final DateTimeParseException | ArithmeticException e) {
            // ArithmeticException: an instant too far from 1970 to count in milliseconds.
            throw new InvalidLogFilterException("INVALID_RANGE", field);
        }
    }
}

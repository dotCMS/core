package com.dotcms.rest.api.v1.environment;

import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;

import com.dotmarketing.util.Logger;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Hides and restores the secret values in the configuration of AWS S3 endpoints, read as
 * {@link Properties} reads it, so the Publishing Environments dialog can show the bucket and
 * region without the credentials, and a save that leaves the mask in place keeps the stored
 * credentials (FR-022).
 *
 * @since Dec 2026
 */
public final class EndpointSecretProperties {

    /** What a secret value is replaced with. */
    public static final String MASK = "********";

    /** Keys whose values are credentials. */
    private static final Set<String> SECRET_KEYS = Set.of(
            AWSS3Publisher.DOTCMS_PUSH_AWS_S3_TOKEN, AWSS3Publisher.DOTCMS_PUSH_AWS_S3_SECRET);

    private EndpointSecretProperties() {
    }

    /**
     * Replaces each setting of a secret key with {@code key=}{@link #MASK}, leaving every other line
     * as it is. Settings are read as {@link Properties} reads them, as the publisher does, so a
     * secret written as {@code key:value}, {@code key value} or continued on the next line is
     * masked too.
     *
     * @param properties the endpoint's configuration, or {@code null}
     * @return the configuration with its secrets masked, or {@code null}
     */
    public static String mask(final String properties) {
        if (properties == null) {
            return null;
        }

        return logicalLines(properties).stream()
                .map(line -> secretKeyOf(line).map(key -> key + "=" + MASK).orElse(line))
                .collect(Collectors.joining("\n"));
    }

    /**
     * Puts back the stored setting wherever the incoming configuration still sets a secret key to
     * {@link #MASK}, whatever separator either one uses. A secret typed in replaces the stored one;
     * anything else is kept as sent.
     *
     * @param incoming the configuration the client sent
     * @param stored   the configuration stored for the endpoint, decrypted, or {@code null}
     * @return the configuration to store
     */
    public static String restore(final String incoming, final String stored) {
        if (incoming == null || stored == null) {
            return incoming;
        }

        final Map<String, String> storedSettings = new HashMap<>();
        logicalLines(stored).forEach(line -> secretKeyOf(line).ifPresent(key -> storedSettings.put(key, line)));

        return logicalLines(incoming).stream()
                .map(line -> secretKeyOf(line)
                        .filter(key -> MASK.equals(read(line).getProperty(key)))
                        .map(storedSettings::get)
                        .orElse(line))
                .collect(Collectors.joining("\n"));
    }

    /**
     * Splits a configuration into its settings as {@link Properties} reads them: a line ending in an
     * odd number of backslashes goes on with the next one. Comments and blank lines stay apart.
     */
    private static List<String> logicalLines(final String properties) {
        final List<String> logical = new ArrayList<>();
        StringBuilder current = null;
        for (final String line : properties.split("\\r?\\n", -1)) {
            if (current == null) {
                current = new StringBuilder(line);
            } else {
                current.append('\n').append(line);
            }
            if (isComment(current.toString()) || !continues(line)) {
                logical.add(current.toString());
                current = null;
            }
        }
        if (current != null) {
            logical.add(current.toString());
        }
        return logical;
    }

    /** Whether a setting starts as a comment, which never goes on to the next line. */
    private static boolean isComment(final String setting) {
        final String trimmed = setting.stripLeading();
        return trimmed.startsWith("#") || trimmed.startsWith("!");
    }

    /** Whether a line ends in an odd number of backslashes. */
    private static boolean continues(final String line) {
        int backslashes = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return backslashes % 2 == 1;
    }

    /** The secret key a setting sets, if it sets one. */
    private static Optional<String> secretKeyOf(final String setting) {
        return read(setting).stringPropertyNames().stream().filter(SECRET_KEYS::contains).findFirst();
    }

    /** Reads one setting as {@link Properties} does. */
    private static Properties read(final String setting) {
        final Properties properties = new Properties();
        try {
            properties.load(new StringReader(setting));
        } catch (final IOException | IllegalArgumentException e) {
            // Not a readable setting (a malformed unicode escape): it sets nothing.
            Logger.debug(EndpointSecretProperties.class, () -> "Unreadable endpoint setting: " + e.getMessage());
        }
        return properties;
    }
}

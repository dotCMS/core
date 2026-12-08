package com.dotcms.rest.api.v1.environment;

import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Hides and restores the secret values in the {@code key=value} configuration of AWS S3 endpoints,
 * so the Publishing Environments dialog can show the bucket and region without the credentials,
 * and a save that leaves the mask in place keeps the stored credentials (FR-022).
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
     * Replaces the secret values with {@link #MASK}, leaving every other line as it is.
     *
     * @param properties the endpoint's configuration, or {@code null}
     * @return the configuration with its secrets masked, or {@code null}
     */
    public static String mask(final String properties) {
        if (properties == null) {
            return null;
        }

        return lines(properties)
                .map(line -> isSecret(line) ? keyOf(line) + "=" + MASK : line)
                .collect(Collectors.joining("\n"));
    }

    /**
     * Puts back the stored secret wherever the incoming configuration still has {@link #MASK}.
     * A secret typed in replaces the stored one; anything else is kept as sent.
     *
     * @param incoming the configuration the client sent
     * @param stored   the configuration stored for the endpoint, decrypted, or {@code null}
     * @return the configuration to store
     */
    public static String restore(final String incoming, final String stored) {
        if (incoming == null || stored == null) {
            return incoming;
        }

        final Map<String, String> storedSecrets = new HashMap<>();
        lines(stored).filter(EndpointSecretProperties::isSecret)
                .forEach(line -> storedSecrets.put(keyOf(line), valueOf(line)));

        return lines(incoming)
                .map(line -> isSecret(line) && MASK.equals(valueOf(line)) && storedSecrets.containsKey(keyOf(line))
                        ? keyOf(line) + "=" + storedSecrets.get(keyOf(line))
                        : line)
                .collect(Collectors.joining("\n"));
    }

    /** The lines of a configuration. */
    private static Stream<String> lines(final String properties) {
        return Stream.of(properties.split("\\r?\\n", -1));
    }

    /** Whether a line sets a secret key. */
    private static boolean isSecret(final String line) {
        return line.contains("=") && SECRET_KEYS.contains(keyOf(line));
    }

    /** The key of a {@code key=value} line, trimmed. */
    private static String keyOf(final String line) {
        return line.substring(0, line.indexOf('=')).trim();
    }

    /** The value of a {@code key=value} line, trimmed. */
    private static String valueOf(final String line) {
        return line.substring(line.indexOf('=') + 1).trim();
    }
}

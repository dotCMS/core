package com.dotcms.observability.logging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;

/**
 * The log profiles shipped with the product, read once from {@code log-profiles.json} on the class path.
 */
@ApplicationScoped
public class LogProfileCatalog {

    private static final String RESOURCE = "/com/dotcms/observability/logging/log-profiles.json";

    private final List<LogProfile> profiles;

    /**
     * Reads the shipped profiles.
     *
     * @throws UncheckedIOException when the resource cannot be read, which is a packaging error
     */
    public LogProfileCatalog() {
        try (InputStream in = LogProfileCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException("Missing resource " + RESOURCE);
            }
            final List<Entry> entries = new ObjectMapper().readValue(in, new TypeReference<List<Entry>>() { });
            profiles = entries.stream().map(LogProfileCatalog::toProfile).collect(Collectors.toUnmodifiableList());
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Returns every shipped profile, in the order of the resource.
     *
     * @return the profiles
     */
    public List<LogProfile> profiles() {
        return profiles;
    }

    /**
     * Finds a shipped profile.
     *
     * @param id the profile id
     * @return the profile, or empty when no shipped profile has that id
     */
    public Optional<LogProfile> find(final String id) {
        return profiles.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    private static LogProfile toProfile(final Entry entry) {
        return ImmutableLogProfile.builder().id(entry.id)
                .nameKey("observability.profile." + entry.id + ".name")
                .descriptionKey("observability.profile." + entry.id + ".description")
                .volume(LogProfile.Volume.valueOf(entry.volume))
                .packages(entry.packages == null ? List.of() : entry.packages)
                .classes(entry.classes == null ? List.of() : entry.classes)
                .build();
    }

    /** One profile as written in the resource. */
    private static final class Entry {
        public String id;
        public String volume;
        public List<String> packages;
        public List<String> classes;
    }
}

package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * Tests {@link LogProfileCatalog}, the shipped profiles read from {@code log-profiles.json} (FR-017, FR-021, FR-040,
 * research.md R-08).
 */
public class LogProfileCatalogTest {

    /** The shipped profiles. The sign-in profile follows in a later change, after its DEBUG output is reviewed. */
    private static final List<String> IDS = List.of("saving-content", "workflow", "push-publishing", "indexing",
            "search-queries", "cache-invalidation", "scheduled-jobs");

    private final LogProfileCatalog catalog = new LogProfileCatalog();

    /**
     * Given: the shipped catalog.
     * When:  its profiles are listed.
     * Then:  there are seven, with the agreed ids in this order.
     */
    @Test
    public void catalog_hasTheShippedProfiles() {
        assertEquals(IDS, catalog.profiles().stream().map(LogProfile::id).collect(Collectors.toList()));
        assertTrue(catalog.find("indexing").isPresent());
        assertFalse(catalog.find("does-not-exist").isPresent());
    }

    /**
     * Given: each profile.
     * When:  its volume and counts are read.
     * Then:  every volume is set, {@code indexing} is HIGH, and the logger count is packages plus classes.
     */
    @Test
    public void volumesAndCounts() {
        for (final LogProfile profile : catalog.profiles()) {
            assertNotNull(profile.id(), profile.volume());
            assertEquals(profile.id(), profile.packages().size() + profile.classes().size(), profile.loggerCount());
            assertFalse(profile.id() + " must change at least one logger", profile.names().isEmpty());
        }
        assertEquals(LogProfile.Volume.HIGH, catalog.find("indexing").orElseThrow().volume());
    }

    /**
     * Given: each profile.
     * When:  its name and description keys are looked up in Language.properties.
     * Then:  each key follows the {@code observability.profile.<id>} pattern, exists and is not empty.
     */
    @Test
    public void nameAndDescriptionKeys_existInLanguageProperties() throws Exception {
        final Properties language = new Properties();
        try (Reader reader = Files.newBufferedReader(
                Paths.get("src/main/webapp/WEB-INF/messages/Language.properties"), StandardCharsets.UTF_8)) {
            language.load(reader);
        }
        for (final LogProfile profile : catalog.profiles()) {
            assertEquals("observability.profile." + profile.id() + ".name", profile.nameKey());
            assertEquals("observability.profile." + profile.id() + ".description", profile.descriptionKey());
            for (final String key : List.of(profile.nameKey(), profile.descriptionKey())) {
                final String text = language.getProperty(key);
                assertTrue(key + " must exist and not be empty", text != null && !text.isBlank());
            }
        }
    }
}

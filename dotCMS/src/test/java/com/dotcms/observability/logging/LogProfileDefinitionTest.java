package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Checks every shipped profile against the sources (FR-018, FR-019, SC-009): each name exists under
 * {@code src/main/java} or {@code src/enterprise/java} and has DEBUG output, and none touches a protected logger. The
 * fixture cases prove the checks fail when they should, so a green run means something.
 */
public class LogProfileDefinitionTest {

    private static final List<Path> SOURCES = List.of(Paths.get("src/main/java"), Paths.get("src/enterprise/java"));

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /**
     * Given: the shipped catalog and the module's sources.
     * When:  every profile is checked.
     * Then:  there are no problems.
     */
    @Test
    public void everyShippedProfile_namesExistingCodeWithDebugOutput() {
        final LogProfileChecks checks = new LogProfileChecks(SOURCES);
        final List<String> problems = new ArrayList<>();
        new LogProfileCatalog().profiles().forEach(profile -> problems.addAll(checks.problems(profile)));

        assertEquals(List.of(), problems);
    }

    /**
     * Given: a fixture profile naming a package that does not exist.
     * When:  it is checked.
     * Then:  the check reports it.
     */
    @Test
    public void missingPackage_fails() {
        final List<String> problems = new LogProfileChecks(SOURCES).problems(fixture(
                List.of("com.dotcms.does.not.exist"), List.of()));

        assertEquals(List.of("fixture: package com.dotcms.does.not.exist does not exist"), problems);
    }

    /**
     * Given: a fixture source root with a package whose only class writes INFO lines, and a class with DEBUG output.
     * When:  profiles naming them are checked.
     * Then:  the first fails for no DEBUG output, and the second passes.
     */
    @Test
    public void packageWithoutDebugOutput_fails() throws Exception {
        final Path root = folder.newFolder("src").toPath();
        write(root, "fix/quiet/Quiet.java", "class Quiet { void a() { Logger.info(this, \"x\"); } }");
        write(root, "fix/loud/Loud.java", "class Loud { void a() { Logger.debug(this, \"x\"); } }");
        final LogProfileChecks checks = new LogProfileChecks(List.of(root));

        assertEquals(List.of("fixture: package fix.quiet has no DEBUG output"),
                checks.problems(fixture(List.of("fix.quiet"), List.of())));
        assertEquals(List.of(), checks.problems(fixture(List.of("fix.loud"), List.of("fix.loud.Loud"))));
    }

    /**
     * Given: fixture profiles naming a protected logger, a nested class below one, a package that contains one, and
     *        the audit stream's package.
     * When:  they are checked.
     * Then:  each is reported as overlapping a protected logger.
     */
    @Test
    public void protectedOverlap_fails() {
        final LogProfileChecks checks = new LogProfileChecks(SOURCES);
        for (final String name : List.of("com.dotmarketing.util.SecurityLogger", "com.dotmarketing.util",
                "com.dotmarketing", "com.dotcms.audit")) {
            assertTrue(name, checks.problems(fixture(List.of(name), List.of())).stream()
                    .anyMatch(p -> p.contains("overlaps")));
        }
        assertTrue(checks.problems(fixture(List.of(), List.of("com.dotmarketing.util.AdminLogger$Inner"))).stream()
                .anyMatch(p -> p.contains("overlaps")));
    }

    private static LogProfile fixture(final List<String> packages, final List<String> classes) {
        return ImmutableLogProfile.builder().id("fixture").nameKey("observability.profile.fixture.name")
                .descriptionKey("observability.profile.fixture.description").volume(LogProfile.Volume.LOW)
                .packages(packages).classes(classes).build();
    }

    private static void write(final Path root, final String relative, final String content) throws Exception {
        final Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}

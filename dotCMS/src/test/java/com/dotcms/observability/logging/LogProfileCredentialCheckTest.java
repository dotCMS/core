package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * Checks that the DEBUG and TRACE statements the shipped log profiles turn on do not write credentials (FR-027,
 * research.md R-09). It extracts each such statement from the files every profile in the catalog covers, removes
 * string literals and comments, and flags the common forms of credential output. A statement that was reviewed and
 * found safe carries {@code // credential-check: reviewed - <reason>} on the line before it or on one of its lines.
 *
 * <p>The check runs over whatever the catalog ships, so a profile added later is covered without changing this test.
 * The fixture tests prove the checker flags and passes what it should.</p>
 */
public class LogProfileCredentialCheckTest {

    private static final List<Path> SOURCES = List.of(Paths.get("src/main/java"), Paths.get("src/enterprise/java"));

    /**
     * Given: the files every shipped profile covers.
     * When:  their DEBUG and TRACE statements are checked.
     * Then:  none is flagged.
     */
    @Test
    public void shippedProfiles_debugStatementsWriteNoCredentials() {
        final List<String> findings = new ArrayList<>();
        for (final LogProfile profile : new LogProfileCatalog().profiles()) {
            for (final Path file : files(profile)) {
                findings.addAll(CredentialCheck.findings(profile.id() + " " + file, read(file)));
            }
        }

        assertEquals(String.join("\n", findings), List.of(), findings);
    }

    /**
     * Given: fixture statements that write a value in each of the forms the check knows, including cache keys and
     *        whole events or payloads.
     * When:  they are checked.
     * Then:  each is flagged.
     */
    @Test
    public void checker_flagsCredentialForms() {
        for (final String statement : List.of(
                "Logger.debug(this, \"user \" + password);",
                "Logger.debug(this, () -> \"secret: \" + clientSecret);",
                "Logger.trace(getClass(), \"key \" + apiKey);",
                "Logger.debug(this, \"t=\" + accessToken);",
                "Logger.debug(this, \"session \" + request.getSession().getId());",
                "Logger.debug(this, \"session \" + request.getRequestedSessionId());",
                "Logger.debug(this, \"query \" + request.getQueryString());",
                "Logger.debug(this, \"auth \" + request.getHeader(\"Authorization\"));",
                "Logger.debug(this, \"cookie \" + request.getHeader(\"cookie\"));",
                "Logger.debug(this, \"cookies \" + Arrays.toString(request.getCookies()));",
                "logger.debug(\"jwt {}\", jwtToken);",
                "Logger.debug(this,\n    \"multi line \" +\n    password);",
                "Logger.debug(this, () -> \"group \" + group + \" key \" + key);",
                "Logger.debug(this, () -> \"removing \" + keys);",
                "Logger.debug(getClass(), () -> \"received \" + payload);",
                "Logger.debug(getClass(), () -> \"got event:\" + event);",
                "Logger.debug(this, () -> \"filtered: \" + eventIn);",
                "Logger.debug(this, \"invalidating \" + message);")) {
            assertEquals(statement, 1, CredentialCheck.findings("Fixture.java", "class F {\n" + statement + "\n}").size());
        }
    }

    /**
     * Given: fixture statements that mention credentials only in text, in comments, at INFO, or with a review marker.
     * When:  they are checked.
     * Then:  none is flagged.
     */
    @Test
    public void checker_passesSafeStatements() {
        for (final String source : List.of(
                "Logger.debug(this, \"password reset requested for \" + userId);",
                "Logger.debug(this, \"token expired\"); // token value not written",
                "Logger.info(this, \"user \" + password);",
                "Logger.debug(this, \"user \" + userId); /* password not logged */",
                "// credential-check: reviewed - only the token's expiry date is written\n"
                        + "Logger.debug(this, \"expires \" + token.getExpiresDate());",
                "Logger.debug(this, \"expires \" + token.getExpiresDate()); "
                        + "// credential-check: reviewed - only the expiry date",
                "Logger.debug(getClass(), () -> \"got event of type \" + event.getType());",
                "Logger.debug(this, () -> \"cache group \" + group);")) {
            assertEquals(source, List.of(), CredentialCheck.findings("Fixture.java", "class F {\n" + source + "\n}"));
        }
        assertTrue(CredentialCheck.findings("Fixture.java", "class F {}").isEmpty());
    }

    private static List<Path> files(final LogProfile profile) {
        final List<Path> files = new ArrayList<>();
        for (final String name : profile.packages()) {
            for (final Path root : SOURCES) {
                final Path directory = root.resolve(name.replace('.', '/'));
                if (Files.isDirectory(directory)) {
                    try (Stream<Path> walk = Files.walk(directory)) {
                        files.addAll(walk.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList()));
                    } catch (final IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
        }
        for (final String name : profile.classes()) {
            SOURCES.stream().map(root -> root.resolve(name.replace('.', '/') + ".java"))
                    .filter(Files::isRegularFile).findFirst().ifPresent(files::add);
        }
        return files;
    }

    private static String read(final Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The statement scanner. */
    static final class CredentialCheck {

        private static final String REVIEWED = "credential-check: reviewed -";
        private static final Pattern STATEMENT_START = Pattern.compile("\\.(debug|trace)\\s*\\(");
        private static final Pattern IDENTIFIER = Pattern.compile(
                "\\b[A-Za-z_$]*(?i:password|passwd|secret|token|payload)[A-Za-z0-9_$]*\\b"
                        + "|\\b[A-Za-z_$]*(?i:keys?)\\b");
        /**
         * An event or message written whole, which carries its payload; reading one of its fields is not flagged. It
         * only catches an event added to a string with {@code +}, not forms such as {@code String.valueOf(event)} or a
         * {@code "{}"} placeholder.
         */
        private static final Pattern WHOLE_EVENT = Pattern.compile("\\+\\s*(?:event\\w*|message)\\b(?!\\s*\\.)");
        private static final Pattern READS = Pattern.compile(
                "getSession\\s*\\([^)]*\\)\\s*\\.\\s*getId\\s*\\(|\\bsession\\w*\\s*\\.\\s*getId\\s*\\("
                        + "|getRequestedSessionId\\s*\\(|getQueryString\\s*\\(|getCookies\\s*\\(");
        private static final Pattern HEADER_READ = Pattern.compile(
                "getHeader\\s*\\(\\s*\"(?i:authorization|cookie|set-cookie)\"");

        private CredentialCheck() {
        }

        /**
         * Lists the flagged DEBUG and TRACE statements of one source file.
         *
         * @param fileName the name used in the findings
         * @param source   the file's text
         * @return one line per flagged statement, naming the file and line
         */
        static List<String> findings(final String fileName, final String source) {
            final List<String> findings = new ArrayList<>();
            final String withoutComments = blankComments(source);
            final Matcher start = STATEMENT_START.matcher(withoutComments);
            while (start.find()) {
                final int end = statementEnd(withoutComments, start.end());
                final String raw = withoutComments.substring(start.start(), end);
                final String code = blankStrings(raw);
                final boolean flagged = IDENTIFIER.matcher(code).find() || READS.matcher(code).find()
                        || WHOLE_EVENT.matcher(code).find()
                        || HEADER_READ.matcher(raw).find();
                if (flagged && !reviewed(source, start.start(), end)) {
                    final int line = (int) source.substring(0, start.start()).chars().filter(c -> c == '\n').count() + 1;
                    findings.add(fileName + ":" + line + ": " + raw.replaceAll("\\s+", " "));
                }
            }
            return findings;
        }

        /** Finds the end of the call whose argument list opens just before {@code from}. */
        private static int statementEnd(final String text, final int from) {
            int depth = 1;
            boolean inString = false;
            for (int i = from; i < text.length(); i++) {
                final char c = text.charAt(i);
                if (inString) {
                    if (c == '\\') {
                        i++;
                    } else if (c == '"') {
                        inString = false;
                    }
                } else if (c == '"') {
                    inString = true;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')' && --depth == 0) {
                    return i + 1;
                }
            }
            return text.length();
        }

        /** True when the review marker is on the line before the statement or on one of its lines. */
        private static boolean reviewed(final String source, final int start, final int end) {
            final int lineStart = source.lastIndexOf('\n', start - 1) + 1;
            final int previousLineStart = lineStart == 0 ? 0 : source.lastIndexOf('\n', lineStart - 2) + 1;
            final int lineEnd = source.indexOf('\n', end);
            return source.substring(previousLineStart, lineEnd < 0 ? source.length() : lineEnd).contains(REVIEWED);
        }

        /** Replaces comments with spaces, keeping offsets and leaving string literals alone. */
        private static String blankComments(final String source) {
            final StringBuilder out = new StringBuilder(source);
            boolean inString = false;
            for (int i = 0; i < out.length(); i++) {
                final char c = out.charAt(i);
                if (inString) {
                    if (c == '\\') {
                        i++;
                    } else if (c == '"') {
                        inString = false;
                    }
                } else if (c == '"') {
                    inString = true;
                } else if (c == '/' && i + 1 < out.length() && out.charAt(i + 1) == '/') {
                    while (i < out.length() && out.charAt(i) != '\n') {
                        out.setCharAt(i++, ' ');
                    }
                } else if (c == '/' && i + 1 < out.length() && out.charAt(i + 1) == '*') {
                    while (i < out.length() && !(out.charAt(i) == '*' && i + 1 < out.length()
                            && out.charAt(i + 1) == '/')) {
                        if (out.charAt(i) != '\n') {
                            out.setCharAt(i, ' ');
                        }
                        i++;
                    }
                    if (i + 1 < out.length()) {
                        out.setCharAt(i, ' ');
                        out.setCharAt(i + 1, ' ');
                        i++;
                    }
                }
            }
            return out.toString();
        }

        /** Replaces the content of string and character literals with spaces. */
        private static String blankStrings(final String code) {
            return code.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"").replaceAll("'(?:\\\\.|[^'\\\\])'", "''");
        }
    }
}

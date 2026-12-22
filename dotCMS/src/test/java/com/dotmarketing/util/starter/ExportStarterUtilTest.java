package com.dotmarketing.util.starter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.content.business.json.ContentletJsonHelper;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.ConfigUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.stream.Stream;
import javax.crypto.spec.SecretKeySpec;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;

/**
 * Covers how {@link ExportStarterUtil} writes the company into the starter files, and how it stops a download
 * whose output has closed.
 */
class ExportStarterUtilTest {

    private MockedStatic<APILocator> apiLocator;

    /**
     * Serving the default user and its role lets a {@link Company} be written to JSON without a running dotCMS.
     */
    @BeforeEach
    void setUp() throws Exception {
        final User defaultUser = new User();
        defaultUser.setUserId("default-user");
        defaultUser.setCompanyId("dotcms.org");
        defaultUser.setLanguageId("en_US");
        defaultUser.setTimeZoneId("UTC");
        final UserAPI userAPI = mock(UserAPI.class);
        when(userAPI.getDefaultUser()).thenReturn(defaultUser);
        // A user written as JSON reads its own role through the locator
        final RoleAPI roleAPI = mock(RoleAPI.class);
        when(roleAPI.loadRoleByKey(anyString())).thenReturn(new Role());
        apiLocator = mockStatic(APILocator.class);
        apiLocator.when(APILocator::getUserAPI).thenReturn(userAPI);
        apiLocator.when(APILocator::getRoleAPI).thenReturn(roleAPI);
    }

    /**
     * Releases the static mock of {@link APILocator}.
     */
    @AfterEach
    void tearDown() {
        apiLocator.close();
    }

    /**
     * The two mappers the starter export writes its JSON files with.
     *
     * @return the name of each mapper and the mapper
     */
    static Stream<Arguments> starterMappers() {
        return Stream.of(
                Arguments.of("table data", ExportStarterUtil.tableDataMapper()),
                Arguments.of("additional data", ExportStarterUtil.additionalDataMapper()));
    }

    /**
     * Method to test: {@link ExportStarterUtil#tableDataMapper()} and {@link ExportStarterUtil#additionalDataMapper()}.
     * Given scenario: a company that holds its key, written the way the starter writes it (a list of companies).
     * Expected result: the company comes out with its id, name and portal URL and without the key, and the company
     * itself still holds the key.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("starterMappers")
    void starterMapper_company_isWrittenWithoutKey(final String name, final ObjectMapper mapper) throws Exception {
        final Company company = sampleCompany();
        final String storedKey = company.getKey();

        final JsonNode written = mapper.readTree(mapper.writeValueAsString(List.of(company))).get(0);

        assertEquals("sample.company", written.get("companyId").asText());
        assertEquals("Sample Company", written.get("name").asText());
        assertEquals("https://sample.example", written.get("portalURL").asText());
        assertFalse(written.has("key"), "the " + name + " mapper must not write the key");
        assertNotNull(storedKey);
        assertEquals(storedKey, company.getKey());
    }

    /**
     * Method to test: {@link ExportStarterUtil#additionalDataMapper()}.
     * Given scenario: the company JSON the starter writes is read back into a {@link Company}, as the starter import
     * does.
     * Expected result: the company retains its id, name and stored portal URL without a key, which the import generates.
     */
    @Test
    void additionalDataMapper_writtenCompany_isReadBackWithoutKey() throws Exception {
        final ObjectMapper mapper = ExportStarterUtil.additionalDataMapper();

        final Company readBack = mapper.readValue(mapper.writeValueAsString(sampleCompany()), Company.class);

        assertEquals("sample.company", readBack.getCompanyId());
        assertEquals("Sample Company", readBack.getName());
        assertEquals("https://sample.example", readBack.getOldPortalURL());
        assertNull(readBack.getKey());
    }

    /**
     * Method to test: {@link ExportStarterUtil#tableDataMapper()} and {@link ExportStarterUtil#additionalDataMapper()}.
     * Given scenario: the starter mappers have been built.
     * Expected result: the shared mappers they start from still write every property of a company, so the REST API
     * and the contentlet JSON keep their output.
     */
    @Test
    void starterMappers_leaveTheSharedMappersUnchanged() {
        ExportStarterUtil.tableDataMapper();
        ExportStarterUtil.additionalDataMapper();

        assertNull(DotObjectMapperProvider.getInstance().getDefaultObjectMapper().findMixInClassFor(Company.class));
        assertNull(ContentletJsonHelper.INSTANCE.get().objectMapper().findMixInClassFor(Company.class));
    }

    /**
     * Method to test: {@link ExportStarterUtil#streamCompressedAssets(OutputStream, boolean, long)}.
     * Given scenario: three asset files, and a download whose client has gone away, so every write to the output
     * fails.
     * Expected result: the export stops at the first failed write and throws, and
     * the failure is logged as one ERROR rather than once for every remaining file.
     */
    @Test
    void streamCompressedAssets_outputClosed_stopsAndLogsOnce(@TempDir final Path assetRoot) throws Exception {
        final Path folder = Files.createDirectories(assetRoot.resolve("0").resolve("0"));
        for (final String name : List.of("one.txt", "two.txt", "three.txt")) {
            Files.writeString(folder.resolve(name), "content of " + name);
        }
        final OutputStream closedOutput = new OutputStream() {
            @Override
            public void write(final int b) throws IOException {
                throw new IOException("Broken pipe");
            }

            @Override
            public void write(final byte[] b, final int off, final int len) throws IOException {
                write(0);
            }
        };

        final List<LogEvent> events;
        try (MockedStatic<ConfigUtils> configUtils = mockStatic(ConfigUtils.class, CALLS_REAL_METHODS)) {
            configUtils.when(ConfigUtils::getAssetPath).thenReturn(assetRoot.toString());
            events = captureLog(() -> assertThrows(DotRuntimeException.class,
                    () -> new ExportStarterUtil().streamCompressedAssets(closedOutput, true, -1)));
        }

        final List<LogEvent> errors = events.stream()
                .filter(event -> event.getLevel().isMoreSpecificThan(Level.ERROR))
                .collect(Collectors.toList());
        assertEquals(1, errors.size(), () -> "errors: " + errors.stream()
                .map(event -> event.getMessage().getFormattedMessage()).collect(Collectors.toList()));
        final long filesAttempted = events.stream()
                .filter(event -> event.getMessage().getFormattedMessage().startsWith("-> File path:"))
                .count();
        assertEquals(1, filesAttempted, "the export stops after the first failed write");
    }

    /**
     * Method to test: {@link ExportStarterUtil#streamCompressedAssets(OutputStream, boolean, long)}.
     * Given scenario: three asset files, one of which cannot be opened for reading.
     * Expected result: the export finishes with the two readable files, and the unreadable one is logged once, as an
     * ERROR that names it and carries the stack trace.
     */
    @Test
    void streamCompressedAssets_unreadableFile_isLoggedOnceAndSkipped(@TempDir final Path assetRoot)
            throws Exception {
        final Path folder = Files.createDirectories(assetRoot.resolve("0").resolve("0"));
        for (final String name : List.of("one.txt", "two.txt", "three.txt")) {
            Files.writeString(folder.resolve(name), "content of " + name);
        }
        final Path unreadable = folder.resolve("two.txt");
        unreadable.toFile().setReadable(false);
        assumeFalse(Files.isReadable(unreadable), "the file system lets this process read any file");

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<LogEvent> events;
        try (MockedStatic<ConfigUtils> configUtils = mockStatic(ConfigUtils.class, CALLS_REAL_METHODS)) {
            configUtils.when(ConfigUtils::getAssetPath).thenReturn(assetRoot.toString());
            events = captureLog(() -> new ExportStarterUtil().streamCompressedAssets(output, true, -1));
        } finally {
            unreadable.toFile().setReadable(true);
        }

        final List<LogEvent> errors = events.stream()
                .filter(event -> event.getLevel().isMoreSpecificThan(Level.ERROR))
                .collect(Collectors.toList());
        assertEquals(1, errors.size(), () -> "errors: " + errors.stream()
                .map(event -> event.getMessage().getFormattedMessage()).collect(Collectors.toList()));
        assertTrue(errors.get(0).getMessage().getFormattedMessage().contains("two.txt"));
        assertNotNull(errors.get(0).getThrown(), "the ERROR carries the stack trace");
        assertEquals(List.of("assets/0/0/one.txt", "assets/0/0/three.txt"), zipEntryNames(output.toByteArray()));
    }

    /**
     * Method to test: {@link ExportStarterUtil#streamCompressedAssets(OutputStream, boolean, long)}.
     * Given scenario: three asset files, and the one written second (the export adds files in name order)
     * fails part-way through being read.
     * Expected result: the export finishes; the other two files are in the ZIP complete; the failed file keeps the
     * partial entry it had before the failure, closed when the next entry starts, as it did before the export learned
     * to stop on a closed output; and the failure is logged once, as an ERROR that names the file.
     */
    @Test
    void streamCompressedAssets_fileFailsMidRead_isLoggedOnceAndExportContinues(@TempDir final Path assetRoot)
            throws Exception {
        final Path folder = Files.createDirectories(assetRoot.resolve("0").resolve("0"));
        for (final String name : List.of("a.txt", "b.txt", "c.txt")) {
            Files.writeString(folder.resolve(name), "content of " + name);
        }
        final Path failing = folder.resolve("b.txt");
        final byte[] readBeforeFailure = "cont".getBytes(StandardCharsets.UTF_8);

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<LogEvent> events;
        try (MockedStatic<ConfigUtils> configUtils = mockStatic(ConfigUtils.class, CALLS_REAL_METHODS);
                MockedStatic<Files> files = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            configUtils.when(ConfigUtils::getAssetPath).thenReturn(assetRoot.toString());
            files.when(() -> Files.newInputStream(failing)).thenAnswer(invocation -> new FailingInputStream(
                    readBeforeFailure));
            events = captureLog(() -> new ExportStarterUtil().streamCompressedAssets(output, true, -1));
        }

        final List<LogEvent> errors = events.stream()
                .filter(event -> event.getLevel().isMoreSpecificThan(Level.ERROR))
                .collect(Collectors.toList());
        assertEquals(1, errors.size(), () -> "errors: " + errors.stream()
                .map(event -> event.getMessage().getFormattedMessage()).collect(Collectors.toList()));
        assertTrue(errors.get(0).getMessage().getFormattedMessage().contains("b.txt"));
        final Map<String, String> entries = zipEntries(output.toByteArray());
        assertEquals(List.of("assets/0/0/a.txt", "assets/0/0/b.txt", "assets/0/0/c.txt"),
                new ArrayList<>(entries.keySet()), "the failed file is in the middle of the ZIP");
        assertEquals("content of a.txt", entries.get("assets/0/0/a.txt"));
        assertEquals("cont", entries.get("assets/0/0/b.txt"), "the partial entry of the failed file");
        assertEquals("content of c.txt", entries.get("assets/0/0/c.txt"));
    }

    /**
     * Method to test: {@link ExportStarterUtil#streamCompressedAssets(OutputStream, boolean, long)}.
     * Given scenario: two asset files map to the same ZIP entry name, a file literally named {@code a\b.txt} and a
     * file {@code b.txt} in the folder {@code a}, since the export turns backslashes into slashes; a third file
     * follows them.
     * Expected result: the ZIP refuses the second of the two as a duplicate entry; that is logged once, as an ERROR
     * that names the file, and the export goes on with the third file. The test skips itself where a backslash
     * separates folders (Windows) or is not allowed in a file name.
     */
    @Test
    void streamCompressedAssets_duplicateEntryName_isLoggedOnceAndExportContinues(@TempDir final Path assetRoot)
            throws Exception {
        final Path folder = Files.createDirectories(assetRoot.resolve("0").resolve("0"));
        Files.writeString(Files.createDirectories(folder.resolve("a")).resolve("b.txt"), "nested");
        Files.writeString(folder.resolve("c.txt"), "content of c.txt");
        final Path backslashName = folder.resolve("a\\b.txt");
        assumeTrue(backslashName.getFileName().toString().equals("a\\b.txt"),
                "a backslash separates folders on this file system");
        try {
            Files.writeString(backslashName, "backslash");
        } catch (final IOException | InvalidPathException e) {
            assumeFalse(true, "the file system does not allow a backslash in a file name");
        }

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final List<LogEvent> events;
        try (MockedStatic<ConfigUtils> configUtils = mockStatic(ConfigUtils.class, CALLS_REAL_METHODS)) {
            configUtils.when(ConfigUtils::getAssetPath).thenReturn(assetRoot.toString());
            events = captureLog(() -> new ExportStarterUtil().streamCompressedAssets(output, true, -1));
        }

        final List<LogEvent> errors = events.stream()
                .filter(event -> event.getLevel().isMoreSpecificThan(Level.ERROR))
                .collect(Collectors.toList());
        assertEquals(1, errors.size(), () -> "errors: " + errors.stream()
                .map(event -> event.getMessage().getFormattedMessage()).collect(Collectors.toList()));
        assertTrue(errors.get(0).getMessage().getFormattedMessage().contains("b.txt"));
        final Map<String, String> entries = zipEntries(output.toByteArray());
        assertEquals(List.of("assets/0/0/a/b.txt", "assets/0/0/c.txt"), new ArrayList<>(entries.keySet()));
        assertEquals("content of c.txt", entries.get("assets/0/0/c.txt"));
    }

    /**
     * Reads every entry of a ZIP file.
     *
     * @param zip the ZIP file's bytes
     * @return the content of each entry as text, by entry name, in the order of the ZIP
     */
    private static Map<String, String> zipEntries(final byte[] zip) throws IOException {
        final Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                entries.put(entry.getName(), new String(input.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    /** A stream that returns the given bytes and then fails, as a disk read error would. */
    private static final class FailingInputStream extends InputStream {

        private final ByteArrayInputStream before;

        private FailingInputStream(final byte[] before) {
            this.before = new ByteArrayInputStream(before);
        }

        @Override
        public int read() throws IOException {
            final int next = before.read();
            if (next < 0) {
                throw new IOException("Input/output error");
            }
            return next;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            final int count = before.read(buffer, offset, length);
            if (count <= 0) {
                throw new IOException("Input/output error");
            }
            return count;
        }
    }

    /**
     * Lists the entry names of a ZIP file, sorted.
     *
     * @param zip the ZIP file's bytes
     * @return the sorted entry names
     */
    private static List<String> zipEntryNames(final byte[] zip) throws IOException {
        final List<String> names = new ArrayList<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                names.add(entry.getName());
            }
        }
        names.sort(null);
        return names;
    }

    /**
     * Runs the call and returns what it logged through the {@link ExportStarterUtil} logger.
     *
     * @param call the code to run
     * @return the log events, at every level
     */
    private static List<LogEvent> captureLog(final Runnable call) {
        final Logger logger = (Logger) LogManager.getLogger(ExportStarterUtil.class);
        final Level previousLevel = logger.getLevel();
        final List<LogEvent> events = new ArrayList<>();
        final AbstractAppender appender = new AbstractAppender("ExportStarterUtilTest-appender", null, null, true,
                Property.EMPTY_ARRAY) {
            @Override
            public synchronized void append(final LogEvent event) {
                events.add(event.toImmutable());
            }
        };
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            call.run();
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
        return events;
    }

    /**
     * Builds a company with an id, a name, a portal URL and a key.
     *
     * @return the company
     */
    private static Company sampleCompany() {
        final Company company = new Company("sample.company");
        company.setName("Sample Company");
        company.setPortalURL("https://sample.example");
        company.setKeyObj(new SecretKeySpec("0123456789abcdef".getBytes(StandardCharsets.UTF_8), "AES"));
        return company;
    }
}

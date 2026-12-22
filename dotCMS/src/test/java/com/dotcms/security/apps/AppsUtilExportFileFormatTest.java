package com.dotcms.security.apps;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.Key;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for the file written by {@link AppsUtil#exportSecret(AppsSecretsImportExport, Key)}
 * and read back by {@link AppsUtil#importSecrets(Path, Key)}: every export is unique, is bound to
 * the password it was written with, refuses any change to its bytes, and is readable only by its
 * owner while it exists.
 */
class AppsUtilExportFileFormatTest {

    private static final String PASSWORD = "exportFormatTest12345";

    /** The 8-byte marker that opens a file in the current export format. */
    private static final byte[] MARKER = "DOTAPPSX".getBytes(StandardCharsets.US_ASCII);

    /** Offset of the iteration count: the marker, then a 1-byte version. */
    private static final int ITERATIONS_OFFSET = 9;

    /** The message an import gives for a file whose header it refuses before decrypting. */
    private static final String NOT_A_VALID_EXPORT = "The file is not a valid Apps export. ";

    private static final int SALT_LENGTH = 16;
    private static final int IV_LENGTH = 12;

    private final List<Path> createdFiles = new ArrayList<>();

    @AfterEach
    void deleteCreatedFiles() throws IOException {
        for (final Path file : createdFiles) {
            Files.deleteIfExists(file);
        }
        createdFiles.clear();
    }

    /**
     * Given: the same entries exported twice with the same password
     * Expected: the two files differ, since each export uses its own random salt and IV
     */
    @Test
    void exportingTheSameEntriesTwice_producesDifferentFiles() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);

        final byte[] first = Files.readAllBytes(export(key));
        final byte[] second = Files.readAllBytes(export(key));

        assertFalse(Arrays.equals(first, second));
    }

    /**
     * Given: an export written with a key
     * Expected: the earlier file cipher, used with that same key on its own, cannot read it
     */
    @Test
    void export_isNotReadableWithTheEarlierFileCipher() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final byte[] exported = Files.readAllBytes(export(key));

        boolean readable;
        try {
            final byte[] plain = AppsUtil.decrypt(key, exported);
            readable = plain.length >= 2 && (plain[0] & 0xFF) == 0xAC && (plain[1] & 0xFF) == 0xED;
        } catch (final Exception e) {
            readable = false;
        }
        assertFalse(readable);
    }

    /**
     * Given: an export written with one password
     * Expected: it reads back with that password, entries unchanged
     */
    @Test
    void export_readsBackWithTheSamePassword() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);

        final Map<String, List<AppSecrets>> imported = AppsUtil.importSecrets(export(key), key);

        final AppSecrets appSecrets = imported.get("SYSTEM_HOST").get(0);
        assertEquals("app-format", appSecrets.getKey());
        assertArrayEquals("value-one".toCharArray(), appSecrets.getSecrets().get("one").getValue());
    }

    /**
     * Given: an export written with one password
     * Expected: reading it with another password is refused as an invalid file
     */
    @Test
    void export_withAnotherPassword_isRefused() throws Exception {
        final Path exported = export(AppsUtil.generateKey(PASSWORD));
        final Key other = AppsUtil.generateKey("anotherPassword98765");

        assertThrows(IllegalArgumentException.class, () -> AppsUtil.importSecrets(exported, other));
    }

    /**
     * Given: an export with one byte changed, at the start, in the middle or at the end
     * Expected: each changed file is refused
     */
    @Test
    void export_withAnyByteChanged_isRefused() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final byte[] exported = Files.readAllBytes(export(key));

        for (final int position : new int[]{0, 20, exported.length / 2, exported.length - 20,
                exported.length - 1}) {
            final byte[] changed = exported.clone();
            changed[position] ^= 0x01;
            final Path file = track(Files.createTempFile("apps-format-test", ".export"));
            Files.write(file, changed);

            assertThrows(IllegalArgumentException.class, () -> AppsUtil.importSecrets(file, key),
                    "byte " + position + " changed");
        }
    }

    /**
     * Given: an export cut short inside its header
     * Expected: it is refused as an invalid file
     */
    @Test
    void export_cutShortInsideItsHeader_isRefused() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final byte[] exported = Files.readAllBytes(export(key));
        final Path file = track(Files.createTempFile("apps-format-test", ".export"));
        Files.write(file, Arrays.copyOf(exported, 16));

        assertThrows(IllegalArgumentException.class, () -> AppsUtil.importSecrets(file, key));
    }

    /**
     * Given: a new export
     * Expected: its header names the current format, version 1, at least 600,000 key-derivation
     * iterations, and a 16-byte salt and 12-byte IV that change from one export to the next
     */
    @Test
    void export_headerNamesTheFormatAndItsKeyDerivationSettings() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final ByteBuffer first = ByteBuffer.wrap(Files.readAllBytes(export(key)));
        final ByteBuffer second = ByteBuffer.wrap(Files.readAllBytes(export(key)));

        final byte[] marker = new byte[MARKER.length];
        first.get(marker);
        assertArrayEquals(MARKER, marker);
        assertEquals(1, first.get());
        assertTrue(first.getInt() >= 600_000);
        final byte[] saltAndIv = new byte[SALT_LENGTH + IV_LENGTH];
        first.get(saltAndIv);
        second.position(ITERATIONS_OFFSET + Integer.BYTES);
        final byte[] otherSalt = new byte[SALT_LENGTH];
        final byte[] otherIv = new byte[IV_LENGTH];
        second.get(otherSalt).get(otherIv);
        assertFalse(Arrays.equals(Arrays.copyOfRange(saltAndIv, 0, SALT_LENGTH), otherSalt));
        assertFalse(Arrays.equals(Arrays.copyOfRange(saltAndIv, SALT_LENGTH, SALT_LENGTH + IV_LENGTH),
                otherIv));
    }

    /**
     * Given: a file shorter than the format marker
     * Expected: it is refused as an invalid file
     */
    @Test
    void fileShorterThanTheFormatMarker_isRefused() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final Path file = track(Files.createTempFile("apps-format-test", ".export"));
        Files.write(file, Arrays.copyOf(MARKER, 4));

        assertThrows(IllegalArgumentException.class, () -> AppsUtil.importSecrets(file, key));
    }

    /**
     * Given: an export whose header names an iteration count outside the supported range
     * (100,000 to 2,000,000), on either side
     * Expected: it is refused by the header check, before any key is derived with that count
     */
    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, 0, 1, 99_999, 2_000_001, Integer.MAX_VALUE})
    void export_withAnIterationCountOutOfRange_isRefused(final int iterations) throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final byte[] exported = Files.readAllBytes(export(key));
        ByteBuffer.wrap(exported).putInt(ITERATIONS_OFFSET, iterations);
        final Path file = track(Files.createTempFile("apps-format-test", ".export"));
        Files.write(file, exported);

        final IllegalArgumentException refused = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> AppsUtil.importSecrets(file, key)));
        assertEquals(NOT_A_VALID_EXPORT, refused.getMessage());
    }

    /**
     * Given: an export whose header names a format version this release does not know
     * Expected: it is refused by the header check as an invalid file
     */
    @ParameterizedTest
    @ValueSource(bytes = {0, 2, -1})
    void export_withAnUnknownVersion_isRefused(final byte version) throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final byte[] exported = Files.readAllBytes(export(key));
        exported[MARKER.length] = version;
        final Path file = track(Files.createTempFile("apps-format-test", ".export"));
        Files.write(file, exported);

        final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> AppsUtil.importSecrets(file, key));
        assertEquals(NOT_A_VALID_EXPORT, refused.getMessage());
    }

    /**
     * Given: a new export
     * Expected: the file holds no readable serialized contents: it does not start with the
     * serialization stream header, and the entry's value does not appear in it
     */
    @Test
    void export_holdsNoReadableContents() throws Exception {
        final byte[] exported = Files.readAllBytes(export(AppsUtil.generateKey(PASSWORD)));

        assertFalse((exported[0] & 0xFF) == 0xAC && (exported[1] & 0xFF) == 0xED);
        final String asText = new String(exported, StandardCharsets.ISO_8859_1);
        assertFalse(asText.contains("value-one"));
        assertFalse(asText.contains(new String("value-one".getBytes(StandardCharsets.UTF_16BE),
                StandardCharsets.ISO_8859_1)));
    }

    /**
     * Given: an export written on a POSIX file system
     * Expected: only its owner may read or write the file
     */
    @Test
    void export_isReadableOnlyByItsOwner() throws Exception {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        final Path exported = export(AppsUtil.generateKey(PASSWORD));

        final Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(exported);

        assertEquals(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                permissions);
    }

    /**
     * Exports a single entry with the given key and registers the file for deletion.
     *
     * @param key the key to export with
     * @return the exported file
     * @throws Exception if the export fails
     */
    private Path export(final Key key) throws Exception {
        final AppSecrets secrets = AppSecrets.builder().withKey("app-format")
                .withSecret("one", "value-one").build();
        final Map<String, List<AppSecrets>> bySite = new HashMap<>();
        bySite.computeIfAbsent("SYSTEM_HOST", site -> new LinkedList<>()).add(secrets);
        return track(AppsUtil.exportSecret(new AppsSecretsImportExport(bySite), key));
    }

    /**
     * Registers a file for deletion after the test.
     *
     * @param file the file to delete later
     * @return the same file
     */
    private Path track(final Path file) {
        createdFiles.add(file);
        return file;
    }
}

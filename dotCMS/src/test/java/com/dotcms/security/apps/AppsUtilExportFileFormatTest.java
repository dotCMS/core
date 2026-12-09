package com.dotcms.security.apps;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.Key;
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

/**
 * Unit tests for the file written by {@link AppsUtil#exportSecret(AppsSecretsImportExport, Key)}
 * and read back by {@link AppsUtil#importSecrets(Path, Key)}: every export is unique, is bound to
 * the password it was written with, refuses any change to its bytes, and is readable only by its
 * owner while it exists.
 */
class AppsUtilExportFileFormatTest {

    private static final String PASSWORD = "exportFormatTest12345";

    /** Offset of the iteration count: an 8-byte format marker, then a 1-byte version. */
    private static final int ITERATIONS_OFFSET = 9;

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
     * Given: an export whose header names an iteration count far above the supported range
     * Expected: it is refused before any key is derived with that count
     */
    @Test
    void export_withAnIterationCountOutOfRange_isRefused() throws Exception {
        final Key key = AppsUtil.generateKey(PASSWORD);
        final byte[] exported = Files.readAllBytes(export(key));
        ByteBuffer.wrap(exported).putInt(ITERATIONS_OFFSET, Integer.MAX_VALUE);
        final Path file = track(Files.createTempFile("apps-format-test", ".export"));
        Files.write(file, exported);

        final long start = System.nanoTime();
        assertThrows(IllegalArgumentException.class, () -> AppsUtil.importSecrets(file, key));
        assertTrue(System.nanoTime() - start < 30_000_000_000L);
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

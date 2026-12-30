package com.dotcms.rest.api.v1.apps;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.security.apps.AppsAPI;
import com.dotcms.util.SecurityLoggerServiceAPI;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.liferay.portal.model.User;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the stream {@link AppsHelper#exportSecrets(ExportSecretForm, User)} hands to the
 * response: it carries the exported file, and the file is removed once the stream is closed.
 */
class AppsHelperExportStreamTest {

    private Path exported;

    @AfterEach
    void deleteExported() throws Exception {
        if (exported != null) {
            Files.deleteIfExists(exported);
        }
    }

    /**
     * Given: an export whose file the Apps API has written
     * When: the stream returned for the response is read to the end and closed
     * Expected: the stream carried the file's bytes, and the file no longer exists
     */
    @Test
    void exportFile_isRemovedOnceTheStreamIsClosed() throws Exception {
        final byte[] content = "export-file-content".getBytes(StandardCharsets.US_ASCII);
        exported = Files.createTempFile("apps-helper-test", ".export");
        Files.write(exported, content);
        final AppsAPI appsAPI = mock(AppsAPI.class);
        when(appsAPI.exportSecrets(any(Key.class), anyBoolean(), any(), any(User.class)))
                .thenReturn(exported);
        final AppsHelper helper = new AppsHelper(appsAPI, mock(HostAPI.class),
                mock(PermissionAPI.class), mock(SecurityLoggerServiceAPI.class));
        final ExportSecretForm form = new ExportSecretForm("exportStreamTest1234", true, Map.of());

        final byte[] read;
        try (InputStream stream = helper.exportSecrets(form, mock(User.class))) {
            read = stream.readAllBytes();
        }

        assertArrayEquals(content, read);
        assertFalse(Files.exists(exported));
    }

    /**
     * Given: an export whose file the Apps API has written
     * When: the stream returned for the response is closed before anything is read from it
     * Expected: the file no longer exists
     */
    @Test
    void exportFile_isRemovedWhenTheStreamIsClosedUnread() throws Exception {
        exported = Files.createTempFile("apps-helper-test", ".export");
        Files.write(exported, "export-file-content".getBytes(StandardCharsets.US_ASCII));
        final AppsAPI appsAPI = mock(AppsAPI.class);
        when(appsAPI.exportSecrets(any(Key.class), anyBoolean(), any(), any(User.class)))
                .thenReturn(exported);
        final AppsHelper helper = new AppsHelper(appsAPI, mock(HostAPI.class),
                mock(PermissionAPI.class), mock(SecurityLoggerServiceAPI.class));

        helper.exportSecrets(new ExportSecretForm("exportStreamTest1234", true, Map.of()),
                mock(User.class)).close();

        assertFalse(Files.exists(exported));
    }
}

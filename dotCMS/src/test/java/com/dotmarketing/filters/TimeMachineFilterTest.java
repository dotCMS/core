package com.dotmarketing.filters;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotmarketing.util.Config;
import io.vavr.Tuple;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Tests how {@link TimeMachineFilter} writes a file of a stored snapshot to the response.
 */
class TimeMachineFilterTest {

    private static final String CSP = "Content-Security-Policy";

    @TempDir
    Path folder;

    private MockedStatic<Config> config;
    private HttpServletResponse response;
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws IOException {
        // every property keeps its default value
        config = Mockito.mockStatic(Config.class);
        config.when(() -> Config.getStringProperty(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1));
        response = mock(HttpServletResponse.class);
        when(response.getOutputStream()).thenReturn(new ServletOutputStream() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(final WriteListener writeListener) {
                // not used
            }

            @Override
            public void write(final int b) {
                body.write(b);
            }
        });
    }

    @AfterEach
    void tearDown() {
        config.close();
    }

    private File snapshotFile(final String name, final String content) throws IOException {
        final Path file = folder.resolve(name);
        Files.writeString(file, content);
        return file.toFile();
    }

    /**
     * Method to test: {@link TimeMachineFilter#sendFile}
     * Given scenario: a snapshot of an uploaded file served as {@code text/html}
     * Expected result: the response carries the file asset content policy and the file's bytes
     */
    @Test
    void sendFile_whenHtml_sendsFileAssetContentPolicy() throws IOException {
        final String content = "<html><body><p>snapshot</p></body></html>";
        TimeMachineFilter.sendFile(Tuple.of(snapshotFile("page.html", content), "text/html", false),
                mock(HttpServletRequest.class), response);

        verify(response).addHeader(CSP, "sandbox");
        assertArrayEquals(content.getBytes(StandardCharsets.UTF_8), body.toByteArray());
    }

    /**
     * Method to test: {@link TimeMachineFilter#sendFile}
     * Given scenario: a snapshot file served as {@code image/svg+xml}
     * Expected result: the response carries the file asset content policy
     */
    @Test
    void sendFile_whenSvg_sendsFileAssetContentPolicy() throws IOException {
        TimeMachineFilter.sendFile(Tuple.of(snapshotFile("image.svg",
                        "<svg xmlns=\"http://www.w3.org/2000/svg\"/>"), "image/svg+xml", false),
                mock(HttpServletRequest.class), response);

        verify(response).addHeader(CSP, "sandbox");
    }

    /**
     * Method to test: {@link TimeMachineFilter#sendFile}
     * Given scenario: a snapshot file served as {@code image/png}
     * Expected result: no content policy is sent, as before
     */
    @Test
    void sendFile_whenPng_sendsNoContentPolicy() throws IOException {
        TimeMachineFilter.sendFile(Tuple.of(snapshotFile("image.png", "png"), "image/png", false),
                mock(HttpServletRequest.class), response);

        verify(response, never()).addHeader(eq(CSP), any());
        verify(response, never()).setHeader(eq(CSP), any());
    }

    /**
     * Method to test: {@link TimeMachineFilter#sendFile}
     * Given scenario: a rendered page of the snapshot, served as {@code text/html}
     * Expected result: no content policy is sent, so the page preview keeps working as before
     */
    @Test
    void sendFile_whenRenderedPage_sendsNoContentPolicy() throws IOException {
        final String content = "<html><body><p>page</p></body></html>";
        TimeMachineFilter.sendFile(Tuple.of(snapshotFile("index", content), "text/html", true),
                mock(HttpServletRequest.class), response);

        verify(response, never()).addHeader(eq(CSP), any());
        verify(response, never()).setHeader(eq(CSP), any());
        assertArrayEquals(content.getBytes(StandardCharsets.UTF_8), body.toByteArray());
    }
}

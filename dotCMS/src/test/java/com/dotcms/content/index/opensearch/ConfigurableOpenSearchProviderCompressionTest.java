package com.dotcms.content.index.opensearch;

import static org.junit.Assert.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Checks that {@link ConfigurableOpenSearchProvider} reads gzip responses. Both opensearch-java and
 * httpclient5 (since 5.6) can unzip a response; if both do it, every compressed answer from the
 * cluster fails with "Not in GZIP format".
 */
public class ConfigurableOpenSearchProviderCompressionTest {

    private static final String INFO_BODY = "{\"name\":\"node\",\"cluster_name\":\"test\","
            + "\"cluster_uuid\":\"uuid\",\"version\":{\"distribution\":\"opensearch\",\"number\":\"3.8.0\","
            + "\"build_type\":\"tar\",\"build_hash\":\"hash\",\"build_date\":\"2026-08-03T21:07:36.443334696Z\","
            + "\"build_snapshot\":false,\"lucene_version\":\"10.5.0\","
            + "\"minimum_wire_compatibility_version\":\"2.19.0\","
            + "\"minimum_index_compatibility_version\":\"2.0.0\"},\"tagline\":\"test\"}";

    private static HttpServer server;

    @BeforeClass
    public static void startServer() throws Exception {
        final byte[] body = gzip(INFO_BODY);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterClass
    public static void stopServer() {
        server.stop(0);
    }

    private static byte[] gzip(final String text) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    @Test
    public void testGzipResponse_IsUnzippedOnce() throws Exception {
        final ConfigurableOpenSearchProvider provider = new ConfigurableOpenSearchProvider(
                OSClientConfig.builder()
                        .endpoints(List.of("http://127.0.0.1:" + server.getAddress().getPort()))
                        .build());
        try {
            assertEquals("3.8.0", provider.getClient().info().version().number());
        } finally {
            provider.close();
        }
    }
}

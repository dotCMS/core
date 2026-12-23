package com.dotcms.publisher.endpoint.bean.impl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

import com.amazonaws.AmazonServiceException;
import com.amazonaws.SdkClientException;
import com.dotcms.UnitTestBase;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Tests that {@link AWSS3PublishingEndPoint#validatePublishingEndPoint()} lets an endpoint whose
 * connection check fails be saved, leaving a short warning on the endpoint instead of a global
 * system message, and that the warning keeps the AWS error code but none of the SDK text.
 *
 * <p>The connection checks run the real AWS SDK against a local HTTP server that answers the way
 * S3 does, so the SDK parses real error responses without any network access.</p>
 */
public class AWSS3PublishingEndPointTest extends UnitTestBase {

    private static final String INVALID_KEY_BODY = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<Error><Code>InvalidAccessKeyId</Code>"
            + "<Message>The AWS Access Key Id you provided does not exist in our records.</Message>"
            + "<AWSAccessKeyId>AKIAFAKE</AWSAccessKeyId>"
            + "<RequestId>REQ1234567890</RequestId><HostId>HOST1234567890</HostId></Error>";

    private HttpServer fakeS3;
    private MockedStatic<PublicEncryptionFactory> encryption;

    /** Starts a fake S3 that rejects the key: a GET gets an error body, a HEAD only the status. */
    @Before
    public void startFakeS3() throws IOException {
        fakeS3 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fakeS3.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("x-amz-request-id", "REQ1234567890");
            if ("HEAD".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(403, -1);
            } else {
                final byte[] body = INVALID_KEY_BODY.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/xml");
                exchange.sendResponseHeaders(403, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        fakeS3.start();
        encryption = mockStatic(PublicEncryptionFactory.class);
    }

    /** Stops the fake S3 and releases the encryption mock. */
    @After
    public void stopFakeS3() {
        encryption.close();
        fakeS3.stop(0);
    }

    /**
     * When AWS rejects the access key, the endpoint still validates and carries the AC's warning,
     * without the request id or any other SDK text.
     */
    @Test
    public void validate_rejectedAccessKey_savesWithShortWarning() throws Exception {
        final AWSS3PublishingEndPoint endpoint = endpointWith(fakeS3Url(), null);

        endpoint.validatePublishingEndPoint();

        final String warning = endpoint.getValidationWarning().orElseThrow();
        assertEquals("AWS rejected the access key (InvalidAccessKeyId). Check the key and secret.", warning);
        assertFalse(warning.contains("REQ1234567890"));
    }

    /**
     * With a validation bucket the check is a HEAD, which has no error body: the warning falls back
     * to the HTTP status.
     */
    @Test
    public void validate_headBucketForbidden_warnsWithStatus() throws Exception {
        final AWSS3PublishingEndPoint endpoint = endpointWith(fakeS3Url(), "validation-bucket");

        endpoint.validatePublishingEndPoint();

        assertEquals("AWS denied access (403). Check the key and secret, and that the key can read the bucket.",
                endpoint.getValidationWarning().orElseThrow());
    }

    /** An S3 endpoint that can't be reached still validates, with a warning that says so. */
    @Test
    public void validate_unreachableEndpoint_savesWithWarning() throws Exception {
        final AWSS3PublishingEndPoint endpoint = endpointWith("http://127.0.0.1:" + closedPort(), null);

        endpoint.validatePublishingEndPoint();

        assertEquals("AWS S3 couldn't be reached to check the connection. Check the endpoint and region.",
                endpoint.getValidationWarning().orElseThrow());
    }

    /** Missing properties are still refused, as before, and leave no warning. */
    @Test
    public void validate_missingAuthKey_isStillRefused() {
        final AWSS3PublishingEndPoint endpoint = new AWSS3PublishingEndPoint();
        endpoint.setAuthKey("");

        assertThrows(PublishingEndPointValidationException.class, endpoint::validatePublishingEndPoint);
        assertEquals(Optional.empty(), endpoint.getValidationWarning());
    }

    /** Known AWS error codes map to a message naming the code and what to check. */
    @Test
    public void toValidationWarning_mapsKnownCodes() {
        assertEquals("AWS rejected the secret key (SignatureDoesNotMatch). Check the key and secret.",
                AWSS3PublishingEndPoint.toValidationWarning(serviceError("SignatureDoesNotMatch", 403)));
        assertEquals("AWS denied access (AccessDenied). Check that the key can read the bucket.",
                AWSS3PublishingEndPoint.toValidationWarning(serviceError("AccessDenied", 403)));
        assertEquals("The validation bucket doesn't exist (NoSuchBucket). Check the bucket name.",
                AWSS3PublishingEndPoint.toValidationWarning(serviceError("NoSuchBucket", 404)));
        assertEquals("The validation bucket doesn't exist (404). Check the bucket name.",
                AWSS3PublishingEndPoint.toValidationWarning(serviceError("404 Not Found", 404)));
        assertEquals("AWS rejected the connection check (SlowDown). Check the S3 configuration.",
                AWSS3PublishingEndPoint.toValidationWarning(serviceError("SlowDown", 503)));
    }

    /** Client-side failures and anything else get a message without the underlying exception text. */
    @Test
    public void toValidationWarning_clientAndOtherFailures() {
        assertEquals("No AWS credentials were found in the endpoint or in the server environment.",
                AWSS3PublishingEndPoint.toValidationWarning(new DotRuntimeException("wrapped",
                        new SdkClientException("Unable to load AWS credentials from any provider in the chain"))));
        assertEquals("The bucket ID is not set.",
                AWSS3PublishingEndPoint.toValidationWarning(new DotRuntimeException("Bucket ID must be set")));
        assertEquals("The AWS S3 connection couldn't be checked. Check the configuration.",
                AWSS3PublishingEndPoint.toValidationWarning(new IllegalStateException("Proxy: null")));
    }

    /**
     * Builds an S3 endpoint whose decrypted properties point at the given S3 URL with a fake key.
     */
    private AWSS3PublishingEndPoint endpointWith(final String s3Url, final String validationBucket) {
        final StringBuilder props = new StringBuilder()
                .append(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_TOKEN).append("=AKIAFAKE\n")
                .append(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_SECRET).append("=fake-secret\n")
                .append(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_BUCKET_ID).append("=some-bucket\n")
                .append(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_BUCKET_REGION).append("=us-east-1\n")
                .append(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_ENDPOINT).append('=').append(s3Url).append('\n');
        if (validationBucket != null) {
            props.append(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_BUCKET_VALIDATION_NAME)
                    .append('=').append(validationBucket).append('\n');
        }
        encryption.when(() -> PublicEncryptionFactory.decryptString(anyString())).thenReturn(props.toString());

        final AWSS3PublishingEndPoint endpoint = new AWSS3PublishingEndPoint();
        endpoint.setServerName(new StringBuilder("s3-test"));
        endpoint.setAuthKey("encrypted");
        return endpoint;
    }

    private String fakeS3Url() {
        return "http://127.0.0.1:" + fakeS3.getAddress().getPort();
    }

    /** Returns a local port nothing listens on. */
    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static DotRuntimeException serviceError(final String code, final int status) {
        final AmazonServiceException error = new AmazonServiceException("raw SDK text, Request ID: REQ");
        error.setErrorCode(code);
        error.setStatusCode(status);
        // The connection check wraps the SDK error, so the mapping has to find it in the chain.
        return new DotRuntimeException("Caught an error from Amazon S3", error);
    }
}

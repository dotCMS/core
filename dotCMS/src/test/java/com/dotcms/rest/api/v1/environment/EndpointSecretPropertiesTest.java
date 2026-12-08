package com.dotcms.rest.api.v1.environment;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link EndpointSecretProperties}: the AWS credentials never reach the dialog, and
 * a save that leaves them masked keeps the stored ones (FR-022).
 */
public class EndpointSecretPropertiesTest {

    private static final String STORED = "aws_access_key=AKIA-STORED\n"
            + "aws_secret_access_key=SECRET-STORED\n"
            + "aws_bucket_name=dotcms-bucket-{hostname}-{languageIso}\n"
            + "aws_bucket_region=us-west-2";

    /**
     * Method to Test: {@link EndpointSecretProperties#mask(String)}
     * Given: an AWS S3 configuration with credentials
     * When:  it is masked
     * Should: hide the access key and the secret and leave every other line as it was.
     */
    @Test
    public void testMask_WhenCredentialsPresent_ShouldHideOnlyTheSecrets() {
        final String masked = EndpointSecretProperties.mask(STORED);

        assertFalse(masked.contains("AKIA-STORED"));
        assertFalse(masked.contains("SECRET-STORED"));
        assertTrue(masked.contains("aws_access_key=" + EndpointSecretProperties.MASK));
        assertTrue(masked.contains("aws_secret_access_key=" + EndpointSecretProperties.MASK));
        assertTrue(masked.contains("aws_bucket_name=dotcms-bucket-{hostname}-{languageIso}"));
        assertTrue(masked.contains("aws_bucket_region=us-west-2"));
    }

    /**
     * Method to Test: {@link EndpointSecretProperties#mask(String)}
     * Given: no configuration
     * When:  it is masked
     * Should: answer {@code null}.
     */
    @Test
    public void testMask_WhenNull_ShouldReturnNull() {
        assertNull(EndpointSecretProperties.mask(null));
    }

    /**
     * Method to Test: {@link EndpointSecretProperties#restore(String, String)}
     * Given: a configuration where only the bucket changed and the secrets are still masked
     * When:  it is restored against the stored configuration
     * Should: keep the new bucket and put back the stored credentials.
     */
    @Test
    public void testRestore_WhenSecretsStillMasked_ShouldPutBackStoredSecrets() {
        final String incoming = EndpointSecretProperties.mask(STORED)
                .replace("dotcms-bucket-{hostname}-{languageIso}", "new-bucket");

        final String restored = EndpointSecretProperties.restore(incoming, STORED);

        assertTrue(restored.contains("aws_access_key=AKIA-STORED"));
        assertTrue(restored.contains("aws_secret_access_key=SECRET-STORED"));
        assertTrue(restored.contains("aws_bucket_name=new-bucket"));
        assertFalse(restored.contains(EndpointSecretProperties.MASK));
    }

    /**
     * Method to Test: {@link EndpointSecretProperties#restore(String, String)}
     * Given: a configuration with a new secret typed in
     * When:  it is restored against the stored configuration
     * Should: keep the new secret.
     */
    @Test
    public void testRestore_WhenSecretChanged_ShouldKeepTheNewSecret() {
        final String incoming = EndpointSecretProperties.mask(STORED)
                .replace("aws_secret_access_key=" + EndpointSecretProperties.MASK, "aws_secret_access_key=SECRET-NEW");

        final String restored = EndpointSecretProperties.restore(incoming, STORED);

        assertTrue(restored.contains("aws_secret_access_key=SECRET-NEW"));
        assertTrue(restored.contains("aws_access_key=AKIA-STORED"));
    }

    /**
     * Method to Test: {@link EndpointSecretProperties#restore(String, String)}
     * Given: a configuration with no secrets at all (a static endpoint)
     * When:  it is restored
     * Should: answer it unchanged.
     */
    @Test
    public void testRestore_WhenNoSecrets_ShouldReturnIncomingUnchanged() {
        final String incoming = "static_publish_to=dotcms-static-{hostname}-{languageIso}";

        assertEquals(incoming, EndpointSecretProperties.restore(incoming, null));
    }
}

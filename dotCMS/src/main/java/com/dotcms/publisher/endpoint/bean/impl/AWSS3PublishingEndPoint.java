package com.dotcms.publisher.endpoint.bean.impl;

import com.amazonaws.AmazonClientException;
import com.amazonaws.AmazonServiceException;
import com.amazonaws.auth.DefaultAWSCredentialsProviderChain;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Configuration;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3EndPointPublisher;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import java.io.IOException;
import java.io.StringReader;
import java.util.Properties;

/**
 * Implementation of {@link PublishingEndPoint} for fancy AWS S3 Publish.
 */
public class AWSS3PublishingEndPoint extends PublishingEndPoint {

    @Override
    public Class getPublisher() {
        return AWSS3Publisher.class;
    }// getPublisher.

    /**
     * Checks the endpoint's AWS S3 properties and tries to connect to S3 with them.
     *
     * <p>Missing or unreadable properties refuse the save. A failed connection check does not:
     * credentials may come from the server environment, the bucket may not exist yet, or AWS may
     * not be reachable while the endpoint is configured. In that case a short message is left in
     * {@link #getValidationWarning()} for the caller to show with the saved endpoint, and the full
     * AWS error goes to the server log only.</p>
     *
     * @throws PublishingEndPointValidationException if the properties are missing or malformed
     */
    @Override
    public void validatePublishingEndPoint() throws PublishingEndPointValidationException {

        setValidationWarning(null);

        if (!UtilMethods.isSet(getAuthKey().toString())){
            throw new PublishingEndPointValidationException(
                "publisher_Endpoint_awss3_authKey_missing_properties");
        }

        // Parse AWS S3 properties
        Properties props = new Properties();
        try {
            final String decryptString = PublicEncryptionFactory
                    .decryptString(getAuthKey().toString());
            props.load(new StringReader(decryptString));
        } catch (IOException e) {
            throw new PublishingEndPointValidationException(
                    "publisher_Endpoint_awss3_authKey_format_invalid");
        }

        // Validate provision of all mandatory AWS S3 properties
        String token = props.getProperty(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_TOKEN);
        String secret = props.getProperty(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_SECRET);
        String bucketID = props.getProperty(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_BUCKET_ID);
        String bucketValidationName = props
                .getProperty(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_BUCKET_VALIDATION_NAME);
        String s3Endpoint = props.getProperty(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_ENDPOINT);
        String s3Region = props.getProperty(AWSS3Publisher.DOTCMS_PUSH_AWS_S3_BUCKET_REGION);

        try {

            if (!UtilMethods.isSet(bucketID)) {
               throw new DotRuntimeException("Bucket ID must be set");
            }

            if (!UtilMethods.isSet(token) || !UtilMethods.isSet(secret)) {

                    // Validate DefaultAWSCredentialsProviderChain configuration
                    DefaultAWSCredentialsProviderChain creds = new DefaultAWSCredentialsProviderChain();
                    new AWSS3EndPointPublisher(creds).checkConnectSuccessfully(bucketValidationName);

            } else {
                    // Validate correctness of AWS S3 connection properties
                    AWSS3Configuration awss3Config =
                            new AWSS3Configuration.Builder().accessKey(token).secretKey(secret)
                                    .endPoint(s3Endpoint).region(s3Region).build();
                    new AWSS3EndPointPublisher(awss3Config).checkConnectSuccessfully(
                            bucketValidationName);

            }
        } catch (Exception e) {
            Logger.warn(AWSS3PublishingEndPoint.class, String.format(
                    "Unable to verify AWS S3 endpoint '%s': %s", getServerName(), e.getMessage()), e);
            setValidationWarning(toValidationWarning(e));
        }

    } //validatePublishingEndPoint.

    /**
     * Turns a failed S3 connection check into a short message for the person saving the endpoint.
     * It keeps the AWS error code, which says what to fix, and leaves out the rest of the SDK text
     * (request ids, proxy details), which belongs in the server log.
     *
     * <p>A {@code HEAD} request, used when a validation bucket is configured, gets no error body
     * from AWS, so only its HTTP status is known; a {@code GET} gets the full error code.</p>
     *
     * @param error the failure raised by the connection check
     * @return the message to show with the saved endpoint
     */
    @VisibleForTesting
    static String toValidationWarning(final Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof AmazonServiceException) {
                return toValidationWarning((AmazonServiceException) cause);
            }
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof AmazonClientException) {
                final String message = String.valueOf(cause.getMessage());
                return message.contains("Unable to load AWS credentials")
                        ? "No AWS credentials were found in the endpoint or in the server environment."
                        : "AWS S3 couldn't be reached to check the connection. Check the endpoint and region.";
            }
        }
        if (error instanceof DotRuntimeException && "Bucket ID must be set".equals(error.getMessage())) {
            return "The bucket ID is not set.";
        }
        return "The AWS S3 connection couldn't be checked. Check the configuration.";
    }

    /**
     * Maps an error AWS returned to a message that names the AWS error code and what to check.
     *
     * @param error the error returned by AWS
     * @return the message to show with the saved endpoint
     */
    private static String toValidationWarning(final AmazonServiceException error) {
        final String code = error.getErrorCode();
        if (UtilMethods.isSet(code)) {
            switch (code) {
                case "InvalidAccessKeyId":
                    return "AWS rejected the access key (InvalidAccessKeyId). Check the key and secret.";
                case "SignatureDoesNotMatch":
                    return "AWS rejected the secret key (SignatureDoesNotMatch). Check the key and secret.";
                case "AccessDenied":
                    return "AWS denied access (AccessDenied). Check that the key can read the bucket.";
                case "NoSuchBucket":
                    return "The validation bucket doesn't exist (NoSuchBucket). Check the bucket name.";
                default:
                    break;
            }
        }
        switch (error.getStatusCode()) {
            case 301:
                return "The bucket is in another region (301). Check the region.";
            case 403:
                return "AWS denied access (403). Check the key and secret, and that the key can read the bucket.";
            case 404:
                return "The validation bucket doesn't exist (404). Check the bucket name.";
            default:
                return String.format("AWS rejected the connection check (%s). Check the S3 configuration.",
                        UtilMethods.isSet(code) ? code : String.valueOf(error.getStatusCode()));
        }
    }

}

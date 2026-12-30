package com.dotcms.publisher.endpoint.bean;

import com.dotcms.publisher.pusher.AuthCredentialPushPublishUtil;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.io.Serializable;
import java.util.Optional;

/**
 * Java Bean for publishing_end_point table
 *
 * @author Graziano Aliberti - Engineering Ingegneria Informatica S.p.a
 *
 *         Oct 26, 2012 - 9:57:07 AM
 */
public abstract class PublishingEndPoint implements Serializable {

    /**
     *
     */
    private static final long serialVersionUID = -5224257190734104414L;
    private String id;
    private String groupId;
    private StringBuilder serverName;
    private String address;
    private String port;
    private String protocol;
    private boolean enabled;
    private StringBuilder authKey;
    private boolean sending;
    private transient String validationWarning;

    public PublishingEndPoint() {
        groupId = "";
        serverName = null;
        address = null;
        port = "";
        protocol = null;
        authKey = new StringBuilder();
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getGroupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = groupId;
    }

    public StringBuilder getServerName() {
        return serverName;
    }

    public void setServerName(StringBuilder serverName) {
        this.serverName = serverName;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getPort() {
        return port;
    }

    public void setPort(String port) {
        this.port = port;
    }

    public String getProtocol() {
        return protocol;
    }

    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Returns the stored auth key: the push-publish token, or the AWS S3 / static publishing
     * properties, encrypted with the company key. Never written to JSON, so REST responses don't
     * hand it out; use {@link #isTokenExpired()} and {@link #isTokenInvalid()} for its status.
     *
     * @return the encrypted auth key
     */
    @JsonIgnore
    public StringBuilder getAuthKey() {
        return authKey;
    }

    public void setAuthKey(StringBuilder authKey) {
        this.authKey = authKey;
    }

    public void setAuthKey(final String authKey) {
        this.authKey = new StringBuilder(authKey);
    }

    /**
     * Returns whether this endpoint is sending or receiving bundles.
     * <p>
     * 'true' means this endpoint sends, so it will be listed in the "Receive from" section.
     * 'false; means this endpoints receives, so it will be listed in the "Sent to" section.
     */
    public boolean isSending() {
        return sending;
    }

    /**
     * Sets whether this endpoint is sending or receiving bundles.
     * <p>
     * 'true' means this endpoint sends, so it will be listed in the "Receive from" section.
     * 'false; means this endpoints receives, so it will be listed in the "Sent to" section.
     *
     * @param sending the boolean value
     */
    public void setSending(boolean sending) {
        this.sending = sending;
    }

    public StringBuilder toURL() {
        StringBuilder sb = new StringBuilder();
        sb.append(protocol);
        sb.append("://");
        sb.append(address);
        if (!port.equals("80")) {
            sb.append(":");
            sb.append(port);
        }
        return sb;
    }

    /**
     * @return {@link com.dotcms.publishing.Publisher} for each implementation.
     */
    public abstract Class getPublisher();

    /**
     * Validation for each implementation.
     *
     * @throws PublishingEndPointValidationException with i18n error messages in order to be
     * translated in upper layer.
     */
    public abstract void validatePublishingEndPoint() throws PublishingEndPointValidationException;

    /**
     * Returns the warning left by the last {@link #validatePublishingEndPoint()} call when a check
     * failed but the endpoint can still be saved, for example an AWS S3 connection check that
     * AWS rejected. Callers show it next to the saved endpoint. Not persisted and never written
     * to the endpoint's JSON.
     *
     * @return the warning, or empty if validation raised none
     */
    @JsonIgnore
    public Optional<String> getValidationWarning() {
        return Optional.ofNullable(validationWarning);
    }

    /**
     * Records a warning for {@link #getValidationWarning()}. Meant for
     * {@link #validatePublishingEndPoint()} implementations.
     *
     * @param validationWarning a short, user-facing message, or {@code null} to clear it
     */
    protected void setValidationWarning(final String validationWarning) {
        this.validationWarning = validationWarning;
    }

    public boolean hasAuthKey() {
        final StringBuilder authKey = getAuthKey();

        if (UtilMethods.isEmpty(authKey.toString())) {
            return false;
        }

        return !isTokenExpired() && !isTokenInvalid();
    }

    public boolean isTokenExpired() {
        final String authKey = getAuthKey().toString();

        if (UtilMethods.isEmpty(authKey)) {
            return false;
        }

        final String authKeyString = authKey;
        return authKeyString.equals(AuthCredentialPushPublishUtil.EXPIRED_TOKEN_ERROR_KEY);
    }

    public boolean isTokenInvalid() {
        final StringBuilder authKey = getAuthKey();

        if (UtilMethods.isEmpty(authKey.toString())) {
            return false;
        }

        final String authKeyString = authKey.toString();
        return authKeyString.equals(AuthCredentialPushPublishUtil.INVALID_TOKEN_ERROR_KEY);
    }
}

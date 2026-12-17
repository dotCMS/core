package com.dotcms.publisher.pusher;

import com.dotcms.auth.providers.jwt.JsonWebTokenAuthCredentialProcessor;
import com.dotcms.auth.providers.jwt.beans.JWToken;
import com.dotcms.auth.providers.jwt.factories.JsonWebTokenFactory;
import com.dotcms.auth.providers.jwt.services.JsonWebTokenAuthCredentialProcessorImpl;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.liferay.portal.model.User;
import io.jsonwebtoken.*;
import io.vavr.control.Try;
import org.apache.commons.lang.StringUtils;
import org.glassfish.jersey.server.ContainerRequest;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

/**
 * Singleton class to provide util method to Push Publish authentication, it support two authentication methods:
 * JWToken and Auth key set in the {@link com.dotcms.publisher.endpoint.bean.impl.PushPublishingEndPoint},
 * if the config property 'USE_JWT_TOKEN_IN_PUSH_PUBLISH' is set to true (default value)
 * it is going to use JWT token, but if the config property is set to false or the JWT token fails then auth key is going to use
 * */
public enum AuthCredentialPushPublishUtil {
    INSTANCE;

    private final String BEARER = "Bearer ";

    public static String EXPIRED_TOKEN_ERROR_KEY = "__expired_token__";
    public static String INVALID_TOKEN_ERROR_KEY = "__invalid_token__";

    /**
     * Builds the {@code Authorization} header value a sender uses when it calls the receiving
     * server of a push publishing endpoint: the endpoint key itself when it is a well formed JWT
     * and JWT is enabled, otherwise the digest of the key.
     *
     * @param endpoint the endpoint the request is sent to
     * @return the header value, or empty when the endpoint has no usable key (it is empty, made
     *         only of spaces, or was replaced by the expired or invalid marker) or its key file
     *         could not be read, so callers can handle the missing key themselves
     */
    public Optional<String> getRequestToken(final PublishingEndPoint endpoint)  {
        final boolean useJWTToken = isJWTAvailable();

        try {
            if (useJWTToken) {
                final Optional<String> optionalToken = PushPublisher.retriveEndpointKey(endpoint);
                //here we're validating a token that comes from a different dotCMS instance
                //The token should be signed with the same key on the remote instance as this one for this to make sense
                if (optionalToken.isPresent() && APILocator.getApiTokenAPI().isWellFormedToken(optionalToken.get())) {
                    return Optional.of(JsonWebTokenAuthCredentialProcessor.BEARER + optionalToken.get());
                }
            }

            return PushPublisher.retriveEndpointKeyDigest(endpoint)
                    .map(digest -> JsonWebTokenAuthCredentialProcessor.BEARER + digest);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public static boolean isJWTAvailable() {
        return Config.getBooleanProperty("USE_JWT_TOKEN_IN_PUSH_PUBLISH", true);
    }

    /**
     * Proceess the request to Authenticate a Push publish request
     *
     * @param request
     * @return If the token is invalid {@link PushPublishAuthenticationToken#INVALID_TOKEN} or {@link PushPublishAuthenticationToken#EXPIRE_TOKEN}
     * otherwise return a different {@link PushPublishAuthenticationToken} instance
     */
    public PushPublishAuthenticationToken processAuthHeader(final HttpServletRequest request) {
        final boolean useJWTToken = isJWTAvailable();

        try{
            if (useJWTToken) {
                final PushPublishAuthenticationToken pushPublishAuthenticationToken = getFromJWTToken(request);

                if (pushPublishAuthenticationToken == PushPublishAuthenticationToken.INVALID_TOKEN) {
                    return getFromEndPointAuthKey(request);
                } else {
                    return pushPublishAuthenticationToken;
                }
            } else {
                return getFromEndPointAuthKey(request);
            }
        } catch (DotDataException | IOException e) {
            return PushPublishAuthenticationToken.INVALID_TOKEN;
        }

    }

    private PushPublishAuthenticationToken getFromEndPointAuthKey(HttpServletRequest request) throws DotDataException, IOException {
        final Optional<PublishingEndPoint> publishingEndPointOptional = getPublishingEndPointDotCMSToken(request);
        return publishingEndPointOptional.isPresent() ?
                new PushPublishAuthenticationToken(publishingEndPointOptional.get()) :
                PushPublishAuthenticationToken.INVALID_TOKEN;
    }

    private PushPublishAuthenticationToken getFromJWTToken(HttpServletRequest request) {
        try {
            final Optional<JWToken> jwTokenOptional =
                    JsonWebTokenAuthCredentialProcessorImpl.getInstance().processJWTAuthHeader(request);

            if (jwTokenOptional.isEmpty()){
                return isExpiredJWT(getTokenFromRequest(request), request.getRemoteAddr()) ?
                        PushPublishAuthenticationToken.EXPIRE_TOKEN :
                        PushPublishAuthenticationToken.INVALID_TOKEN;
            }

            final Optional<User> optionalUser = jwTokenOptional.get().getActiveUser();
            if (optionalUser.isEmpty()){
                return PushPublishAuthenticationToken.INVALID_TOKEN;
            }

            return new PushPublishAuthenticationToken(jwTokenOptional.get());
        } catch(IncorrectClaimException e){
            final String claimName = e.getClaimName();

            return Claims.EXPIRATION.equals(claimName) ? PushPublishAuthenticationToken.EXPIRE_TOKEN :
                    PushPublishAuthenticationToken.INVALID_TOKEN;
        }
    }

    /**
     * Tells an expired token apart from one that is malformed, revoked, signed with another key or
     * issued to a user that no longer exists.
     *
     * <p>{@link JsonWebTokenAuthCredentialProcessorImpl#processJWTAuthHeader(HttpServletRequest)}
     * reports all of those the same way, an empty {@link Optional}, because
     * {@link com.dotcms.auth.providers.jwt.factories.ApiTokenAPI#fromJwt(String, String)} turns the
     * parse failure into one. Without this check the receiver answers "invalid token" for a token
     * that merely ran out, and the sender cannot tell the user to request a new one.</p>
     *
     * @param jwt       the bearer token taken from the request, may be empty
     * @param ipAddress the address the request came from, used by the IP restriction check
     * @return {@code true} when the token failed to parse because its expiration date has passed
     */
    private boolean isExpiredJWT(final String jwt, final String ipAddress) {

        if (StringUtils.isEmpty(jwt)) {
            return false;
        }

        final Throwable cause = Try.of(() -> JsonWebTokenFactory.getInstance()
                .getJsonWebTokenService().parseToken(jwt, ipAddress)).failed().getOrNull();

        // jjwt rejects the expiration itself while parsing the claims, so that is the case that
        // actually happens; the IncorrectClaimException below is dotCMS's own check in
        // JsonWebTokenFactory.validateToken, which only runs for a token jjwt let through.
        return cause instanceof ExpiredJwtException
                || (cause instanceof IncorrectClaimException
                    && Claims.EXPIRATION.equals(((IncorrectClaimException) cause).getClaimName()));
    }

    /**
     * Finds the sending endpoint registered for the address a push publishing request comes from,
     * and checks the key the request presents against that endpoint's key.
     *
     * <p>The endpoint is looked up by {@link HttpServletRequest#getRemoteAddr()}, the client address
     * as the container resolves it (the forwarded address when the request comes through a proxy
     * the container trusts), and not by the host name the container may report for it. Endpoints
     * registered by host name or as a subnet in CIDR form are matched against that address.</p>
     *
     * @param request the incoming push publishing request
     * @return the matching {@link PublishingEndPoint}, or empty when no enabled sending endpoint is
     *         registered for the address or the presented key does not match its key
     * @throws DotDataException if the endpoints cannot be loaded
     * @throws IOException      if the endpoint's key cannot be read
     */
    private Optional<PublishingEndPoint> getPublishingEndPointDotCMSToken(final HttpServletRequest request)
            throws DotDataException, IOException {
        final String remoteAddress = request.getRemoteAddr();
        final PublishingEndPoint publishingEndPoint =
                APILocator.getPublisherEndPointAPI().findEnabledSendingEndPointByAddress(remoteAddress);

        Optional<String> key = PushPublisher.retriveEndpointKeyDigest(publishingEndPoint);

        if(key.isEmpty()) {
            return Optional.empty();
        }

        final String token = getTokenFromRequest(request);
        final boolean matches = keyMatches(token, key.get());
        if (!matches) {
            Logger.debug(AuthCredentialPushPublishUtil.class, () -> String.format(
                    "Push publish key does not match the one set for endpoint: %s",
                    publishingEndPoint.getServerName()));
        }
        return matches ? Optional.of(publishingEndPoint) : Optional.empty();
    }

    /**
     * Checks whether the key sent by a remote server in a push publish request is the same as
     * the key configured for its endpoint. Both values are compared as UTF-8 bytes with
     * {@link MessageDigest#isEqual(byte[], byte[])}.
     *
     * @param requestKey  the key read from the request's {@code Authorization} header
     * @param endpointKey the key configured for the endpoint
     * @return {@code true} if both keys are set and identical, {@code false} otherwise
     */
    static boolean keyMatches(final String requestKey, final String endpointKey) {
        if (requestKey == null || endpointKey == null) {
            return false;
        }
        return MessageDigest.isEqual(requestKey.getBytes(StandardCharsets.UTF_8),
                endpointKey.getBytes(StandardCharsets.UTF_8));
    }

    private String getTokenFromRequest(final HttpServletRequest request) {
        final String authorizationHeader = request.getHeader(ContainerRequest.AUTHORIZATION);

        if (StringUtils.isNotEmpty(authorizationHeader) && authorizationHeader.trim()
                .startsWith(BEARER)) {

            return authorizationHeader.substring(BEARER.length());
        }

        return StringUtils.EMPTY;
    }

    public static class PushPublishAuthenticationToken {

        public static final PushPublishAuthenticationToken EXPIRE_TOKEN = new PushPublishAuthenticationToken(true, false);
        public static final PushPublishAuthenticationToken INVALID_TOKEN = new PushPublishAuthenticationToken(false, true);
        private final boolean tokenExpired;
        private final boolean tokenInvalid;

        private JWToken token;
        private PublishingEndPoint publishingEndPoint;

        private PushPublishAuthenticationToken(boolean tokenExprired, boolean tokenInvalid) {
            this(null, null, tokenExprired, tokenInvalid);
        }

        public PushPublishAuthenticationToken(final JWToken token) {
            this(token, null, false, false);
        }

        public PushPublishAuthenticationToken(final PublishingEndPoint publishingEndPoint) {
            this(null, publishingEndPoint, false, false);
        }

        private PushPublishAuthenticationToken(final JWToken token, final PublishingEndPoint publishingEndPoint,
                boolean tokenExpired, boolean tokenInvalid) {
            this.token = token;
            this.publishingEndPoint = publishingEndPoint;
            this.tokenExpired = tokenExpired;
            this.tokenInvalid = tokenInvalid;
        }

        public JWToken getToken() {
            return token;
        }

        public PublishingEndPoint getPublishingEndPoint() {
            return publishingEndPoint;
        }

        public boolean isJWTTokenWay(){
            return this.token != null;
        }

        public boolean isTokenExpired() {
            return tokenExpired;
        }

        public boolean isTokenInvalid() {
            return tokenInvalid;
        }

        public String getKey(){
            return isJWTTokenWay() ? getToken().getId() : getPublishingEndPoint().getId();
        }

    }

}

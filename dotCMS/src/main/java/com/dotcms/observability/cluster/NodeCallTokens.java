package com.dotcms.observability.cluster;

import com.dotcms.auth.providers.jwt.factories.JsonWebTokenFactory;
import com.dotcms.auth.providers.jwt.factories.SigningKeyFactory;
import com.dotcms.util.ReflectionUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.vavr.Lazy;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Issues and checks the token one node sends another for an every-node query. A token names the requesting user, the
 * one server it is for and the one query it allows; it lives 30 seconds and is accepted once, by a node whose clock
 * is at most 15 seconds behind the issuer's. It is signed with a key
 * derived for this purpose alone from the installation's signing secret, the one API tokens are signed with, so only
 * nodes of this installation can issue it, and it can never pass as an API token or the reverse. It travels only in
 * the {@link #HEADER} header and only the internal node query endpoint reads it.
 */
public class NodeCallTokens {

    /** The request header that carries the token. */
    public static final String HEADER = "X-DotCMS-Node-Call";

    /** How long a token is accepted after it is issued. */
    static final Duration LIFETIME = Duration.ofSeconds(30);

    /**
     * How far behind the issuing node's clock the receiving node's may be. Synchronized clocks differ by well under
     * a second; this leaves room for a node that has drifted, and is half the life of a token.
     */
    static final Duration CLOCK_SKEW = Duration.ofSeconds(15);

    /** How long to wait after the signing secret could not be read before reading it again. */
    private static final Duration KEY_RETRY = Duration.ofMinutes(1);

    private static final String PREFIX = "dnc1";
    private static final String HMAC = "HmacSHA256";
    /** Fixed label for deriving the node-call key; no other use of the signing secret uses it. */
    private static final byte[] PURPOSE = "dotcms.observability.node-call.v1".getBytes(StandardCharsets.UTF_8);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private static final Lazy<NodeCallTokens> INSTANCE = Lazy.of(
            () -> new NodeCallTokens(NodeCallTokens::installationSecret, Clock.systemUTC()));

    private final Supplier<byte[]> secret;
    private final Clock clock;
    /** The derived key; {@code null} until the secret has been read. */
    private volatile byte[] derivedKey;
    /** When the secret may next be read, in epoch milliseconds. */
    private long nextKeyAttempt;
    /** The ids of accepted tokens, each with its expiry in epoch milliseconds, so none is accepted twice. */
    private final Map<String, Long> used = new ConcurrentHashMap<>();

    /**
     * @param secret reads the installation's signing secret; {@code null}, empty or an exception when it cannot
     * @param clock  the clock issue and expiry times are read from
     */
    public NodeCallTokens(final Supplier<byte[]> secret, final Clock clock) {
        this.secret = secret;
        this.clock = clock;
    }

    /**
     * Returns the tokens of this node, keyed from the installation's signing secret.
     *
     * @return the shared instance
     */
    public static NodeCallTokens getInstance() {
        return INSTANCE.get();
    }

    /**
     * Issues a token for one call.
     *
     * @param userId   the requesting user's id
     * @param audience the server id of the node to call
     * @param query    the query name the call asks for
     * @return the token
     * @throws IllegalStateException when the installation's signing secret cannot be read
     */
    public String issue(final String userId, final String audience, final String query) {
        final byte[] signingKey = key().orElseThrow(
                () -> new IllegalStateException("The installation signing secret could not be read"));
        final long now = clock.millis();
        final Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", userId);
        claims.put("aud", audience);
        claims.put("qry", query);
        claims.put("iat", now);
        claims.put("exp", now + LIFETIME.toMillis());
        claims.put("jti", UUID.randomUUID().toString());
        try {
            final String signed = PREFIX + "." + ENCODER.encodeToString(MAPPER.writeValueAsBytes(claims));
            return signed + "." + ENCODER.encodeToString(hmac(signingKey, signed.getBytes(StandardCharsets.UTF_8)));
        } catch (final Exception e) {
            throw new IllegalStateException("Could not issue a node-call token", e);
        }
    }

    /**
     * Checks a token presented to this node: its signature, that it has not expired and does not expire further in
     * the future than its life plus the clock allowance, that it names
     * this server and the query asked for, and that it was not accepted before. An accepted
     * token is remembered until it expires.
     *
     * @param token       the presented token, possibly {@code null}
     * @param ownServerId this node's server id
     * @param query       the query the call asks for
     * @return the requesting user's id when every check passes; empty otherwise
     */
    public Optional<String> verify(final String token, final String ownServerId, final String query) {
        final Optional<JsonNode> claims = signedClaims(token);
        if (claims.isEmpty()) {
            Logger.debug(NodeCallTokens.class, "Node call refused: missing or badly signed token");
            return Optional.empty();
        }
        final JsonNode c = claims.get();
        final long now = clock.millis();
        final long expiry = c.path("exp").asLong(0);
        final String id = c.path("jti").asText("");
        final String userId = c.path("sub").asText("");
        if (expiry <= now || expiry > now + LIFETIME.plus(CLOCK_SKEW).toMillis() || id.isEmpty()
                || userId.isEmpty()
                || !ownServerId.equals(c.path("aud").asText()) || !query.equals(c.path("qry").asText())) {
            Logger.debug(NodeCallTokens.class, "Node call refused: token expired or meant for another call");
            return Optional.empty();
        }
        used.values().removeIf(usedExpiry -> usedExpiry <= now);
        if (used.putIfAbsent(id, expiry) != null) {
            Logger.debug(NodeCallTokens.class, "Node call refused: token already used");
            return Optional.empty();
        }
        return Optional.of(userId);
    }

    /**
     * Reads the claims of a token whose signature matches.
     *
     * @param token the token
     * @return the claims, or empty when the token is malformed, unsigned by this installation, or there is no key
     */
    private Optional<JsonNode> signedClaims(final String token) {
        final Optional<byte[]> signingKey = key();
        if (token == null || signingKey.isEmpty()) {
            return Optional.empty();
        }
        final String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || !PREFIX.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            final byte[] expected = hmac(signingKey.get(),
                    (parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(expected, Base64.getUrlDecoder().decode(parts[2]))) {
                return Optional.empty();
            }
            return Optional.of(MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1])));
        } catch (final Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Returns the node-call key, reading the installation secret until a read succeeds, at most once a minute.
     *
     * @return the key, or empty while the secret cannot be read
     */
    private Optional<byte[]> key() {
        final byte[] known = derivedKey;
        return known != null ? Optional.of(known) : readKey();
    }

    private synchronized Optional<byte[]> readKey() {
        if (derivedKey == null && clock.millis() >= nextKeyAttempt) {
            final boolean firstAttempt = nextKeyAttempt == 0;
            nextKeyAttempt = clock.millis() + KEY_RETRY.toMillis();
            try {
                derivedKey = derive(secret.get());
            } catch (final Exception e) {
                // Warned when it starts, not on every retry.
                if (firstAttempt) {
                    Logger.warn(NodeCallTokens.class, "No signing secret is available, so every-node queries are"
                            + " refused; it is read again every minute: " + e.getMessage());
                }
            }
        }
        return Optional.ofNullable(derivedKey);
    }

    /**
     * Derives the node-call key from the installation secret: HMAC-SHA256 of a fixed purpose label, keyed with the
     * secret.
     *
     * @param secret the secret, possibly {@code null}
     * @return the derived key
     * @throws GeneralSecurityException when the key cannot be derived
     * @throws IllegalStateException    when there is no secret
     */
    private static byte[] derive(final byte[] secret) throws GeneralSecurityException {
        if (secret == null || secret.length == 0) {
            throw new IllegalStateException("the installation signing secret is empty");
        }
        return hmac(secret, PURPOSE);
    }

    private static byte[] hmac(final byte[] key, final byte[] data) throws GeneralSecurityException {
        final Mac mac = Mac.getInstance(HMAC);
        mac.init(new SecretKeySpec(key, HMAC));
        return mac.doFinal(data);
    }

    /**
     * Reads the installation's signing secret through the signing key factory API tokens use
     * ({@code json.web.token.signing.key.factory}). Nodes of one installation share it: by default it is read from
     * the shared assets folder or from configuration.
     *
     * @return the secret's bytes, or {@code null} when there is none
     */
    private static byte[] installationSecret() {
        final String factoryClass = Config.getStringProperty(
                JsonWebTokenFactory.JSON_WEB_TOKEN_SIGNING_KEY_FACTORY,
                JsonWebTokenFactory.DEFAULT_JSON_WEB_TOKEN_SIGNING_KEY_FACTORY_CLASS);
        final SigningKeyFactory factory = (SigningKeyFactory) ReflectionUtils.newInstance(factoryClass);
        final Key signingKey = factory == null ? null : factory.getKey();
        return signingKey == null ? null : signingKey.getEncoded();
    }
}

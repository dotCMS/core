package com.dotcms.observability.cluster;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.Test;

/**
 * Tests {@link NodeCallTokens}, the short-lived token one node sends another for an every-node query: it lives 30
 * seconds, names one target server and one query, carries the requesting user's id, can be used once, and only a
 * holder of this installation's secret can issue it.
 */
public class NodeCallTokensTest {

    /** Random per run, so no key-like literal sits in the source. */
    private static final byte[] SIGNING_BYTES = randomBytes();
    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

    private static byte[] randomBytes() {
        final byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    /** A value shaped like a JWT (three base64url parts, header and claims as JSON), built at run time. */
    private static String jwtShapedValue() {
        final Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        final String header = "{\"alg\":\"HS256\"}";
        final String claims = "{\"sub\":\"x\"}";
        return String.join(".", encoder.encodeToString(header.getBytes(StandardCharsets.UTF_8)),
                encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8)), encoder.encodeToString(randomBytes()));
    }

    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    private final NodeCallTokens tokens = new NodeCallTokens(() -> SIGNING_BYTES, clock);

    /**
     * Given: a token issued for server B and the logs query.
     * When:  server B verifies it for the logs query.
     * Then:  it is accepted and gives the requesting user's id.
     */
    @Test
    public void verify_acceptsATokenForThisServerAndQuery() {
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");

        assertEquals(Optional.of("dotcms.org.1"), tokens.verify(token, "server-b", "logs"));
    }

    /**
     * Given: a token issued for server B.
     * When:  server C verifies it.
     * Then:  it is refused.
     */
    @Test
    public void verify_refusesAnotherAudience() {
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");

        assertEquals(Optional.empty(), tokens.verify(token, "server-c", "logs"));
    }

    /**
     * Given: a token issued for the logs query.
     * When:  it is presented for the metrics query.
     * Then:  it is refused.
     */
    @Test
    public void verify_refusesAnotherQuery() {
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");

        assertEquals(Optional.empty(), tokens.verify(token, "server-b", "metrics"));
    }

    /**
     * Given: a token issued 31 seconds ago.
     * When:  it is verified.
     * Then:  it is refused, while one 29 seconds old is accepted.
     */
    @Test
    public void verify_refusesAnExpiredToken() {
        final String old = tokens.issue("dotcms.org.1", "server-b", "logs");
        final String recent;
        now.set(NOW.plusSeconds(2));
        recent = tokens.issue("dotcms.org.1", "server-b", "logs");

        now.set(NOW.plus(Duration.ofSeconds(31)));

        assertEquals(Optional.empty(), tokens.verify(old, "server-b", "logs"));
        assertEquals(Optional.of("dotcms.org.1"), tokens.verify(recent, "server-b", "logs"));
    }

    /**
     * Given: a token that was accepted once.
     * When:  it is presented again within its life.
     * Then:  it is refused.
     */
    @Test
    public void verify_refusesAReplayedToken() {
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");

        assertTrue(tokens.verify(token, "server-b", "logs").isPresent());
        assertEquals(Optional.empty(), tokens.verify(token, "server-b", "logs"));
    }

    /**
     * Given: a token issued with another installation's secret.
     * When:  it is verified here.
     * Then:  it is refused.
     */
    @Test
    public void verify_refusesATokenFromAnotherInstallation() {
        final NodeCallTokens other = new NodeCallTokens(
                NodeCallTokensTest::randomBytes, clock);
        final String token = other.issue("dotcms.org.1", "server-b", "logs");

        assertEquals(Optional.empty(), tokens.verify(token, "server-b", "logs"));
    }

    /**
     * Given: a valid token whose claims were edited to name another user.
     * When:  it is verified.
     * Then:  the signature no longer matches and it is refused.
     */
    @Test
    public void verify_refusesEditedClaims() {
        final String token = tokens.issue("dotcms.org.2", "server-b", "logs");
        final String[] parts = token.split("\\.");
        final String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        final String edited = parts[0] + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(claims.replace("dotcms.org.2", "dotcms.org.1").getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        assertNotEquals(token, edited);
        assertEquals(Optional.empty(), tokens.verify(edited, "server-b", "logs"));
    }

    /**
     * Given: a token whose issue time is ahead of this node's clock by more than its life, as from a node whose
     *        clock is far off.
     * When:  it is verified.
     * Then:  it is refused rather than accepted for longer than 30 seconds.
     */
    @Test
    public void verify_refusesATokenFromTheFuture() {
        now.set(NOW.plus(Duration.ofMinutes(5)));
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");
        now.set(NOW);

        assertEquals(Optional.empty(), tokens.verify(token, "server-b", "logs"));
    }

    /**
     * Given: values that are not node-call tokens: nothing, garbage, and a value shaped like an API token.
     * When:  they are verified.
     * Then:  each is refused without an error.
     */
    @Test
    public void verify_refusesValuesThatAreNotTokens() {
        assertFalse(tokens.verify(null, "server-b", "logs").isPresent());
        assertFalse(tokens.verify("", "server-b", "logs").isPresent());
        assertFalse(tokens.verify("not-a-token", "server-b", "logs").isPresent());
        assertFalse(tokens.verify(jwtShapedValue(), "server-b", "logs").isPresent());
        assertFalse(tokens.verify("dnc1.%%%.%%%", "server-b", "logs").isPresent());
    }

    /**
     * Given: no installation secret can be read.
     * When:  a token is issued or verified.
     * Then:  issuing fails and verifying refuses, so nothing is ever signed with an empty key.
     */
    @Test
    public void withoutASecret_nothingIsIssuedOrAccepted() {
        final NodeCallTokens keyless = new NodeCallTokens(() -> null, clock);
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");

        org.junit.Assert.assertThrows(IllegalStateException.class,
                () -> keyless.issue("dotcms.org.1", "server-b", "logs"));
        assertEquals(Optional.empty(), keyless.verify(token, "server-b", "logs"));
    }

    /**
     * Given: a token from a node whose clock is a few seconds ahead of the receiver's.
     * When:  the receiver verifies it.
     * Then:  it is accepted, once, within the 15-second allowance for clock differences, and refused beyond it.
     */
    @Test
    public void verify_allowsForAReceiverWhoseClockIsSlightlyBehind() {
        final String token = tokens.issue("dotcms.org.1", "server-b", "logs");
        final String farAhead = tokens.issue("dotcms.org.1", "server-b", "logs");

        now.set(NOW.minusSeconds(5));
        assertEquals(Optional.of("dotcms.org.1"), tokens.verify(token, "server-b", "logs"));
        assertEquals(Optional.empty(), tokens.verify(token, "server-b", "logs"));

        now.set(NOW.minusSeconds(16));
        assertEquals(Optional.empty(), tokens.verify(farAhead, "server-b", "logs"));
    }

    /**
     * Given: a signing secret that cannot be read at first.
     * When:  tokens are asked for before and after a minute has passed.
     * Then:  the failed read is retried no sooner than a minute later, and a successful read is kept.
     */
    @Test
    public void issue_readsTheSecretAgainAMinuteAfterAFailedRead() {
        final AtomicInteger reads = new AtomicInteger();
        final NodeCallTokens late = new NodeCallTokens(
                () -> reads.incrementAndGet() == 1 ? null : SIGNING_BYTES, clock);

        assertThrows(IllegalStateException.class, () -> late.issue("u", "server-b", "logs"));
        now.set(NOW.plusSeconds(59));
        assertThrows(IllegalStateException.class, () -> late.issue("u", "server-b", "logs"));
        assertEquals(1, reads.get());

        now.set(NOW.plusSeconds(61));
        late.issue("u", "server-b", "logs");
        now.set(NOW.plusSeconds(600));
        late.issue("u", "server-b", "logs");
        assertEquals(2, reads.get());
    }

    /**
     * Given: a signing secret that cannot be read for several minutes.
     * When:  tokens are asked for throughout.
     * Then:  one warning is written, not one for every read.
     */
    @Test
    public void issue_warnsOnceWhileTheSecretCannotBeRead() {
        final NodeCallTokens never = new NodeCallTokens(() -> null, clock);
        final List<String> warnings = new CopyOnWriteArrayList<>();
        final org.apache.logging.log4j.core.Logger logger =
                (org.apache.logging.log4j.core.Logger) LogManager.getLogger(NodeCallTokens.class);
        final AbstractAppender appender = new AbstractAppender("warnings", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                if (event.getLevel() == Level.WARN) {
                    warnings.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        appender.start();
        final Level before = logger.getLevel();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
        try {
            for (int minute = 0; minute < 3; minute++) {
                now.set(NOW.plusSeconds(61L * minute));
                assertThrows(IllegalStateException.class, () -> never.issue("u", "server-b", "logs"));
            }
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(before);
        }

        assertEquals(warnings.toString(), 1, warnings.size());
    }
}

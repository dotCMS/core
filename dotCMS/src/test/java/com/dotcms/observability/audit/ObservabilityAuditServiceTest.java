package com.dotcms.observability.audit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.time.Instant;
import java.util.Optional;
import org.junit.Test;

/**
 * Reads the audit stream's counts for the portlet's Audit stream section through the {@link AuditStreamCountsSource}
 * seam (FR-037): with no source the stream is not in this version, a source that reports the stream on gives its
 * counts, a source that reports it off gives SWITCHED_OFF with the counts it has, and a source that fails gives
 * NOT_REPORTED without inventing zeros.
 */
public class ObservabilityAuditServiceTest {

    private static final Instant SINCE = Instant.parse("2026-12-09T08:00:00Z");

    /**
     * Given Scenario: nothing implements {@link AuditStreamCountsSource}, as before the audit stream ships.
     * Expected Result: NOT_IN_THIS_VERSION, with every count and the start time null rather than zero.
     */
    @Test
    public void testStatus_WhenNoCountsSource_ShouldBeNotInThisVersionWithNullCounts() {
        final AuditStreamStatus status = new ObservabilityAuditService(Optional::empty).status();

        assertEquals(AuditAvailability.NOT_IN_THIS_VERSION, status.availability());
        assertNull(status.written());
        assertNull(status.dropped());
        assertNull(status.failed());
        assertNull(status.since());
    }

    /**
     * Given Scenario: a counts source that reports the stream switched on, with 18342 written, 0 dropped and 3 failed
     * since 08:00.
     * Expected Result: AVAILABLE with those counts and that start time, unchanged.
     */
    @Test
    public void testStatus_WhenSourceReportsStreamOn_ShouldBeAvailableWithItsCounts() {
        final AuditStreamStatus status = new ObservabilityAuditService(
                () -> Optional.of(() -> new AuditStreamCounts(true, 18342, 0, 3, SINCE))).status();

        assertEquals(AuditAvailability.AVAILABLE, status.availability());
        assertEquals(Long.valueOf(18342), status.written());
        assertEquals(Long.valueOf(0), status.dropped());
        assertEquals(Long.valueOf(3), status.failed());
        assertEquals(SINCE, status.since());
    }

    /**
     * Given Scenario: a counts source that reports the stream switched off, with the zeros an off stream holds.
     * Expected Result: SWITCHED_OFF, so the section does not show zero events as if nothing were wrong; the counts
     * the source reported are passed on as they are.
     */
    @Test
    public void testStatus_WhenSourceReportsStreamOff_ShouldBeSwitchedOff() {
        final AuditStreamStatus status = new ObservabilityAuditService(
                () -> Optional.of(() -> new AuditStreamCounts(false, 0, 0, 0, SINCE))).status();

        assertEquals(AuditAvailability.SWITCHED_OFF, status.availability());
        assertEquals(Long.valueOf(0), status.written());
        assertEquals(Long.valueOf(0), status.dropped());
        assertEquals(Long.valueOf(0), status.failed());
        assertEquals(SINCE, status.since());
    }

    /**
     * Given Scenario: a counts source that throws when asked.
     * Expected Result: NOT_REPORTED with null counts; the failure does not reach the caller.
     */
    @Test
    public void testStatus_WhenSourceThrows_ShouldBeNotReportedWithNullCounts() {
        final AuditStreamCountsSource failing = () -> {
            throw new IllegalStateException("counts unavailable");
        };

        final AuditStreamStatus status = new ObservabilityAuditService(() -> Optional.of(failing)).status();

        assertEquals(AuditAvailability.NOT_REPORTED, status.availability());
        assertNull(status.written());
        assertNull(status.dropped());
        assertNull(status.failed());
        assertNull(status.since());
    }

    /**
     * Given Scenario: a counts source that answers with no counts at all.
     * Expected Result: NOT_REPORTED with null counts, the same as a failure.
     */
    @Test
    public void testStatus_WhenSourceReturnsNull_ShouldBeNotReported() {
        final AuditStreamStatus status = new ObservabilityAuditService(() -> Optional.of(() -> null)).status();

        assertEquals(AuditAvailability.NOT_REPORTED, status.availability());
        assertNull(status.written());
    }

    /**
     * Given Scenario: looking the counts source up fails, for example because two beans implement it.
     * Expected Result: NOT_REPORTED; the section still answers.
     */
    @Test
    public void testStatus_WhenSourceLookupThrows_ShouldBeNotReported() {
        final AuditStreamStatus status = new ObservabilityAuditService(() -> {
            throw new IllegalStateException("ambiguous");
        }).status();

        assertEquals(AuditAvailability.NOT_REPORTED, status.availability());
        assertNull(status.written());
    }

    /**
     * Given Scenario: a counts source whose class cannot be loaded, so calling it throws a {@link LinkageError}.
     * Expected Result: NOT_REPORTED with null counts; the endpoint does not answer 500.
     */
    @Test
    public void testStatus_WhenSourceThrowsLinkageError_ShouldBeNotReported() {
        final AuditStreamCountsSource broken = () -> {
            throw new NoClassDefFoundError("com/example/MissingCounter");
        };

        final AuditStreamStatus status = new ObservabilityAuditService(() -> Optional.of(broken)).status();

        assertEquals(AuditAvailability.NOT_REPORTED, status.availability());
        assertNull(status.written());
    }

    /**
     * Given Scenario: creating the counts source bean fails in its static initializer.
     * Expected Result: NOT_REPORTED; the section still answers.
     */
    @Test
    public void testStatus_WhenSourceLookupThrowsLinkageError_ShouldBeNotReported() {
        final AuditStreamStatus status = new ObservabilityAuditService(() -> {
            throw new ExceptionInInitializerError("counter initialization failed");
        }).status();

        assertEquals(AuditAvailability.NOT_REPORTED, status.availability());
        assertNull(status.written());
    }

    /**
     * Given Scenario: a counts source that throws an exception built without a stack trace.
     * Expected Result: NOT_REPORTED; logging the failure does not itself fail.
     */
    @Test
    public void testStatus_WhenSourceThrowsWithoutStackTrace_ShouldBeNotReported() {
        final AuditStreamCountsSource failing = () -> {
            // writableStackTrace=false leaves getStackTrace() empty
            throw new RuntimeException("counts unavailable", null, false, false) {
            };
        };

        final AuditStreamStatus status = new ObservabilityAuditService(() -> Optional.of(failing)).status();

        assertEquals(AuditAvailability.NOT_REPORTED, status.availability());
        assertNull(status.written());
    }
}

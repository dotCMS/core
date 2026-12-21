package com.dotcms.observability.audit;

import com.dotmarketing.util.Logger;
import java.util.Optional;
import java.util.function.Supplier;
import javax.enterprise.inject.Instance;
import javax.enterprise.inject.spi.CDI;

/**
 * Reads the audit stream's counts for the Observability portlet through the {@link AuditStreamCountsSource} seam
 * (FR-037). Never throws: a missing source means the stream is not in this version, and a failing one, including one
 * whose classes cannot be loaded, means its counts were not reported.
 */
public class ObservabilityAuditService {

    /** A failing counts source is reported at most once in this period, not on every 30-second read. */
    private static final int WARN_EVERY_MILLIS = 15 * 60 * 1000;

    private final Supplier<Optional<AuditStreamCountsSource>> source;

    /** Creates the service over the CDI bean that implements {@link AuditStreamCountsSource}, if there is one. */
    public ObservabilityAuditService() {
        this(ObservabilityAuditService::lookUpSource);
    }

    /**
     * Creates the service over the given way of finding the counts source.
     *
     * @param source finds the counts source; empty when nothing implements it
     */
    public ObservabilityAuditService(final Supplier<Optional<AuditStreamCountsSource>> source) {
        this.source = source;
    }

    /**
     * Returns the audit stream's status: its counts and whether the stream is switched on, or why there are no
     * counts. A failure to find or call the source is logged at WARN at most once every 15 minutes, with the
     * exception at DEBUG.
     *
     * @return the status
     */
    public AuditStreamStatus status() {
        final Optional<AuditStreamCountsSource> found;
        final AuditStreamCounts counts;
        try {
            found = source.get();
            if (found.isEmpty()) {
                return AuditStreamStatus.withoutCounts(AuditAvailability.NOT_IN_THIS_VERSION);
            }
            counts = found.get().counts();
        } catch (final RuntimeException | LinkageError e) {
            // Not warnEveryAndDebug: it reads the first stack frame and fails on an exception that has none.
            final String message = "The audit stream's counts could not be read from "
                    + AuditStreamCountsSource.class.getName() + ", so the Audit stream section shows them as not "
                    + "reported: " + e;
            Logger.warnEvery(ObservabilityAuditService.class, "observability.audit.read-failed", message,
                    WARN_EVERY_MILLIS);
            Logger.debug(ObservabilityAuditService.class, message, e);
            return AuditStreamStatus.withoutCounts(AuditAvailability.NOT_REPORTED);
        }
        if (null == counts) {
            Logger.warnEvery(ObservabilityAuditService.class, "observability.audit.no-counts",
                    "The audit stream's counts source answered with no counts, so the Audit stream section shows "
                            + "them as not reported", WARN_EVERY_MILLIS);
            return AuditStreamStatus.withoutCounts(AuditAvailability.NOT_REPORTED);
        }
        return new AuditStreamStatus(
                counts.enabled() ? AuditAvailability.AVAILABLE : AuditAvailability.SWITCHED_OFF,
                counts.written(), counts.dropped(), counts.failed(), counts.since());
    }

    /**
     * Finds the CDI bean that implements {@link AuditStreamCountsSource}. Unlike {@code CDIUtils.getBean}, an absent
     * bean is the normal case before the audit stream ships and logs nothing; two beans are ambiguous and throw.
     *
     * @return the bean, or empty when nothing implements the interface
     */
    private static Optional<AuditStreamCountsSource> lookUpSource() {
        final Instance<AuditStreamCountsSource> instance = CDI.current().select(AuditStreamCountsSource.class);
        return instance.isUnsatisfied() ? Optional.empty() : Optional.of(instance.get());
    }
}

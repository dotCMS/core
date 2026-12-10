package com.dotcms.observability.logviewer;

import com.dotmarketing.util.Config;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * The bounded, in-memory store of the most recent {@link LogEntry log entries} for the Log viewer. It holds at most
 * {@link #maxEntries()} entries within {@link #maxBytes()} of estimated memory, dropping the oldest first.
 *
 * <p>Adding never blocks: a writer takes a sequence number from an atomic counter and puts its entry into a ring slot
 * with compare-and-set, so a slower writer can never replace a newer entry. Eviction for the byte cap runs only when
 * the writer gets the eviction lock with {@code tryLock}; a writer that does not get it carries on, and the next one
 * that does brings the estimate back within the cap.</p>
 *
 * <p>Readers see entries only up to {@link #publishedUpTo()}, the newest sequence number below which every entry has
 * either landed or gone. A writer that has taken a number but not yet stored its entry holds readers back for the few
 * instructions it takes to store it, so a reader following with a cursor never passes an entry that lands late. A
 * number that stays unfilled for a second, as when an Error strikes between taking it and storing the entry, is
 * passed, so one failed writer cannot stop the viewer. The rule lives entirely on the reader side.</p>
 */
public class LogEntryBuffer {

    /** Setting for the entry cap. */
    static final String MAX_ENTRIES_PROPERTY = "OBSERVABILITY_LOG_BUFFER_MAX_ENTRIES";
    /** Setting for the byte cap, in MiB. */
    static final String MAX_MB_PROPERTY = "OBSERVABILITY_LOG_BUFFER_MAX_MB";

    private static final int DEFAULT_MAX_ENTRIES = 25_000;
    private static final int MIN_MAX_ENTRIES = 20_000;
    private static final int DEFAULT_MAX_MB = 48;
    /** How long readers wait for an unfilled sequence number before passing it. */
    private static final long ABANDON_AFTER_NANOS = 1_000_000_000L;

    private final int maxEntries;
    private final long maxBytes;
    private final AtomicReferenceArray<LogEntry> slots;
    /** The last sequence number handed out; the first entry gets 1. */
    private final AtomicLong lastSeq = new AtomicLong();
    /** The highest sequence number known to be published; see {@link #publishedUpTo()}. */
    private final AtomicLong published = new AtomicLong();
    /** The unfilled sequence number readers are waiting for, or 0. */
    private final AtomicLong blockedSeq = new AtomicLong();
    /** When readers first found {@link #blockedSeq} unfilled, from {@link #nanoClock}. */
    private final AtomicLong blockedSinceNanos = new AtomicLong();
    private final LongSupplier nanoClock;
    private final long abandonAfterNanos;
    /** Entries with a lower sequence number than this have been evicted for the byte cap. */
    private final AtomicLong evictedBelow = new AtomicLong(1);
    private final AtomicLong estimatedBytes = new AtomicLong();
    private final AtomicInteger held = new AtomicInteger();
    private final ReentrantLock evictionLock = new ReentrantLock();
    private final AtomicLong notHeldCount = new AtomicLong();
    private final AtomicLong notHeldFirst = new AtomicLong();
    private final AtomicLong notHeldLast = new AtomicLong();

    /**
     * How many entries could not be held, and when the first and last of them were written.
     *
     * @param count the number of entries not held; 0 when every entry was held
     * @param firstTimeMillis when the first entry not held was written; 0 when none
     * @param lastTimeMillis when the last entry not held was written; 0 when none
     */
    public record NotHeld(long count, long firstTimeMillis, long lastTimeMillis) {
    }

    /**
     * Makes a buffer with the given caps, taken as they are.
     *
     * @param maxEntries the most entries held; at least 1
     * @param maxBytes the most estimated memory held, in bytes; at least 1
     */
    public LogEntryBuffer(final int maxEntries, final long maxBytes) {
        this(maxEntries, maxBytes, System::nanoTime, ABANDON_AFTER_NANOS);
    }

    /**
     * Makes a buffer with the given caps and the clock readers use to pass a sequence number that is never filled.
     *
     * @param maxEntries the most entries held; at least 1
     * @param maxBytes the most estimated memory held, in bytes; at least 1
     * @param nanoClock a monotonic clock in nanoseconds
     * @param abandonAfterNanos how long readers wait for an unfilled sequence number before passing it
     */
    LogEntryBuffer(final int maxEntries, final long maxBytes, final LongSupplier nanoClock,
            final long abandonAfterNanos) {
        this.nanoClock = nanoClock;
        this.abandonAfterNanos = abandonAfterNanos;
        if (maxEntries < 1 || maxBytes < 1) {
            throw new IllegalArgumentException("Both caps of the log buffer must be at least 1");
        }
        this.maxEntries = maxEntries;
        this.maxBytes = maxBytes;
        this.slots = new AtomicReferenceArray<>(maxEntries);
    }

    /**
     * Makes a buffer from {@code OBSERVABILITY_LOG_BUFFER_MAX_ENTRIES} (default 25,000; a value below 20,000 is raised
     * to 20,000) and {@code OBSERVABILITY_LOG_BUFFER_MAX_MB} (default 48; a value below 1 uses the default).
     *
     * @return the configured buffer
     */
    public static LogEntryBuffer fromConfig() {
        final int entries = Math.max(MIN_MAX_ENTRIES, Config.getIntProperty(MAX_ENTRIES_PROPERTY, DEFAULT_MAX_ENTRIES));
        final int mb = Config.getIntProperty(MAX_MB_PROPERTY, DEFAULT_MAX_MB);
        return new LogEntryBuffer(entries, (mb < 1 ? DEFAULT_MAX_MB : mb) * 1024L * 1024L);
    }

    /**
     * Returns the entry cap.
     *
     * @return the most entries held
     */
    public int maxEntries() {
        return maxEntries;
    }

    /**
     * Returns the byte cap.
     *
     * @return the most estimated memory held, in bytes
     */
    public long maxBytes() {
        return maxBytes;
    }

    /**
     * Holds an entry, giving it the next sequence number, and evicts the oldest entries if the byte cap is exceeded
     * and no other thread is evicting. Never waits.
     *
     * @param entry the entry to hold, as made by {@link LogEntry#of}
     * @return the held entry with its sequence number
     */
    public LogEntry add(final LogEntry entry) {
        return place(reserve(), entry);
    }

    /**
     * Takes the next sequence number. The entry for it must then be stored with {@link #place}; until it is, readers
     * stop before it. Split from {@link #add} so a test can hold a number while other writers carry on.
     *
     * @return the sequence number taken
     */
    long reserve() {
        return lastSeq.incrementAndGet();
    }

    /**
     * Stores an entry under a sequence number taken with {@link #reserve()}, and evicts the oldest entries if the
     * byte cap is exceeded and no other thread is evicting. Never waits.
     *
     * @param seq the sequence number taken
     * @param entry the entry, as made by {@link LogEntry#of}
     * @return the held entry with its sequence number
     */
    LogEntry place(final long seq, final LogEntry entry) {
        final LogEntry numbered = entry.withSeq(seq);
        final int index = indexOf(seq);
        while (true) {
            final LogEntry current = slots.get(index);
            if (current != null && current.seq() > seq) {
                // A newer entry already took this slot: this one fell out of the entry cap before it landed.
                return numbered;
            }
            if (slots.compareAndSet(index, current, numbered)) {
                if (current != null) {
                    released(current);
                }
                estimatedBytes.addAndGet(numbered.estimatedBytes());
                held.incrementAndGet();
                break;
            }
        }
        if (seq < evictedBelow.get()) {
            // Eviction passed this sequence number while the entry was being written: drop it as evicted.
            remove(index, numbered);
        }
        if (estimatedBytes.get() > maxBytes && evictionLock.tryLock()) {
            try {
                evictForBytes();
            } finally {
                evictionLock.unlock();
            }
        }
        return numbered;
    }

    /**
     * Returns the held entries, oldest first, in strictly increasing sequence order.
     *
     * @return a new list of the held entries
     */
    public List<LogEntry> snapshot() {
        return snapshot(publishedUpTo());
    }

    /**
     * Returns the held entries up to a sequence number, oldest first, in strictly increasing sequence order.
     *
     * @param last the newest sequence number to return, normally {@link #publishedUpTo()}
     * @return a new list of the held entries
     */
    public List<LogEntry> snapshot(final long last) {
        final long first = firstCandidate(last);
        final List<LogEntry> entries = new ArrayList<>((int) Math.max(0, last - first + 1));
        for (long seq = first; seq <= last; seq++) {
            final LogEntry entry = slots.get(indexOf(seq));
            if (entry != null && entry.seq() == seq) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /**
     * Returns the newest sequence number below which every entry has landed in its slot or left the buffer, so a
     * reader that returns entries up to it, and continues after it, never passes an entry still being stored. A number
     * that has stayed unfilled for the grace period counts as gone.
     *
     * @return the published sequence number; 0 when nothing has been published
     */
    public long publishedUpTo() {
        final long last = lastSeq.get();
        long seq = Math.max(published.get(), firstCandidate(last) - 1);
        while (seq < last && (settled(seq + 1) || abandoned(seq + 1))) {
            seq++;
        }
        return published.accumulateAndGet(seq, Math::max);
    }

    /**
     * Tells whether a sequence number needs no more waiting for: its entry is in its slot, a newer entry has taken
     * the slot, or eviction has passed it.
     *
     * @param seq the sequence number
     * @return {@code true} when a reader may pass it
     */
    private boolean settled(final long seq) {
        if (seq < evictedBelow.get()) {
            return true;
        }
        final LogEntry entry = slots.get(indexOf(seq));
        return entry != null && entry.seq() >= seq;
    }

    /**
     * Tells whether readers have waited the grace period for an unfilled sequence number. The first reader to find a
     * number unfilled starts the wait; readers that race on it at worst restart the wait.
     *
     * @param seq the unfilled sequence number
     * @return {@code true} when readers may pass it
     */
    private boolean abandoned(final long seq) {
        final long now = nanoClock.getAsLong();
        if (blockedSeq.get() != seq) {
            blockedSinceNanos.set(now);
            blockedSeq.set(seq);
            return false;
        }
        return now - blockedSinceNanos.get() >= abandonAfterNanos;
    }

    /**
     * Returns how many entries are held.
     *
     * @return the number of held entries
     */
    public int size() {
        return held.get();
    }

    /**
     * Returns the estimated memory of the held entries.
     *
     * @return the sum of the held entries' estimates, in bytes
     */
    public long estimatedBytes() {
        return estimatedBytes.get();
    }

    /**
     * Returns when the oldest held entry was written.
     *
     * @return its time in milliseconds since the epoch, or empty when nothing is held
     */
    public OptionalLong earliestTimeMillis() {
        final long last = lastSeq.get();
        for (long seq = firstCandidate(last); seq <= last; seq++) {
            final LogEntry entry = slots.get(indexOf(seq));
            if (entry != null && entry.seq() == seq) {
                return OptionalLong.of(entry.timeMillis());
            }
        }
        return OptionalLong.empty();
    }

    /**
     * Counts an entry that could not be held.
     *
     * @param timeMillis when it was written, or when the failure happened if that is unknown
     */
    public void recordNotHeld(final long timeMillis) {
        notHeldFirst.compareAndSet(0L, timeMillis);
        notHeldLast.accumulateAndGet(timeMillis, Math::max);
        notHeldCount.incrementAndGet();
    }

    /**
     * Returns how many entries could not be held and when. Entries evicted by either cap are not counted.
     *
     * @return the not-held counter
     */
    public NotHeld notHeld() {
        return new NotHeld(notHeldCount.get(), notHeldFirst.get(), notHeldLast.get());
    }

    /**
     * The lock byte-cap eviction runs under, exposed so a test can hold it.
     *
     * @return the eviction lock
     */
    ReentrantLock evictionLock() {
        return evictionLock;
    }

    /**
     * Evicts the oldest entries until the estimate is within the byte cap. Runs under the eviction lock.
     */
    private void evictForBytes() {
        long seq = firstCandidate(lastSeq.get());
        while (estimatedBytes.get() > maxBytes && seq <= lastSeq.get()) {
            evictedBelow.set(seq + 1);
            final int index = indexOf(seq);
            final LogEntry entry = slots.get(index);
            if (entry != null && entry.seq() == seq) {
                remove(index, entry);
            }
            seq++;
        }
    }

    /**
     * Clears a slot if it still holds the given entry, and stops counting that entry.
     *
     * @param index the slot
     * @param entry the entry expected in it
     */
    private void remove(final int index, final LogEntry entry) {
        if (slots.compareAndSet(index, entry, null)) {
            released(entry);
        }
    }

    /**
     * Stops counting an entry that left its slot.
     *
     * @param entry the entry no longer held
     */
    private void released(final LogEntry entry) {
        estimatedBytes.addAndGet(-entry.estimatedBytes());
        held.decrementAndGet();
    }

    /**
     * Returns the lowest sequence number that may still be held.
     *
     * @param last the last sequence number handed out
     * @return the first sequence number to look at
     */
    private long firstCandidate(final long last) {
        return Math.max(evictedBelow.get(), last - maxEntries + 1);
    }

    /**
     * Returns the ring slot of a sequence number.
     *
     * @param seq the sequence number, at least 1
     * @return the slot index
     */
    private int indexOf(final long seq) {
        return (int) ((seq - 1) % maxEntries);
    }
}

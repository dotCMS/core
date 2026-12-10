package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotmarketing.util.Config;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Test;

/**
 * Tests {@link LogEntryBuffer}: the entry cap and the byte cap with their configured defaults, the byte estimate,
 * oldest-first eviction, the shortening of long text, concurrent use, that a writer never waits on eviction, and the
 * counter of entries that could not be held.
 */
public class LogEntryBufferTest {

    private static final String MAX_ENTRIES_KEY = "OBSERVABILITY_LOG_BUFFER_MAX_ENTRIES";
    private static final String MAX_MB_KEY = "OBSERVABILITY_LOG_BUFFER_MAX_MB";

    /** 48 MiB, the default byte cap. */
    private static final long DEFAULT_MAX_BYTES = 48L * 1024 * 1024;

    /**
     * Clears the buffer settings a test may have set, so the next test sees the defaults.
     */
    @After
    public void clearSettings() {
        Config.setProperty(MAX_ENTRIES_KEY, null);
        Config.setProperty(MAX_MB_KEY, null);
    }

    /**
     * Given no buffer settings,
     * When the buffer is built from configuration,
     * Then it holds up to 25,000 entries within 48 MiB.
     */
    @Test
    public void fromConfig_withoutSettings_usesDefaults() {
        final LogEntryBuffer buffer = LogEntryBuffer.fromConfig();

        assertEquals(25_000, buffer.maxEntries());
        assertEquals(DEFAULT_MAX_BYTES, buffer.maxBytes());
    }

    /**
     * Given an entry cap below 20,000 in configuration,
     * When the buffer is built from configuration,
     * Then the cap is raised to 20,000, while a larger cap and a byte cap are taken as given.
     */
    @Test
    public void fromConfig_entryCapBelowMinimum_isRaisedTo20000() {
        Config.setProperty(MAX_ENTRIES_KEY, "100");
        assertEquals(20_000, LogEntryBuffer.fromConfig().maxEntries());

        Config.setProperty(MAX_ENTRIES_KEY, "30000");
        Config.setProperty(MAX_MB_KEY, "64");
        final LogEntryBuffer buffer = LogEntryBuffer.fromConfig();
        assertEquals(30_000, buffer.maxEntries());
        assertEquals(64L * 1024 * 1024, buffer.maxBytes());
    }

    /**
     * Given text of known lengths,
     * When an entry is made from it,
     * Then its estimate is 96 bytes plus 2 per character of message, logger, thread and stack trace.
     */
    @Test
    public void entryEstimate_is96Plus2PerCharacter() {
        final LogEntry withTrace = LogEntry.of(1L, "INFO", text(100), text(40), text(600), text(400));
        assertEquals(96 + 2 * (600 + 100 + 40 + 400), withTrace.estimatedBytes());

        final LogEntry withoutTrace = LogEntry.of(1L, "INFO", text(10), text(5), text(20), null);
        assertEquals(96 + 2 * (20 + 10 + 5), withoutTrace.estimatedBytes());
        assertNull(withoutTrace.thrown());
    }

    /**
     * Given a message and a stack trace longer than 10,000 characters,
     * When an entry is made from them,
     * Then each is cut at 10,000 characters followed by the visible marker, flagged as shortened, and the estimate
     * counts the text actually held; text of exactly 10,000 characters is held whole.
     */
    @Test
    public void entryText_over10000Characters_isShortenedWithMarker() {
        final String longMessage = "m" + text(14_999);
        final String longTrace = "t" + text(11_999);

        final LogEntry entry = LogEntry.of(1L, "ERROR", "a.b", "main", longMessage, longTrace);

        assertEquals(10_000 + LogEntry.TRUNCATION_MARKER.length(), entry.message().length());
        assertTrue(entry.message().startsWith(longMessage.substring(0, 10_000)));
        assertTrue(entry.message().endsWith(LogEntry.TRUNCATION_MARKER));
        assertTrue(entry.messageTruncated());
        assertEquals(10_000 + LogEntry.TRUNCATION_MARKER.length(), entry.thrown().length());
        assertTrue(entry.thrown().endsWith(LogEntry.TRUNCATION_MARKER));
        assertTrue(entry.thrownTruncated());
        assertEquals(96 + 2 * (2 * (10_000 + LogEntry.TRUNCATION_MARKER.length()) + 3 + 4),
                entry.estimatedBytes());

        final LogEntry exact = LogEntry.of(1L, "ERROR", "a.b", "main", text(10_000), text(10_000));
        assertEquals(10_000, exact.message().length());
        assertFalse(exact.messageTruncated());
        assertEquals(10_000, exact.thrown().length());
        assertFalse(exact.thrownTruncated());
    }

    /**
     * Given a buffer with an entry cap of 5,
     * When 8 entries are added,
     * Then the 5 newest are held, oldest first, with strictly increasing sequence numbers.
     */
    @Test
    public void entryCap_evictsOldestFirst() {
        final LogEntryBuffer buffer = new LogEntryBuffer(5, Long.MAX_VALUE);
        for (int i = 0; i < 8; i++) {
            buffer.add(LogEntry.of(1_000L + i, "INFO", "a", "t", "m" + i, null));
        }

        final List<LogEntry> held = buffer.snapshot();
        assertEquals(5, held.size());
        assertEquals(5, buffer.size());
        for (int i = 0; i < 5; i++) {
            assertEquals("m" + (i + 3), held.get(i).message());
        }
        for (int i = 1; i < held.size(); i++) {
            assertTrue(held.get(i).seq() > held.get(i - 1).seq());
        }
        assertEquals(1_003L, buffer.earliestTimeMillis().getAsLong());
    }

    /**
     * Given a buffer whose byte cap fits exactly three entries of one size,
     * When five are added,
     * Then the three newest are held, the estimate is three entries' worth, and the eviction is not counted as an
     * entry that could not be held.
     */
    @Test
    public void byteCap_evictsOldestFirst_andIsNotCountedAsNotHeld() {
        final int entryBytes = LogEntry.of(0L, "INFO", "a", "t", "m0", null).estimatedBytes();
        final LogEntryBuffer buffer = new LogEntryBuffer(100, 3L * entryBytes);
        for (int i = 0; i < 5; i++) {
            buffer.add(LogEntry.of(2_000L + i, "INFO", "a", "t", "m" + i, null));
        }

        final List<LogEntry> held = buffer.snapshot();
        assertEquals(3, held.size());
        assertEquals("m2", held.get(0).message());
        assertEquals("m4", held.get(2).message());
        assertEquals(3L * entryBytes, buffer.estimatedBytes());
        assertEquals(0L, buffer.notHeld().count());
    }

    /**
     * Given the default buffer,
     * When 20,000 entries of typical size are added (message and stack trace totalling 1,000 characters, a
     * 100-character logger name and a 40-character thread name, 2,376 bytes each),
     * Then all 20,000 are held within 48 MiB; and when more are added, the buffer holds 21,183 of them, the most
     * that fit in 50,331,648 bytes.
     */
    @Test
    public void defaultCaps_hold20000TypicalEntries() {
        final LogEntryBuffer buffer = LogEntryBuffer.fromConfig();
        final String logger = text(100);
        final String thread = text(40);
        final String message = text(600);
        final String trace = text(400);

        for (int i = 0; i < 20_000; i++) {
            buffer.add(LogEntry.of(i, "INFO", logger, thread, message, trace));
        }
        assertEquals(20_000, buffer.size());
        assertEquals(20_000L * 2_376, buffer.estimatedBytes());
        assertEquals(0L, buffer.earliestTimeMillis().getAsLong());

        for (int i = 20_000; i < 25_000; i++) {
            buffer.add(LogEntry.of(i, "INFO", logger, thread, message, trace));
        }
        assertEquals(21_183, buffer.size());
        assertTrue(buffer.estimatedBytes() <= DEFAULT_MAX_BYTES);
    }

    /**
     * Given the default buffer filled with typical entries,
     * When entries with 10,000-character messages and stack traces are added,
     * Then the held count falls, the estimate never exceeds the byte cap, and the reported count and earliest time
     * match the entries actually held.
     */
    @Test
    public void oversizedEntries_lowerHeldCount_withoutExceedingByteCap() {
        final LogEntryBuffer buffer = LogEntryBuffer.fromConfig();
        for (int i = 0; i < 20_000; i++) {
            buffer.add(LogEntry.of(i, "INFO", text(100), text(40), text(600), text(400)));
            assertTrue(buffer.estimatedBytes() <= buffer.maxBytes());
        }
        for (int i = 20_000; i < 22_000; i++) {
            buffer.add(LogEntry.of(i, "ERROR", text(100), text(40), text(10_000), text(10_000)));
            assertTrue(buffer.estimatedBytes() <= buffer.maxBytes());
        }

        final List<LogEntry> held = buffer.snapshot();
        assertTrue("larger entries must lower the count, was " + held.size(), held.size() < 20_000);
        assertEquals(held.size(), buffer.size());
        assertEquals(held.get(0).timeMillis(), buffer.earliestTimeMillis().getAsLong());
        assertEquals(held.stream().mapToLong(LogEntry::estimatedBytes).sum(), buffer.estimatedBytes());
        assertEquals(21_999L, held.get(held.size() - 1).timeMillis());
    }

    /**
     * Given an empty buffer,
     * When nothing has been added,
     * Then it holds nothing, has no earliest time, and reports no entries not held.
     */
    @Test
    public void emptyBuffer_reportsNothingHeld() {
        final LogEntryBuffer buffer = new LogEntryBuffer(10, 10_000);

        assertEquals(0, buffer.size());
        assertTrue(buffer.snapshot().isEmpty());
        assertFalse(buffer.earliestTimeMillis().isPresent());
        assertEquals(0L, buffer.notHeld().count());
    }

    /**
     * Given four writers adding 5,000 entries each while two readers take snapshots,
     * When they run at the same time,
     * Then every add gets its own sequence number, every snapshot is in strictly increasing sequence order with no
     * empty slots and never more than the cap, and the newest 1,000 are held at the end.
     */
    @Test
    public void concurrentWritersAndReaders_keepOrderAndCap() throws Exception {
        final int writers = 4;
        final int perWriter = 5_000;
        final LogEntryBuffer buffer = new LogEntryBuffer(1_000, Long.MAX_VALUE);
        final Set<Long> seqs = ConcurrentHashMap.newKeySet();
        final AtomicBoolean writing = new AtomicBoolean(true);
        final AtomicReference<String> readerFailure = new AtomicReference<>();
        final ExecutorService pool = Executors.newFixedThreadPool(writers + 2);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final Future<?>[] writerFutures = new Future<?>[writers];
            for (int w = 0; w < writers; w++) {
                final int writer = w;
                writerFutures[w] = pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perWriter; i++) {
                        seqs.add(buffer.add(LogEntry.of(i, "INFO", "w" + writer, "t", "m", null)).seq());
                    }
                    return null;
                });
            }
            final Future<?>[] readerFutures = new Future<?>[2];
            for (int r = 0; r < 2; r++) {
                readerFutures[r] = pool.submit(() -> {
                    start.await();
                    while (writing.get()) {
                        final List<LogEntry> snapshot = buffer.snapshot();
                        if (snapshot.size() > 1_000) {
                            readerFailure.compareAndSet(null, "snapshot over cap: " + snapshot.size());
                        }
                        for (int i = 0; i < snapshot.size(); i++) {
                            if (snapshot.get(i) == null) {
                                readerFailure.compareAndSet(null, "null entry in snapshot");
                            } else if (i > 0 && snapshot.get(i).seq() <= snapshot.get(i - 1).seq()) {
                                readerFailure.compareAndSet(null, "snapshot out of order at " + i);
                            }
                        }
                    }
                    return null;
                });
            }
            start.countDown();
            for (final Future<?> f : writerFutures) {
                f.get(60, TimeUnit.SECONDS);
            }
            writing.set(false);
            for (final Future<?> f : readerFutures) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertNull(readerFailure.get(), readerFailure.get());
        assertEquals(writers * perWriter, seqs.size());
        final List<LogEntry> held = buffer.snapshot();
        assertEquals(1_000, held.size());
        final long highest = seqs.stream().mapToLong(Long::longValue).max().getAsLong();
        assertEquals(highest, held.get(held.size() - 1).seq());
        assertEquals(highest - 999, held.get(0).seq());
    }

    /**
     * Given another thread holding the eviction lock,
     * When a writer adds entries past the byte cap,
     * Then every add returns at once without waiting for the lock; once the lock is free, the next add brings the
     * estimate back within the cap.
     */
    @Test
    public void writer_neverWaits_whileEvictionLockIsHeld() throws Exception {
        final int entryBytes = LogEntry.of(0L, "INFO", "a", "t", "m", null).estimatedBytes();
        final LogEntryBuffer buffer = new LogEntryBuffer(1_000, 10L * entryBytes);
        final CountDownLatch locked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Future<?> holder = pool.submit(() -> {
                buffer.evictionLock().lock();
                try {
                    locked.countDown();
                    release.await();
                } finally {
                    buffer.evictionLock().unlock();
                }
                return null;
            });
            assertTrue(locked.await(10, TimeUnit.SECONDS));

            final Future<?> writer = pool.submit(() -> {
                for (int i = 0; i < 100; i++) {
                    buffer.add(LogEntry.of(i, "INFO", "a", "t", "m", null));
                }
            });
            writer.get(10, TimeUnit.SECONDS);

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        buffer.add(LogEntry.of(100L, "INFO", "a", "t", "m", null));
        assertTrue(buffer.estimatedBytes() <= buffer.maxBytes());
        assertEquals(10, buffer.size());
    }

    /**
     * Given entries that could not be held at three times,
     * When they are recorded,
     * Then the not-held counter reports three, with the first and last of those times.
     */
    @Test
    public void notHeld_recordsCountAndFirstAndLastTime() {
        final LogEntryBuffer buffer = new LogEntryBuffer(10, 10_000);

        buffer.recordNotHeld(5_000L);
        buffer.recordNotHeld(6_000L);
        buffer.recordNotHeld(7_000L);

        final LogEntryBuffer.NotHeld notHeld = buffer.notHeld();
        assertNotNull(notHeld);
        assertEquals(3L, notHeld.count());
        assertEquals(5_000L, notHeld.firstTimeMillis());
        assertEquals(7_000L, notHeld.lastTimeMillis());
    }

    /**
     * Builds a string of the given length.
     *
     * @param length the number of characters
     * @return a string of {@code length} characters
     */
    private static String text(final int length) {
        return "x".repeat(length);
    }

    /**
     * Given a writer that has taken sequence number 2 but not yet stored its entry, between entries 1 and 3,
     * When the buffer is read,
     * Then only entry 1 is returned and the published sequence stops at 1, so a reader following from there cannot
     * pass entry 2; once it lands, all three are returned and the published sequence is 3.
     */
    @Test
    public void snapshot_stopsBeforeAnEntryThatHasNotLanded() {
        final LogEntryBuffer buffer = new LogEntryBuffer(10, Long.MAX_VALUE);
        buffer.add(LogEntry.of(1_000L, "INFO", "a", "t", "m1", null));
        final long pending = buffer.reserve();
        buffer.add(LogEntry.of(1_002L, "INFO", "a", "t", "m3", null));

        assertEquals(List.of(1L), seqs(buffer.snapshot()));
        assertEquals(1L, buffer.publishedUpTo());

        buffer.place(pending, LogEntry.of(1_001L, "INFO", "a", "t", "m2", null));

        assertEquals(List.of(1L, 2L, 3L), seqs(buffer.snapshot()));
        assertEquals(3L, buffer.publishedUpTo());
    }

    /**
     * Given entries that left the buffer by either cap,
     * When the published sequence is read,
     * Then it reaches the newest entry, since an entry that is gone is not waited for.
     */
    @Test
    public void publishedUpTo_passesEntriesThatAreGone() {
        final LogEntryBuffer buffer = new LogEntryBuffer(3, Long.MAX_VALUE);
        for (int i = 0; i < 7; i++) {
            buffer.add(LogEntry.of(1_000L + i, "INFO", "a", "t", "m" + i, null));
        }

        assertEquals(7L, buffer.publishedUpTo());
        assertEquals(List.of(5L, 6L, 7L), seqs(buffer.snapshot()));
    }

    /**
     * Given a full buffer of four entries, and writers that add two more while the buffer is being copied, after
     * entry 1 is read, so that entries 1 and 2 are overwritten during the copy,
     * When the copy finishes,
     * Then it starts at entry 3, the oldest still held: it neither has a gap where entry 2 was nor returns entry 1,
     * so a reader continuing from it counts entries 1 and 2 as missed instead of passing entry 2 silently.
     */
    @Test
    public void snapshot_startsAtTheOldestEntryStillHeld_whenWritersOverwriteDuringTheCopy() {
        final LogEntryBuffer buffer = new LogEntryBuffer(4, Long.MAX_VALUE);
        for (int i = 0; i < 4; i++) {
            buffer.add(LogEntry.of(1_000L + i, "INFO", "a", "t", "m" + i, null));
        }

        final List<LogEntry> copied = buffer.snapshot(4L, seq -> {
            if (seq == 1L) {
                buffer.add(LogEntry.of(1_004L, "INFO", "a", "t", "m4", null));
                buffer.add(LogEntry.of(1_005L, "INFO", "a", "t", "m5", null));
            }
        });

        assertEquals(List.of(3L, 4L), seqs(copied));
    }

    /**
     * Given a buffer of four entries in which a writer took number 1 and stalled, and the writer of number 5, which
     * shares its slot, never stored its entry, while entries 2, 3, 4 and 6 were added,
     * When the stalled writer finally stores entry 1, below the oldest number the buffer can still hold,
     * Then entry 1 is dropped at once, so the count and the byte estimate cover only the entries held, 3, 4 and 6.
     */
    @Test
    public void place_dropsAnEntryBelowTheRangeStillHeld() {
        final LogEntryBuffer buffer = new LogEntryBuffer(4, Long.MAX_VALUE);
        final long stalled = buffer.reserve();
        for (int i = 2; i <= 4; i++) {
            buffer.add(LogEntry.of(1_000L + i, "INFO", "a", "t", "m" + i, null));
        }
        buffer.reserve();
        buffer.add(LogEntry.of(1_006L, "INFO", "a", "t", "m6", null));
        final long entryBytes = LogEntry.of(1_000L, "INFO", "a", "t", "m1", null).estimatedBytes();

        buffer.place(stalled, LogEntry.of(1_001L, "INFO", "a", "t", "m1", null));

        assertEquals(3, buffer.size());
        assertEquals(3 * entryBytes, buffer.estimatedBytes());
        assertEquals(List.of(3L, 4L, 6L), seqs(buffer.snapshot(6L)));
    }

    private static List<Long> seqs(final List<LogEntry> entries) {
        return entries.stream().map(LogEntry::seq).collect(java.util.stream.Collectors.toList());
    }

    /**
     * Given a writer that took sequence number 2 and never stored its entry, as when an Error strikes between taking
     * the number and storing the entry,
     * When readers keep asking while the clock moves on,
     * Then they wait for it through the grace period and then move past it to the newest entry.
     */
    @Test
    public void publishedUpTo_movesPastANumberNeverFilled_afterTheGracePeriod() {
        final AtomicLong now = new AtomicLong(1_000_000L);
        final long grace = TimeUnit.SECONDS.toNanos(1);
        final LogEntryBuffer buffer = new LogEntryBuffer(10, Long.MAX_VALUE, now::get, grace);
        buffer.add(LogEntry.of(1_000L, "INFO", "a", "t", "m1", null));
        buffer.reserve();
        buffer.add(LogEntry.of(1_002L, "INFO", "a", "t", "m3", null));
        buffer.add(LogEntry.of(1_003L, "INFO", "a", "t", "m4", null));

        assertEquals(1L, buffer.publishedUpTo());
        now.addAndGet(grace - 1);
        assertEquals(1L, buffer.publishedUpTo());

        now.addAndGet(1);

        assertEquals(4L, buffer.publishedUpTo());
        assertEquals(List.of(1L, 3L, 4L), seqs(buffer.snapshot()));
    }

    /**
     * Given a writer that took sequence number 2 and stores its entry half way through the grace period,
     * When readers ask before and after it lands,
     * Then they wait for it and then return it in order, without passing it.
     */
    @Test
    public void publishedUpTo_waitsForANumberFilledWithinTheGracePeriod() {
        final AtomicLong now = new AtomicLong(1_000_000L);
        final long grace = TimeUnit.SECONDS.toNanos(1);
        final LogEntryBuffer buffer = new LogEntryBuffer(10, Long.MAX_VALUE, now::get, grace);
        buffer.add(LogEntry.of(1_000L, "INFO", "a", "t", "m1", null));
        final long pending = buffer.reserve();
        buffer.add(LogEntry.of(1_002L, "INFO", "a", "t", "m3", null));

        assertEquals(1L, buffer.publishedUpTo());
        now.addAndGet(grace / 2);
        assertEquals(1L, buffer.publishedUpTo());

        buffer.place(pending, LogEntry.of(1_001L, "INFO", "a", "t", "m2", null));

        assertEquals(3L, buffer.publishedUpTo());
        assertEquals(List.of(1L, 2L, 3L), seqs(buffer.snapshot()));
    }

    /**
     * Given four writers adding 5,000 entries each into a buffer large enough to hold them all,
     * When a reader follows them with the published sequence as its cursor while they write,
     * Then it sees every sequence number exactly once, in order, with no gap.
     */
    @Test
    public void follower_seesEveryEntryOnce_whileWritersRun() throws Exception {
        final int writers = 4;
        final int perWriter = 5_000;
        final LogEntryBuffer buffer = new LogEntryBuffer(25_000, Long.MAX_VALUE, System::nanoTime, Long.MAX_VALUE);
        final AtomicBoolean writing = new AtomicBoolean(true);
        final ExecutorService pool = Executors.newFixedThreadPool(writers + 1);
        final List<Long> seen = new java.util.ArrayList<>();
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final Future<?>[] writerFutures = new Future<?>[writers];
            for (int w = 0; w < writers; w++) {
                writerFutures[w] = pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perWriter; i++) {
                        buffer.add(LogEntry.of(i, "INFO", "w", "t", "m", null));
                    }
                    return null;
                });
            }
            final Future<?> follower = pool.submit(() -> {
                start.await();
                long cursor = 0;
                boolean last = false;
                while (!last) {
                    last = !writing.get();
                    final long published = buffer.publishedUpTo();
                    for (final LogEntry entry : buffer.snapshot(published)) {
                        if (entry.seq() > cursor) {
                            seen.add(entry.seq());
                        }
                    }
                    cursor = published;
                }
                return null;
            });
            start.countDown();
            for (final Future<?> f : writerFutures) {
                f.get(60, TimeUnit.SECONDS);
            }
            writing.set(false);
            follower.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(writers * perWriter, seen.size());
        for (int i = 0; i < seen.size(); i++) {
            assertEquals(i + 1L, (long) seen.get(i));
        }
    }

    /**
     * Given two numbers never filled, 2 and 3, where readers waited out 2 and started waiting for 3,
     * When a reader that read the clock before all that, and still thinks 2 is the number in question, finishes its
     * check late,
     * Then it neither restarts nor shortens the wait for 3: 3 is passed exactly one grace period after readers first
     * found it unfilled, not earlier and not later.
     */
    @Test
    public void abandoned_staleReader_cannotDisturbTheWaitForALaterNumber() {
        final AtomicLong now = new AtomicLong(1_000_000L);
        final long grace = TimeUnit.SECONDS.toNanos(1);
        final LogEntryBuffer buffer = new LogEntryBuffer(10, Long.MAX_VALUE, now::get, grace);
        buffer.add(LogEntry.of(1_000L, "INFO", "a", "t", "m1", null));
        final long staleNow = now.get();
        buffer.reserve();
        buffer.reserve();
        buffer.add(LogEntry.of(1_003L, "INFO", "a", "t", "m4", null));
        assertEquals(1L, buffer.publishedUpTo());
        now.addAndGet(grace);
        assertEquals(2L, buffer.publishedUpTo());
        final long waitForThreeStarted = now.get();

        assertTrue(buffer.abandoned(2L, staleNow));

        now.set(waitForThreeStarted + grace - 1);
        assertEquals(2L, buffer.publishedUpTo());
        now.set(waitForThreeStarted + grace);
        assertEquals(4L, buffer.publishedUpTo());
    }
}

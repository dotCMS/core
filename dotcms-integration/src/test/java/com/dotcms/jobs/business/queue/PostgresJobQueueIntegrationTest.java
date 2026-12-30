package com.dotcms.jobs.business.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.dotcms.jobs.business.error.ErrorDetail;
import com.dotcms.jobs.business.job.Job;
import com.dotcms.jobs.business.job.JobListView;
import com.dotcms.jobs.business.job.JobPaginatedResult;
import com.dotcms.jobs.business.job.JobResult;
import com.dotcms.jobs.business.job.JobState;
import com.dotcms.jobs.business.queue.error.JobNotFoundException;
import com.dotcms.jobs.business.queue.error.JobQueueException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Logger;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Integration tests for PostgresJobQueue implementation
 */
public class PostgresJobQueueIntegrationTest {

    private static JobQueue jobQueue;

    @BeforeAll
    static void setUp() throws Exception {

        //Setting web app environment
        IntegrationTestInitService.getInstance().init();

        jobQueue = new PostgresJobQueue();
    }

    @AfterEach
    void cleanUpEach() {
        clearJobs();
    }

    /**
     * Method to test: createJob and getJob in PostgresJobQueue
     * Given Scenario: A job is created with specific parameters
     * ExpectedResult: The job can be retrieved and its properties match the input
     */
    @Test
    void test_createJob_and_getJob() throws JobQueueException {

        String queueName = "testQueue";
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("key", "value");

        String jobId = jobQueue.createJob(queueName, parameters);
        assertNotNull(jobId);

        Job job = jobQueue.getJob(jobId);
        assertNotNull(job);
        assertEquals(queueName, job.queueName());
        assertEquals(JobState.PENDING, job.state());
        assertEquals(parameters, job.parameters());
    }

    /**
     * Method to test: getActiveJobs in PostgresJobQueue for queue
     * Given Scenario: Multiple active jobs are created
     * ExpectedResult: All active jobs are retrieved correctly
     */
    @Test
    void test_getActiveJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            jobQueue.createJob(queueName, new HashMap<>());
        }

        JobPaginatedResult result = jobQueue.getActiveJobs(queueName, 1, 10);
        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
    }

    /**
     * Method to test: getJobs in PostgresJobQueue for a specific queue
     * Given Scenario: Multiple successful jobs are created
     * ExpectedResult: All successful jobs are retrieved correctly
     */
    @Test
    void test_getJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsSuccessful(null);
            jobQueue.updateJobStatus(completedJob);
        }
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job canceledJob = job.markAsCanceled(null);
            jobQueue.updateJobStatus(canceledJob);
        }
        String queueName2 = "testQueue2";
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName2, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job canceledJob = job.markAsCanceled(null);
            jobQueue.updateJobStatus(canceledJob);
        }

        JobPaginatedResult result = jobQueue.getJobs(queueName, 1, 10);
        assertEquals(10, result.jobs().size());
        assertEquals(10, result.total());

        JobPaginatedResult result2 = jobQueue.getJobs(queueName2, 1, 10);
        assertEquals(5, result2.jobs().size());
        assertEquals(5, result2.total());
    }

    /**
     * Method to test: getSuccessfulJobs in PostgresJobQueue for queue
     * Given Scenario: Multiple successful jobs are created
     * ExpectedResult: All successful jobs are retrieved correctly
     */
    @Test
    void test_getSuccessfulJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsSuccessful(null);
            jobQueue.updateJobStatus(completedJob);
        }

        JobPaginatedResult result = jobQueue.getSuccessfulJobs(queueName, 1, 10);
        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
    }


    /**
     * Method to test: getFailedJobs in PostgresJobQueue for queue
     * Given Scenario: Multiple failed jobs are created
     * ExpectedResult: All failed jobs are retrieved correctly
     */
    @Test
    void test_getFailedJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job failedJob = Job.builder().from(job)
                    .state(JobState.FAILED)
                    .build();
            jobQueue.updateJobStatus(failedJob);
        }

        JobPaginatedResult result = jobQueue.getFailedJobs(queueName, 1, 10);
        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
    }

    /**
     * Method to test: getCanceledJobs in PostgresJobQueue for queue
     * Given Scenario: Multiple canceled jobs are created
     * ExpectedResult: All canceled jobs are retrieved correctly
     */
    @Test
    void test_getCanceledJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsCanceled(null);
            jobQueue.updateJobStatus(completedJob);
        }

        JobPaginatedResult result = jobQueue.getCanceledJobs(queueName, 1, 10);
        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
    }

    /**
     * Method to test: getAbandonedJobs in PostgresJobQueue for queue
     * Given Scenario: Multiple abandoned jobs are created
     * ExpectedResult: All abandoned jobs are retrieved correctly
     */
    @Test
    void test_getAbandonedJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job failedJob = Job.builder().from(job)
                    .state(JobState.ABANDONED)
                    .build();
            jobQueue.updateJobStatus(failedJob);
        }

        JobPaginatedResult result = jobQueue.getAbandonedJobs(queueName, 1, 10);
        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
    }

    /**
     * Method to test: getActiveJobs in PostgresJobQueue Given Scenario: Multiple active jobs are
     * created ExpectedResult: All active jobs are retrieved correctly
     */
    @Test
    void test_getActiveJobs() throws JobQueueException {

        String queueName = "testQueue";
        for (int i = 0; i < 5; i++) {
            jobQueue.createJob(queueName, new HashMap<>());
        }

        JobPaginatedResult result = jobQueue.getActiveJobs(1, 10);
        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
    }

    /**
     * Method to test: getCompletedJobs in PostgresJobQueue for queue
     * Given Scenario: Multiple jobs are created and completed
     * ExpectedResult: All completed jobs within the given time range are retrieved
     */
    @Test
    void test_getCompletedJobsForQueue() throws JobQueueException {

        String queueName = "testQueue";
        LocalDateTime startDate = LocalDateTime.now().minusDays(1);
        LocalDateTime endDate = LocalDateTime.now().plusDays(1);

        // Create and complete some jobs
        for (int i = 0; i < 3; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsSuccessful(null);
            jobQueue.updateJobStatus(completedJob);
        }

        JobPaginatedResult result = jobQueue.getCompletedJobs(queueName, startDate, endDate, 1, 10);
        assertEquals(3, result.jobs().size());
        assertEquals(3, result.total());
        result.jobs().forEach(job -> assertEquals(JobState.SUCCESS, job.state()));
    }

    /**
     * Method to test: getCompletedJobs in PostgresJobQueue
     * Given Scenario: Multiple jobs are created and completed
     * ExpectedResult: All completed jobs are retrieved
     */
    @Test
    void test_getCompletedJobs() throws JobQueueException {

        String queueName = "testQueue";

        // Create and complete some jobs
        for (int i = 0; i < 3; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsSuccessful(null);
            jobQueue.updateJobStatus(completedJob);
        }

        JobPaginatedResult result = jobQueue.getCompletedJobs(1, 10);
        assertEquals(3, result.jobs().size());
        assertEquals(3, result.total());
        result.jobs().forEach(job -> assertEquals(JobState.SUCCESS, job.state()));
    }

    /**
     * Method to test: getCanceledJobs in PostgresJobQueue
     * Given Scenario: Multiple jobs are created and canceled
     * ExpectedResult: All canceled jobs are retrieved
     */
    @Test
    void test_getCanceledJobs() throws JobQueueException {

        String queueName = "testQueue";

        // Create and complete some jobs
        for (int i = 0; i < 3; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsCanceled(null);
            jobQueue.updateJobStatus(completedJob);
        }

        JobPaginatedResult result = jobQueue.getCanceledJobs(1, 10);
        assertEquals(3, result.jobs().size());
        assertEquals(3, result.total());
        result.jobs().forEach(job -> assertEquals(JobState.CANCELED, job.state()));
    }

    /**
     * Method to test: getFailedJobs in PostgresJobQueue
     * Given Scenario: Multiple jobs are created and set to failed state
     * ExpectedResult: All failed jobs are retrieved correctly
     */
    @Test
    void test_getFailedJobs() throws JobQueueException {

        // Create and fail some jobs
        for (int i = 0; i < 2; i++) {
            String jobId = jobQueue.createJob("testQueue", new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job failedJob = Job.builder().from(job)
                    .state(JobState.FAILED)
                    .build();
            jobQueue.updateJobStatus(failedJob);
        }

        JobPaginatedResult result = jobQueue.getFailedJobs(1, 10);
        assertEquals(2, result.jobs().size());
        assertEquals(2, result.total());
        result.jobs().forEach(job -> assertEquals(JobState.FAILED, job.state()));
    }

    /**
     * Method to test: getSuccessfulJobs in PostgresJobQueue Given Scenario: Multiple jobs are
     * created and successfully completed ExpectedResult: All successful jobs are retrieved
     * correctly
     */
    @Test
    void test_getSuccessfulJobs() throws JobQueueException {

        String queueName = "testQueue";

        // Create and complete some jobs
        for (int i = 0; i < 3; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job completedJob = job.markAsSuccessful(null);
            jobQueue.updateJobStatus(completedJob);
        }

        JobPaginatedResult result = jobQueue.getSuccessfulJobs(1, 10);
        assertEquals(3, result.jobs().size());
        assertEquals(3, result.total());
        result.jobs().forEach(job -> assertEquals(JobState.SUCCESS, job.state()));
    }

    /**
     * Method to test: getFailedJobs in PostgresJobQueue Given Scenario: Multiple jobs are created
     * and set to failed state ExpectedResult: All failed jobs are retrieved correctly
     */
    @Test
    void test_getAbandonedJobs() throws JobQueueException {

        // Create and fail some jobs
        for (int i = 0; i < 2; i++) {
            String jobId = jobQueue.createJob("testQueue", new HashMap<>());
            Job job = jobQueue.getJob(jobId);
            Job failedJob = Job.builder().from(job)
                    .state(JobState.ABANDONED)
                    .build();
            jobQueue.updateJobStatus(failedJob);
        }

        JobPaginatedResult result = jobQueue.getAbandonedJobs(1, 10);
        assertEquals(2, result.jobs().size());
        assertEquals(2, result.total());
        result.jobs().forEach(job -> assertEquals(JobState.ABANDONED, job.state()));
    }

    /**
     * Method to test: updateJobStatus in PostgresJobQueue
     * Given Scenario: A job's status is updated
     * ExpectedResult: The job's status is correctly reflected in the database
     */
    @Test
    void test_updateJobStatus() throws JobQueueException {

        String jobId = jobQueue.createJob("testQueue", new HashMap<>());
        Job job = jobQueue.getJob(jobId);

        Job updatedJob = Job.builder().from(job)
                .state(JobState.RUNNING)
                .progress(0.5f)
                .build();

        jobQueue.updateJobStatus(updatedJob);

        Job fetchedJob = jobQueue.getJob(jobId);
        assertEquals(JobState.RUNNING, fetchedJob.state());
        assertEquals(0.5f, fetchedJob.progress(), 0.001);
    }

    /**
     * Method to test: nextJob in PostgresJobQueue
     * Given Scenario: Multiple threads attempt to get the next job concurrently
     * ExpectedResult: Each job is processed exactly once and all jobs are eventually completed
     */
    @Test
    void test_nextJob() throws Exception {

        final int NUM_JOBS = 10;
        final int NUM_THREADS = 5;
        String queueName = "testQueue";

        // Create jobs
        Set<String> createdJobIds = new HashSet<>();
        for (int i = 0; i < NUM_JOBS; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            createdJobIds.add(jobId);
        }

        // Set to keep track of processed job IDs
        Set<String> processedJobIds = Collections.synchronizedSet(new HashSet<>());

        // Create and start threads
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < NUM_THREADS; i++) {
            Thread thread = new Thread(() -> {
                try {
                    while (true) {
                        Job nextJob = jobQueue.nextJob();
                        if (nextJob == null) {
                            break;  // No more jobs to process
                        }
                        // Ensure this job hasn't been processed before
                        assertTrue(processedJobIds.add(nextJob.id()),
                                "Job " + nextJob.id() + " was processed more than once");
                        assertEquals(JobState.PENDING, nextJob.state());

                        // Simulate some processing time
                        Awaitility.await().atMost(5, TimeUnit.SECONDS)
                                .pollInterval(100, TimeUnit.MILLISECONDS).until(() -> {
                                    return true;
                                });

                        // Mark job as completed
                        Job completedJob = nextJob.markAsSuccessful(null);
                        jobQueue.updateJobStatus(completedJob);
                    }
                } catch (Exception e) {
                    fail("Exception in thread: " + e.getMessage());
                }
            });
            threads.add(thread);
            thread.start();
        }

        // Wait for all threads to complete
        for (Thread thread : threads) {
            thread.join();
        }

        // Verify all jobs were processed
        assertEquals(NUM_JOBS, processedJobIds.size(), "Not all jobs were processed");
        assertEquals(createdJobIds, processedJobIds, "Processed jobs don't match created jobs");

        // Verify no more jobs are available
        assertNull(jobQueue.nextJob(), "There should be no more jobs available");

        // Verify all jobs are in COMPLETED state
        for (String jobId : createdJobIds) {
            Job job = jobQueue.getJob(jobId);
            assertEquals(JobState.SUCCESS, job.state(),
                    "Job " + jobId + " is not in SUCCESS state");
        }
    }

    /**
     * Method to test: detectAndMarkAbandoned in PostgresJobQueue
     * Given Scenario: Multiple threads attempt to process abandoned jobs concurrently
     * ExpectedResult:
     * - Each job is processed exactly once
     * - All jobs are marked as ABANDONED
     * - No job is processed more than once (thread safety)
     * - All created jobs are processed
     */
    @Test
    void test_detectAndMarkAbandoned() throws Exception {

        final int NUM_JOBS = 10;
        final int NUM_THREADS = 5;
        String queueName = "testQueue";

        // Create jobs
        Set<String> createdJobIds = new HashSet<>();
        for (int i = 0; i < NUM_JOBS; i++) {
            String jobId = jobQueue.createJob(queueName, new HashMap<>());
            createdJobIds.add(jobId);

            // Changing the job state to running
            final var createdJob = jobQueue.getJob(jobId);
            jobQueue.updateJobStatus(createdJob.withState(JobState.RUNNING));
        }

        // Update the updated_at timestamp to be old enough to be considered abandoned
        new DotConnect()
                .setSQL("UPDATE job SET updated_at = ? WHERE id IN (SELECT id FROM job_queue)")
                .addParam(Timestamp.valueOf(LocalDateTime.now().minusMinutes(5)))
                .loadResult();

        // Set to keep track of processed job IDs
        Set<String> processedJobIds = Collections.synchronizedSet(new HashSet<>());

        // Create and start threads
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < NUM_THREADS; i++) {
            Thread thread = new Thread(() -> {
                try {
                    while (true) {
                        Optional<Job> abandonedJobOptional = jobQueue.detectAndMarkAbandoned(
                                Duration.ofMinutes(1),
                                JobState.RUNNING, JobState.CANCEL_REQUESTED, JobState.CANCELLING);
                        if (abandonedJobOptional.isEmpty()) {
                            break;  // No more jobs to process
                        }

                        Job abandonedJob = abandonedJobOptional.get();
                        // Ensure this job hasn't been processed before
                        assertTrue(processedJobIds.add(abandonedJob.id()),
                                "Job " + abandonedJob.id() + " was processed more than once");
                        assertEquals(JobState.ABANDONED, abandonedJob.state());
                    }
                } catch (Exception e) {
                    fail("Exception in thread: " + e.getMessage());
                }
            });
            threads.add(thread);
            thread.start();
        }

        // Wait for all threads to complete
        for (Thread thread : threads) {
            thread.join();
        }

        // Verify all jobs were processed
        assertEquals(NUM_JOBS, processedJobIds.size(), "Not all jobs were processed");
        assertEquals(createdJobIds, processedJobIds, "Processed jobs don't match created jobs");

        // Verify no more jobs are detected
        assertTrue(jobQueue.detectAndMarkAbandoned(
                Duration.ofMinutes(1),
                JobState.RUNNING, JobState.CANCEL_REQUESTED, JobState.CANCELLING).isEmpty(),
                "There should be no more jobs abandoned");

        // Verify all jobs are in ABANDONED state
        for (String jobId : createdJobIds) {
            Job job = jobQueue.getJob(jobId);
            assertEquals(JobState.ABANDONED, job.state(),
                    "Job " + jobId + " is not in ABANDONED state");
        }
    }

    /**
     * Method to test: detectAndMarkAbandoned in PostgresJobQueue
     * Given Scenario: Single job with different threshold values
     * ExpectedResult:
     * - Job is not marked as abandoned when threshold is higher than its idle time
     * - Job is marked as abandoned when threshold is lower than its idle time
     * - Job state transitions correctly to ABANDONED when threshold is met
     */
    @Test
    void test_detectAndMarkAbandoned_threshold() throws Exception {

        // Create a job
        String queueName = "testQueue";
        String jobId = jobQueue.createJob(queueName, new HashMap<>());

        // Change state to running
        Job job = jobQueue.getJob(jobId);
        jobQueue.updateJobStatus(job.withState(JobState.RUNNING));

        // Set the updated_at to 2 minutes ago
        new DotConnect()
                .setSQL("UPDATE job SET updated_at = ? WHERE id = ?")
                .addParam(Timestamp.valueOf(LocalDateTime.now().minusMinutes(2)))
                .addParam(jobId)
                .loadResult();

        // First check: Using 3 minutes threshold - Should NOT be considered abandoned
        Optional<Job> abandonedJob = jobQueue.detectAndMarkAbandoned(
                Duration.ofMinutes(3),
                JobState.RUNNING
        );
        assertTrue(abandonedJob.isEmpty(), "Job should not be considered abandoned yet");

        // Second check: Using 1 minute threshold - Should be considered abandoned
        abandonedJob = jobQueue.detectAndMarkAbandoned(
                Duration.ofMinutes(1),
                JobState.RUNNING
        );
        assertTrue(abandonedJob.isPresent(), "Job should be considered abandoned");
        assertEquals(jobId, abandonedJob.get().id(), "Wrong job was marked as abandoned");
        assertEquals(JobState.ABANDONED, abandonedJob.get().state(), "Job should be in ABANDONED state");

        // Verify the job state in database
        Job finalJob = jobQueue.getJob(jobId);
        assertEquals(JobState.ABANDONED, finalJob.state(), "Job state in database should be ABANDONED");
    }

    /**
     * Method to test: getJob in PostgresJobQueue with non-existent ID
     * Given Scenario: Attempt to retrieve a job with a non-existent ID
     * ExpectedResult: JobNotFoundException is thrown
     */
    @Test
    void testJobNotFound() {
        assertThrows(JobNotFoundException.class, () -> jobQueue.getJob("non-existent-id"));
    }

    /**
     * Method to test: updateJobProgress in PostgresJobQueue
     * Given Scenario: A job's progress is updated multiple times
     * ExpectedResult: The job's progress is correctly updated in the database
     */
    @Test
    void test_updateJobProgress() throws JobQueueException {

        String jobId = jobQueue.createJob("testQueue", new HashMap<>());

        jobQueue.updateJobProgress(jobId, 0.75f);

        Job updatedJob = jobQueue.getJob(jobId);
        assertEquals(0.75f, updatedJob.progress(), 0.001);

        jobQueue.updateJobProgress(jobId, 0.85f);

        updatedJob = jobQueue.getJob(jobId);
        assertEquals(0.85f, updatedJob.progress(), 0.001);
    }

    /**
     * Method to test: getJobs in PostgresJobQueue
     * Given Scenario: Jobs with various states are created
     * ExpectedResult: All jobs are retrieved correctly with proper pagination
     */
    @Test
    void test_getJobs() throws JobQueueException {

        // Create a mix of jobs with different states
        String queueName = "testQueue";
        for (int i = 0; i < 3; i++) {
            jobQueue.createJob(queueName, new HashMap<>());
        }
        String runningJobId = jobQueue.createJob(queueName, new HashMap<>());
        Job runningJob = jobQueue.getJob(runningJobId);
        jobQueue.updateJobStatus(runningJob.withState(JobState.RUNNING));

        String completedJobId = jobQueue.createJob(queueName, new HashMap<>());
        Job completedJob = jobQueue.getJob(completedJobId);
        jobQueue.updateJobStatus(completedJob.markAsSuccessful(null));

        // Get all jobs
        JobPaginatedResult result = jobQueue.getJobs(1, 10);

        assertEquals(5, result.jobs().size());
        assertEquals(5, result.total());
        assertEquals(1, result.page());
        assertEquals(10, result.pageSize());

        // Verify job states
        Map<JobState, Integer> stateCounts = new HashMap<>();
        for (Job job : result.jobs()) {
            stateCounts.put(job.state(), stateCounts.getOrDefault(job.state(), 0) + 1);
        }
        assertEquals(3, stateCounts.getOrDefault(JobState.PENDING, 0));
        assertEquals(1, stateCounts.getOrDefault(JobState.RUNNING, 0));
        assertEquals(1, stateCounts.getOrDefault(JobState.SUCCESS, 0));
    }

    /**
     * Method to test: getUpdatedJobsSince in PostgresJobQueue
     * Given Scenario: Jobs are created and updated at different times
     * ExpectedResult: Only jobs updated after the specified time are retrieved
     */
    @Test
    void test_getUpdatedJobsSince() throws JobQueueException, InterruptedException {

        String queueName = "testQueue";

        // Create initial jobs
        String job1Id = jobQueue.createJob(queueName, new HashMap<>());
        String job2Id = jobQueue.createJob(queueName, new HashMap<>());

        // The stored updated_at values are rounded and the query compares them strictly with the
        // checkpoint, so the checkpoint is truncated to milliseconds and the clock is moved past it on
        // both sides: job2's creation is not later than the checkpoint and job1's update is strictly
        // later than it.
        awaitClockPast(LocalDateTime.now());
        final LocalDateTime checkpointTime = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        awaitClockPast(checkpointTime);

        // Update job1 and create a new job after the checkpoint
        Job job1 = jobQueue.getJob(job1Id);
        jobQueue.updateJobStatus(job1.withState(JobState.RUNNING));
        String job3Id = jobQueue.createJob(queueName, new HashMap<>());

        Set<String> jobIdsToCheck = new HashSet<>(Arrays.asList(job1Id, job2Id, job3Id));
        List<Job> updatedJobs = jobQueue.getUpdatedJobsSince(jobIdsToCheck, checkpointTime);

        Set<String> updatedJobIds = updatedJobs.stream().map(Job::id).collect(Collectors.toSet());
        final Supplier<String> diagnostics = () -> describeJobsSince(
                checkpointTime, updatedJobIds, Map.of("job1 (updated after checkpoint)", job1Id,
                        "job2 (untouched)", job2Id, "job3 (created after checkpoint)", job3Id));
        assertEquals(2, updatedJobs.size(), diagnostics);
        assertTrue(updatedJobIds.contains(job1Id), diagnostics);
        assertTrue(updatedJobIds.contains(job3Id), diagnostics);
        assertFalse(updatedJobIds.contains(job2Id), diagnostics);
    }

    /**
     * Waits until the clock is at least two milliseconds past the given time. The extra millisecond
     * covers the rounding of a stored timestamp.
     *
     * @param time the time the clock has to move past
     */
    private static void awaitClockPast(final LocalDateTime time) {
        Awaitility.await().atMost(1, TimeUnit.SECONDS)
                .pollInterval(1, TimeUnit.MILLISECONDS)
                .until(() -> LocalDateTime.now().isAfter(time.plus(2, ChronoUnit.MILLIS)));
    }

    /**
     * Builds a failure message for {@link #test_getUpdatedJobsSince()}: the checkpoint, the current
     * JVM time, the ids the query returned, and for each job its row in {@code job} and its rows in
     * {@code job_history}, read straight from the database. It is only evaluated when an assertion
     * fails.
     *
     * @param checkpoint the time passed to {@code getUpdatedJobsSince}
     * @param returnedIds the job ids the query returned
     * @param jobsByLabel the job ids to describe, keyed by a label naming each job's role in the test
     * @return a multi-line description of the jobs' persisted state
     */
    private String describeJobsSince(final LocalDateTime checkpoint, final Set<String> returnedIds,
            final Map<String, String> jobsByLabel) {
        final StringBuilder message = new StringBuilder("checkpoint=").append(checkpoint)
                .append(", now=").append(LocalDateTime.now())
                .append(", returned ids=").append(returnedIds);
        new TreeMap<>(jobsByLabel).forEach((label, jobId) -> {
            message.append("\n").append(label).append(' ').append(jobId).append(": ");
            try {
                message.append("job row=").append(new DotConnect().setSQL(
                        "SELECT queue_name, state, created_at, updated_at, execution_node "
                                + "FROM job WHERE id = ?").addParam(jobId).loadObjectResults());
                message.append(", history=").append(new DotConnect().setSQL(
                        "SELECT state, created_at, execution_node FROM job_history "
                                + "WHERE job_id = ? ORDER BY created_at").addParam(jobId)
                        .loadObjectResults());
            } catch (DotDataException e) {
                message.append("could not read the rows: ").append(e);
            }
        });
        return message.toString();
    }

    /**
     * Method to test: putJobBackInQueue in PostgresJobQueue
     * Given Scenario: A failed job is put back into the queue
     * ExpectedResult: The job is reset to PENDING state and can be retrieved by nextJob
     */
    @Test
    void test_putJobBackInQueue() throws JobQueueException {

        String queueName = "testQueue";
        String jobId = jobQueue.createJob(queueName, new HashMap<>());

        // Simulate job processing
        Job job = jobQueue.getJob(jobId);
        jobQueue.updateJobStatus(job.withState(JobState.RUNNING));

        // Simulate job failure
        final var jobResult = JobResult.builder()
                .errorDetail(ErrorDetail.builder()
                        .message("Simulated error")
                        .stackTrace(stackTrace(new RuntimeException("Simulated error")))
                        .exceptionClass("java.lang.RuntimeException")
                        .timestamp(LocalDateTime.now())
                        .processingStage("Simulated stage")
                        .build())
                .build();
        jobQueue.updateJobStatus(job.markAsFailed(jobResult));

        // Put the job back in the queue
        jobQueue.putJobBackInQueue(job);

        // Verify the job maintains the FAILED state, needed for the retry mechanism to work
        Job retrievedJob = jobQueue.getJob(jobId);
        assertEquals(JobState.FAILED, retrievedJob.state());

        // Verify the job can be retrieved by nextJob
        Job nextJob = jobQueue.nextJob();
        assertNotNull(nextJob);
        assertEquals(jobId, nextJob.id());
        assertEquals(JobState.FAILED, nextJob.state());
    }

    /**
     * Method to test: removeJobFromQueue in PostgresJobQueue
     * Given Scenario: A job is removed from the queue
     * ExpectedResult: The job cannot be retrieved by nextJob after removal
     */
    @Test
    void test_removeJobFromQueue() throws JobQueueException {

        String queueName = "testQueue";
        String jobId = jobQueue.createJob(queueName, new HashMap<>());

        // Verify job exists
        Job job = jobQueue.getJob(jobId);
        assertNotNull(job);

        // Putting the job in a final state
        Job updatedJob = Job.builder()
                .from(job)
                .state(JobState.FAILED_PERMANENTLY)
                .progress(0.75f)
                .startedAt(Optional.of(LocalDateTime.now().minusHours(1)))
                .completedAt(Optional.of(LocalDateTime.now()))
                .retryCount(2)
                .build();

        // Update the job
        jobQueue.updateJobStatus(updatedJob);

        // Verify job is not returned by nextJob
        assertNull(jobQueue.nextJob());
    }

    /**
     * Method to test: createJob, updateJobStatus, and getJob in PostgresJobQueue
     * Given Scenario: A job is created, all its fields are modified, the job is updated,
     *                 and then retrieved again
     * ExpectedResult: All job fields are correctly updated and retrieved, demonstrating
     *                 proper persistence and retrieval of all job attributes
     */
    @Test
    void test_createUpdateAndRetrieveJob() throws JobQueueException {

        String queueName = "testQueue";
        Map<String, Object> initialParameters = new HashMap<>();
        initialParameters.put("initialKey", "initialValue");

        // Create initial job
        String jobId = jobQueue.createJob(queueName, initialParameters);
        Job initialJob = jobQueue.getJob(jobId);
        assertNotNull(initialJob);

        // Modify all fields
        JobResult jobResult = JobResult.builder()
                .errorDetail(ErrorDetail.builder()
                        .message("Test error")
                        .exceptionClass("TestException")
                        .timestamp(LocalDateTime.now())
                        .stackTrace("Test stack trace")
                        .processingStage("Test stage")
                        .build())
                .metadata(Collections.singletonMap("metaKey", "metaValue"))
                .build();

        Job updatedJob = Job.builder()
                .from(initialJob)
                .state(JobState.SUCCESS)
                .progress(0.75f)
                .startedAt(Optional.of(LocalDateTime.now().minusHours(1)))
                .completedAt(Optional.of(LocalDateTime.now()))
                .retryCount(2)
                .result(Optional.of(jobResult))
                .build();

        // Update the job
        jobQueue.updateJobStatus(updatedJob);

        // Retrieve the updated job
        Job retrievedJob = jobQueue.getJob(jobId);

        // Verify all fields
        assertEquals(jobId, retrievedJob.id());
        assertEquals(queueName, retrievedJob.queueName());
        assertEquals(JobState.SUCCESS, retrievedJob.state());
        assertEquals(initialParameters, retrievedJob.parameters());
        assertEquals(0.75f, retrievedJob.progress(), 0.001);
        assertTrue(retrievedJob.startedAt().isPresent());
        assertTrue(retrievedJob.completedAt().isPresent());
        assertNotNull(retrievedJob.executionNode());
        assertEquals(2, retrievedJob.retryCount());
        assertTrue(retrievedJob.result().isPresent());
        assertEquals("Test error",
                retrievedJob.result().get().errorDetail().get().message());
        assertEquals("Test stack trace",
                retrievedJob.result().get().errorDetail().get().stackTrace());
        assertEquals("TestException",
                retrievedJob.result().get().errorDetail().get().exceptionClass());
        assertEquals("Test stage",
                retrievedJob.result().get().errorDetail().get().processingStage());
        assertEquals(Collections.singletonMap("metaKey", "metaValue"),
                retrievedJob.result().get().metadata().get());
    }

    /**
     * Method to test: getJobs in PostgresJobQueue with pagination
     * Given Scenario: Multiple jobs are created and retrieved using pagination
     * ExpectedResult: Jobs are correctly paginated and retrieved in the expected order
     */
    @Test
    void test_getJobsPagination() throws JobQueueException {

        String queueName = "paginationTestQueue";
        int totalJobs = 25;
        int pageSize = 10;

        // Create jobs
        List<String> createdJobIds = new ArrayList<>();
        for (int i = 0; i < totalJobs; i++) {
            Map<String, Object> params = new HashMap<>();
            params.put("index", i);
            String jobId = jobQueue.createJob(queueName, params);
            createdJobIds.add(jobId);
        }

        // Test first page
        JobPaginatedResult page1 = jobQueue.getJobs(1, pageSize);
        assertEquals(pageSize, page1.jobs().size());
        assertEquals(totalJobs, page1.total());
        assertEquals(1, page1.page());
        assertEquals(pageSize, page1.pageSize());

        // Test second page
        JobPaginatedResult page2 = jobQueue.getJobs(2, pageSize);
        assertEquals(pageSize, page2.jobs().size());
        assertEquals(totalJobs, page2.total());
        assertEquals(2, page2.page());
        assertEquals(pageSize, page2.pageSize());

        // Test last page
        JobPaginatedResult page3 = jobQueue.getJobs(3, pageSize);
        assertEquals(5, page3.jobs().size());  // 25 total, 20 in first two pages, 5 in last
        assertEquals(totalJobs, page3.total());
        assertEquals(3, page3.page());
        assertEquals(pageSize, page3.pageSize());

        // Verify no overlap between pages
        Set<String> jobIdsPage1 = page1.jobs().stream().map(Job::id).collect(Collectors.toSet());
        Set<String> jobIdsPage2 = page2.jobs().stream().map(Job::id).collect(Collectors.toSet());
        Set<String> jobIdsPage3 = page3.jobs().stream().map(Job::id).collect(Collectors.toSet());

        assertEquals(pageSize, jobIdsPage1.size());
        assertEquals(pageSize, jobIdsPage2.size());
        assertEquals(5, jobIdsPage3.size());

        assertTrue(Collections.disjoint(jobIdsPage1, jobIdsPage2));
        assertTrue(Collections.disjoint(jobIdsPage1, jobIdsPage3));
        assertTrue(Collections.disjoint(jobIdsPage2, jobIdsPage3));

        // Verify all jobs are retrieved
        Set<String> allRetrievedJobIds = new HashSet<>();
        allRetrievedJobIds.addAll(jobIdsPage1);
        allRetrievedJobIds.addAll(jobIdsPage2);
        allRetrievedJobIds.addAll(jobIdsPage3);
        assertEquals(new HashSet<>(createdJobIds), allRetrievedJobIds);

        // Test invalid page
        JobPaginatedResult invalidPage = jobQueue.getJobs(10, pageSize);
        assertTrue(invalidPage.jobs().isEmpty());
        assertEquals(totalJobs, invalidPage.total());
        assertEquals(10, invalidPage.page());
        assertEquals(pageSize, invalidPage.pageSize());
    }

    /**
     * Method to test: hasJobBeenInState in PostgresJobQueue
     * Given Scenario: A job is created and its state is updated
     * ExpectedResult: The job's state history is correctly validated
     */
    @Test
    void test_hasJobBeenInState() throws JobQueueException {

        String queueName = "testQueue";
        String jobId = jobQueue.createJob(queueName, new HashMap<>());

        Job job = jobQueue.getJob(jobId);

        // Make sure it is validating properly the given states

        jobQueue.updateJobStatus(job.withState(JobState.RUNNING));
        assertTrue(jobQueue.hasJobBeenInState(jobId, JobState.RUNNING));

        assertFalse(jobQueue.hasJobBeenInState(jobId, JobState.CANCELED));

        jobQueue.updateJobStatus(job.withState(JobState.SUCCESS));
        assertTrue(jobQueue.hasJobBeenInState(jobId, JobState.SUCCESS));

        assertFalse(jobQueue.hasJobBeenInState(jobId, JobState.CANCELLING));

        jobQueue.updateJobStatus(job.withState(JobState.CANCELLING));
        assertTrue(jobQueue.hasJobBeenInState(jobId, JobState.CANCELLING));
    }

    /**
     * Helper method to clear all jobs from the database
     */
    private void clearJobs() {
        try {
            new DotConnect().setSQL("delete from job_history").loadResult();
            new DotConnect().setSQL("delete from job_queue").loadResult();
            new DotConnect().setSQL("delete from job").loadResult();
        } catch (DotDataException e) {
            Logger.error(this, "Error clearing jobs", e);
        }
    }

    /**
     * Method to test: getJobs with an owner in PostgresJobQueue
     * Given Scenario: two users each have jobs on the same queue in every kind of state
     * ExpectedResult: for every listing, narrowed to one user it holds exactly that user's jobs in
     * the listing's states, for the queue and across queues, and paging and the total reflect
     * them; without an owner it holds both users' jobs
     */
    @Test
    void test_getJobs_narrowedToOwner() throws JobQueueException {

        clearJobs();
        final String queueName = "testQueue";
        final List<JobState> states = List.of(JobState.PENDING, JobState.PENDING,
                JobState.PENDING, JobState.SUCCESS, JobState.CANCELED, JobState.FAILED,
                JobState.ABANDONED_PERMANENTLY);
        final Map<String, Map<String, JobState>> jobsByOwner = new HashMap<>();
        for (final String owner : List.of("owner-a", "owner-b")) {
            final Map<String, JobState> jobs = new HashMap<>();
            for (final JobState state : states) {
                final String jobId = jobQueue.createJob(queueName, Map.of("userId", owner));
                if (state != JobState.PENDING) {
                    jobQueue.updateJobStatus(jobQueue.getJob(jobId).withState(state));
                }
                jobs.put(jobId, state);
            }
            jobsByOwner.put(owner, jobs);
        }

        for (final JobListView view : JobListView.values()) {
            final Set<JobState> viewStates = view == JobListView.ALL
                    ? Set.of(JobState.values()) : Set.of(view.states());
            final Set<String> expected = jobsByOwner.get("owner-a").entrySet().stream()
                    .filter(entry -> viewStates.contains(entry.getValue()))
                    .map(Map.Entry::getKey).collect(Collectors.toSet());
            final long everyOwner = jobsByOwner.values().stream()
                    .flatMap(jobs -> jobs.values().stream()).filter(viewStates::contains).count();

            for (final String queue : Arrays.asList(queueName, null)) {
                final String label = view + " / " + queue;
                final Set<String> listed = new HashSet<>();
                for (int page = 1; page <= 4; page++) {
                    final JobPaginatedResult result =
                            jobQueue.getJobs(view, queue, "owner-a", page, 2);
                    assertEquals(expected.size(), result.total(), label);
                    result.jobs().forEach(job -> listed.add(job.id()));
                }
                assertEquals(expected, listed, label);
                assertEquals(everyOwner, jobQueue.getJobs(view, queue, null, 1, 50).total(),
                        label);
            }
        }
    }

    /**
     * Generates and returns the stack trace of the exception as a string. This is a derived value
     * and will be computed only when accessed.
     *
     * @param exception The exception for which to generate the stack trace.
     * @return A string representation of the exception's stack trace, or null if no exception is
     * present.
     */
    private String stackTrace(final Throwable exception) {
        if (exception != null) {
            return Arrays.stream(exception.getStackTrace())
                    .map(StackTraceElement::toString)
                    .reduce((a, b) -> a + "\n" + b)
                    .orElse("");
        }
        return null;
    }

}
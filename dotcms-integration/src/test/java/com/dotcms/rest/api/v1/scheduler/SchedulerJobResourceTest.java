package com.dotcms.rest.api.v1.scheduler;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.contentlet.business.web.UpdatePageTemplatePathJob;
import com.dotmarketing.quartz.CronScheduledTask;
import com.dotmarketing.quartz.DotJobStore;
import com.dotmarketing.quartz.JobNotFoundException;
import com.dotmarketing.quartz.QuartzUtils;
import com.dotmarketing.quartz.ScheduledTask;
import com.dotmarketing.quartz.job.ContentImportThread;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.SchedulerJobLocator;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.quartz.SchedulerException;
import org.quartz.SimpleTrigger;

/**
 * Integration tests for {@link SchedulerJobResource}, which saves the jobs people schedule from the
 * Scheduler portlet.
 */
public class SchedulerJobResourceTest {

    /** Fires only at 01:00 on 1 January 2099, so no job runs during the test. */
    private static final String NEVER = "0 0 1 1 1 ? 2099";

    /** A valid schedule that fires only in 2099, longer than the 80-character cron expression column. */
    private static final String TOO_LONG_CRON = java.util.stream.IntStream.range(0, 30)
            .mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(",")) + " 0 1 1 1 ? 2099";

    /** One character outside the Basic Multilingual Plane (U+1F600), which Java counts as two. */
    private static final String WIDE = new String(Character.toChars(0x1F600));

    /** A runnable class on the Scheduler form's list that takes no parameters. */
    private static final String LISTED = "com.dotmarketing.quartz.job.BinaryCleanupJob";

    /**
     * Classes on the Scheduler form's list, other than the content import job, that only CMS
     * Administrators may schedule: they do their work as the system user (or, for the two permission
     * jobs, would if they were given an asset), or empty the whole trash folder.
     */
    private static final List<String> ADMIN_ONLY_CLASSES = List.of(
            "com.dotmarketing.quartz.job.BinaryCleanupJob",
            "com.dotmarketing.quartz.job.CascadePermissionsJob",
            "com.dotmarketing.quartz.job.ContentFromEmailJob",
            "com.dotmarketing.quartz.job.ResetPermissionsJob",
            "com.dotmarketing.quartz.job.UsersToDeleteThread",
            "com.dotcms.enterprise.linkchecker.LinkCheckerJob");

    private static SchedulerJobResource resource;
    private static User jobsPortletUser;
    private static User noPortletUser;
    private static User admin;
    private static User otherAdmin;

    /** Users and layouts this class creates, removed once its tests have run. */
    private static final List<User> createdUsers = new ArrayList<>();
    private static final List<Layout> createdLayouts = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new SchedulerJobResource();
        jobsPortletUser = backendUser(PortletID.JOBS.toString());
        noPortletUser = backendUser();
        admin = APILocator.getUserAPI().loadUserById("dotcms.org.1");
        otherAdmin = backendUser(PortletID.JOBS.toString());
        APILocator.getRoleAPI().addRoleToUser(APILocator.getRoleAPI().loadCMSAdminRole(), otherAdmin);
    }

    /** Removes the users and layouts the tests created; each test removes the jobs it saves. */
    @AfterClass
    public static void cleanUp() {
        createdUsers.forEach(UserDataGen::remove);
        createdLayouts.forEach(layout -> Try.run(() -> APILocator.getLayoutAPI().removeLayout(layout))
                .onFailure(e -> Logger.warn(SchedulerJobResourceTest.class,
                        "Unable to remove the layout " + layout.getId() + ": " + e.getMessage())));
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a Scheduler portlet user who is not a CMS Administrator, and the content import job,
     * whose parameters are file paths on the server
     * Expected: 403, and no job is created
     */
    @Test
    public void test_createJob_contentImport_byNonAdmin_shouldBeRefused() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.FORBIDDEN, () -> resource.createJob(requestFor(jobsPortletUser),
                    new MockHttpResponse().response(), form(jobName, ContentImportThread.class.getName())));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a content import job saved by a CMS Administrator, saved again by a Scheduler portlet user
     * who is not a CMS Administrator
     * Expected: 403, and the job still runs as the administrator
     */
    @Test
    public void test_updateJob_contentImport_byNonAdmin_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    form(jobName, ContentImportThread.class.getName()));

            assertStatus(Response.Status.FORBIDDEN, () -> resource.updateJob(requestFor(jobsPortletUser),
                    new MockHttpResponse().response(), jobName, form(jobName, ContentImportThread.class.getName())));
            assertEquals(admin.getUserId(), saved(jobName).getProperties().get(ScheduledTask.SCHEDULED_BY_USER_ID));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a CMS Administrator and the content import job
     * Expected: the job is scheduled and runs as the administrator
     */
    @Test
    public void test_createJob_contentImport_byAdmin_shouldBeScheduled() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    form(jobName, ContentImportThread.class.getName()));

            final ScheduledTask job = saved(jobName);
            assertEquals(ContentImportThread.class.getName(), job.getJavaClassName());
            assertEquals(admin.getUserId(), job.getProperties().get(ScheduledTask.SCHEDULED_BY_USER_ID));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a Scheduler portlet user who is not a CMS Administrator, and each listed class that only
     * CMS Administrators may schedule
     * Expected: 403 with {@code message.Scheduler.javaClassNotAllowed}, and no job is created
     */
    @Test
    public void test_createJob_adminOnlyClass_byNonAdmin_shouldBeRefused() {
        for (final String javaClass : ADMIN_ONLY_CLASSES) {
            final String jobName = "scheduler-job-" + UUID.randomUUID();
            try {
                assertNotAllowed(javaClass, () -> resource.createJob(requestFor(jobsPortletUser),
                        new MockHttpResponse().response(), form(jobName, javaClass)));
                assertFalse(javaClass, exists(jobName));
            } finally {
                remove(jobName);
            }
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a job saved by a CMS Administrator, saved again by a Scheduler portlet user who is not a
     * CMS Administrator with each listed class that only CMS Administrators may schedule
     * Expected: 403 with {@code message.Scheduler.javaClassNotAllowed}, and the job keeps its class
     */
    @Test
    public void test_updateJob_adminOnlyClass_byNonAdmin_shouldBeRefused() throws Exception {
        for (final String javaClass : ADMIN_ONLY_CLASSES) {
            final String jobName = "scheduler-job-" + UUID.randomUUID();
            try {
                resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                        form(jobName, UpdatePageTemplatePathJob.class.getName()));

                assertNotAllowed(javaClass, () -> resource.updateJob(requestFor(jobsPortletUser),
                        new MockHttpResponse().response(), jobName, form(jobName, javaClass)));
                assertEquals(javaClass, UpdatePageTemplatePathJob.class.getName(), saved(jobName).getJavaClassName());
            } finally {
                remove(jobName);
            }
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob} and {@link SchedulerJobResource#updateJob}
     * Given: a CMS Administrator and each listed class that only CMS Administrators may schedule
     * Expected: the job is created and saved again with that class
     */
    @Test
    public void test_saveJob_adminOnlyClass_byAdmin_shouldBeScheduled() throws Exception {
        for (final String javaClass : ADMIN_ONLY_CLASSES) {
            final String jobName = "scheduler-job-" + UUID.randomUUID();
            try {
                resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                        form(jobName, javaClass));
                resource.updateJob(requestFor(admin), new MockHttpResponse().response(), jobName,
                        SchedulerJobForm.builder().from(form(jobName, javaClass))
                                .cronExpression("0 0 2 1 1 ? 2099").build());

                final ScheduledTask job = saved(jobName);
                assertEquals(javaClass, javaClass, job.getJavaClassName());
                assertEquals(javaClass, "0 0 2 1 1 ? 2099", ((CronScheduledTask) job).getCronExpression());
            } finally {
                remove(jobName);
            }
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a JSON body, read with the REST object mapper, whose {@code properties} is null
     * Expected: the body is accepted and the job is scheduled with no parameters other than the
     * user it runs as
     */
    @Test
    public void test_createJob_nullProperties_shouldBeScheduled() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            final SchedulerJobForm form = DotObjectMapperProvider.getInstance().getDefaultObjectMapper()
                    .readValue("{\"jobName\":\"" + jobName + "\",\"javaClass\":\"" + LISTED
                            + "\",\"cronExpression\":\"" + NEVER + "\",\"properties\":null}", SchedulerJobForm.class);

            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form);

            assertEquals(Map.of(ScheduledTask.SCHEDULED_BY_USER_ID, admin.getUserId()),
                    saved(jobName).getProperties());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a Scheduler portlet user who is not a CMS Administrator, and a class outside the list
     * the Scheduler form offers
     * Expected: 403, and no job is created
     */
    @Test
    public void test_createJob_classOutsideList_byNonAdmin_shouldBeRefused() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.FORBIDDEN, () -> resource.createJob(requestFor(jobsPortletUser),
                    new MockHttpResponse().response(), form(jobName, UpdatePageTemplatePathJob.class.getName())));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: an existing job, saved again by a Scheduler portlet user who is not a CMS Administrator
     * with a class outside the list
     * Expected: 403, and the job keeps its class
     */
    @Test
    public void test_updateJob_classOutsideList_byNonAdmin_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    form(jobName, LISTED));

            assertStatus(Response.Status.FORBIDDEN, () -> resource.updateJob(requestFor(jobsPortletUser),
                    new MockHttpResponse().response(), jobName, form(jobName, UpdatePageTemplatePathJob.class.getName())));
            assertEquals(LISTED, saved(jobName).getJavaClassName());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a CMS Administrator and a class outside the list the Scheduler form offers
     * Expected: the job is scheduled with that class
     */
    @Test
    public void test_createJob_classOutsideList_byAdmin_shouldBeScheduled() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(APILocator.getUserAPI().loadUserById("dotcms.org.1")),
                    new MockHttpResponse().response(), form(jobName, UpdatePageTemplatePathJob.class.getName()));

            assertEquals(UpdatePageTemplatePathJob.class.getName(), saved(jobName).getJavaClassName());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a CMS Administrator, a class from the list, and a
     * {@link ScheduledTask#SCHEDULED_BY_USER_ID} parameter naming another user
     * Expected: the job is scheduled, records the user who saved it, and keeps the other parameters
     */
    @Test
    public void test_createJob_listedClass_shouldRecordTheSavingUser() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            final SchedulerJobForm form = SchedulerJobForm.builder()
                    .from(form(jobName, LISTED))
                    .properties(Map.of("structure", "SomeType", ScheduledTask.SCHEDULED_BY_USER_ID, "another-user"))
                    .build();

            final SchedulerJobForm returned = resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(), form).getEntity();

            final Map<String, Object> properties = saved(jobName).getProperties();
            assertEquals(admin.getUserId(), properties.get(ScheduledTask.SCHEDULED_BY_USER_ID));
            assertEquals("SomeType", properties.get("structure"));
            assertEquals(Map.of("structure", "SomeType"), returned.properties());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: an existing job saved again by another CMS Administrator with a new cron expression
     * Expected: the job has the new cron expression and runs as the user who saved it last
     */
    @Test
    public void test_updateJob_listedClass_shouldSaveTheNewSettings() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    form(jobName, LISTED));

            resource.updateJob(requestFor(otherAdmin), new MockHttpResponse().response(), jobName,
                    SchedulerJobForm.builder().from(form(jobName, LISTED))
                            .cronExpression("0 0 2 1 1 ? 2099").build());

            final ScheduledTask job = saved(jobName);
            assertEquals("0 0 2 1 1 ? 2099", ((com.dotmarketing.quartz.CronScheduledTask) job).getCronExpression());
            assertEquals(otherAdmin.getUserId(), job.getProperties().get(ScheduledTask.SCHEDULED_BY_USER_ID));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a job name that is already taken
     * Expected: 409, and the existing job is left as it was
     */
    @Test
    public void test_createJob_existingName_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    form(jobName, LISTED));

            assertStatus(Response.Status.CONFLICT, () -> resource.createJob(requestFor(otherAdmin),
                    new MockHttpResponse().response(),
                    SchedulerJobForm.builder().from(form(jobName, LISTED))
                            .cronExpression("0 0 2 1 1 ? 2099").build()));
            assertEquals(NEVER, ((com.dotmarketing.quartz.CronScheduledTask) saved(jobName)).getCronExpression());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a job name that is taken by a job whose class no longer exists
     * Expected: 409 and the stored job is left as it was (Quartz's own lookup loads the class, so
     * the name check must not use it)
     */
    @Test
    public void test_createJob_nameTakenByJobWithMissingClass_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            storeMissingClass(jobName, SchedulerJobResource.USER_JOB_GROUP);
            final int rows = storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP);

            assertStatus(Response.Status.CONFLICT, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(), form(jobName, LISTED)));

            assertEquals(rows, storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP));
            assertEquals(MISSING_CLASS, SchedulerJobResource.storedJavaClass(jobName));
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a job whose class no longer exists, and a CMS Administrator who saves it with a class
     * that exists
     * Expected: the job is saved with the new class, so a broken job can be repaired
     */
    @Test
    public void test_updateJob_jobWithMissingClass_shouldBeRepairedByAdmin() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            storeMissingClass(jobName, SchedulerJobResource.USER_JOB_GROUP);

            resource.updateJob(requestFor(admin), new MockHttpResponse().response(), jobName,
                    form(jobName, LISTED));

            assertEquals(LISTED, SchedulerJobResource.storedJavaClass(jobName));
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a job stored with settings the form does not have: requests recovery and a job
     * listener
     * Expected: saving it from the form keeps those settings
     */
    @Test
    public void test_updateJob_shouldKeepSettingsTheFormDoesNotHave() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            final JobDetail stored = QuartzUtils.getScheduler()
                    .getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP);
            stored.setRequestsRecovery(true);
            stored.addJobListener("scheduler-test-listener");
            QuartzUtils.getScheduler().addJob(stored, true);

            resource.updateJob(requestFor(admin), new MockHttpResponse().response(), jobName,
                    form(jobName, LISTED));

            final JobDetail updated = QuartzUtils.getScheduler()
                    .getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP);
            assertTrue(updated.requestsRecovery());
            assertArrayEquals(new String[] {"scheduler-test-listener"}, updated.getJobListenerNames());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a job that requests recovery, has a job listener and whose class no longer exists
     * Expected: repairing it from the form keeps the recovery setting and the listener
     */
    @Test
    public void test_updateJob_jobWithMissingClass_shouldKeepRequestsRecovery() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            final JobDetail stored = QuartzUtils.getScheduler()
                    .getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP);
            stored.setRequestsRecovery(true);
            stored.addJobListener("scheduler-test-listener");
            QuartzUtils.getScheduler().addJob(stored, true);
            storeMissingClass(jobName, SchedulerJobResource.USER_JOB_GROUP);

            resource.updateJob(requestFor(admin), new MockHttpResponse().response(), jobName,
                    form(jobName, LISTED));

            final JobDetail repaired = QuartzUtils.getScheduler()
                    .getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP);
            assertTrue(repaired.requestsRecovery());
            assertArrayEquals(new String[] {"scheduler-test-listener"}, repaired.getJobListenerNames());
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#save} in create-only mode, the step
     * {@link SchedulerJobResource#createJob} takes after checking that the name is free
     * Given: a job stored under the name after that check, as a second create of the same name
     * running at the same time would store it
     * Expected: 409, and the stored job is left as it was
     */
    @Test
    public void test_save_createOnly_nameTakenAfterCheck_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(otherAdmin), new MockHttpResponse().response(),
                    form(jobName, LISTED));

            assertStatus(Response.Status.CONFLICT, () -> SchedulerJobResource.save(jobName,
                    SchedulerJobForm.builder().from(form(jobName, LISTED))
                            .cronExpression("0 0 2 1 1 ? 2099").build(),
                    admin, QuartzUtils.SaveMode.CREATE_ONLY));
            final ScheduledTask job = saved(jobName);
            assertEquals(NEVER, ((CronScheduledTask) job).getCronExpression());
            assertEquals(otherAdmin.getUserId(), job.getProperties().get(ScheduledTask.SCHEDULED_BY_USER_ID));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#save} in update-only mode, the step
     * {@link SchedulerJobResource#updateJob} takes after checking that the job exists
     * Given: the job is deleted after that check, as a delete running at the same time would delete it
     * Expected: 404, and the save does not create the job again
     */
    @Test
    public void test_save_updateOnly_jobDeletedAfterCheck_shouldBeNotFound() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            remove(jobName);

            assertStatus(Response.Status.NOT_FOUND, () -> SchedulerJobResource.save(jobName,
                    form(jobName, LISTED), admin, QuartzUtils.SaveMode.UPDATE_ONLY));
            assertNull(QuartzUtils.getScheduler().getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link DotJobStore#replaceJobAndTrigger} in update-only mode, the write
     * {@link SchedulerJobResource#updateJob} ends in
     * Given: a job and trigger for a name that has no job, as when a delete removed the job after
     * the caller looked it up
     * Expected: {@link JobNotFoundException}, and neither the job nor its trigger is stored
     */
    @Test
    public void test_replaceJobAndTrigger_updateOnly_missingJob_shouldStoreNothing() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            final JobDetail detail = new JobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP,
                    Class.forName(LISTED));
            final CronTrigger trigger = new CronTrigger(jobName + "_trigger", SchedulerJobResource.USER_JOB_GROUP,
                    jobName, SchedulerJobResource.USER_JOB_GROUP, NEVER);
            trigger.computeFirstFireTime(null);
            try {
                DotJobStore.getInstance().replaceJobAndTrigger(detail, trigger, true);
                fail("an update-only save of a missing job must not store it");
            } catch (final JobNotFoundException expected) {
                // nothing is stored
            }
            assertNull(QuartzUtils.getScheduler().getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP));
            assertNull(QuartzUtils.getScheduler().getTrigger(jobName + "_trigger", SchedulerJobResource.USER_JOB_GROUP));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a job name that does not exist
     * Expected: 404, and no job is created
     */
    @Test
    public void test_updateJob_missingJob_shouldBeNotFound() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.NOT_FOUND, () -> resource.updateJob(requestFor(jobsPortletUser),
                    new MockHttpResponse().response(), jobName, form(jobName, LISTED)));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: an invalid cron expression, and an end date before the start date
     * Expected: 400 for each, and no job is created
     */
    @Test
    public void test_createJob_invalidSettings_shouldBeRefused() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        final SchedulerJobForm valid = form(jobName, LISTED);
        try {
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(),
                    SchedulerJobForm.builder().from(valid).cronExpression("not a cron").build()));
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(),
                    SchedulerJobForm.builder().from(valid).startDate("2098-02-01 00:00").endDate("2098-01-01 00:00").build()));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a back-end user without the Scheduler portlet
     * Expected: the request is rejected, and no job is created
     */
    @Test
    public void test_createJob_withoutSchedulerPortlet_shouldBeRejected() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(noPortletUser), new MockHttpResponse().response(),
                    form(jobName, LISTED));
            fail("the request must be rejected");
        } catch (final SecurityException expected) {
            assertFalse(exists(jobName));
        } catch (final Exception e) {
            fail("unexpected " + e);
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: an existing job, and new settings whose cron expression only fires in a year that has
     * passed, so Quartz would refuse the trigger
     * Expected: 400, and the job keeps its description and parameters instead of taking the new
     * ones while keeping its old schedule
     */
    @Test
    public void test_updateJob_scheduleThatNeverFires_shouldLeaveJobUnchanged() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withJobDescription("before")
                            .withProperties(Map.of("kept", "1")));

            assertStatus(Response.Status.BAD_REQUEST, () -> resource.updateJob(requestFor(admin),
                    new MockHttpResponse().response(), jobName,
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withJobDescription("after")
                            .withCronExpression("0 0 1 1 1 ? 2020").withProperties(Map.of("new", "2"))));

            final ScheduledTask job = saved(jobName);
            assertEquals("before", job.getJobDescription());
            assertEquals("1", job.getProperties().get("kept"));
            assertFalse(job.getProperties().containsKey("new"));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob} and {@link SchedulerJobResource#updateJob}
     * Given: a job record in the User Job group that has no trigger
     * Expected: POST answers 409 and leaves the record alone; PUT saves it and gives it a trigger
     */
    @Test
    public void test_saveJob_jobWithoutTrigger_shouldBeUpdatable() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            final JobDetail detail = new JobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP,
                    Class.forName(LISTED));
            detail.setDurability(true);
            QuartzUtils.getScheduler().addJob(detail, false);
            assertFalse(exists(jobName));

            assertStatus(Response.Status.CONFLICT, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(), form(jobName, LISTED)));
            assertFalse(exists(jobName));

            resource.updateJob(requestFor(admin), new MockHttpResponse().response(), jobName,
                    form(jobName, LISTED));
            assertEquals(NEVER, ((CronScheduledTask) saved(jobName)).getCronExpression());
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: a 73-character job record in the User Job group that has no trigger, so the trigger
     * name made from it ({@code <name>_trigger}) does not fit the trigger table
     * Expected: 400 instead of a database error, and the record is still without a trigger
     */
    @Test
    public void test_updateJob_jobWithoutTriggerNameTooLongForTrigger_shouldBeRefused() throws Exception {
        final String jobName = ("scheduler-job-" + UUID.randomUUID() + "-".repeat(80)).substring(0, 73);
        try {
            final JobDetail detail = new JobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP,
                    Class.forName(LISTED));
            detail.setDurability(true);
            QuartzUtils.getScheduler().addJob(detail, false);

            assertStatus(Response.Status.BAD_REQUEST, () -> resource.updateJob(requestFor(admin),
                    new MockHttpResponse().response(), jobName, form(jobName, LISTED)));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: start dates that a lenient parser would accept: a day that does not exist, a valid
     * date followed by extra text, and signed years of more than four digits, the largest of which
     * does not fit a {@link java.util.Date}; and the text "null", which is not the same as no date
     * Expected: 400 for each, and no job is created
     */
    @Test
    public void test_createJob_invalidDate_shouldBeRefused() {
        for (final String startDate : List.of("2099-02-30 10:00", "2099-01-01 10:00 tomorrow",
                "+10000-01-01 10:00", "+999999999-12-31 23:59", "null")) {
            final String jobName = "scheduler-job-" + UUID.randomUUID();
            try {
                assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                        new MockHttpResponse().response(),
                        SchedulerJobForm.copyOf(form(jobName, LISTED)).withStartDate(startDate)));
                assertFalse(startDate, exists(jobName));
            } finally {
                remove(jobName);
            }
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a start time that does not exist in the server's time zone because the clocks move
     * forward at that moment (02:30 on 9 March 2098 in New York), and an hour later the same day
     * Expected: 400 for the skipped time instead of starting the job an hour later, and no job is
     * created; the existing time an hour later is accepted
     */
    @Test
    public void test_createJob_dateInDaylightSavingGap_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        final TimeZone serverZone = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withStartDate("2098-03-09 02:30")));
            assertFalse(exists(jobName));

            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withStartDate("2098-03-09 03:30"));
            assertTrue(exists(jobName));
        } finally {
            TimeZone.setDefault(serverZone);
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobLocator#getJobClassess} against
     * {@link SchedulerJobResource#ADMIN_ONLY_CLASSES}
     * Given: the classes the Scheduler form offers
     * Expected: every one of them needs a CMS Administrator, so none is open to other Scheduler
     * users; a class added to the list later fails here until it is placed deliberately
     */
    @Test
    public void test_jobClassList_shouldOpenNoClassToNonAdmins() {
        final List<String> open = SchedulerJobLocator.getJobClassess().stream()
                .filter(javaClass -> !SchedulerJobResource.ADMIN_ONLY_CLASSES.contains(javaClass))
                .collect(Collectors.toList());
        assertEquals("listed classes open to users who are not CMS Administrators", List.of(), open);
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a CMS Administrator and {@link com.dotmarketing.quartz.DotJob}, which is abstract, so
     * Quartz cannot run it
     * Expected: 400, and no job is created
     */
    @Test
    public void test_createJob_abstractClass_shouldBeRefused() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(), form(jobName, "com.dotmarketing.quartz.DotJob")));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: an administrator submits {@link com.dotmarketing.fixtask.FixTasksExecutor}, a Quartz job
     * whose only constructor is private, so Quartz cannot create it when the job fires
     * Expected: 400, and no job is created
     */
    @Test
    public void test_createJob_classWithoutPublicConstructor_shouldBeRefused() {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(),
                    form(jobName, "com.dotmarketing.fixtask.FixTasksExecutor")));
            assertFalse(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a 73-character job name, which fits the job table, while the trigger name made from it
     * ({@code <name>_trigger}) does not fit the trigger table; and a 72-character name, which fits both
     * Expected: 400 for the longer name and no job is created; the shorter name is scheduled
     */
    @Test
    public void test_createJob_nameTooLongForTrigger_shouldBeRefused() throws Exception {
        final String base = ("scheduler-job-" + UUID.randomUUID() + "-".repeat(80)).substring(0, 72);
        final String tooLong = base + "x";
        try {
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(), form(tooLong, LISTED)));
            assertNull(QuartzUtils.getScheduler().getJobDetail(tooLong, SchedulerJobResource.USER_JOB_GROUP));

            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(base, LISTED));
            assertTrue(exists(base));
        } finally {
            remove(tooLong);
            remove(base);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob} and {@link SchedulerJobResource#updateJob}
     * Given: a valid cron expression longer than the 80 characters the cron trigger table allows
     * Expected: 400 instead of a database error, and neither a new job nor a change to an existing one
     */
    @Test
    public void test_saveJob_cronExpressionTooLong_shouldBeRefused() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        final String existing = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withCronExpression(TOO_LONG_CRON)));
            assertFalse(exists(jobName));

            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(existing, LISTED));
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.updateJob(requestFor(admin),
                    new MockHttpResponse().response(), existing,
                    SchedulerJobForm.copyOf(form(existing, LISTED)).withCronExpression(TOO_LONG_CRON)));
            assertEquals(NEVER, ((CronScheduledTask) saved(existing)).getCronExpression());
        } finally {
            remove(jobName);
            remove(existing);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a description of 121 characters, one more than the description column allows; and one of
     * 120 characters outside the Basic Multilingual Plane, which Java counts as 240
     * Expected: 400 for the longer description and no job is created; the shorter one is scheduled
     */
    @Test
    public void test_createJob_descriptionLength_shouldBeCountedInCharacters() throws Exception {
        final String refusedName = "scheduler-job-" + UUID.randomUUID();
        final String savedName = "scheduler-job-" + UUID.randomUUID();
        try {
            assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                    new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(refusedName, LISTED)).withJobDescription("d".repeat(121))));
            assertFalse(exists(refusedName));

            final String description = WIDE.repeat(120);
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(savedName, LISTED)).withJobDescription(description));
            assertEquals(description, saved(savedName).getJobDescription());
        } finally {
            remove(refusedName);
            remove(savedName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a 72-character job name, half of whose characters are outside the Basic Multilingual
     * Plane, so Java counts it as 108
     * Expected: the job is scheduled, because the name and its trigger name fit the 80-character
     * columns, which count characters rather than Java's units
     */
    @Test
    public void test_createJob_nameOfWideCharacters_shouldBeScheduled() throws Exception {
        final String jobName = WIDE.repeat(36) + UUID.randomUUID().toString().substring(0, 36);
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            assertTrue(exists(jobName));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link QuartzUtils#scheduleTask}
     * Given: a new job whose valid cron expression is longer than the 80 characters the cron trigger
     * table allows, so the job can be stored but its trigger cannot
     * Expected: the save fails, and the job is not stored without its trigger, which would hide it
     * from the Scheduler portlet and block the name
     */
    @Test
    public void test_scheduleTask_newJobTriggerNotStored_shouldLeaveNoJob() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            QuartzUtils.scheduleTask(task(jobName, TOO_LONG_CRON, Map.of()));
            fail("the cron expression is longer than the cron trigger table allows");
        } catch (final SchedulerException expected) {
            assertNull(QuartzUtils.getScheduler().getJobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link QuartzUtils#scheduleTask}
     * Given: an existing job, saved again as another user with new parameters and a valid cron
     * expression longer than the 80 characters the cron trigger table allows
     * Expected: the save fails, and the job keeps its parameters, its schedule and the user it runs
     * as, instead of taking the new settings with its old schedule
     */
    @Test
    public void test_scheduleTask_existingJobTriggerNotStored_shouldLeaveJobUnchanged() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        final User otherUser = backendUser(PortletID.JOBS.toString());
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withProperties(Map.of("kept", "1")));
            try {
                QuartzUtils.scheduleTask(task(jobName, TOO_LONG_CRON, Map.of("new", "2",
                        ScheduledTask.SCHEDULED_BY_USER_ID, otherUser.getUserId())));
                fail("the cron expression is longer than the cron trigger table allows");
            } catch (final SchedulerException expected) {
                // the job must be left as it was
            }

            final ScheduledTask job = saved(jobName);
            assertEquals(NEVER, ((com.dotmarketing.quartz.CronScheduledTask) job).getCronExpression());
            assertEquals("1", job.getProperties().get("kept"));
            assertFalse(job.getProperties().containsKey("new"));
            assertEquals(admin.getUserId(), job.getProperties().get(ScheduledTask.SCHEDULED_BY_USER_ID));
        } finally {
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a start time that occurs twice in the server's time zone because the clocks go back at
     * that moment (01:30 on 2 November 2098 in New York)
     * Expected: the job starts at the second occurrence (06:30 UTC), as the Scheduler form's earlier
     * date parsing read it, so saving a job unchanged does not move its start an hour earlier
     */
    @Test
    public void test_createJob_dateInDaylightSavingOverlap_shouldUseSecondOccurrence() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        final TimeZone serverZone = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    SchedulerJobForm.copyOf(form(jobName, LISTED)).withStartDate("2098-11-02 01:30"));
            assertEquals(java.time.Instant.parse("2098-11-02T06:30:00Z"),
                    saved(jobName).getStartDate().toInstant());
        } finally {
            TimeZone.setDefault(serverZone);
            remove(jobName);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a job with a cron trigger saved by a CMS Administrator, deleted by a CMS Administrator
     * Expected: the job, its trigger and its cron trigger row are gone
     */
    @Test
    public void test_deleteJob_byAdmin_shouldRemoveJobAndTrigger() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            assertTrue(storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP) > 0);

            resource.deleteJob(requestFor(admin), new MockHttpResponse().response(), jobName);

            assertEquals(0, storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP));
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a job with a simple (not cron) trigger in the User Job group, deleted by a CMS Administrator
     * Expected: the job, its trigger and its simple trigger row are gone
     */
    @Test
    public void test_deleteJob_simpleTrigger_shouldRemoveJobAndTrigger() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            final JobDetail detail = new JobDetail(jobName, SchedulerJobResource.USER_JOB_GROUP,
                    Class.forName(LISTED));
            final SimpleTrigger trigger = new SimpleTrigger(jobName + "_trigger",
                    SchedulerJobResource.USER_JOB_GROUP, jobName, SchedulerJobResource.USER_JOB_GROUP,
                    java.util.Date.from(java.time.Instant.parse("2099-01-01T01:00:00Z")), null, 0, 0L);
            QuartzUtils.getScheduler().scheduleJob(detail, trigger);
            assertTrue(storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP) > 0);

            resource.deleteJob(requestFor(admin), new MockHttpResponse().response(), jobName);

            assertEquals(0, storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP));
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a job with a trigger whose stored class no longer exists, as after an upgrade removed
     * the class, deleted by a CMS Administrator
     * Expected: the job and its trigger rows are gone; Quartz's own delete cannot remove such a
     * job because it loads the class first
     */
    @Test
    public void test_deleteJob_classNoLongerExists_shouldRemoveJobAndTrigger() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            storeMissingClass(jobName, SchedulerJobResource.USER_JOB_GROUP);

            resource.deleteJob(requestFor(admin), new MockHttpResponse().response(), jobName);

            assertEquals(0, storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP));
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a Scheduler portlet user who is not a CMS Administrator, and jobs whose class only CMS
     * Administrators may schedule, is outside the Scheduler form's list, or no longer exists
     * Expected: 403 with {@code message.Scheduler.deleteNotAllowed} for each, and every job is kept
     */
    @Test
    public void test_deleteJob_byNonAdmin_shouldBeRefused() throws Exception {
        final String adminOnly = "scheduler-job-" + UUID.randomUUID();
        final String outsideList = "scheduler-job-" + UUID.randomUUID();
        final String missingClass = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(adminOnly, LISTED));
            resource.createJob(requestFor(admin), new MockHttpResponse().response(),
                    form(outsideList, UpdatePageTemplatePathJob.class.getName()));
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(missingClass, LISTED));
            storeMissingClass(missingClass, SchedulerJobResource.USER_JOB_GROUP);

            for (final String jobName : List.of(adminOnly, outsideList, missingClass)) {
                try {
                    resource.deleteJob(requestFor(jobsPortletUser), new MockHttpResponse().response(), jobName);
                    fail(jobName + ": expected 403");
                } catch (final WebApplicationException e) {
                    assertEquals(jobName, Response.Status.FORBIDDEN.getStatusCode(), e.getResponse().getStatus());
                    assertEquals(jobName, "message.Scheduler.deleteNotAllowed",
                            ((ResponseEntityView<?>) e.getResponse().getEntity()).getErrors().get(0).getErrorCode());
                }
                assertTrue(jobName, storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP) > 0);
            }
        } finally {
            purge(adminOnly, SchedulerJobResource.USER_JOB_GROUP);
            purge(outsideList, SchedulerJobResource.USER_JOB_GROUP);
            purge(missingClass, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a job name that exists only in a group other than User Job, deleted by a CMS Administrator
     * Expected: 404, and that job is still there
     */
    @Test
    public void test_deleteJob_nameInAnotherGroupOnly_shouldBeNotFound() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        final String otherGroup = "scheduler-test-group";
        try {
            final JobDetail detail = new JobDetail(jobName, otherGroup, Class.forName(LISTED));
            detail.setDurability(true);
            QuartzUtils.getScheduler().addJob(detail, false);

            assertStatus(Response.Status.NOT_FOUND, () -> resource.deleteJob(requestFor(admin),
                    new MockHttpResponse().response(), jobName));
            assertTrue(storedRows(jobName, otherGroup) > 0);
        } finally {
            purge(jobName, otherGroup);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a job name that does not exist, and no job name at all
     * Expected: 404 for each
     */
    @Test
    public void test_deleteJob_missingJob_shouldBeNotFound() {
        assertStatus(Response.Status.NOT_FOUND, () -> resource.deleteJob(requestFor(admin),
                new MockHttpResponse().response(), "scheduler-job-" + UUID.randomUUID()));
        assertStatus(Response.Status.NOT_FOUND, () -> resource.deleteJob(requestFor(admin),
                new MockHttpResponse().response(), null));
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: a back-end user without the Scheduler portlet
     * Expected: the request is rejected, and the job is kept
     */
    @Test
    public void test_deleteJob_withoutSchedulerPortlet_shouldBeRejected() throws Exception {
        final String jobName = "scheduler-job-" + UUID.randomUUID();
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form(jobName, LISTED));
            try {
                resource.deleteJob(requestFor(noPortletUser), new MockHttpResponse().response(), jobName);
                fail("the request must be rejected");
            } catch (final SecurityException expected) {
                assertTrue(storedRows(jobName, SchedulerJobResource.USER_JOB_GROUP) > 0);
            }
        } finally {
            purge(jobName, SchedulerJobResource.USER_JOB_GROUP);
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}
     * Given: a job named with the text "null", which Quartz accepts as a name
     * Expected: the job is created
     */
    @Test
    public void test_createJob_nameNull_shouldBeScheduled() throws Exception {
        try {
            resource.createJob(requestFor(admin), new MockHttpResponse().response(), form("null", LISTED));
            assertTrue("the job must be created", exists("null"));
        } finally {
            remove("null");
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#updateJob}
     * Given: an existing job named with the text "null"
     * Expected: the update is applied
     */
    @Test
    public void test_updateJob_nameNull_shouldSaveTheNewSettings() throws Exception {
        try {
            QuartzUtils.scheduleTask(task("null", NEVER, Map.of()));

            resource.updateJob(requestFor(admin), new MockHttpResponse().response(), "null",
                    SchedulerJobForm.builder().from(form("null", LISTED))
                            .cronExpression("0 0 2 1 1 ? 2099").build());

            assertEquals("0 0 2 1 1 ? 2099",
                    ((com.dotmarketing.quartz.CronScheduledTask) saved("null")).getCronExpression());
        } finally {
            remove("null");
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#deleteJob}
     * Given: an existing job named with the text "null"
     * Expected: the job is deleted
     */
    @Test
    public void test_deleteJob_nameNull_shouldRemoveJob() throws Exception {
        try {
            QuartzUtils.scheduleTask(task("null", NEVER, Map.of()));

            resource.deleteJob(requestFor(admin), new MockHttpResponse().response(), "null");

            assertFalse("the job must be deleted", exists("null"));
        } finally {
            remove("null");
        }
    }

    /**
     * Method to test: {@link SchedulerJobResource#createJob}, {@link SchedulerJobResource#updateJob}
     * and {@link SchedulerJobResource#deleteJob}
     * Given: a job name that is blank, which Quartz refuses as a name
     * Expected: 400 to create, 404 to update and to delete, and nothing is saved
     */
    @Test
    public void test_blankJobName_shouldBeRefused() {
        for (final String blank : new String[] {"", " ", "   "}) {
            try {
                assertStatus(Response.Status.BAD_REQUEST, () -> resource.createJob(requestFor(admin),
                        new MockHttpResponse().response(), form(blank, LISTED)));
                assertStatus(Response.Status.NOT_FOUND, () -> resource.updateJob(requestFor(admin),
                        new MockHttpResponse().response(), blank, form(blank, LISTED)));
                assertStatus(Response.Status.NOT_FOUND, () -> resource.deleteJob(requestFor(admin),
                        new MockHttpResponse().response(), blank));
            } finally {
                remove(blank);
            }
        }
    }

    private static SchedulerJobForm form(final String jobName, final String javaClass) {
        return SchedulerJobForm.builder()
                .jobName(jobName)
                .javaClass(javaClass)
                .cronExpression(NEVER)
                .build();
    }

    /** A job in the Scheduler portlet's group, as {@link SchedulerJobResource} would save it. */
    private static CronScheduledTask task(final String jobName, final String cronExpression,
            final Map<String, Object> properties) {
        final CronScheduledTask task = new CronScheduledTask();
        task.setJobName(jobName);
        task.setJobGroup(SchedulerJobResource.USER_JOB_GROUP);
        task.setJavaClassName(LISTED);
        task.setProperties(new java.util.HashMap<>(properties));
        task.setCronExpression(cronExpression);
        return task;
    }

    private interface Call {
        Object run() throws Exception;
    }

    private static void assertStatus(final Response.Status status, final Call call) {
        try {
            call.run();
            fail("expected " + status);
        } catch (final WebApplicationException e) {
            assertEquals(status.getStatusCode(), e.getResponse().getStatus());
        } catch (final Exception e) {
            fail("expected " + status + " but got " + e);
        }
    }

    /** Asserts the call is refused with 403 and the message that only an administrator may use the class. */
    private static void assertNotAllowed(final String javaClass, final Call call) {
        try {
            call.run();
            fail(javaClass + ": expected 403");
        } catch (final WebApplicationException e) {
            assertEquals(javaClass, Response.Status.FORBIDDEN.getStatusCode(), e.getResponse().getStatus());
            final ResponseEntityView<?> entity = (ResponseEntityView<?>) e.getResponse().getEntity();
            assertEquals(javaClass, "message.Scheduler.javaClassNotAllowed",
                    entity.getErrors().get(0).getErrorCode());
        } catch (final Exception e) {
            fail(javaClass + ": expected 403 but got " + e);
        }
    }

    private static boolean exists(final String jobName) {
        return !tasks(jobName).isEmpty();
    }

    private static ScheduledTask saved(final String jobName) {
        final List<ScheduledTask> tasks = tasks(jobName);
        assertTrue("the job " + jobName + " must exist", !tasks.isEmpty());
        return tasks.get(0);
    }

    private static List<ScheduledTask> tasks(final String jobName) {
        try {
            return QuartzUtils.getStandardScheduledTask(jobName, SchedulerJobResource.USER_JOB_GROUP);
        } catch (final SchedulerException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A class name that does not exist, stored as a job's class to stand for one removed by an upgrade. */
    private static final String MISSING_CLASS = "com.dotmarketing.quartz.job.NoLongerExistingJob";

    /** Stores {@link #MISSING_CLASS} as the job's class, as an upgrade that removed the class would leave it. */
    private static void storeMissingClass(final String jobName, final String jobGroup) throws DotDataException {
        try {
            new DotConnect()
                    .setSQL("UPDATE qrtz_excl_job_details SET job_class_name = ? WHERE job_name = ? AND job_group = ?")
                    .addParam(MISSING_CLASS).addParam(jobName).addParam(jobGroup)
                    .loadResult();
        } finally {
            DbConnectionFactory.closeSilently();
        }
    }

    /**
     * Counts the rows the scheduler keeps for a job: the job, its triggers and their cron and simple
     * trigger rows (a test job's trigger is named {@code <name>_trigger}).
     */
    private static int storedRows(final String jobName, final String jobGroup) throws DotDataException {
        try {
            final String trigger = jobName + "_trigger";
            return new DotConnect().setSQL("SELECT job_name FROM qrtz_excl_job_details WHERE job_name = ? AND job_group = ?")
                    .addParam(jobName).addParam(jobGroup).loadObjectResults().size()
                    + new DotConnect().setSQL("SELECT trigger_name FROM qrtz_excl_triggers WHERE job_name = ? AND job_group = ?")
                    .addParam(jobName).addParam(jobGroup).loadObjectResults().size()
                    + new DotConnect().setSQL("SELECT trigger_name FROM qrtz_excl_cron_triggers WHERE trigger_name = ? AND trigger_group = ?")
                    .addParam(trigger).addParam(jobGroup).loadObjectResults().size()
                    + new DotConnect().setSQL("SELECT trigger_name FROM qrtz_excl_simple_triggers WHERE trigger_name = ? AND trigger_group = ?")
                    .addParam(trigger).addParam(jobGroup).loadObjectResults().size();
        } finally {
            DbConnectionFactory.closeSilently();
        }
    }

    /** Deletes every row a test left for a job, including one whose class no longer loads. */
    private static void purge(final String jobName, final String jobGroup) throws DotDataException {
        try {
            final String trigger = jobName + "_trigger";
            new DotConnect().setSQL("DELETE FROM qrtz_excl_cron_triggers WHERE trigger_name = ? AND trigger_group = ?")
                    .addParam(trigger).addParam(jobGroup).loadResult();
            new DotConnect().setSQL("DELETE FROM qrtz_excl_simple_triggers WHERE trigger_name = ? AND trigger_group = ?")
                    .addParam(trigger).addParam(jobGroup).loadResult();
            new DotConnect().setSQL("DELETE FROM qrtz_excl_triggers WHERE job_name = ? AND job_group = ?")
                    .addParam(jobName).addParam(jobGroup).loadResult();
            new DotConnect().setSQL("DELETE FROM qrtz_excl_job_listeners WHERE job_name = ? AND job_group = ?")
                    .addParam(jobName).addParam(jobGroup).loadResult();
            new DotConnect().setSQL("DELETE FROM qrtz_excl_job_details WHERE job_name = ? AND job_group = ?")
                    .addParam(jobName).addParam(jobGroup).loadResult();
        } finally {
            DbConnectionFactory.closeSilently();
        }
    }

    private static void remove(final String jobName) {
        try {
            QuartzUtils.removeJob(jobName, SchedulerJobResource.USER_JOB_GROUP);
        } catch (final Exception e) {
            // nothing to remove
        }
    }

    private static HttpServletRequest requestFor(final User user) {
        final HttpServletRequest request = new MockHeaderRequest(new MockSessionRequest(
                new MockAttributeRequest(new MockHttpRequestIntegrationTest("localhost", "/").request())
                        .request()).request());
        request.getSession().setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
        request.getSession().setAttribute(com.liferay.portal.util.WebKeys.USER, user);
        return request;
    }

    private static User backendUser(final String... portletIds) throws Exception {
        final RoleAPI roleAPI = APILocator.getRoleAPI();
        final User user = new UserDataGen().roles(roleAPI.loadBackEndUserRole()).nextPersisted();
        createdUsers.add(user);
        if (portletIds.length > 0) {
            final Layout layout = new LayoutDataGen().portletIds(portletIds).nextPersisted();
            createdLayouts.add(layout);
            roleAPI.addLayoutToRole(layout, roleAPI.getUserRole(user));
        }
        return user;
    }
}

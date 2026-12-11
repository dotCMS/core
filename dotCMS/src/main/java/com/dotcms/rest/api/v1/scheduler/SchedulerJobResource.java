package com.dotcms.rest.api.v1.scheduler;

import com.dotcms.enterprise.linkchecker.LinkCheckerJob;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.ResponseEntityBooleanView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.quartz.CronScheduledTask;
import com.dotmarketing.quartz.JobNotFoundException;
import com.dotmarketing.quartz.QuartzUtils;
import com.dotmarketing.quartz.ScheduledTask;
import com.dotmarketing.quartz.job.BinaryCleanupJob;
import com.dotmarketing.quartz.job.CascadePermissionsJob;
import com.dotmarketing.quartz.job.ContentFromEmailJob;
import com.dotmarketing.quartz.job.ContentImportThread;
import com.dotmarketing.quartz.job.ResetPermissionsJob;
import com.dotmarketing.quartz.job.UsersToDeleteThread;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.SchedulerJobLocator;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.control.Try;
import java.lang.reflect.Modifier;
import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import org.quartz.CronTrigger;
import org.quartz.Job;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.SchedulerException;
import org.apache.commons.lang3.StringUtils;

/**
 * Saves and deletes the jobs people schedule from the Scheduler portlet, in its {@code User Job}
 * group. The caller needs the Scheduler portlet. A job class must come from the list the Scheduler
 * form offers ({@link SchedulerJobLocator#getJobClassess()}) and not be one of
 * {@link #ADMIN_ONLY_CLASSES}, unless the caller is a CMS Administrator; deleting a job follows the
 * same rule for the job's stored class.
 */
@Path("/v1/scheduler/jobs")
@Tag(name = "Scheduler", description = "Jobs scheduled from the Scheduler portlet")
public class SchedulerJobResource {

    /** The group the Scheduler portlet lists and saves people's jobs in. */
    static final String USER_JOB_GROUP = "User Job";

    /**
     * Classes on the Scheduler form's list that only CMS Administrators may schedule, because they do
     * their work with more access than the user who saves the job has:
     * <ul>
     *     <li>{@link ContentImportThread} takes file paths on the server as parameters: it reads the
     *     files under {@code path}, writes result files under {@code logpath}, and moves each imported
     *     file aside.</li>
     *     <li>{@link ContentFromEmailJob} creates content from the configured mailboxes as the system
     *     user.</li>
     *     <li>{@link LinkCheckerJob} reads all content as the system user, records its broken links and
     *     can email the content's last editors.</li>
     *     <li>{@link UsersToDeleteThread} deactivates the users queued for deletion as the system
     *     user.</li>
     *     <li>{@link CascadePermissionsJob} and {@link ResetPermissionsJob} change permissions as the
     *     system user. They take their asset from the internal job that queues them, so a copy saved
     *     here does nothing today, but they are kept from Scheduler users in case that changes.</li>
     *     <li>{@link BinaryCleanupJob} empties the whole trash folder each time it runs, including files
     *     moved there a moment earlier, besides removing temporary files past their configured age.</li>
     * </ul>
     * That is every class on the list, so in practice only CMS Administrators can schedule a job.
     */
    public static final Set<String> ADMIN_ONLY_CLASSES = Set.of(
            BinaryCleanupJob.class.getName(),
            ContentImportThread.class.getName(),
            ContentFromEmailJob.class.getName(),
            LinkCheckerJob.class.getName(),
            UsersToDeleteThread.class.getName(),
            CascadePermissionsJob.class.getName(),
            ResetPermissionsJob.class.getName());

    /**
     * The whole value must match, and dates that do not exist (such as February 30) are refused. The
     * year takes exactly four digits: a signed year such as +999999999 does not fit a {@link Date}.
     */
    private static final DateTimeFormatter DATE_FORMAT = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4)
            .appendPattern("-MM-dd HH:mm")
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    /** Quartz's job and trigger name columns, in characters. */
    private static final int NAME_LIMIT = 80;

    /** Quartz's cron expression column, in characters. */
    private static final int CRON_EXPRESSION_LIMIT = 80;

    /** Quartz's job and trigger description columns, in characters. */
    private static final int DESCRIPTION_LIMIT = 120;

    private final WebResource webResource = new WebResource();

    /**
     * Schedules a new job in the {@code User Job} group.
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @param form     the job to schedule
     * @return the saved job
     * @throws DotDataException when the caller's roles cannot be read
     */
    @POST
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
            operationId = "createSchedulerJob",
            summary = "Schedule a job",
            description = "Schedules a new job in the Scheduler portlet's User Job group. The caller "
                    + "needs the Scheduler portlet. Users who are not CMS Administrators can only "
                    + "schedule a class from the list the Scheduler form offers, and not one of the "
                    + "classes that work with more access than the saving user has: the content import "
                    + "job (ContentImportThread), whose parameters are file paths on the server, "
                    + "BinaryCleanupJob, which empties the whole trash folder, and "
                    + "ContentFromEmailJob, LinkCheckerJob, UsersToDeleteThread, CascadePermissionsJob "
                    + "and ResetPermissionsJob, which act as the system user. Every class on that list "
                    + "is one of these, so in practice only CMS Administrators can schedule a job. "
                    + "The job records the user who saved it, and the content import job runs as that user.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Job scheduled",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntitySchedulerJobView.class))),
                    @ApiResponse(responseCode = "400", description = "A required value is missing, "
                            + "the job name is longer than 72 characters, the cron expression "
                            + "longer than 80 or the description longer than 120, "
                            + "or the cron expression, dates or class are not valid",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "Not authenticated as a back-end "
                            + "user, or the user lacks the Scheduler portlet",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The caller is not a CMS "
                            + "Administrator and chose a class outside the list, or one only CMS "
                            + "Administrators may schedule",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "409", description = "A job with this name already exists",
                            content = @Content(mediaType = "application/json"))
            })
    public ResponseEntitySchedulerJobView createJob(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @RequestBody(description = "The job to schedule", required = true,
                    content = @Content(schema = @Schema(implementation = SchedulerJobForm.class)))
            final SchedulerJobForm form) throws DotDataException {

        final User user = init(request, response);
        final String jobName = form == null ? null : form.jobName();
        // Quartz names the trigger <name>_trigger, and both names must fit an 80-character column
        if (StringUtils.isBlank(jobName) || characters(jobName + "_trigger") > NAME_LIMIT) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidJobName");
        }
        // An early answer only: the create-only save is what keeps a concurrent create from overwriting
        if (exists(jobName, user)) {
            throw refused(Response.Status.CONFLICT, user, "message.Scheduler.jobAlreadyExists");
        }
        return save(jobName, form, user, QuartzUtils.SaveMode.CREATE_ONLY);
    }

    /**
     * Saves an existing job in the {@code User Job} group with new settings.
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @param jobName  the name of the job to update
     * @param form     the job's new settings
     * @return the saved job
     * @throws DotDataException when the caller's roles cannot be read
     */
    @PUT
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
            operationId = "updateSchedulerJob",
            summary = "Update a scheduled job",
            description = "Saves an existing job in the Scheduler portlet's User Job group with new "
                    + "settings. The job is named in the jobName query parameter, so names with "
                    + "characters a URL path refuses, such as ';', can be updated. The same checks as "
                    + "scheduling a job apply, and the job then records the user who saved it.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Job saved",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntitySchedulerJobView.class))),
                    @ApiResponse(responseCode = "400", description = "A required value is missing, "
                            + "the job name is longer than 72 characters, the cron expression "
                            + "longer than 80 or the description longer than 120, "
                            + "or the cron expression, dates or class are not valid",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "Not authenticated as a back-end "
                            + "user, or the user lacks the Scheduler portlet",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The caller is not a CMS "
                            + "Administrator and chose a class outside the list, or one only CMS "
                            + "Administrators may schedule",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "No job with this name in the User Job group",
                            content = @Content(mediaType = "application/json"))
            })
    public ResponseEntitySchedulerJobView updateJob(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "The name of the job to update", required = true)
            @QueryParam("jobName") final String jobName,
            @RequestBody(description = "The job's new settings", required = true,
                    content = @Content(schema = @Schema(implementation = SchedulerJobForm.class)))
            final SchedulerJobForm form) throws DotDataException {

        final User user = init(request, response);
        // An early answer only: the update-only save is what keeps a concurrent delete from being undone
        if (StringUtils.isBlank(jobName) || !exists(jobName, user)) {
            throw refused(Response.Status.NOT_FOUND, user, "message.Scheduler.jobNotFound");
        }
        // A job record without a trigger may have a name too long for the trigger Quartz creates
        if (characters(jobName + "_trigger") > NAME_LIMIT) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidJobName");
        }
        return save(jobName, form, user, QuartzUtils.SaveMode.UPDATE_ONLY);
    }

    /**
     * Deletes a job in the {@code User Job} group, with its triggers. The caller needs the Scheduler
     * portlet, and must be a CMS Administrator unless the job's stored class is one a user who is not
     * an administrator may schedule. The class is read from the job table rather than loaded, so a
     * job whose class no longer exists can be judged (it is outside the list, so it needs an
     * administrator) and deleted.
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @param jobName  the name of the job to delete
     * @return {@code true} once the job is deleted
     * @throws DotDataException when the job or the caller's roles cannot be read
     */
    @DELETE
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
            operationId = "deleteSchedulerJob",
            summary = "Delete a scheduled job",
            description = "Deletes a job in the Scheduler portlet's User Job group, with its triggers. "
                    + "The job is named in the jobName query parameter. The caller needs the Scheduler "
                    + "portlet, and must be a CMS Administrator unless the job's class is one that users "
                    + "who are not administrators may schedule; a job whose class no longer exists needs "
                    + "an administrator, and can be deleted. Jobs in other groups are not deleted here.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Job deleted",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityBooleanView.class))),
                    @ApiResponse(responseCode = "401", description = "Not authenticated as a back-end "
                            + "user, or the user lacks the Scheduler portlet",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The caller is not a CMS "
                            + "Administrator and the job's class needs one",
                            content = @Content(mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "No job with this name in the User Job group",
                            content = @Content(mediaType = "application/json"))
            })
    public ResponseEntityBooleanView deleteJob(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "The name of the job to delete", required = true)
            @QueryParam("jobName") final String jobName) throws DotDataException {

        final User user = init(request, response);
        final String javaClass;
        try {
            javaClass = StringUtils.isBlank(jobName) ? null : storedJavaClass(jobName);
        } catch (final DotDataException e) {
            // The cause can carry database details, so it goes to the log and not the response
            Logger.error(SchedulerJobResource.class, "Unable to look up the job " + jobName + " for deletion", e);
            throw refused(Response.Status.INTERNAL_SERVER_ERROR, user, "message.Scheduler.deleteFailed");
        }
        if (javaClass == null) {
            throw refused(Response.Status.NOT_FOUND, user, "message.Scheduler.jobNotFound");
        }
        if (!mayUseClass(javaClass, user)) {
            throw refused(Response.Status.FORBIDDEN, user, "message.Scheduler.deleteNotAllowed");
        }
        final boolean removed;
        try {
            removed = QuartzUtils.removeJobAndTriggers(jobName, USER_JOB_GROUP);
        } catch (final SchedulerException e) {
            // The cause can carry database details, so it goes to the log and not the response
            Logger.error(SchedulerJobResource.class, "Unable to delete the job " + jobName, e);
            throw refused(Response.Status.INTERNAL_SERVER_ERROR, user, "message.Scheduler.deleteFailed");
        }
        if (!removed) {
            // Another request deleted the job after this one read it
            throw refused(Response.Status.NOT_FOUND, user, "message.Scheduler.jobNotFound");
        }
        Logger.info(SchedulerJobResource.class,
                "User " + user.getUserId() + " deleted the Scheduler job " + jobName);
        return new ResponseEntityBooleanView(true);
    }

    /**
     * Reads the class name stored for a job in the User Job group from the job table, without
     * loading the class, so a job whose class no longer exists can still be judged.
     *
     * @param jobName the job's name
     * @return the stored class name, or {@code null} when the group has no job with this name
     * @throws DotDataException when the job table cannot be read
     */
    @CloseDBIfOpened
    static String storedJavaClass(final String jobName) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT job_class_name FROM qrtz_excl_job_details WHERE job_name = ? AND job_group = ?")
                .addParam(jobName)
                .addParam(USER_JOB_GROUP)
                .loadObjectResults();
        return rows.isEmpty() ? null : (String) rows.get(0).get("job_class_name");
    }

    /**
     * Tells whether the user may save or delete a job of this class: a class on the Scheduler form's
     * list that is not in {@link #ADMIN_ONLY_CLASSES} is open to every Scheduler user, and any other
     * class needs a CMS Administrator.
     *
     * @param javaClass the job's class name
     * @param user      the caller
     * @return {@code true} when the user may save or delete the job
     * @throws DotDataException when the caller's roles cannot be read
     */
    private static boolean mayUseClass(final String javaClass, final User user) throws DotDataException {
        return (SchedulerJobLocator.getJobClassess().contains(javaClass) && !ADMIN_ONLY_CLASSES.contains(javaClass))
                || APILocator.getUserAPI().isCMSAdmin(user);
    }

    private User init(final HttpServletRequest request, final HttpServletResponse response) {
        return new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requiredPortlet(PortletID.JOBS.toString())
                .init()
                .getUser();
    }

    /**
     * Tells whether the User Job group has a job record with this name. A record that lost its
     * trigger still counts, so it can be saved again with PUT and is not overwritten by POST, and
     * so does one whose class no longer exists: the record is read from the job table without
     * loading the class, which Quartz's own lookup would do.
     * A storage failure answers with a generic message; the details go to the log only.
     *
     * @param jobName the job name to look up
     * @param user the caller, whose language the error message uses
     * @return {@code true} when the User Job group has a job with this name
     */
    private static boolean exists(final String jobName, final User user) {
        try {
            return storedJavaClass(jobName) != null;
        } catch (final DotDataException e) {
            Logger.error(SchedulerJobResource.class, "Unable to read the job " + jobName, e);
            throw refused(Response.Status.INTERNAL_SERVER_ERROR, user, "message.Scheduler.saveFailed");
        }
    }

    /**
     * Checks the job's settings and schedules it under the given name, recording the saving user
     * under {@link ScheduledTask#SCHEDULED_BY_USER_ID} so jobs that act on content run with that
     * user's permissions.
     *
     * @param jobName    the name to save the job under
     * @param form       the job's settings
     * @param user       the {@link User} saving the job, whom the job then runs as
     * @param mode       {@link QuartzUtils.SaveMode#CREATE_ONLY} to only create a new job: a job that
     *                   already has this name, even one created after the caller checked, is left as
     *                   it was and the save answers 409; {@link QuartzUtils.SaveMode#UPDATE_ONLY} to
     *                   only save over an existing job: when the job's row is gone by the time the
     *                   save writes it, for example because a delete removed it after the caller
     *                   checked, nothing is created and the save answers 404
     * @return the saved job
     * @throws DotDataException when the caller's roles cannot be read
     */
    static ResponseEntitySchedulerJobView save(final String jobName, final SchedulerJobForm form,
            final User user, final QuartzUtils.SaveMode mode) throws DotDataException {

        if (form == null || !UtilMethods.isSet(form.javaClass())) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidJavaClass");
        }
        if (!mayUseClass(form.javaClass(), user)) {
            throw refused(Response.Status.FORBIDDEN, user, "message.Scheduler.javaClassNotAllowed");
        }
        // Longer values do not fit Quartz's columns, and the database would refuse them with a 500
        if (!UtilMethods.isSet(form.cronExpression())
                || characters(form.cronExpression()) > CRON_EXPRESSION_LIMIT) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidCronExpression");
        }
        if (form.jobDescription() != null && characters(form.jobDescription()) > DESCRIPTION_LIMIT) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidJobDescription");
        }
        final Date startDate = parseDate(form.startDate(), user);
        final Date endDate = parseDate(form.endDate(), user);
        if (endDate != null) {
            if (startDate == null) {
                throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.startDateNeeded");
            }
            if (endDate.before(startDate)) {
                throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.endDateBeforeStartDate");
            }
            if (endDate.before(new Date())) {
                throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.endDateBeforeActualDate");
            }
        }

        // The job runs as whoever saved it last; a submitted value is ignored
        final Map<String, String> parameters = form.properties() == null ? new HashMap<>()
                : new HashMap<>(form.properties());
        parameters.remove(ScheduledTask.SCHEDULED_BY_USER_ID);
        final Map<String, Object> properties = new HashMap<>(parameters);
        properties.put(ScheduledTask.SCHEDULED_BY_USER_ID, user.getUserId());

        final CronScheduledTask job = new CronScheduledTask();
        job.setJobName(jobName);
        job.setJobGroup(USER_JOB_GROUP);
        job.setJobDescription(form.jobDescription());
        job.setJavaClassName(form.javaClass());
        job.setProperties(properties);
        job.setStartDate(startDate);
        job.setEndDate(endDate);
        job.setCronExpression(form.cronExpression());

        // Quartz refuses a trigger that never fires; checking first answers 400 instead of 500
        try {
            // Quartz creates the job through a public no-argument constructor, so an abstract class
            // (the Scheduler form's list includes DotJob) or one without that constructor cannot run
            final Class<?> jobClass = Class.forName(form.javaClass());
            if (!Job.class.isAssignableFrom(jobClass) || Modifier.isAbstract(jobClass.getModifiers())
                    || !Modifier.isPublic(jobClass.getModifiers())) {
                throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.javaClassNotFound");
            }
            jobClass.getConstructor();
            if (new CronTrigger(jobName, USER_JOB_GROUP, jobName, USER_JOB_GROUP, startDate, endDate,
                    form.cronExpression()).computeFirstFireTime(null) == null) {
                throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidJobSettings");
            }
            QuartzUtils.scheduleTask(job, mode);
        } catch (final ParseException e) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidCronExpression");
        } catch (final ObjectAlreadyExistsException e) {
            // Another save created the job after this request checked for it
            throw refused(Response.Status.CONFLICT, user, "message.Scheduler.jobAlreadyExists");
        } catch (final JobNotFoundException e) {
            // Another request deleted the job after this request checked for it
            throw refused(Response.Status.NOT_FOUND, user, "message.Scheduler.jobNotFound");
        } catch (final ClassNotFoundException | NoSuchMethodException | IllegalArgumentException e) {
            // Not on the classpath, no public no-argument constructor, or not a Quartz job
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.javaClassNotFound");
        } catch (final SchedulerException e) {
            // The cause can carry database details, so it goes to the log and not the response
            Logger.error(SchedulerJobResource.class, "Unable to schedule the job " + jobName, e);
            throw refused(Response.Status.INTERNAL_SERVER_ERROR, user, "message.Scheduler.saveFailed");
        }

        return new ResponseEntitySchedulerJobView(SchedulerJobForm.copyOf(form)
                .withJobName(jobName).withProperties(parameters));
    }

    /**
     * Counts characters the way PostgreSQL counts them against a {@code varchar} limit. Java's
     * {@link String#length()} counts a character outside the Basic Multilingual Plane, such as an
     * emoji, as two.
     *
     * @param value the value to measure
     * @return the number of Unicode code points in the value
     */
    private static int characters(final String value) {
        return value.codePointCount(0, value.length());
    }

    /**
     * Reads a date in the {@code yyyy-MM-dd HH:mm} format, in the server's time zone. A missing or
     * blank value means no date; any other value, including the text {@code "null"}, must parse.
     * A time that occurs twice when the clocks go back is read as the second occurrence.
     *
     * @return the date, or null when none was given
     * @throws WebApplicationException 400 when the value is not a whole, existing date in that format,
     *                                  or names a time the clocks skip when daylight saving starts
     */
    private static Date parseDate(final String value, final User user) {
        if (value == null || value.isBlank()) {
            return null;
        }
        final LocalDateTime local;
        try {
            local = LocalDateTime.parse(value, DATE_FORMAT);
        } catch (final DateTimeParseException e) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidDate");
        }
        // A time the clocks skip when daylight saving starts would otherwise move an hour later
        final ZoneId zone = ZoneId.systemDefault();
        if (zone.getRules().getValidOffsets(local).isEmpty()) {
            throw refused(Response.Status.BAD_REQUEST, user, "message.Scheduler.invalidDate");
        }
        // A time that occurs twice when daylight saving ends is read as the second one, as the
        // Scheduler form's earlier date parsing and Quartz's cron trigger both do
        return Date.from(local.atZone(zone).withLaterOffsetAtOverlap().toInstant());
    }

    /**
     * Builds the error response for a refused save, with the message in the caller's language so
     * the Scheduler form can show it as is.
     */
    private static WebApplicationException refused(final Response.Status status, final User user,
            final String messageKey) {
        final String message = Try.of(() -> LanguageUtil.get(user, messageKey)).getOrElse(messageKey);
        return new WebApplicationException(Response.status(status)
                .entity(new ResponseEntityView<>(List.of(new ErrorEntity(messageKey, message))))
                .type(MediaType.APPLICATION_JSON_TYPE)
                .build());
    }
}

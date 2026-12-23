package com.dotcms.rest.api.v1.maintenance;

import com.dotcms.auth.providers.jwt.beans.ApiToken;
import com.dotcms.auth.providers.jwt.factories.ApiTokenAPI;
import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.jobs.business.processor.JobQueueEntryPoint;
import com.dotcms.listeners.SessionMonitor;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityStringView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.util.ConversionUtils;
import com.dotcms.util.DbExporterUtil;
import com.dotcms.util.SizeUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.ApiProvider;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.cms.factories.PublicCompanyFactory;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.cmsmaintenance.factories.CMSMaintenanceFactory;
import com.dotmarketing.quartz.QuartzUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.FileUtil;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.MaintenanceUtil;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.StringUtils;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.starter.ExportStarterUtil;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.Portlet;
import com.liferay.portal.model.User;
import com.liferay.portal.util.PortalUtil;
import io.vavr.Lazy;
import io.vavr.control.Try;
import org.apache.commons.io.IOUtils;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.glassfish.jersey.server.JSONP;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;
import javax.ws.rs.core.StreamingOutput;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.jobs.business.job.Job;
import com.dotcms.rest.ResponseEntityJobStatusView;

/**
 * This REST Endpoint exposes all the different features displayed in the <b>Maintenance</b> portlet
 * inside the dotCMS back-end.
 *
 * @author Will Ezell
 * @since Oct 21st, 2020
 */
@Path("/v1/maintenance")
@Tag(name = "Maintenance", description = "System maintenance and administration operations")
@SuppressWarnings("serial")
public class MaintenanceResource implements Serializable {

    private final WebResource webResource;

    protected static final Lazy<Boolean> ALLOW_DOTCMS_SHUTDOWN_FROM_CONSOLE =
            Lazy.of(() -> Config.getBooleanProperty("ALLOW_DOTCMS_SHUTDOWN_FROM_CONSOLE", true));

    /**
     * Resolved lazily via CDI the first time a fix/clean-assets endpoint is invoked. We avoid
     * constructor injection so the no-arg and {@code @VisibleForTesting} constructors used by
     * Jersey and existing integration tests keep working unchanged.
     */
    private volatile MaintenanceJobHelper jobHelper;

    /** Supplies the user API the session tools invalidate login tokens with. */
    private final Supplier<UserAPI> userAPI;

    /**
     * Default class constructor.
     */
    public MaintenanceResource() {
        this(new WebResource(new ApiProvider()));
    }

    @VisibleForTesting
    public MaintenanceResource(WebResource webResource) {
        this(webResource, APILocator::getUserAPI);
    }

    /**
     * Creates the resource with the given web resource and user API, for tests that need to see
     * what the session tools do when the user API fails.
     *
     * @param webResource the {@link WebResource} that checks the caller
     * @param userAPI     supplies the {@link UserAPI} the session tools use
     */
    @VisibleForTesting
    MaintenanceResource(final WebResource webResource, final Supplier<UserAPI> userAPI) {
        this.webResource = webResource;
        this.userAPI = userAPI;
    }

    /**
     * This method is meant to shut down the current DotCMS instance.
     * It will pass the control to catalina.sh (Tomcat) script to deal with any exit code.
     * 
     * @param request http request
     * @param response http response
     * @return string response
     */
    @DELETE
    @Path("/_shutdown")
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public final Response shutdown(@Context final HttpServletRequest request,
                                   @Context final HttpServletResponse response) {
        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requiredPortlet(Portlet.MAINTENANCE)
                .init();

        Logger.info(this.getClass(), String.format("User '%s' is shutting down dotCMS!", initData.getUser()));
        SecurityLogger.logInfo(
                this.getClass(),
                String.format("User '%s' is shutting down dotCMS from ip: %s", initData.getUser(), request.getRemoteAddr()));

        if (!ALLOW_DOTCMS_SHUTDOWN_FROM_CONSOLE.get()) {
            return Response.status(Status.FORBIDDEN).build();
        }

        DotConcurrentFactory.getInstance()
                .getSubmitter()
                .submit(
                        () -> Runtime.getRuntime().exit(0),
                        5,
                        TimeUnit.SECONDS
                );

        return Response.ok(new ResponseEntityView<>("Shutdown")).build();
    }

    /**
     * This method is meant to shut down the current DotCMS instance.
     * It will pass the control to catalina.sh (Tomcat) script to deal with any exit code.
     * 
     * @param request http request
     * @param response http response
     * @return string response
     */
    @DELETE
    @Path("/_shutdownCluster")
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public final Response shutdownCluster(@Context final HttpServletRequest request,
                                   @Context final HttpServletResponse response,
                                   @DefaultValue("60") @QueryParam("rollingDelay") int rollingDelay) {
        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requiredPortlet(Portlet.MAINTENANCE)
                .init();
        final String statusMsg = String.format("User '%s' is shutting down dotCMS Cluster with a rolling delay of %s"
                , initData.getUser(), rollingDelay);
        Logger.info(this.getClass(), statusMsg);
        SecurityLogger.logInfo(this.getClass(), statusMsg);
        if (!ALLOW_DOTCMS_SHUTDOWN_FROM_CONSOLE.get()) {
            return Response.status(Status.FORBIDDEN).build();
        }
        ClusterManagementTopic.getInstance().restartCluster(rollingDelay);
        return Response.ok(new ResponseEntityView<>("Shutdown")).build();
    }
    
    /**
     * This method attempts to send resolved log file using an octet stream http response.
     *
     * @param request  http request
     * @param response http response
     * @param fileName name to give to file
     * @return octet stream response with file contents
     * @throws IOException
     */
    @Path("/_downloadLog/{fileName:.+}")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_OCTET_STREAM, MediaType.APPLICATION_JSON})
    public final Response downloadLogFile(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response, @PathParam("fileName") final String fileName)
            throws IOException {

        assertBackendUser(request, response);

        String tailLogFolder = Config
                .getStringProperty("TAIL_LOG_LOG_FOLDER", "./dotsecure/logs/");
        if (!tailLogFolder.endsWith(File.separator)) {
            tailLogFolder = tailLogFolder + File.separator;
        }

        //This should prevent any attack
        if(!FileUtil.isValidFilePath(fileName)){
            throw new BadRequestException("Requested LogFile: " + fileName + " is not valid.");
        }

        final File logFile = new File(FileUtil.getAbsolutlePath(tailLogFolder + fileName));
        if(!logFile.exists()){
            throw new DoesNotExistException("Requested LogFile: " + logFile.getCanonicalPath() + " does not exist.");
        }
        SecurityLogger.logInfo(this.getClass(), "Requested logFile: " + logFile.getCanonicalPath());

        return this.buildFileResponse(response, logFile, fileName);
    }

    /**
     * Downloads the requested log file from <b>all</b> servers in the cluster and
     * returns them as a single ZIP archive. Each entry in the ZIP is prefixed
     * with the originating server's identifier so that logs from different nodes
     * can be easily distinguished.
     * <p>
     * The local server's log is always included. For every other alive server in
     * the cluster, this method creates a short-lived API token and calls the
     * peer's {@code _downloadLog} endpoint over HTTPS — verifying the peer's
     * certificate and host name against the JVM's default trust store — or over plain HTTP
     * when {@code CLUSTER_LOG_DOWNLOAD_SCHEME} is {@code http}, on the port
     * given by {@code CLUSTER_LOG_DOWNLOAD_PORT} (8443 by default for HTTPS),
     * using the Java native {@link java.net.http.HttpClient} (see
     * {@link ClusterLogCollector#collect()}).
     * <p>
     * If a peer server is unreachable or returns an error, the ZIP will still
     * contain all successfully retrieved logs plus an {@code _errors.txt} entry
     * describing any failures.
     *
     * @param request  http request
     * @param response http response
     * @param fileName name of the log file to download
     * @return ZIP octet stream containing log files from all cluster nodes
     */
    @Path("/_downloadClusterLog/{fileName:.+}")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_OCTET_STREAM, MediaType.APPLICATION_JSON})
    public final Response downloadClusterLogFile(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @PathParam("fileName") final String fileName) throws IOException {

        final InitDataObject initData = assertBackendUser(request, response);
        final User user = initData.getUser();

        // Validate the file name
        if (!FileUtil.isValidFilePath(fileName)) {
            throw new BadRequestException("Requested LogFile: " + fileName + " is not valid.");
        }

        // Resolve local log file
        String tailLogFolder = Config
                .getStringProperty("TAIL_LOG_LOG_FOLDER", "./dotsecure/logs/");
        if (!tailLogFolder.endsWith(File.separator)) {
            tailLogFolder = tailLogFolder + File.separator;
        }
        final File localLogFile = new File(FileUtil.getAbsolutlePath(tailLogFolder + fileName));
        if (!localLogFile.exists()) {
            throw new DoesNotExistException(
                    "Requested LogFile: " + localLogFile.getCanonicalPath() + " does not exist.");
        }

        // Discover peer servers
        final ServerAPI serverAPI = APILocator.getServerAPI();
        final String myServerId = serverAPI.readServerId();
        final Server myServer = Try.of(serverAPI::getCurrentServer).getOrNull();
        final List<Server> peerServers = Try.of(() ->
                serverAPI.getAliveServers(List.of(myServerId))
        ).getOrElse(List::of);

        SecurityLogger.logInfo(this.getClass(), "Cluster log download requested by user " + user.getUserId()
                + " for file '" + fileName + "'. Found " + peerServers.size() + " peer server(s).");

        // Create a short-lived API token for authenticating against peer servers
        final ApiTokenAPI tokenApi = APILocator.getApiTokenAPI();
        ApiToken token = null;
        String jwt = null;
        try {
            if (!peerServers.isEmpty()) {
                try {
                    final int tokenTtlSeconds = Config.getIntProperty(
                            "CLUSTER_LOG_DOWNLOAD_TOKEN_TTL_SECONDS", 600);
                    token = ApiToken.builder()
                            .withUser(user)
                            .withExpires(Date.from(
                                    Instant.now().plus(tokenTtlSeconds, ChronoUnit.SECONDS)))
                            .withIssueDate(new Date())
                            .withRequestingUserId(user.getUserId())
                            .withRequestingIp(request.getRemoteAddr())
                            .withClaims(Map.of("label", "cluster-log-download"))
                            .build();
                    token = tokenApi.persistApiToken(token, user);
                    jwt = tokenApi.getJWT(token, user);
                } catch (Exception e) {
                    Logger.error(this, "Failed to create API token for cluster log download: "
                            + e.getMessage(), e);
                    throw new DotRuntimeException(
                            "Unable to create authentication token for cluster communication", e);
                }
            }


            final int localPort = request.getLocalPort();
            final ClusterLogCollector collector = new ClusterLogCollector(
                    peerServers, fileName, jwt, localPort, localLogFile, myServer);

            final String zipFileName = fileName + "_cluster.zip";
            return this.buildFileResponse(response, collector.collect(), zipFileName);
        } finally {
            // Revoke the short-lived token
            if (token != null) {
                final ApiToken tokenToRevoke = token;
                Try.run(() -> tokenApi.revokeToken(tokenToRevoke, user));
            }
        }
    }

    /**
     * Returns a text/plain response flag telling whether the pg_dump binary is available (and callable) or not.
     *
     * @param request http request
     * @param response http response
     * @return a text/plain boolean response
     */
    @Path("/_pgDumpAvailable")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.TEXT_PLAIN})
    public final Response isPgDumpAvailable(@Context final HttpServletRequest request,
                                            @Context final HttpServletResponse response) {
        assertBackendUser(request, response);
        return Response.ok(DbExporterUtil.isPgDumpAvailable().isPresent(), MediaType.TEXT_PLAIN).build();
    }

    /**
     * This method attempts to send resolved DB dump file using an octet stream http response.
     *
     * @param request  http request
     * @param response http response
     * @return octet stream response with file contents
     */
    @Path("/_downloadDb")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_OCTET_STREAM, MediaType.APPLICATION_JSON})
    public final Response downloadDb(@Context final HttpServletRequest request,
                                     @Context final HttpServletResponse response) {
        final User user = assertBackendUser(request, response).getUser();
        
        final String hostName = Try.of(()-> APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false).getHostname()).getOrElse("dotcms");

        final SimpleDateFormat dateToString = new SimpleDateFormat("yyyy-MM-dd_hh-mm-ss");
        final String fileName = StringUtils.sanitizeFileName(hostName)  + "_db_" + dateToString.format(new Date()) + ".sql.gz";

        SecurityLogger.logInfo(this.getClass(), "User : " + user.getEmailAddress() + " downloading database");
        return this.buildFileResponse(response, new PGDumpStreamingOutput(), fileName);
    }
    
    public static class PGDumpStreamingOutput implements StreamingOutput {

        @Override
        public void write(OutputStream output) throws IOException, WebApplicationException {

            synchronized (PGDumpStreamingOutput.class) {
                final long startTime = System.currentTimeMillis();
                long bytesWritten = 0;
                
                try (InputStream input = DbExporterUtil.exportSql()) {
                    Logger.info(this.getClass(), "Starting database dump stream to client...");
                    bytesWritten = IOUtils.copyLarge(input, output);
                    
                    final long durationMs = System.currentTimeMillis() - startTime;
                    final String sizeFormatted = ConversionUtils.toHumanReadableByteSize(bytesWritten);
                    
                    Logger.info(this.getClass(), "=== DATABASE DUMP STREAM COMPLETED ===");
                    Logger.info(this.getClass(), "Bytes streamed: " + sizeFormatted + " (" + bytesWritten + " bytes)");
                    Logger.info(this.getClass(), "Duration: " + DateUtil.humanReadableFormat(Duration.of(durationMs, ChronoUnit.MILLIS)));
                    Logger.info(this.getClass(), "==========================================");

                } catch (Exception e) {
                    Logger.error(this.getClass(), "Database dump streaming failed after " + 
                               (System.currentTimeMillis() - startTime) + "ms, " + bytesWritten + " bytes written", e);
                    throw new DotRuntimeException(e);
                }
            }

        }
    }

    /**
     * Provides a compressed file with all the assets living in the current dotCMS instance.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param oldAssets If the resulting file must have absolutely all versions of all assets, set this to {@code true}.
     * @param maxSize  The maximum size of the assets to include in the ZIP file. If the assets exceed this size, they will not be included.
     * @return The {@link StreamingOutput} with the compressed file.
     */
    @Path("/_downloadAssets")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_OCTET_STREAM, MediaType.APPLICATION_JSON})
    public final Response downloadAssets(@Context final HttpServletRequest request,
                                         @Context final HttpServletResponse response,
                                         @DefaultValue("true") @QueryParam("oldAssets") boolean oldAssets,
                                         @QueryParam("maxSize") String maxSize) {



        final long maxFileSize = SizeUtil.convertToBytes(maxSize);
        final User user = Try.of(() -> this.assertBackendUser(request, response).getUser()).get();
        final ExportStarterUtil exportStarterUtil = new ExportStarterUtil();
        final String zipName = exportStarterUtil.resolveAssetsFileName();
        Logger.info(this, String.format("User '%s' is generating compressed Assets file '%s' with [ oldAssets = %s]", user.getUserId(),
                zipName, oldAssets));
        final StreamingOutput stream = output -> {

            exportStarterUtil.streamCompressedAssets(output, oldAssets, maxFileSize);
            output.flush();
            output.close();
            Logger.info(this, String.format("Compressed Assets file '%s' has been generated successfully!", zipName));

        };
        Logger.debug(this, "Returning StreamingOutput response for compressed asset data");
        return this.buildFileResponse(response, stream, zipName);
    }

    /**
     * This method attempts to download a zip file containing the starter data only.
     *
     * @param request  http request
     * @param response http response
     *  @param maxSize  The maximum size of the assets to include in the ZIP file. If the assets exceed this size, they will not be included.
     * @return octet stream response with octet stream
     */
    @Path("/_downloadStarter")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_OCTET_STREAM, MediaType.APPLICATION_JSON})
    public final Response downloadStarter(@Context final HttpServletRequest request,
                                          @Context final HttpServletResponse response,
                                            @QueryParam("maxSize") String maxSize) {
        return downloadStarter(request, response, false, true, maxSize);
    }

    /**
     * This method attempts to download a zip file containing the starter with both data and assets.
     *
     * @param request  http request
     * @param response http response
     * @return octet stream response with octet stream
     */
    @Path("/_downloadStarterWithAssets")
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_OCTET_STREAM, MediaType.APPLICATION_JSON})
    public final Response downloadStarterWithAssets(@Context final HttpServletRequest request,
                                                    @Context final HttpServletResponse response,
                                                    @DefaultValue("true") @QueryParam("oldAssets") boolean oldAssets,
                                                    @QueryParam("maxSize") String maxSize) {
        return downloadStarter(request, response, true, oldAssets, maxSize);
    }

    /**
     * Generates and download a ZIP file with all the data structures and their respective records that are required to
     * create a Starter Site in dotCMS.
     *
     * @param request       The current instance of the {@link HttpServletRequest}.
     * @param response      The current instance of the {@link HttpServletResponse}.
     * @param includeAssets If the generated Starter must include all assets as well, set this to {@code true}.
     * @param oldAssets     If the resulting file must have absolutely all versions of all assets, set this to {@code true}.
     * @param maxSize  The maximum size of the assets to include in the ZIP file. If the assets exceed this size, they will not be included.
     *
     * @return The streamed Starter ZIP file.
     */
    private Response downloadStarter(final HttpServletRequest request, final HttpServletResponse response,
                                     final boolean includeAssets, final boolean oldAssets, final String maxSize) {

        final long maxFileSize = SizeUtil.convertToBytes(maxSize);
        final User user = Try.of(() -> this.assertBackendUser(request, response).getUser()).get();
        final ExportStarterUtil exportStarterUtil = new ExportStarterUtil();
        final String zipName = exportStarterUtil.resolveStarterFileName();
        Logger.info(this, String.format("User '%s' is generating compressed Starter file '%s' with [ includeAssets = %s ] [ oldAssets = %s ]", user.getUserId(),
                zipName, includeAssets, oldAssets));

        final StreamingOutput stream = output -> {

            exportStarterUtil.streamCompressedStarter(output, includeAssets, oldAssets, maxFileSize);
            output.flush();
            output.close();
            Logger.info(this, String.format("Compressed Starter file '%s' has been generated successfully!", zipName));

        };
        Logger.debug(this, "Returning StreamingOutput response for compressed starter data");
        return this.buildFileResponse(response, stream, zipName);
    }

    // -------------------------------------------------------------------------
    //  Maintenance Tools endpoints
    // -------------------------------------------------------------------------

    /**
     * Performs a database-wide find/replace across text content in working and live versions of
     * contentlets, containers, templates, fields, and links. This is a dangerous, irreversible
     * operation that should only be used by CMS Administrators.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @param form     The search and replace parameters
     * @return The operation result indicating success and whether errors occurred
     */
    @Operation(
            summary = "Database-wide search and replace",
            description = "Performs a find/replace across text content in contentlets, containers, "
                    + "templates, fields, and links. Only affects working/live versions. "
                    + "This is a dangerous, irreversible operation. "
                    + "Returns 200 with hasErrors=true if some tables failed — check the response body."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Search and replace completed",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntitySearchAndReplaceResultView.class))),
            @ApiResponse(responseCode = "400",
                    description = "Bad request - searchString is empty or missing",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @POST
    @Path("/_searchAndReplace")
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntitySearchAndReplaceResultView searchAndReplace(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "Search and replace parameters",
                    required = true,
                    content = @Content(schema = @Schema(implementation = SearchAndReplaceForm.class))
            )
            final SearchAndReplaceForm form) {

        final User user = assertBackendUser(request, response).getUser();

        if (form == null) {
            throw new BadRequestException("Request body is required");
        }

        SecurityLogger.logInfo(this.getClass(),
                String.format("User '%s' executing search and replace from ip: %s",
                        user.getUserId(), request.getRemoteAddr()));

        Logger.info(this, String.format("User '%s' starting database search and replace",
                user.getUserId()));

        final boolean hasErrors = MaintenanceUtil.DBSearchAndReplace(
                form.getSearchString(), form.getReplaceString());

        MaintenanceUtil.flushCache();

        return new ResponseEntitySearchAndReplaceResultView(
                SearchAndReplaceResultView.builder()
                        .success(!hasErrors)
                        .hasErrors(hasErrors)
                        .build());
    }

    /**
     * Deletes all versions of versionable objects older than the specified date. Affects
     * contentlets, containers, templates, links, and workflow history. Iterates in 30-day
     * chunks and flushes all caches when done. Can take minutes on large datasets.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @param dateStr  Date in yyyy-MM-dd ISO format. All versions older than this date are deleted.
     * @return The operation result with the count of deleted versions
     */
    @Operation(
            summary = "Drop old asset versions",
            description = "Deletes all versions of versionable objects (contentlets, containers, "
                    + "templates, links, workflow history) older than the specified date. "
                    + "Can take minutes on large datasets."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Old versions deleted",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityDropOldVersionsResultView.class))),
            @ApiResponse(responseCode = "400",
                    description = "Bad request - missing or invalid date format",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_oldVersions")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntityDropOldVersionsResultView dropOldVersions(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(description = "Cutoff date in yyyy-MM-dd format. Versions older than this are deleted.",
                    required = true, example = "2025-06-15")
            @QueryParam("date") final String dateStr) {

        final User user = assertBackendUser(request, response).getUser();

        if (!UtilMethods.isSet(dateStr)) {
            throw new BadRequestException("date query parameter is required (format: yyyy-MM-dd)");
        }

        final Date assetsOlderThan;
        try {
            final java.time.LocalDate localDate = java.time.LocalDate.parse(dateStr);
            assetsOlderThan = Date.from(
                    localDate.atStartOfDay(java.time.ZoneOffset.UTC).toInstant());
        } catch (final java.time.format.DateTimeParseException e) {
            throw new BadRequestException(
                    "Invalid date format. Expected yyyy-MM-dd, got: " + dateStr);
        }

        SecurityLogger.logInfo(this.getClass(),
                String.format("User '%s' dropping old asset versions before %s from ip: %s",
                        user.getUserId(), dateStr, request.getRemoteAddr()));

        Logger.info(this, String.format("User '%s' dropping asset versions older than %s",
                user.getUserId(), dateStr));

        final int deleted = CMSMaintenanceFactory.deleteOldAssetVersions(assetsOlderThan);

        if (deleted < 0) {
            throw new DotRuntimeException(
                    "Failed to delete old asset versions before " + dateStr
                            + " — check server logs for details");
        }

        return new ResponseEntityDropOldVersionsResultView(
                DropOldVersionsResultView.builder()
                        .deletedCount(deleted)
                        .success(true)
                        .build());
    }

    /**
     * Deletes all records from the pushed assets tracking table. Clears push publishing history,
     * making all assets appear as never pushed to any endpoint. Used when resetting push
     * publishing state.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @return A success message
     */
    @Operation(
            summary = "Delete all pushed assets records",
            description = "Deletes ALL records from the pushed assets tracking table. "
                    + "Clears push publishing history, making all assets appear as "
                    + "\"never pushed\" to all endpoints."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Pushed assets deleted",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityStringView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_pushedAssets")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntityStringView deletePushedAssets(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        final User user = assertBackendUser(request, response).getUser();

        SecurityLogger.logInfo(this.getClass(),
                String.format("User '%s' deleting all pushed assets from ip: %s",
                        user.getUserId(), request.getRemoteAddr()));

        Logger.info(this, String.format("User '%s' deleting all pushed assets records",
                user.getUserId()));

        Try.run(() -> APILocator.getPushedAssetsAPI().deleteAllPushedAssets())
                .getOrElseThrow(e -> new DotRuntimeException(
                        "Failed to delete pushed assets: " + e.getMessage(), e));

        return new ResponseEntityStringView("success");
    }

    // -------------------------------------------------------------------------
    //  Fix Assets & Clean Assets endpoints — backed by JobQueueManagerAPI
    // -------------------------------------------------------------------------

    /**
     * Enqueues a fix-assets job. Runs all registered FixTask classes asynchronously on the
     * cluster's job queue. Returns immediately with a job id; poll the job status via
     * {@code GET /api/v1/jobs/{jobId}/status} or {@link #getLatestFixAssetsJob}.
     */
    @Operation(
            summary = "Request a fix-assets job",
            description = "Enqueues a fix-assets inconsistencies job on the cluster job queue. "
                    + "Returns immediately with {jobId, statusUrl}. Rejects with 409 Conflict if "
                    + "a fix-assets job is already pending or running anywhere in the cluster."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Job enqueued",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityJobStatusView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "409",
                    description = "Conflict - a fix-assets job is already running",
                    content = @Content(mediaType = "application/json"))
    })
    @POST
    @Path("/assets/_fix")
    @JobQueueEntryPoint(MaintenanceJobHelper.FIX_ASSETS_QUEUE)
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityJobStatusView requestFixAssetsJob(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        final User user = assertBackendUser(request, response).getUser();
        return new ResponseEntityJobStatusView(
                jobHelper().createFixAssetsJob(user, request));
    }

    /**
     * Returns the most recent fix-assets job — the currently active one if any, otherwise the
     * most recently completed. Intended for "page reload" or "open in a second tab" scenarios
     * where the client has lost the original job id.
     */
    @Operation(
            summary = "Get latest fix-assets job",
            description = "Returns the most recent fix-assets job (active, or most recently "
                    + "completed). Returns null entity if no fix-assets job has ever run."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Latest job status",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    description = "ResponseEntityView wrapping the latest Job "
                                            + "(id, state, progress, result) or null if none exists"))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/assets/_fix")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityView<Job> getLatestFixAssetsJob(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        assertBackendUser(request, response);
        return new ResponseEntityView<>(
                jobHelper().getLatestJob(MaintenanceJobHelper.FIX_ASSETS_QUEUE));
    }

    // -------------------------------------------------------------------------
    //  Bulk delete contentlets endpoint
    // -------------------------------------------------------------------------

    /**
     * Takes a list of contentlet identifiers, retrieves all language siblings for each, and
     * permanently destroys them (bypasses trash). Returns the count of deleted contentlets
     * and a list of any identifiers that failed.
     */
    @Operation(
            summary = "Bulk delete contentlets by identifier",
            description = "Permanently destroys contentlets and all their language siblings. "
                    + "Bypasses trash. Each contentlet is destroyed independently — "
                    + "one failure does not block others."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Bulk deletion completed",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityDeleteContentletsResultView.class))),
            @ApiResponse(responseCode = "400",
                    description = "Bad request - missing or empty identifiers",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_contentlets")
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityDeleteContentletsResultView deleteContentlets(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "List of contentlet identifiers to permanently destroy",
                    required = true,
                    content = @Content(schema = @Schema(implementation = DeleteContentletsForm.class))
            )
            final DeleteContentletsForm form) {

        final User user = assertBackendUser(request, response).getUser();

        if (form == null) {
            throw new BadRequestException("Request body is required");
        }
        form.checkValid();

        final List<String> identifiers = form.getIdentifiers();

        SecurityLogger.logInfo(this.getClass(),
                String.format("User '%s' destroying %d contentlet identifier(s) from ip: %s",
                        user.getUserId(), identifiers.size(), request.getRemoteAddr()));

        Logger.info(this, String.format("User '%s' starting bulk destroy of %d contentlet identifier(s)",
                user.getUserId(), identifiers.size()));

        final ContentletAPI conAPI = APILocator.getContentletAPI();
        final List<Contentlet> contentlets = new ArrayList<>();

        for (final String id : identifiers) {
            final String trimmedId = id.trim();
            if (UtilMethods.isSet(trimmedId)) {
                try {
                    contentlets.addAll(conAPI.getSiblings(trimmedId));
                } catch (final Exception e) {
                    Logger.warn(this, String.format("Failed to get siblings for identifier '%s': %s",
                            trimmedId, e.getMessage()));
                }
            }
        }

        int deleted = 0;
        final List<String> errors = new ArrayList<>();

        for (final Contentlet contentlet : contentlets) {
            try {
                if (conAPI.destroy(contentlet, user, false)) {
                    deleted++;
                } else {
                    errors.add(contentlet.getIdentifier());
                }
            } catch (final Exception e) {
                errors.add(contentlet.getIdentifier());
                Logger.warn(this, String.format("Failed to destroy contentlet '%s': %s",
                        contentlet.getIdentifier(), e.getMessage()));
            }
        }

        return new ResponseEntityDeleteContentletsResultView(
                DeleteContentletsResultView.builder()
                        .deleted(deleted)
                        .errors(errors)
                        .build());
    }

    /**
     * Enqueues a clean-assets job. The job walks the assets directory and deletes orphan
     * binary folders whose contentlet inode is no longer in the database. Returns immediately
     * with a job id; poll the job status via {@code GET /api/v1/jobs/{jobId}/status} or
     * {@link #getLatestCleanAssetsJob}.
     */
    @Operation(
            summary = "Request a clean-assets job",
            description = "Enqueues a clean orphan assets job on the cluster job queue. Returns "
                    + "immediately with {jobId, statusUrl}. Rejects with 409 Conflict if a "
                    + "clean-assets job is already pending or running anywhere in the cluster."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Job enqueued",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityJobStatusView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "409",
                    description = "Conflict - a clean-assets job is already running",
                    content = @Content(mediaType = "application/json"))
    })
    @POST
    @Path("/assets/_clean")
    @JobQueueEntryPoint(MaintenanceJobHelper.CLEAN_ASSETS_QUEUE)
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityJobStatusView requestCleanAssetsJob(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        final User user = assertBackendUser(request, response).getUser();
        return new ResponseEntityJobStatusView(
                jobHelper().createCleanAssetsJob(user, request));
    }

    /**
     * Returns the most recent clean-assets job — active if any, otherwise most recently
     * completed. Intended for page-reload / second-tab scenarios.
     */
    @Operation(
            summary = "Get latest clean-assets job",
            description = "Returns the most recent clean-assets job (active, or most recently "
                    + "completed). Returns null entity if no clean-assets job has ever run."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Latest job status",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    description = "ResponseEntityView wrapping the latest Job "
                                            + "(id, state, progress, result) or null if none exists"))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/assets/_clean")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityView<Job> getLatestCleanAssetsJob(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        assertBackendUser(request, response);
        return new ResponseEntityView<>(
                jobHelper().getLatestJob(MaintenanceJobHelper.CLEAN_ASSETS_QUEUE));
    }

    // -------------------------------------------------------------------------
    //  Session management endpoints — back the Logged Users tab
    // -------------------------------------------------------------------------

    /**
     * HTTP session attribute that holds the CSRF token issued by
     * {@link #listSessions} and required by {@link #killSession}.
     */
    @VisibleForTesting
    static final String CSRF_TOKEN_ATTRIBUTE = "maintenanceSessionCsrf";

    /**
     * HTTP session attribute that holds the {@link Instant} at which the
     * {@link #CSRF_TOKEN_ATTRIBUTE} was issued. Used to enforce the 15-minute expiry.
     */
    @VisibleForTesting
    static final String CSRF_TOKEN_TIMESTAMP_ATTRIBUTE = "maintenanceSessionCsrfTimestamp";

    /**
     * Lifetime of a CSRF token issued by {@link #listSessions}. After this window
     * a subsequent call to {@link #killSession} will return 403 and the client
     * must call {@link #listSessions} again to refresh the token.
     */
    private static final Duration CSRF_TOKEN_EXPIRY = Duration.ofMinutes(15);

    /**
     * Lists all active HTTP sessions tracked by {@link SessionMonitor}. Issues a fresh
     * CSRF token, stores it in the caller's HTTP session, and uses it to HMAC each
     * real session id before returning. Real session ids are never sent to the client.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @return All active sessions with HMAC-obfuscated tokens.
     */
    @Operation(
            summary = "List active HTTP sessions",
            description = "Returns every active HTTP session tracked by SessionMonitor. "
                    + "Real session ids are never exposed; each entry instead carries a "
                    + "short HMAC-derived token that must be passed back to "
                    + "DELETE /v1/maintenance/_sessions/{token} to invalidate the session. "
                    + "The CSRF secret used to derive these tokens is stored in the caller's "
                    + "HTTP session and is valid for 15 minutes — re-call this endpoint to refresh."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "List of active sessions",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntitySessionListView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/_sessions")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntitySessionListView listSessions(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        assertBackendUser(request, response);

        final HttpSession callingSession = request.getSession();
        final String csrfToken = UUID.randomUUID().toString();
        callingSession.setAttribute(CSRF_TOKEN_ATTRIBUTE, csrfToken);
        callingSession.setAttribute(CSRF_TOKEN_TIMESTAMP_ATTRIBUTE, Instant.now());

        final SessionMonitor sessionMonitor = new SessionMonitor();
        final List<SessionView> sessions = new ArrayList<>();

        for (final HttpSession session : sessionMonitor.getUserSessions().values()) {
            try {
                sessions.add(sessionView(session, callingSession, csrfToken));
            } catch (final IllegalStateException e) {
                // the session ended after it was tracked: forget it instead of failing the listing
                Logger.debug(this, () -> "Skipping a tracked session that has already ended");
                SessionMonitor.forget(session.getId());
            }
        }

        return new ResponseEntitySessionListView(sessions);
    }

    /**
     * Builds the listing row of a tracked session. A session that names no user, or whose user
     * record no longer exists, is listed under the anonymous user.
     *
     * @param session        the tracked session
     * @param callingSession the caller's own session, to mark the current row
     * @param csrfToken      the secret the row's token is derived from
     * @return the row
     * @throws IllegalStateException when the session has already ended
     */
    private SessionView sessionView(final HttpSession session, final HttpSession callingSession,
                                    final String csrfToken) {
        User sessionUser = sessionUser(session).orElse(null);
        if (sessionUser == null) {
            Logger.warn(this, "Could not resolve the user of a tracked session in /_sessions (the session names no user, or the record no longer exists); falling back to anonymous user");
            sessionUser = Try.of(() -> APILocator.getUserAPI().getAnonymousUser())
                    .getOrElseThrow(e -> new DotRuntimeException(
                            "Could not resolve the session user and the anonymous-user fallback also failed", e));
        }
        return SessionView.builder()
                .token(SessionTokenUtil.obfuscateSessionId(session.getId(), csrfToken))
                .isCurrent(callingSession.getId().equals(session.getId()))
                .userId(sessionUser.getUserId())
                .userEmail(sessionUser.getEmailAddress())
                .userFullName(sessionUser.getFullName())
                .address((String) session.getAttribute(SessionMonitor.USER_REMOTE_ADDR))
                .sessionTime(DateUtil.prettyDateSince(
                        new Date(session.getCreationTime()),
                        PublicCompanyFactory.getDefaultCompany().getLocale()))
                .build();
    }

    /**
     * Invalidates a single session identified by its HMAC-obfuscated token, and invalidates the
     * login tokens issued so far to the user that session belonged to (and, for a Login As
     * session, to the administrator behind it), so that user's clients must log in again. When
     * the session belonged to the caller (another session of the same user), the caller's own
     * login tokens are invalidated too; the calling session itself goes on. The login tokens are
     * invalidated before the session is ended: when that step fails, the session is left as it
     * was and the failure reaches the caller, who can try again.
     * <p>
     * Requires a fresh CSRF secret stored in the caller's HTTP session (issued by
     * {@link #listSessions}); the caller cannot invalidate its own session.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @param token    HMAC-obfuscated session token returned by {@link #listSessions}
     * @return A success message when the session was invalidated.
     * @throws DotDataException the login tokens of the session's user could not be invalidated;
     *                          the session was left untouched
     */
    @Operation(
            summary = "Invalidate a single session",
            description = "Invalidates the session whose HMAC-obfuscated token is supplied. "
                    + "The login tokens issued to the session's user are invalidated as well, so "
                    + "that user's clients must log in again. "
                    + "The caller's own session cannot be invalidated this way. The CSRF secret "
                    + "must have been issued by GET /v1/maintenance/_sessions within the last "
                    + "15 minutes — otherwise this endpoint returns 403 and the client must "
                    + "re-list to refresh."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Session invalidated",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityStringView.class))),
            @ApiResponse(responseCode = "400",
                    description = "Bad request - attempting to invalidate caller's own session, "
                            + "or the login tokens of the session's user could not be invalidated "
                            + "(the session is left untouched)",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - missing or expired CSRF token, or insufficient role",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404",
                    description = "No active session matches the supplied token",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_sessions/{token}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntityStringView killSession(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(description = "HMAC-obfuscated session token returned by GET /_sessions",
                    required = true)
            @PathParam("token") final String token) throws DotDataException {

        final User user = assertBackendUser(request, response).getUser();

        if (!UtilMethods.isSet(token)) {
            throw new BadRequestException("token path parameter is required");
        }

        final HttpSession callingSession = request.getSession();
        final String csrfSecret = getValidCsrfSecret(callingSession);

        final SessionMonitor sessionMonitor = new SessionMonitor();
        for (final HttpSession session : sessionMonitor.getUserSessions().values()) {
            if (!SessionTokenUtil.validateSessionId(session.getId(), csrfSecret, token)) {
                continue;
            }
            if (callingSession.getId().equals(session.getId())) {
                throw new BadRequestException("Cannot invalidate your own session");
            }

            final Optional<String> sessionUserId = sessionUserId(session);
            SecurityLogger.logInfo(this.getClass(),
                    String.format("User '%s' invalidating session of user '%s' from ip: %s",
                            user.getUserId(),
                            sessionUserId.orElse("unknown"),
                            request.getRemoteAddr()));

            // the tokens first: if this fails the session is left as it was, for a retry
            invalidateLoginTokens(sessionUserIds(session));
            try {
                SessionMonitor.end(session);
            } catch (final IllegalStateException e) {
                // the session ended on its own in the meantime; it has been forgotten, the outcome is the same
                Logger.debug(this, () -> "The session to end had already ended");
            }
            return new ResponseEntityStringView("Session invalidated");
        }

        throw new NotFoundException("No active session matches the supplied token");
    }

    /**
     * Returns the id of the user a tracked session belongs to, read from the session's
     * {@code USER_ID} attribute, or empty when the session has none or is no longer readable.
     */
    private static Optional<String> sessionUserId(final HttpSession session) {
        return sessionAttribute(session, com.liferay.portal.util.WebKeys.USER_ID);
    }

    /**
     * Returns the user record a tracked session is listed under: the record of the session's
     * stored user id or, for a login that stores only the {@link User} object, of that copy's id.
     * The record is read as it is stored, so a session whose user was made inactive after login
     * is still listed under that user. The session itself is left untouched: resolving its user
     * through {@link PortalUtil#getUser(HttpSession)} would sign out a session whose user is no
     * longer usable, which removes the ids the kill tools need to invalidate that user's login
     * tokens.
     *
     * @param session a tracked session
     * @return the {@link User} the session is listed under, or empty when the session names no
     *         user or the record no longer exists
     */
    private static Optional<User> sessionUser(final HttpSession session) {
        return sessionUserId(session)
                .or(() -> Try.of(() -> session.getAttribute(com.liferay.portal.util.WebKeys.USER))
                        .toJavaOptional()
                        .filter(User.class::isInstance)
                        .map(stored -> ((User) stored).getUserId())
                        .filter(UtilMethods::isSet))
                .flatMap(userId -> Try.of(() -> APILocator.getUserAPI().loadUserById(userId))
                        .toJavaOptional());
    }

    /**
     * Returns the ids of the users whose login tokens must be invalidated when the session ends:
     * the session's user and, for a Login As session, the administrator behind it. The anonymous
     * user is never among them: it is the shared record unauthenticated requests run as, it holds
     * no login token, and its row must not be touched by a session kill.
     */
    private static Set<String> sessionUserIds(final HttpSession session) {
        final Set<String> userIds = new LinkedHashSet<>();
        sessionUserId(session).ifPresent(userIds::add);
        sessionAttribute(session, com.liferay.portal.util.WebKeys.PRINCIPAL_USER_ID).ifPresent(userIds::add);
        userIds.removeIf(UserAPI.CMS_ANON_USER_ID::equalsIgnoreCase);
        return userIds;
    }

    /**
     * Reads a non-blank string attribute of a tracked session, or empty when the attribute is
     * missing, not a string, or the session is no longer readable.
     */
    private static Optional<String> sessionAttribute(final HttpSession session, final String name) {
        return Try.of(() -> session.getAttribute(name))
                .toJavaOptional()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(UtilMethods::isSet);
    }

    /**
     * Invalidates the login tokens issued so far to the given users, so that a client whose
     * session is about to be ended cannot sign in again with a login token it already holds. The
     * kill tools call this before ending a session, so a session is only ended once the tokens of
     * its users are gone. The users are handled as one unit: when the tokens of one of them cannot
     * be invalidated, none of the others is changed either, so a failed kill leaves every user as
     * they were and the kill can be tried again.
     *
     * @param userIds the users whose login tokens to invalidate
     * @throws DotDataException the tokens of one of the users could not be invalidated; nothing
     *                          was changed
     */
    private void invalidateLoginTokens(final Set<String> userIds) throws DotDataException {
        try {
            LocalTransaction.wrap(() -> {
                for (final String userId : userIds) {
                    this.userAPI.get().invalidateLoginTokens(userId);
                }
            });
        } catch (final DotSecurityException e) {
            throw new DotDataException(e.getMessage(), e);
        }
    }

    /**
     * Invalidates every active HTTP session tracked on this node except the caller's own, and
     * invalidates the login tokens of every user whose session was ended (for a Login As session,
     * the administrator behind it as well), the caller's included when another session of the
     * caller was among them. The login tokens of a session's users are invalidated before that
     * session is ended: when that step fails, the session is left as it was, out of the count, so
     * a later call can end it.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @return The number of sessions invalidated.
     */
    @Operation(
            summary = "Invalidate all sessions except the caller's",
            description = "Walks every active HTTP session tracked by SessionMonitor, "
                    + "skips the caller's own session, and invalidates the rest. "
                    + "The login tokens of every user whose session was invalidated are "
                    + "invalidated as well, so those clients must log in again. "
                    + "Returns the count of invalidated sessions."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Sessions invalidated",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityKillSessionsResultView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_sessions")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntityKillSessionsResultView killAllSessions(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        final User user = assertBackendUser(request, response).getUser();
        final HttpSession callingSession = request.getSession();
        final SessionMonitor sessionMonitor = new SessionMonitor();

        SecurityLogger.logInfo(this.getClass(),
                String.format("User '%s' is invalidating all other sessions from ip: %s",
                        user.getUserId(), request.getRemoteAddr()));

        int killed = 0;
        final Set<String> invalidatedUserIds = new HashSet<>();
        for (final HttpSession session : sessionMonitor.getUserSessions().values()) {
            if (callingSession.getId().equals(session.getId())) {
                continue;
            }
            final Set<String> userIds = sessionUserIds(session);
            userIds.removeAll(invalidatedUserIds);
            try {
                invalidateLoginTokens(userIds);
            } catch (final DotDataException e) {
                Logger.error(this, "Could not invalidate the login tokens of the users of a session,"
                        + " which is left as it is: " + e.getMessage(), e);
                continue;
            }
            invalidatedUserIds.addAll(userIds);
            try {
                SessionMonitor.end(session);
                killed++;
            } catch (final IllegalStateException e) {
                // the session had already ended; it has been forgotten, nothing to count
            }
        }

        return new ResponseEntityKillSessionsResultView(
                KillSessionsResultView.builder().killedCount(killed).build());
    }

    /**
     * Returns the unexpired CSRF secret previously stored by {@link #listSessions},
     * or throws {@link ForbiddenException} if it is missing or older than
     * {@link #CSRF_TOKEN_EXPIRY}.
     */
    private static String getValidCsrfSecret(final HttpSession callingSession) {
        final String csrf = (String) callingSession.getAttribute(CSRF_TOKEN_ATTRIBUTE);
        final Object rawTimestamp = callingSession.getAttribute(CSRF_TOKEN_TIMESTAMP_ATTRIBUTE);
        if (csrf == null || !(rawTimestamp instanceof Instant)
                || Instant.now().isAfter(((Instant) rawTimestamp).plus(CSRF_TOKEN_EXPIRY))) {
            throw new ForbiddenException("CSRF token is missing or expired; call GET /_sessions to refresh");
        }
        return csrf;
    }

    /**
     * Lazily resolves the {@link MaintenanceJobHelper} via CDI on first use. Uses the full
     * double-checked locking pattern (volatile field + synchronized inner block) so that at
     * most one CDI bean instantiation occurs under concurrent access.
     */
    private MaintenanceJobHelper jobHelper() {
        MaintenanceJobHelper local = jobHelper;
        if (local == null) {
            synchronized (this) {
                local = jobHelper;
                if (local == null) {
                    jobHelper = local = resolveJobHelperBean();
                }
            }
        }
        return local;
    }

    // -------------------------------------------------------------------------
    //  Thread diagnostics endpoints
    // -------------------------------------------------------------------------

    /**
     * Captures a structured JVM thread dump including stack traces, lock info, and deadlock
     * detection, as JSON. The Threads tab of the Maintenance portlet formats it as a text dump.
     *
     * @param request    The current {@link HttpServletRequest}
     * @param response   The current {@link HttpServletResponse}
     * @param hideSystem When {@code true} (default), only includes threads whose stack trace
     *                   contains a {@code com.dotmarketing} or {@code com.dotcms} frame.
     * @return Structured thread dump
     */
    @Operation(
            summary = "JVM thread dump",
            description = "Returns a full JVM thread dump as structured JSON, including state, "
                    + "priority, stack traces, locked monitors/synchronizers, and deadlock "
                    + "detection. Use hideSystem=true (default) to filter to dotCMS threads only."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Thread dump captured",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityThreadDumpView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/_threads")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntityThreadDumpView getThreadDump(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(description = "When true (default), only return threads with com.dotmarketing or com.dotcms frames")
            @DefaultValue("true") @QueryParam("hideSystem") final boolean hideSystem) {

        assertBackendUser(request, response);

        final ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
        final ThreadInfo[] infos = mxBean.dumpAllThreads(true, true);

        final long[] deadLockedIds = mxBean.findDeadlockedThreads();
        final Set<Long> deadlocks = new HashSet<>();
        if (deadLockedIds != null) {
            for (final long id : deadLockedIds) {
                deadlocks.add(id);
            }
        }

        // ThreadInfo doesn't expose daemon/priority — look them up via the live Thread map.
        final Map<Long, Thread> threadMap = new HashMap<>();
        for (final Thread t : Thread.getAllStackTraces().keySet()) {
            threadMap.put(t.getId(), t);
        }

        final List<ThreadDescriptorView> threads = new ArrayList<>();
        for (final ThreadInfo info : infos) {
            final Thread thread = threadMap.get(info.getThreadId());
            final boolean isDeadlocked = deadlocks.contains(info.getThreadId());

            // Always include deadlocked threads so deadlockedCount matches the visible threads —
            // an operator triaging an incident must never see "deadlockedCount: 3" with zero
            // deadlocked threads in the list.
            if (hideSystem && !isDeadlocked && !containsDotCMSFrame(info.getStackTrace())) {
                continue;
            }

            final List<String> stack = new ArrayList<>();
            for (final StackTraceElement ste : info.getStackTrace()) {
                stack.add(ste.toString());
            }

            final List<String> monitors = new ArrayList<>();
            for (final MonitorInfo mi : info.getLockedMonitors()) {
                monitors.add(mi.getClassName() + " at depth " + mi.getLockedStackDepth());
            }

            final List<String> syncs = new ArrayList<>();
            for (final LockInfo li : info.getLockedSynchronizers()) {
                syncs.add(li.toString());
            }

            // thread can be null if it terminated between dumpAllThreads() and the live-thread
            // map snapshot; ThreadInfo still has everything except daemon/priority, so emit with
            // conservative defaults rather than dropping the descriptor entirely.
            final boolean daemon = thread != null && thread.isDaemon();
            final int priority = thread != null ? thread.getPriority() : Thread.NORM_PRIORITY;
            final String state = thread != null
                    ? thread.getState().name()
                    : info.getThreadState().name();

            final ThreadDescriptorView.Builder builder = ThreadDescriptorView.builder()
                    .name(info.getThreadName())
                    .id(info.getThreadId())
                    .daemon(daemon)
                    .priority(priority)
                    .state(state)
                    .deadlocked(isDeadlocked)
                    .stackTrace(stack)
                    .lockedMonitors(monitors)
                    .lockedSynchronizers(syncs);

            final LockInfo lockInfo = info.getLockInfo();
            if (lockInfo != null) {
                builder.lockInfo(lockInfo.toString())
                        .lockOwnerName(info.getLockOwnerName())
                        .lockOwnerId(info.getLockOwnerId());
            }

            threads.add(builder.build());
        }

        final ThreadDumpView dump = ThreadDumpView.builder()
                .serverId(currentServerId())
                .serverName(currentServerName())
                .timestamp(new Date().toString())
                .vmInfo(System.getProperty("java.vm.name") + " "
                        + System.getProperty("java.runtime.version"))
                .threadCount(threads.size())
                .deadlockedCount(deadlocks.size())
                .threads(threads)
                .build();

        return new ResponseEntityThreadDumpView(dump);
    }

    /**
     * Returns lightweight JVM startup and thread-count information, shown by the Threads tab of
     * the Maintenance portlet; raw millis values are included so a client can compute uptime.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @return JVM startup time and thread counts
     */
    @Operation(
            summary = "JVM thread info",
            description = "Returns lightweight JVM startup and thread-count summary "
                    + "(start time, uptime, current and peak thread count)."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "JVM thread info",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityThreadSystemInfoView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role required",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/_threads/info")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntityThreadSystemInfoView getThreadInfo(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        assertBackendUser(request, response);

        final RuntimeMXBean rmxbean = ManagementFactory.getRuntimeMXBean();
        final ThreadMXBean tb = ManagementFactory.getThreadMXBean();

        final SimpleDateFormat sdf = new SimpleDateFormat("dd MMM yyyy HH:mm:ss");
        final long startTimeMillis = rmxbean.getStartTime();

        final ThreadSystemInfoView info = ThreadSystemInfoView.builder()
                .serverId(currentServerId())
                .serverName(currentServerName())
                .systemStartupTime(sdf.format(new Date(startTimeMillis)))
                .startTimeMillis(startTimeMillis)
                .uptimeMillis(rmxbean.getUptime())
                .currentThreadCount(tb.getThreadCount())
                .peakThreadCount(tb.getPeakThreadCount())
                .build();

        return new ResponseEntityThreadSystemInfoView(info);
    }

    private static String currentServerId() {
        return APILocator.getServerAPI().readServerId();
    }

    private static String currentServerName() {
        return Try.of(() -> {
            final Server s = APILocator.getServerAPI().getCurrentServer();
            return s != null ? s.getName() : null;
        }).getOrNull();
    }

    private static boolean containsDotCMSFrame(final StackTraceElement[] stack) {
        for (final StackTraceElement ste : stack) {
            final String cls = ste.getClassName();
            if (cls.startsWith("com.dotmarketing") || cls.startsWith("com.dotcms")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Lists all Quartz scheduler jobs across every job group, with trigger details
     * including next fire time, misfire policy, and current running status.
     * <p>
     * Jobs whose detail or trigger cannot be loaded (e.g. {@code ClassNotFoundException}
     * after an upgrade removed the job class) are still surfaced with an {@code error}
     * field so they can be deleted via {@link #deleteSystemJob}. Jobs with no trigger
     * are skipped, mirroring the legacy {@code system_jobs.jsp} behavior.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @return List of Quartz job descriptors.
     */
    @Operation(
            summary = "List Quartz scheduler jobs",
            description = "Returns every Quartz scheduler job across all job groups, with "
                    + "trigger details (next fire time, misfire instruction) and current "
                    + "running status. Errored jobs (e.g. class not found after upgrade) "
                    + "are returned with an 'error' field so admins can clean them up. "
                    + "Note: these are Quartz scheduler jobs, NOT the JobQueueManager "
                    + "jobs exposed at /api/v1/jobs — those are a separate system."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "List of Quartz scheduler jobs",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntitySystemJobListView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role and Maintenance portlet access required",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/_systemJobs")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntitySystemJobListView listSystemJobs(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response) {

        assertBackendUser(request, response);

        final List<Map<String, Object>> jobs = new ArrayList<>();
        final org.quartz.Scheduler scheduler = QuartzUtils.getScheduler();
        final SimpleDateFormat fireTimeFormat = new SimpleDateFormat("yyyy-MM-dd 'at' HH:mm:ss z");
        final String[] groups;
        try {
            groups = scheduler.getJobGroupNames();
        } catch (Exception e) {
            Logger.error(this, "Unable to read Quartz job group names: " + e.getMessage(), e);
            throw new DotRuntimeException("Unable to read Quartz scheduler groups", e);
        }

        for (final String group : groups) {
            final String[] taskNames;
            try {
                taskNames = scheduler.getJobNames(group);
            } catch (Exception e) {
                Logger.warn(this, "Unable to read job names for group '" + group + "': " + e.getMessage());
                continue;
            }

            for (final String taskName : taskNames) {
                try {
                    final JobDetail detail = scheduler.getJobDetail(taskName, group);
                    final Trigger[] triggers = scheduler.getTriggersOfJob(taskName, group);
                    final Trigger trigger = (triggers != null && triggers.length > 0) ? triggers[0] : null;
                    if (trigger == null) {
                        continue;
                    }

                    final Map<String, Object> job = new LinkedHashMap<>();
                    job.put("name", taskName);
                    job.put("className", detail.getJobClass().getSimpleName());
                    job.put("group", group);
                    job.put("durable", detail.isDurable());
                    job.put("stateful", detail.isStateful());
                    job.put("volatile", detail.isVolatile());
                    job.put("running", QuartzUtils.isJobRunning(detail.getName(), detail.getGroup()));

                    if (trigger.getNextFireTime() != null) {
                        job.put("nextFireTime", trigger.getNextFireTime().getTime());
                        job.put("nextFireTimeFormatted",
                                fireTimeFormat.format(trigger.getNextFireTime()));
                    }

                    if (trigger instanceof CronTrigger) {
                        final int misfire = trigger.getMisfireInstruction();
                        if (misfire == CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING) {
                            job.put("misfireInstruction", "DO_NOTHING");
                        } else if (misfire == CronTrigger.MISFIRE_INSTRUCTION_FIRE_ONCE_NOW) {
                            job.put("misfireInstruction", "FIRE_ONCE_NOW");
                        } else {
                            job.put("misfireInstruction", "UNKNOWN");
                        }
                    }

                    jobs.add(job);
                } catch (Exception e) {
                    final Map<String, Object> errorJob = new LinkedHashMap<>();
                    errorJob.put("name", taskName);
                    errorJob.put("group", group);
                    errorJob.put("error", e.getMessage());
                    jobs.add(errorJob);
                }
            }
        }

        return new ResponseEntitySystemJobListView(jobs);
    }

    /**
     * Deletes a Quartz scheduler job by its group and name. Primarily used to remove
     * errored jobs that can no longer execute (e.g., class not found after an upgrade).
     * Returns 404 if the job does not exist in the scheduler.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @param group    Quartz job group name
     * @param name     Quartz job name
     * @return Confirmation containing the deleted job's name and group.
     */
    @Operation(
            summary = "Delete a Quartz scheduler job",
            description = "Removes a Quartz scheduler job (and all associated triggers) "
                    + "from the scheduler by its group and name. Used to clean up errored "
                    + "or orphaned jobs after upgrades. Returns 404 if no matching job "
                    + "exists in the scheduler."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Job deleted",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntitySystemJobDeleteView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role and Maintenance portlet access required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404",
                    description = "No job matches the supplied group and name",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_systemJobs/{group}/{name}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntitySystemJobDeleteView deleteSystemJob(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(description = "Quartz job group name", required = true)
            @PathParam("group") final String group,
            @Parameter(description = "Quartz job name", required = true)
            @PathParam("name") final String name) {

        final User user = assertBackendUser(request, response).getUser();
        return removeSystemJob(user, request, group, name);
    }

    /**
     * Deletes a Quartz scheduler job by its group and name, both sent as query parameters. Behaves
     * like {@link #deleteSystemJob(HttpServletRequest, HttpServletResponse, String, String)}, except
     * that it answers 400 (after the authorization check) when a parameter is null or the empty
     * string; every other value, including the text "null", is passed on to the lookup. It exists
     * because a job name or group may hold characters that the request normalization filter
     * refuses in a URL path (such as a semicolon), while the query string is not checked.
     *
     * @param request  The current {@link HttpServletRequest}
     * @param response The current {@link HttpServletResponse}
     * @param group    Quartz job group name
     * @param name     Quartz job name
     * @return Confirmation containing the deleted job's name and group.
     */
    @Operation(
            summary = "Delete a Quartz scheduler job by query parameters",
            description = "Same as the path variant, for jobs whose group or name holds "
                    + "characters a URL path cannot carry. Removes a Quartz scheduler job "
                    + "(and all associated triggers) by its group and name. Returns 400 if "
                    + "either parameter is missing or the empty string, and 404 if no matching job "
                    + "exists in the scheduler."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Job deleted",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntitySystemJobDeleteView.class))),
            @ApiResponse(responseCode = "400",
                    description = "The group or name parameter is missing or the empty string",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - CMS Administrator role and Maintenance portlet access required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404",
                    description = "No job matches the supplied group and name",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @Path("/_systemJobs")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public final ResponseEntitySystemJobDeleteView deleteSystemJobByQuery(
            @Parameter(hidden = true) @Context final HttpServletRequest request,
            @Parameter(hidden = true) @Context final HttpServletResponse response,
            @Parameter(description = "Quartz job group name", required = true)
            @QueryParam("group") final String group,
            @Parameter(description = "Quartz job name", required = true)
            @QueryParam("name") final String name) {

        final User user = assertBackendUser(request, response).getUser();
        // Only null or the empty string is refused here; the text "null" is a legal Quartz name,
        // and every other value is left to the lookup
        if (null == group || group.isEmpty() || null == name || name.isEmpty()) {
            throw new BadRequestException("Both the Quartz job group and name are required");
        }
        return removeSystemJob(user, request, group, name);
    }

    /**
     * Shared by both delete endpoints so they cannot drift: logs the deletion for the already
     * authorized user, then removes the job and its triggers. The group and name are used as
     * given, with no validation, so any name Quartz can hold can be deleted.
     *
     * @param user     The authorized backend user doing the delete
     * @param request  The current {@link HttpServletRequest}
     * @param group    Quartz job group name
     * @param name     Quartz job name
     * @return Confirmation containing the deleted job's name and group.
     */
    private ResponseEntitySystemJobDeleteView removeSystemJob(final User user,
            final HttpServletRequest request, final String group, final String name) {

        Logger.info(this, "Deleting Quartz job with name=" + name + " and group=" + group);
        SecurityLogger.logInfo(this.getClass(), String.format(
                "User '%s' (ip=%s) is deleting Quartz job name='%s' group='%s'",
                user.getUserId(), request.getRemoteAddr(), name, group));

        final boolean removed;
        try {
            // Removes errored jobs too: Quartz's own delete fails when the job's class is gone
            removed = QuartzUtils.removeJobAndTriggers(name, group);
        } catch (Exception e) {
            Logger.error(this, "Failed to delete Quartz job name=" + name + " group=" + group
                    + ": " + e.getMessage(), e);
            // The cause can carry database details, so it stays in the log and the response is generic
            final String messageKey = "message.Scheduler.deleteFailed";
            throw new WebApplicationException(Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity(messageKey,
                            Try.of(() -> LanguageUtil.get(user, messageKey)).getOrElse(messageKey)))))
                    .type(MediaType.APPLICATION_JSON_TYPE)
                    .build());
        }

        if (!removed) {
            throw new NotFoundException(String.format(
                    "No Quartz job found with name='%s' and group='%s'", name, group));
        }

        Logger.info(this, "Quartz job with name=" + name + " and group=" + group + " deleted");

        final Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted", true);
        result.put("name", name);
        result.put("group", group);
        return new ResponseEntitySystemJobDeleteView(result);
    }

    /**
     * Resolves the {@link MaintenanceJobHelper} CDI bean. Extracted to a protected method so
     * unit tests can override it without requiring a live CDI container.
     */
    @VisibleForTesting
    protected MaintenanceJobHelper resolveJobHelperBean() {
        return CDIUtils.getBean(MaintenanceJobHelper.class).orElseThrow(() ->
                new DotRuntimeException("MaintenanceJobHelper CDI bean not available"));
    }

    /**
     * Verifies that calling user is a backend user required to access the Maintenance portlet.
     *
     * @param request http request
     * @param response http response
     * @return {@link InitDataObject} instance associated to defined criteria.
     */
    private InitDataObject assertBackendUser(HttpServletRequest request, HttpServletResponse response) {
        return new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requireAdmin(true)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requiredPortlet(Portlet.MAINTENANCE)
                .init();
    }

    /**
     * Builds a file response with the provided information. The {@code entity} parameter can be an actual File, or the
     * Streaming Output of it.
     *
     * @param response The current {@link HttpServletResponse} instance.
     * @param entity   The Entity being sent back as the response.
     * @param fileName The name of the file in the response.
     *
     * @return The {@link Response} object.
     */
    private Response buildFileResponse(final HttpServletResponse response, final Object entity, final String fileName) {
        response.setHeader("Content-Disposition", "attachment; filename=" + fileName);
        return Response.ok(entity).build();
    }

}

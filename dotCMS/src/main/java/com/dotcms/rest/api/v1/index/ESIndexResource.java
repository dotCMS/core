package com.dotcms.rest.api.v1.index;

import com.dotcms.content.elasticsearch.util.ESMappingUtilHelper;
import com.liferay.portal.language.LanguageUtil;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.DELETE;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import org.glassfish.jersey.server.JSONP;
import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.MessageType;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessage;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.index.domain.ClusterStats;
import com.dotcms.content.elasticsearch.business.ContentletIndexAPI;
import com.dotcms.content.elasticsearch.business.ESIndexHelper;
import com.dotcms.content.elasticsearch.business.IndexType;
import com.dotcms.content.elasticsearch.business.IndiciesAPI;
import com.dotcms.content.index.IndexAPI;
import com.dotcms.content.index.IndexTimestamp;
import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.MigrationHaltReport;
import com.dotcms.content.index.domain.NodeStats;
import com.dotcms.content.elasticsearch.util.ESReindexationProcessStatus;
import com.dotcms.contenttype.model.type.ContentType;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResourceResponse;
import com.dotcms.rest.MessageEntity;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.LayoutAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.common.reindex.IndexResourceHelper;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.transform.ContentletToMapTransformer;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMap.Builder;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;


/**
 * Index endpoint for REST calls version 1
 *
 */
@Path("/v1/esindex")
@Tag(name = "Search Index", description = "Elasticsearch index management and operations")
public class ESIndexResource {

    private enum IndexAction{
        ACTIVATE,
        DEACTIVATE,
        CLEAR,
        OPEN,
        CLOSE;
        
        public static IndexAction fromString(String actionStr) {
            for(IndexAction action: IndexAction.values()) {
                if(action.name().equalsIgnoreCase(actionStr)) {
                    return action;
                }
                
            }
            return ACTIVATE;
        }
    }
    
    
    
    
    
    
    
	private final IndexAPI indexAPI;
	private final ESIndexHelper indexHelper;
    private final ContentletIndexAPI idxApi;


	public ESIndexResource(){
		this.indexAPI = APILocator.getESIndexAPI();
		this.indexHelper = ESIndexHelper.getInstance();
	    this.idxApi = APILocator.getContentletIndexAPI();


	}

	@VisibleForTesting
	ESIndexResource(IndexAPI indexAPI, ESIndexHelper indexHelper,
			WebResource webResource, LayoutAPI layoutAPI, IndiciesAPI indiciesAPI) {
		this.indexAPI = indexAPI;
		this.indexHelper = indexHelper;
        this.idxApi = APILocator.getContentletIndexAPI();

	}

    protected InitDataObject auth(
                                  final HttpServletRequest request,
                                  final HttpServletResponse response) {

        return auth(request, response, null);
    }

    protected InitDataObject auth(
            final HttpServletRequest request,
            final HttpServletResponse response,
            final String params) {

        return new WebResource
                .InitBuilder(request, response)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requiredPortlet("maintenance")
                .params(params)
                .init();
    }
    
    
    /**
     * Reports the name of the search cluster and the stats of one of its nodes: the master node,
     * or the first node listed when none is flagged as master.
     *
     * <p>The response is one flat object ({@code clusterName}, {@code name}, {@code master},
     * {@code host}, {@code address}, {@code size}, {@code count}). It used to write every node
     * under those same keys, which failed with "Multiple entries with same key" on any cluster of
     * two or more nodes (#38999); it now reports a single node so the shape stays unchanged.</p>
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @return the cluster name and one node's stats, or only the cluster name when no node
     *         reported stats
     */
    @Operation(
            operationId = "getClusterStats",
            summary = "Get search cluster stats",
            description = "Returns the cluster name and the stats of the master node (or the first"
                    + " node listed when none is flagged as master): name, master flag, host,"
                    + " transport address, index size and document count. Requires the CMS"
                    + " Administrator role and access to the Maintenance portlet."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Cluster name and one node's stats",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    description = "ResponseEntityView whose entity holds clusterName,"
                                            + " name, master, host, address, size and count"))),
            @ApiResponse(responseCode = "401", description = "Unauthorized - not authenticated"),
            @ApiResponse(responseCode = "403", description = "Forbidden - not a CMS Administrator"
                    + " or no access to the Maintenance portlet")
    })
    @CloseDBIfOpened
    @GET
    @JSONP
    @NoCache
    @Path("/cluster")
    @Produces({MediaType.APPLICATION_JSON})
    public Response getClusterStats(@Context final HttpServletRequest request, @Context final HttpServletResponse response) {

        auth(request, response);

        final ClusterStats clusterStats = APILocator.getESIndexAPI().getClusterStats();

        final Builder<String, Object> builder =
                        ImmutableMap.<String, Object>builder().put("clusterName", clusterStats.clusterName());

        reportedNode(clusterStats.nodeStats()).ifPresent(stats ->
            builder.put("name", stats.name())
                .put("master", stats.master())
                .put("host", stats.host())
                .put("address", stats.transportAddress())
                .put("size", stats.size())
                .put("count", stats.docCount()));

        return Response.ok(new ResponseEntityView<>(builder.build())).build();
    }

    /**
     * Picks the node whose stats {@link #getClusterStats} reports: the master node, or the first
     * node listed when none is flagged as master.
     *
     * @param nodes the stats of every node in the cluster
     * @return the node to report, or empty when there are no nodes
     */
    private static Optional<NodeStats> reportedNode(final List<NodeStats> nodes) {
        return nodes.stream().filter(NodeStats::master).findFirst()
                .or(() -> nodes.stream().findFirst());
    }
    
    /**
     * Lists the failed reindex records, each with its full contentlet.
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @return the failed records with their contentlets' field values
     * @throws DotDataException if the journal cannot be read
     * @deprecated embeds every failed record's field values, so the response grows with the size
     *             of the failed content (168 MB for a dozen oversized documents, #37269). Use
     *             {@code GET /api/v1/index/failed} ({@link FailedReindexRecordsResource}), which
     *             identifies each record without its content. The response is kept unchanged.
     */
    @Deprecated
    @Operation(
            operationId = "downloadRemainingRecordsAsCsv",
            summary = "List failed reindex records with their content (deprecated)",
            description = "Deprecated: use GET /api/v1/index/failed. Returns every failed reindex"
                    + " record together with the full contentlet, including all field values, so"
                    + " the response grows with the size of the failed content.",
            deprecated = true
    )
    @CloseDBIfOpened
    @GET
    @JSONP
    @NoCache
    @Path("/failed")
    @Produces({MediaType.APPLICATION_JSON})
    public Response downloadRemainingRecordsAsCsv(@Context final HttpServletRequest request,
                    @Context final HttpServletResponse response) throws DotDataException {
        auth(request, response);
        List<Map<String, Object>> results = new ArrayList<>();
        
        
        
        APILocator.getReindexQueueAPI().getFailedReindexRecords().stream().forEach(row->{
            Map<String, Object> failure = new HashMap<>();
            
            final Contentlet contentlet = Try.of(()->APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage(row.getIdentToIndex()))
                            .onFailure(e->Logger.warn(ESIndexResource.class, e.getMessage(), e))
                            .getOrElse(Contentlet::new);
            Map<String, Object> conMap = Try.of(() -> new ContentletToMapTransformer(contentlet).toMaps().get(0))
                            .onFailure(e->Logger.warn(ESIndexResource.class, e.getMessage(), e))
                            .getOrElse(HashMap::new);

            failure.put("identifier", row.getIdentToIndex());
            failure.put("serverId", row.getServerId());
            failure.put("failureReason", row.getLastResult());
            failure.put("priority", row.getPriority());
            // What the index still owes for this identifier. A parked removal has no contentlet
            // left to resolve, so without this the row reads as a reindex with a blank title and
            // sends the operator looking for content that was deliberately destroyed (#37276).
            failure.put("operation", row.isDelete() ? "delete" : "reindex");
            if(contentlet!=null) {
                try {
                    failure.put("title", contentlet.getTitle());
                    failure.put("inode", contentlet.getInode());
                    failure.put("contentlet", conMap);
                }
                catch(Exception e) {
                    Logger.warn(this.getClass(), "unable to map content:" + e, e);
                }
            }
            
            results.add(failure);
        });

        return Response.ok(results).build();
    }

    /**
     * Clears the parked reindex records: the ones whose retries ran out. Records still being
     * retried are kept, and who cleared, how many and which identifiers are logged, because the
     * cleared content stays out of the index with nothing else pointing at it (#37270).
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @return {@code {"cleared": true, "count": N}}
     * @throws DotDataException if the journal cannot be updated
     */
    @Operation(
            operationId = "deleteFailedRecords",
            summary = "Clear parked reindex records",
            description = "Deletes every parked reindex record (one whose retries ran out) and logs"
                    + " who cleared, how many and the identifiers. Records still being retried are"
                    + " kept. The cleared content stays out of the index until it is saved again or"
                    + " a full reindex runs; to index it instead, use POST"
                    + " /api/v1/index/failed/retry. The response entity is {\"cleared\": true,"
                    + " \"count\": N}; before #37270 it was a bare true. Requires the CMS"
                    + " Administrator role and access to the Maintenance portlet."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Parked records cleared",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ResponseEntityClearedFailedRecordsView.class))),
            @ApiResponse(responseCode = "401", description = "Unauthorized - not authenticated, or the"
                    + " user lacks the CMS Administrator role or access to the Maintenance portlet",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON))
    })
    @CloseDBIfOpened
    @DELETE
    @JSONP
    @NoCache
    @Path("/failed")
    @Produces({MediaType.APPLICATION_JSON})
    public Response deleteFailedRecords(@Context final HttpServletRequest request, @Context final HttpServletResponse response)
                    throws DotDataException {
        final InitDataObject init = auth(request, response);
        final int count = APILocator.getReindexQueueAPI().clearParkedRecords(init.getUser());
        return Response.ok(new ResponseEntityClearedFailedRecordsView(
                new ClearedFailedRecordsView(true, count))).build();
    }

    @CloseDBIfOpened
    @POST
    @JSONP
    @NoCache
    @Path("/optimize")
    @Produces({MediaType.APPLICATION_JSON})
    public Response optimizeIndices(@Context final HttpServletRequest request, @Context final HttpServletResponse response) {
        final InitDataObject init = auth(request, response);
        final ContentletIndexAPI api = APILocator.getContentletIndexAPI();
        final List<String> indices = api.listDotCMSIndices();
        api.optimize(indices);
        final String message = Try.of(()-> LanguageUtil.get(APILocator.getCompanyAPI().getDefaultCompany(),"message.cmsmaintenance.cache.indexoptimized")).get();
        sendAdminMessage(message, MessageSeverity.INFO,init.getUser(), 0);
        return Response.ok().build();
    }

    @CloseDBIfOpened
    @DELETE
    @JSONP
    @NoCache
    @Path("/cache")
    @Produces({MediaType.APPLICATION_JSON})
    public Response flushIndiciesCache(@Context final HttpServletRequest request, @Context final HttpServletResponse response) {
        final InitDataObject init = auth(request, response);
        final ContentletIndexAPI api = APILocator.getContentletIndexAPI();
        final List<String> indices = api.listDotCMSIndices();
        final Map<String, Integer> data = APILocator.getESIndexAPI().flushCaches(indices);
        String message = Try.of(()->LanguageUtil.get(APILocator.getCompanyAPI().getDefaultCompany(),"maintenance.index.cache.flush.message")).get();
        message=message.replace("{0}", String.valueOf(data.get("successfulShards")));
        message=message.replace("{1}", String.valueOf(data.get("failedShards")));
        sendAdminMessage(message, MessageSeverity.INFO, init.getUser(),5000);
        return Response.ok(new ResponseEntityView<>(data)).build();

    }


    @Deprecated
    @PUT
    @Path("/create/{params:.*}")
    @Produces("text/plain")
    public Response createIndex(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) {
        try {
            InitDataObject init=auth(httpServletRequest, httpServletResponse, params);

            final String shardsParam = init.getParamsMap().get("shards");
            if (!UtilMethods.isSet(shardsParam) || !Try.of(() -> Integer.parseInt(shardsParam)).isSuccess()) {
                Logger.warn(this, "createIndex called with missing/invalid 'shards' param. URI: " + httpServletRequest.getRequestURI());
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity("Missing or invalid required 'shards' parameter").build();
            }
            final int shards = Integer.parseInt(shardsParam);
            boolean live = init.getParamsMap().containsKey("live") ? Boolean.parseBoolean(init.getParamsMap().get("live")) : false;
            String indexName = init.getParamsMap().get("index");

            if (indexName == null) {
                indexName = IndexTimestamp.now();
            }
            indexName = (live) ? "live_" + indexName : "working_" + indexName;

            APILocator.getContentletIndexAPI().createContentIndex(indexName, shards);
            ESMappingUtilHelper.getInstance().addCustomMapping(indexName);

            return Response.ok(indexName).build();
        } catch (Exception de) {
            Logger.error(this, "Error on createIndex. URI: "+httpServletRequest.getRequestURI(),de);
            return Response.serverError().build();
        }
    }
    
    /**
     * use modIndex instead, e.g. PUT /api/v1/esindex/{indexName}?action=clear
     * @param httpServletRequest
     * @param httpServletResponse
     * @param params
     * @return
     */
    @Deprecated
    @PUT
    @Path("/clear/{params:.*}")
    public Response clearIndex(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) throws DotDataException, IOException {

        InitDataObject init=auth(httpServletRequest,httpServletResponse, params);
        String indexName = this.indexHelper.getIndexNameOrAlias(init.getParamsMap(),"index","alias",this.indexAPI);
        return modIndex(httpServletRequest, httpServletResponse, indexName, IndexAction.CLEAR.name());
    }

    @CloseDBIfOpened
    @GET
    @JSONP
    @NoCache
    @Path("/reindex")
    @Produces({MediaType.APPLICATION_JSON})
    public Response getReindexationProgress(@Context final HttpServletRequest request,
                    @Context final HttpServletResponse response) throws DotDataException {

        final InitDataObject init = auth(request, response);

        return Response.ok(new ResponseEntityView(ESReindexationProcessStatus.getProcessIndexationMap())).build();

    }
    private static final String DOTALL="DOTALL";
    
    
    @CloseDBIfOpened
    @POST
    @JSONP
    @NoCache
    @Path("/reindex")
    @Produces({MediaType.APPLICATION_JSON})
    public Response startReindex(@Context final HttpServletRequest request, @Context final HttpServletResponse response, @DefaultValue(DOTALL) @QueryParam("contentType") String contentType) throws DotDataException, DotSecurityException {
        final InitDataObject init = auth(request, response);
        int shards = Config.getIntProperty("es.index.number_of_shards", 1) ;

        System.setProperty("es.index.number_of_shards", String.valueOf(shards));
        Logger.info(this, "Running Contentlet Reindex");

        // Captured before the call: a shadow-phase OpenSearch failure is absorbed deep in the index
        // layer, which halts the migration to ES-only without any of it reaching this response.
        final boolean migrationWasRunning = !MigrationPhase.current().isMigrationNotStarted();

        if(!DOTALL.equals(contentType)) {
            ContentType type = APILocator.getContentTypeAPI(APILocator.systemUser()).find(contentType);
            Logger.info(this.getClass(), "Starting reindex of " + type.name());
            APILocator.getContentletIndexAPI().removeContentFromIndexByStructureInode(type.id());
            APILocator.getContentletAPI().refresh(type);
        }
        else {
            APILocator.getContentletAPI().refreshAllContent();
        }

        final Optional<String> haltMessage = migrationHaltMessage(migrationWasRunning);
        if (haltMessage.isPresent()) {
            Logger.warn(this.getClass(), haltMessage.get());
            return Response.ok(new ResponseEntityView<>(
                    ESReindexationProcessStatus.getProcessIndexationMap(),
                    List.of(new MessageEntity(haltMessage.get())))).build();
        }

        return getReindexationProgress(request, response);

    }

    /**
     * Returns what to tell the operator when the OpenSearch migration switched itself off while this
     * request was running, or empty when it did not (issue #36222).
     *
     * <p>The reindex itself succeeds on Elasticsearch — that degradation is deliberate — but it must
     * not be silent: without this the response is indistinguishable from a run where nothing went
     * wrong, and the only trace is a log line nobody is watching.</p>
     *
     * @param migrationWasRunning whether the migration was active before the reindex was triggered
     * @return the operator-facing message, if the migration was halted during this request
     */
    private static Optional<String> migrationHaltMessage(final boolean migrationWasRunning) {
        if (!migrationWasRunning || !MigrationPhase.current().isMigrationNotStarted()) {
            return Optional.empty();
        }
        return Optional.of(MigrationHaltReport.last()
                .map(MigrationHaltReport::operatorMessage)
                .orElse("The OpenSearch migration was switched off while this reindex was starting"
                        + " and dotCMS is serving from Elasticsearch only. See the log for the"
                        + " cause, and re-enable the migration phase once it is fixed."));
    }
    
    @CloseDBIfOpened
    @DELETE
    @JSONP
    @NoCache
    @Path("/reindex")
    @Produces({MediaType.APPLICATION_JSON})
    public Response stopReindexation(@Context final HttpServletRequest request, 
                    @Context final HttpServletResponse response, 
                    @DefaultValue("true") @QueryParam("switch") boolean switchMe)
                    throws DotDataException {
        final InitDataObject init = auth(request, response);
        

        if(switchMe) {
            APILocator.getContentletIndexAPI().stopFullReindexationAndSwitchover();
        }else {
            APILocator.getContentletIndexAPI().stopFullReindexation();
        }
        sendAdminMessage("reindex stopped", MessageSeverity.INFO,init.getUser(), 5000);
        return getReindexationProgress(request, response);
    }
    
    
    @CloseDBIfOpened
    @DELETE
    @JSONP
    @NoCache
    @Path("/{indexName: .*}")
    @Produces({MediaType.APPLICATION_JSON})
    public Response deleteIndex(@Context final HttpServletRequest request, @Context final HttpServletResponse response,
                    @PathParam("indexName") final String indexName) throws DotDataException {
        
        final InitDataObject init = auth(request, response);

        // Accept either the short name (as the UI sends it) or the full physical name with the
        // cluster prefix (as `_cat/indices` reports it): normalize to the cluster-stripped form
        // that listDotCMSIndices()/delete() expect, so a full physical name no longer 404s
        // (issue #35640, TC-016).
        final String resolvedName = indexAPI.removeClusterIdFromName(indexName);

        // Site-search indices are a separate subsystem (their own OS-aware router, plain names,
        // own siteSearch DB slot) and are NOT in listDotCMSIndices() — route them to the site-search
        // API instead of the content delete path, which would mis-tag the OS name and orphan it
        // (issue #35640).
        if (IndexType.SITE_SEARCH.is(resolvedName)) {
            return deleteSiteSearchIndex(request, response, init, resolvedName, indexName);
        }

        if(indexDoesNotExist(resolvedName) ){
            // Readable 404 body (no stack trace) so a mistyped/nonexistent name is clear
            // (issue #35640, TC-017).
            return Response.status(Response.Status.NOT_FOUND)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity("INDEX_NOT_FOUND", "Index not found: " + indexName)))).build();
        }

        // delete() throws on a primary-provider failure and returns false on an unacknowledged
        // delete — neither may be reported as success (issue #36430). A DotStateException means
        // the index is active/building and stays a readable 400 (issue #35640, TC-018).
        final boolean deleted;
        try {
            deleted = idxApi.delete(resolvedName);
        } catch (final DotStateException e) {
            Logger.warn(this, "Rejected deletion of index '" + resolvedName + "': " + e.getMessage());
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity("INDEX_NOT_DELETABLE", e.getMessage())))).build();
        } catch (final Exception e) {
            // Primary-provider delete failure — error toast + 500, not a success report (#36430).
            Logger.error(this, "Error deleting index " + resolvedName + ": " + e.getMessage(), e);
            sendAdminMessage("Index:" + resolvedName + " could not be deleted",
                    MessageSeverity.ERROR, init.getUser(), 5000);
            return Response.status(Response.Status.INTERNAL_SERVER_ERROR).build();
        }
        if (!deleted) {
            // Unacknowledged delete — surface as an error toast + 500 (#36430).
            sendAdminMessage("Index:" + resolvedName + " could not be deleted",
                    MessageSeverity.ERROR, init.getUser(), 5000);
            return Response.status(Response.Status.INTERNAL_SERVER_ERROR).build();
        }

        String message = "Index:" + resolvedName + " deleted";


        sendAdminMessage(message, MessageSeverity.INFO,init.getUser(), 5000);


        return getIndexStatus(request, response);

    }
    /**
     * use modIndex instead, e.g. PUT /api/v1/esindex/{indexName}?action=activate
     * @param httpServletRequest
     * @param httpServletResponse
     * @param params
     * @return
     */
    @Deprecated
    @PUT
    @Path("/activate/{params:.*}")
    public Response activateIndex(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) throws DotDataException, IOException {
        InitDataObject init=auth(httpServletRequest,httpServletResponse, params);
        String indexName = this.indexHelper.getIndexNameOrAlias(init.getParamsMap(),"index","alias",this.indexAPI);
        return modIndex(httpServletRequest, httpServletResponse, indexName, IndexAction.ACTIVATE.name());
    }
    
    
    /**
     * use modIndex instead, e.g. PUT /api/v1/esindex/{indexName}?action=deactivate
     * @param httpServletRequest
     * @param httpServletResponse
     * @param params
     * @return
     */
    @Deprecated
    @PUT
    @Path("/deactivate/{params:.*}")
    public Response deactivateIndex(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) throws DotDataException, IOException {
        InitDataObject init=auth(httpServletRequest,httpServletResponse, params);
        String indexName = this.indexHelper.getIndexNameOrAlias(init.getParamsMap(),"index","alias",this.indexAPI);
        return modIndex(httpServletRequest, httpServletResponse, indexName, IndexAction.DEACTIVATE.name());
    }

    /**
     * use modIndex instead, e.g. PUT /api/v1/esindex/{indexName}?action=close
     * @param httpServletRequest
     * @param httpServletResponse
     * @param params
     * @return
     */
    @Deprecated
    @PUT
    @Path("/close/{params:.*}")
    public Response closeIndex(@Context HttpServletRequest httpServletRequest,@Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) throws DotDataException, IOException {
        InitDataObject init=auth(httpServletRequest,httpServletResponse, params);
        String indexName = this.indexHelper.getIndexNameOrAlias(init.getParamsMap(),"index","alias",this.indexAPI);
        return modIndex(httpServletRequest, httpServletResponse, indexName, IndexAction.CLOSE.name());
    }
    
    /**
     * use modIndex instead, e.g. PUT /api/v1/esindex/{indexName}?action=open
     * @param httpServletRequest
     * @param httpServletResponse
     * @param params
     * @return
     */
    @Deprecated
    @PUT
    @Path("/open/{params:.*}")
    public Response openIndex(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) {
        try {
            InitDataObject init=auth(httpServletRequest, httpServletResponse, params);
            String indexName = this.indexHelper.getIndexNameOrAlias(init.getParamsMap(),"index","alias",this.indexAPI);
            APILocator.getESIndexAPI().openIndex(indexName);

            return Response.ok().build();
        } catch (Exception e) {
            Logger.error(this.getClass(),"Exception trying to open index: " + e.getMessage(), e);
            return ResponseUtil.mapExceptionResponse(e);
        }
    }

    @Deprecated
    @GET
    @Path("/active/{params:.*}")
    @Produces("text/plain")
    public Response getActive(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) {
        try {
            InitDataObject init=auth(httpServletRequest,httpServletResponse, params);

            //Creating an utility response object
            ResourceResponse responseResource = new ResourceResponse( init.getParamsMap() );

            return responseResource.response( APILocator.getContentletIndexAPI().getActiveIndexName( init.getParamsMap().get( "type" ) ) );
        } catch (Exception e) {
            Logger.error(this.getClass(),"Exception trying to get active index: " + e.getMessage(), e);
            return ResponseUtil.mapExceptionResponse(e);
        }
    }



    @GET
    @Path("/indexlist/{params:.*}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response indexList(@Context HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse, @PathParam("params") String params) {
        try {
            InitDataObject init = auth(httpServletRequest, httpServletResponse);

            //Creating an utility response object

            return Response.ok(new ResponseEntityView<>(APILocator.getContentletIndexAPI().listDotCMSIndices())).build();
        } catch (Exception e) {
            Logger.error(this.getClass(),"Exception trying to list indices: " + e.getMessage(), e);
            return ResponseUtil.mapExceptionResponse(e);
        }
    }
    
    
    /**
     * sends an admin growl message
     * @param message
     * @param severity
     * @param user
     * @param millis
     */
    @CloseDBIfOpened
    private void sendAdminMessage(final String message, final MessageSeverity severity, final User user, final long millis) {


        final SystemMessageBuilder systemMessageBuilder = new SystemMessageBuilder();



        SystemMessage systemMessage = systemMessageBuilder.setMessage(message).setType(MessageType.SIMPLE_MESSAGE)
                        .setSeverity(severity).setLife(millis).create();

        SystemMessageEventUtil.getInstance().pushMessage(systemMessage, ImmutableList.of(user.getUserId()));
    }

    /**
     * Activates, deactivates, clears, opens or closes an index, as named by the {@code action}
     * query parameter (activate when it is missing or unknown). Content indices go through the
     * content index API; site-search indices go through the site-search subsystem, which does not
     * support clear. Requires a CMS administrator with the Maintenance portlet.
     *
     * @param request   the current request
     * @param response  the current response
     * @param indexName the index name, with or without the cluster prefix
     * @param action    activate, deactivate, clear, open or close
     * @return the index status on success; 404 when the index does not exist; 400 when the change
     * is not allowed
     * @throws DotDataException if the index cannot be changed
     * @throws IOException      on an index-engine error
     */
    @CloseDBIfOpened
    @PUT
    @JSONP
    @NoCache
    @Path("/{indexName: .*}")
    @Produces({MediaType.APPLICATION_JSON})
    public Response modIndex(@Context final HttpServletRequest request, @Context final HttpServletResponse response,
                    @PathParam("indexName") final String indexName, @QueryParam("action") final String action) throws DotDataException, IOException {

        final InitDataObject init = auth(request, response);
        final IndexAction indexAction = IndexAction.fromString(action);

        // Same normalization as deleteIndex: accept both the short name and the full physical
        // name (with cluster prefix) so this endpoint stays consistent and does not 404 on the
        // latter (issue #35640, TC-016).
        final String resolvedName = indexAPI.removeClusterIdFromName(indexName);

        // Site-search indices are not in the content index lists and have their own default
        // pointer, so they are changed through the site-search subsystem, as deleteIndex does.
        if (IndexType.SITE_SEARCH.is(resolvedName)) {
            return modSiteSearchIndex(request, response, init, indexAction, resolvedName, indexName);
        }

        if(indexDoesNotExist(resolvedName) ){
            // Readable 404 body, consistent with deleteIndex (issue #35640, TC-017).
            return Response.status(Response.Status.NOT_FOUND)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity("INDEX_NOT_FOUND", "Index not found: " + indexName)))).build();
        }


        try {
            switch(indexAction){
                case DEACTIVATE:
                    APILocator.getContentletIndexAPI().deactivateIndex(resolvedName);
                    break;
                case CLEAR:
                    APILocator.getESIndexAPI().clearIndex(resolvedName);
                    break;
                case OPEN:
                    APILocator.getESIndexAPI().openIndex(resolvedName);
                    break;
                case CLOSE:
                    APILocator.getESIndexAPI().closeIndex(resolvedName);
                    break;
                default:
                    APILocator.getContentletIndexAPI().activateIndex(resolvedName);

            }
        } catch (final DotStateException e) {
            // CLEAR is delete + recreate, so it is guarded like delete: an active/building index
            // is rejected with a readable 400 instead of a stack trace (issue #35640, TC-018).
            Logger.warn(this, "Rejected '" + action + "' on index '" + resolvedName + "': " + e.getMessage());
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity("INDEX_NOT_MODIFIABLE", e.getMessage())))).build();
        }
        String message = indexAction.name().toLowerCase() + " " + resolvedName;
        
        sendAdminMessage(message, MessageSeverity.INFO,init.getUser(), 5000);
        
        
        return getIndexStatus(request, response);

    }
    
    @CloseDBIfOpened
    @GET
    @JSONP
    @NoCache
    @Path("/")
    @Produces({MediaType.APPLICATION_JSON})
    public Response getIndexStatus(@Context final HttpServletRequest request,
                    @Context final HttpServletResponse response) throws DotDataException  {

        
        final InitDataObject init = auth(request, response);

        return Response.ok(new ResponseEntityView<>(
                IndexResourceHelper.getInstance().indexStatsList())).build();

    }
    
    /**
     * Returns {@code true} when the given index name is present in neither the open nor the
     * closed dotCMS index list — i.e. the index does <strong>not</strong> exist. Named for the
     * caller's guard ({@code if (indexDoesNotExist(...)) return 404}).
     */
    private boolean indexDoesNotExist(final String indexName) {
        return !idxApi.listDotCMSIndices().contains(indexName) && !idxApi.listDotCMSClosedIndices().contains(indexName) ;
    }

    /**
     * Activates, deactivates, opens or closes a site-search index. Activating makes it the
     * default site-search index and deactivating removes it as the default, through the
     * site-search subsystem; deactivating an index that is not the default changes nothing.
     * Opening and closing act on the index itself. Clearing is not supported for site-search
     * indices.
     *
     * @param request       the current request
     * @param response      the current response
     * @param init          the authenticated request data
     * @param indexAction   the change to make
     * @param resolvedName  the index name without the cluster prefix
     * @param requestedName the index name as the caller sent it, used in error messages
     * @return the index status on success; 404 when the index does not exist; 400 for a clear;
     * 500 when the change fails
     * @throws DotDataException if the index status cannot be read afterwards
     */
    private Response modSiteSearchIndex(final HttpServletRequest request,
            final HttpServletResponse response, final InitDataObject init,
            final IndexAction indexAction, final String resolvedName, final String requestedName)
            throws DotDataException {

        final com.dotmarketing.sitesearch.business.SiteSearchAPI siteSearchAPI =
                APILocator.getSiteSearchAPI();

        if (!siteSearchIndexExists(siteSearchAPI, resolvedName)) {
            return Response.status(Response.Status.NOT_FOUND)
                    .entity(new ResponseEntityView<>(List.of(
                            new ErrorEntity("INDEX_NOT_FOUND", "Index not found: " + requestedName)))).build();
        }

        if (indexAction == IndexAction.CLEAR) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity("INDEX_NOT_MODIFIABLE",
                            "Site-search indices cannot be cleared: " + requestedName)))).build();
        }

        try {
            switch (indexAction) {
                case DEACTIVATE:
                    // deactivateIndex clears the default whatever the name, so only the default
                    // index may clear it; deactivating any other index changes nothing.
                    if (siteSearchAPI.isDefaultIndex(resolvedName)) {
                        siteSearchAPI.deactivateIndex(resolvedName);
                    }
                    break;
                case OPEN:
                    APILocator.getESIndexAPI().openIndex(resolvedName);
                    break;
                case CLOSE:
                    APILocator.getESIndexAPI().closeIndex(resolvedName);
                    break;
                default:
                    siteSearchAPI.activateIndex(resolvedName);
            }
        } catch (final DotDataException | IOException | RuntimeException e) {
            Logger.error(this, "Error trying to " + indexAction.name().toLowerCase()
                    + " site-search index '" + resolvedName + "': " + e.getMessage(), e);
            return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                    .entity(new ResponseEntityView<>(List.of(new ErrorEntity("INDEX_MODIFY_ERROR",
                            "Could not " + indexAction.name().toLowerCase() + " index: " + requestedName)))).build();
        }

        sendAdminMessage(indexAction.name().toLowerCase() + " " + resolvedName,
                MessageSeverity.INFO, init.getUser(), 5000);
        return getIndexStatus(request, response);
    }

    /**
     * Tells whether a site-search index exists, open or closed. Both lists are needed: on
     * OpenSearch the list of indices holds open indices only.
     *
     * @param siteSearchAPI the site-search API
     * @param indexName     the index name without the cluster prefix
     * @return {@code true} if the index exists
     */
    private static boolean siteSearchIndexExists(
            final com.dotmarketing.sitesearch.business.SiteSearchAPI siteSearchAPI,
            final String indexName) {
        return siteSearchAPI.listIndices().contains(indexName)
                || siteSearchAPI.listClosedIndices().contains(indexName);
    }

    /**
     * Deletes a site-search index through the site-search subsystem (its own ES/OS-aware router),
     * translating its outcome to REST responses consistently with the content delete path:
     * 404 when the index is unknown, 400 when it is the active index (deactivate first),
     * 500 on an engine error. See issue #35640.
     */
    private Response deleteSiteSearchIndex(final HttpServletRequest request,
            final HttpServletResponse response, final InitDataObject init,
            final String resolvedName, final String requestedName) throws DotDataException {

        final com.dotmarketing.sitesearch.business.SiteSearchAPI siteSearchAPI =
                APILocator.getSiteSearchAPI();

        if (!siteSearchIndexExists(siteSearchAPI, resolvedName)) {
            return Response.status(Response.Status.NOT_FOUND)
                    .entity(new ResponseEntityView<>(List.of(
                            new ErrorEntity("INDEX_NOT_FOUND", "Index not found: " + requestedName)))).build();
        }

        try {
            siteSearchAPI.deleteIndex(resolvedName);
        } catch (final DotStateException e) {
            Logger.warn(this, "Rejected deletion of site-search index '" + resolvedName + "': " + e.getMessage());
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ResponseEntityView<>(List.of(
                            new ErrorEntity("INDEX_NOT_DELETABLE", e.getMessage())))).build();
        } catch (final IOException | DotDataException e) {
            Logger.error(this, "Error deleting site-search index '" + resolvedName + "': " + e.getMessage(), e);
            return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                    .entity(new ResponseEntityView<>(List.of(
                            new ErrorEntity("INDEX_DELETE_ERROR", "Could not delete index: " + requestedName)))).build();
        }

        sendAdminMessage("Index:" + resolvedName + " deleted", MessageSeverity.INFO, init.getUser(), 5000);
        return getIndexStatus(request, response);
    }
}

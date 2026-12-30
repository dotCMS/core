package com.dotcms.content.elasticsearch.business;

import static com.dotcms.content.elasticsearch.business.ESIndexHelper.SNAPSHOT_PREFIX;
import static com.dotcms.util.DotPreconditions.checkArgument;

import com.dotcms.cluster.ClusterUtils;
import com.dotcms.content.elasticsearch.util.RestHighLevelClientProvider;
import com.dotcms.content.index.IndexAPI;
import com.dotcms.content.index.IndexTag;
import com.dotcms.repackage.org.dts.spell.utils.FileUtils;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.AdminLogger;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.ZipUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.rainerhahnekamp.sneakythrow.Sneaky;
import io.vavr.Lazy;
import io.vavr.control.Try;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.apache.commons.lang.StringUtils;
import org.apache.http.client.config.RequestConfig;
import org.elasticsearch.ElasticsearchException;
import org.elasticsearch.ElasticsearchStatusException;
import org.elasticsearch.action.admin.cluster.health.ClusterHealthRequest;
import org.elasticsearch.action.admin.cluster.health.ClusterHealthRequest.Level;
import org.elasticsearch.action.admin.cluster.health.ClusterHealthResponse;
import org.elasticsearch.action.admin.cluster.repositories.delete.DeleteRepositoryRequest;
import org.elasticsearch.action.admin.cluster.repositories.get.GetRepositoriesRequest;
import org.elasticsearch.action.admin.cluster.repositories.get.GetRepositoriesResponse;
import org.elasticsearch.action.admin.cluster.repositories.put.PutRepositoryRequest;
import org.elasticsearch.action.admin.cluster.settings.ClusterGetSettingsRequest;
import org.elasticsearch.action.admin.cluster.settings.ClusterGetSettingsResponse;
import org.elasticsearch.action.admin.cluster.snapshots.create.CreateSnapshotRequest;
import org.elasticsearch.action.admin.cluster.snapshots.create.CreateSnapshotResponse;
import org.elasticsearch.action.admin.cluster.snapshots.get.GetSnapshotsRequest;
import org.elasticsearch.action.admin.cluster.snapshots.get.GetSnapshotsResponse;
import org.elasticsearch.action.admin.cluster.snapshots.restore.RestoreSnapshotRequest;
import org.elasticsearch.action.admin.cluster.snapshots.restore.RestoreSnapshotResponse;
import org.elasticsearch.action.admin.indices.alias.IndicesAliasesRequest;
import org.elasticsearch.action.admin.indices.alias.get.GetAliasesRequest;
import org.elasticsearch.action.admin.indices.cache.clear.ClearIndicesCacheRequest;
import org.elasticsearch.action.admin.indices.cache.clear.ClearIndicesCacheResponse;
import org.elasticsearch.client.indices.CloseIndexRequest;
import org.elasticsearch.action.admin.indices.delete.DeleteIndexRequest;
import org.elasticsearch.action.admin.indices.forcemerge.ForceMergeRequest;
import org.elasticsearch.action.admin.indices.forcemerge.ForceMergeResponse;
import org.elasticsearch.action.admin.indices.open.OpenIndexRequest;
import org.elasticsearch.action.admin.indices.settings.put.UpdateSettingsRequest;
import org.elasticsearch.action.support.IndicesOptions;
import org.elasticsearch.action.support.master.AcknowledgedResponse;
import org.elasticsearch.client.GetAliasesResponse;
import org.elasticsearch.client.Request;
import org.elasticsearch.client.RequestOptions;
import org.elasticsearch.client.Response;
import org.elasticsearch.client.RestClient;
import com.dotcms.content.index.domain.ClusterIndexHealth;
import com.dotcms.content.index.domain.CreateIndexStatus;
import com.dotcms.content.index.domain.SearchClusterHealth;
import org.elasticsearch.client.indices.CreateIndexRequest;
import org.elasticsearch.client.indices.CreateIndexResponse;
import org.elasticsearch.client.indices.GetIndexRequest;
import org.elasticsearch.common.unit.ByteSizeValue;
import org.elasticsearch.cluster.metadata.RepositoryMetadata;
import org.elasticsearch.common.settings.Settings;
import org.elasticsearch.common.unit.TimeValue;
import org.elasticsearch.repositories.fs.FsRepository;
import org.elasticsearch.rest.RestStatus;
import org.elasticsearch.snapshots.SnapshotInfo;


public class ESIndexAPI implements IndexAPI {

    private  final String MAPPING_MARKER = "mapping=";
    private  final String JSON_RECORD_DELIMITER = "---+||+-+-";
    public static final String BACKUP_REPOSITORY = "backup";
    private final String REPOSITORY_PATH = "path.repo";

	public static final int INDEX_OPERATIONS_TIMEOUT_IN_MS =
			Config.getIntProperty("ES_INDEX_OPERATIONS_TIMEOUT", 15000);

	final private Lazy<ContentletIndexAPI> iapi;
	final private ESIndexHelper esIndexHelper;

    public ESIndexAPI() {
        this.iapi = Lazy.of(ContentletIndexAPIImpl::new);
        this.esIndexHelper = ESIndexHelper.getInstance();
    }

    private class IndexSortByDate implements Comparator<String> {
        public int compare(String o1, String o2) {
            if (o1 == null || o2 == null) {
                return 0;
            }
            if (o1.indexOf("_") < 0) {
                return 1;
            }
            if (o2.indexOf("_") < 0) {
                return -1;
            }
            String one = o1.split("_")[1];
            String two = o2.split("_")[1];
            return two.compareTo(one);
        }
    }

	@SuppressWarnings("unchecked")
	public Map<String, com.dotcms.content.index.domain.IndexStats> getIndicesStats() {
        final Request request = new Request("GET", "/" + getClusterPrefix() + "*/_stats");
		final Map<String, Object> jsonMap = performLowLevelRequest(request);

		final Map<String, com.dotcms.content.index.domain.IndexStats> indexStatsMap = new HashMap<>();

		final Map<String, Object> indices = (Map<String, Object>)jsonMap.get("indices");

		indices.forEach((key, value)-> {
            if (hasClusterPrefix(key)) {

                final Map<String, Object> indexStats = (Map<String, Object>) ((Map<String, Object>)
                        indices.get(key)).get("primaries");

                final Object countObject = ((Map<String, Object>) indexStats.get("docs")).get("count");
                final long numOfDocs = Long.valueOf(countObject!=null? countObject.toString():"0");

                final Object sizeObject = ((Map<String, Object>) indexStats.get("store"))
                        .get("size_in_bytes");
                final long sizeInBytes = Long.valueOf(sizeObject!=null? sizeObject.toString():"0");

                final String indexNameWithoutPrefix = removeClusterIdFromName(key);
                indexStatsMap.put(indexNameWithoutPrefix,
                        com.dotcms.content.index.domain.IndexStats.builder()
                                .indexName(indexNameWithoutPrefix)
                                .documentCount(numOfDocs)
                                .sizeRaw(sizeInBytes)
                                .size(new ByteSizeValue(sizeInBytes).toString())
                                .build());
            }
		});

		return indexStatsMap;
	}

    /**
     * This method will flush ElasticSearches field and filter 
     * caches.  The operation can take up to a minute to complete
     * 
     * @param indexNames
     * @return
     * @throws InterruptedException
     * @throws ExecutionException
     */
	public Map<String, Integer> flushCaches(final List<String> indexNames)  {
		Logger.warn(this.getClass(), "Flushing Elasticsearch index caches:" + indexNames);
		if(indexNames==null || indexNames.isEmpty()) {
			return ImmutableMap.of("failedShards",0, "successfulShards", 0);
		}

		ClearIndicesCacheRequest request = new ClearIndicesCacheRequest(
                indexNames.stream().map(indexName -> getNameWithClusterIDPrefix(indexName)).collect(
                        Collectors.toList()).toArray(new String[0]));

		ClearIndicesCacheResponse clearCacheResponse = Sneaky.sneak(()->(
				RestHighLevelClientProvider.getInstance().getClient().indices()
				.clearCache(request, RequestOptions.DEFAULT)));


		Map<String, Integer> map= ImmutableMap.of("failedShards",
				clearCacheResponse.getFailedShards(), "successfulShards",
				clearCacheResponse.getSuccessfulShards());

		Logger.warn(this.getClass(), "Flushed Elasticsearch index caches:" + map);
		return map;
	}


	public boolean optimize(List<String> indexNames) {
		try {
            final ForceMergeRequest forceMergeRequest = new ForceMergeRequest(
                    indexNames.stream().map(indexName -> getNameWithClusterIDPrefix(indexName))
                            .collect(
                                    Collectors.toList()).toArray(new String[0]));
            final ForceMergeResponse forceMergeResponse =
					RestHighLevelClientProvider.getInstance().getClient()
							.indices().forcemerge(forceMergeRequest, RequestOptions.DEFAULT);

            Logger.info(this.getClass(),
                "Optimizing " + indexNames + " :" + forceMergeResponse.getSuccessfulShards()
                    + "/" + forceMergeResponse.getTotalShards() + " shards optimized");

			return true;
		} catch (ElasticsearchException | IOException e) {
			throw new ElasticsearchException(e.getMessage(),e);
		}
	}

	/**
	 * Deletes the index which name matches the provided name
	 * @param indexName the name of the index to delete
	 * @return true if the response of the deletion was acknowledged, false if not
	 */
	public boolean delete(String indexName) {
		if(indexName==null) {
			Logger.error(this.getClass(), "Failed to delete a null ES index");
			return true;
		}

		return deleteMultiple(indexName);
	}

	/**
	 * Deletes the indices which names match the provided names
	 * @param indexNames vararg with the names of the indices to delete
	 * @return true if the response of the deletion was acknowledged, false if not
	 */
	public boolean deleteMultiple(String...indexNames) {
		if(indexNames==null || indexNames.length==0) {
			return true;
		}

		SecurityLogger.logInfo(this.getClass(), "Deleting Indexes : " + String.join(",", indexNames));

		List<String> indicesWithClusterPrefix = Arrays.stream(indexNames)
				.map(this::getNameWithClusterIDPrefix).collect(Collectors.toList());
		try {
			DeleteIndexRequest request = new DeleteIndexRequest(indicesWithClusterPrefix
					.toArray(new String[0]));
			request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
			AcknowledgedResponse deleteIndexResponse =
					RestHighLevelClientProvider.getInstance().getClient()
							.indices().delete(request, RequestOptions.DEFAULT);

			return deleteIndexResponse.isAcknowledged();
		} catch (Exception e) {
			throw new ElasticsearchException(e.getMessage(),e);
		}
	}

	/**
	 * Deletes the inactive live/working indices older than the inactive live/working sets indicated to be
	 * kept.
	 * @param inactiveLiveWorkingSetsToKeep indicates how many live/working sets to keep
	 */

	public void deleteInactiveLiveWorkingIndices(final int inactiveLiveWorkingSetsToKeep) {
		// get list of indices ordered by created desc and in sets of live/working
		List<String> indices = getLiveWorkingIndicesSortedByCreationDateDesc();

		removeActiveLiveAndWorkingFromList(indices);

		int kept = 0;
		String lastTimestamp="";
		List<String> indicesToRemove = new ArrayList<>(indices);

		for (String index : indices) {
			if(kept==inactiveLiveWorkingSetsToKeep) {
				break;
			}

			final String indexTimestamp = getIndexTimestamp(index);

			deleteLiveWorkingSetFromList(indicesToRemove, index, indexTimestamp);

			if(!indexTimestamp.equals(lastTimestamp)) {
				kept++;
			}

			lastTimestamp = indexTimestamp;
		}

		deleteMultiple(indicesToRemove.toArray(new String[0]));

		if(!indicesToRemove.isEmpty()) {
			Logger.info(this, "The following indices were deleted: "
					+ String.join(",", indicesToRemove));
		}

	}

	private void deleteLiveWorkingSetFromList(List<String> indicesToRemove, String index, String indexTimestamp) {
		indicesToRemove.remove(index);
		// let's check if the next one has the same timestamp - if so remove it, because it is the
		// the other index in the live/working set that we want to delete.
		final String nextIndex = Try.of(()-> indicesToRemove.get(0)).getOrNull();
		if(UtilMethods.isSet(nextIndex) && indexTimestamp.equals(getIndexTimestamp(nextIndex))) {
			indicesToRemove.remove(0);
		}
	}

	private void removeActiveLiveAndWorkingFromList(List<String> indices) {
		final IndiciesInfo info = Try.of(()->APILocator.getIndiciesAPI().loadIndicies())
				.getOrNull();

		if(info!=null) {
			indices.remove(removeClusterIdFromName(info.getLive()));
			indices.remove(removeClusterIdFromName(info.getWorking()));
		}
	}

	private String getIndexTimestamp(final String indexName) {
		final String base = IndexTag.strip(indexName); // strip .os suffix if present
		return Try.of(() -> base.substring(base.lastIndexOf("_") + 1)).getOrNull();
	}



	/**
	 * List of all indicies
	 * @return
	 */
	public  Set<String> listIndices() {
		return new HashSet<>(this.getIndices(
				true,
				true,
				IndexType.WORKING.getPattern(),
				IndexType.LIVE.getPattern(),
                IndexType.SITE_SEARCH.getPattern()
		));
	}

	/**
	 * Returns close status of an index
	 * @return
	 */
	// TODO replace with high level client
	public boolean isIndexClosed(String index) {
		return getClosedIndexes().contains(index);
	}

	/**
	 *
	 * @param indexName
	 * @return
	 */
	public  boolean indexExists(String indexName) {

		return listIndices().contains(indexName.toLowerCase())
				|| listIndices().contains(removeClusterIdFromName(indexName.toLowerCase()));
	}

	/**
	 * Creates an index with default settings
	 * @param indexName
	 * @throws DotStateException
	 * @throws IOException
	 */
	public  void  createIndex(String indexName) throws DotStateException, IOException{

		createIndex(indexName, null, 0);
	}

	/**
	 * Creates an index with default settings. If shards<1 then shards will be default
	 * @param indexName
	 * @param shards
	 * @return
	 * @throws DotStateException
	 * @throws IOException
	 */
	public CreateIndexStatus createIndex(String indexName, int shards) throws DotStateException, IOException{

		return createIndex(indexName, null, shards);
	}

	/**
	 * deletes and recreates an index
	 * @param indexName
	 * @throws DotStateException
	 * @throws IOException
	 * @throws DotDataException
	 */
	public  void clearIndex(final String indexName) throws DotStateException, IOException, DotDataException{
		if(indexName == null || !indexExists(indexName)){
			throw new DotStateException("Index" + indexName + " does not exist");
		}

        AdminLogger.log(this.getClass(), "clearIndex", "Trying to clear index: " + indexName);

		final ClusterIndexHealth cih = getClusterHealth().get(indexName);
		final int shards = cih.numberOfShards();
		final String alias=getIndexAlias(indexName);

		delete(indexName);

		if(UtilMethods.isSet(indexName) && indexName.contains("sitesearch")) {
			APILocator.getSiteSearchAPI().createSiteSearchIndex(indexName, alias, shards);
		} else {
			final CreateIndexStatus res=createIndex(indexName, getDefaultIndexSettings(),  shards);

			try {
				int w=0;
				while(!res.acknowledged() && ++w<100)
					Thread.sleep(100);
			}
			catch(InterruptedException ex) {
				Logger.warn(this, ex.getMessage(), ex);
			}
		}

		if(UtilMethods.isSet(alias)) {
		    createAlias(indexName, alias);
		}

        AdminLogger.log(this.getClass(), "clearIndex", "Index: " + indexName + " cleared");
	}

    /**
     * Creates a new index.  If settings is null, the getDefaultIndexSettings() will be applied,
     * if shards <1, then the default # of shards will be set
     * @param indexName
     * @param settings
     * @param shards
     * @return
     * @throws ElasticsearchException
     * @throws IOException
     */
	public synchronized CreateIndexStatus createIndex(final String indexName, String settings,
			int shards) throws IOException {

		AdminLogger.log(this.getClass(), "createIndex",
			"Trying to create index: " + indexName + " with shards: " + shards);

		shards = shards > 0 ? shards : Config.getIntProperty("es.index.number_of_shards", 1);

		if(shards>1){
			Logger.warn(this.getClass(),"Number of ES shards : " + shards + ". Important to note that the more shards you enable, the slower the index reads.  dotCMS recommends using only 1 shard per replica. ");
		}
		Map<String,Object> map  = (settings ==null) ? new HashMap<>() : new ObjectMapper().readValue(settings, LinkedHashMap.class);


		String autoExpandReplicas = Config.getStringProperty("ES_INDEX_AUTO_EXPAND_REPLICAS", "0-1");

		map.put("number_of_shards", shards);
		map.put("index.auto_expand_replicas", autoExpandReplicas);

		map.putIfAbsent("index.mapping.total_fields.limit", 10000);
		map.putIfAbsent("index.mapping.nested_fields.limit", 10000);
		map.putIfAbsent("index.query.default_field", Config.getStringProperty("ES_INDEX_QUERY_DEFAULT_FIELD", "catchall"));

		final CreateIndexRequest request = new CreateIndexRequest(getNameWithClusterIDPrefix(indexName));
		request.settings(map);
		request.setTimeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
		final CreateIndexResponse createIndexResponse =
				RestHighLevelClientProvider.getInstance().getClient()
						.indices().create(request, RequestOptions.DEFAULT);

		AdminLogger.log(this.getClass(), "createIndex",
			"Index created: " + indexName + " with shards: " + shards);

		return CreateIndexStatus.from(createIndexResponse);
	}


	public String getDefaultIndexSettings() {
        String settings = null;
        try {
            final ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            final URL url = classLoader.getResource("es-content-settings.json");
            settings = new String(com.liferay.util.FileUtil.getBytes(new File(url.getPath())));
        } catch (Exception e) {
            Logger.error(this.getClass(), "cannot load es-content-settings.json file, skipping", e);
        }
        return settings;
	}

    /**
     * @deprecated Use {@link ESIndexAPI#getDefaultIndexSettings()}
     * Returns the json (String) for the default ES index settings.
     * This method internally calls {@link ESIndexAPI#getDefaultIndexSettings()}
     * @param shards - As this method is deprecated, this parameter will be ignored
     * @return
     * @throws IOException
     */
    @Deprecated
    public String getDefaultIndexSettings(int shards) throws IOException{
	    return getDefaultIndexSettings();
    }

    /**
     * returns cluster health
     * @return
     */
    public Map<String, ClusterIndexHealth> getClusterHealth() {
        final ClusterHealthRequest request = new ClusterHealthRequest();

        request.level(Level.INDICES);
        request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));

        final ClusterHealthResponse response = Sneaky.sneak(() ->
                RestHighLevelClientProvider.getInstance().getClient()
                        .cluster().health(request, RequestOptions.DEFAULT));

        //returns indexes that belong to the cluster, mapped to domain ClusterIndexHealth
        return response.getIndices().entrySet().stream()
                .filter(x -> hasClusterPrefix(x.getKey()))
                .collect(Collectors
                        .toMap(x -> removeClusterIdFromName(x.getKey()),
                               x -> ClusterIndexHealth.from(x.getValue())));
    }

    /**
     * Returns the health of this install's indices in Elasticsearch (the cluster prefix), with the
     * same server-side timeout the cluster status report has always used. The status and shard
     * counts cover only those indices; node counts and pending work stay cluster-wide. Each attempt
     * gives up on the client side after {@link SearchClusterHealth#TIMEOUT_PROPERTY} milliseconds;
     * after a failed attempt the client tries the next configured host, so with several hung hosts
     * the call takes a multiple of the limit. A failure
     * to reach Elasticsearch propagates instead of being answered with an empty result.
     *
     * @return the Elasticsearch health, stamped as {@link SearchClusterHealth.Engine#ELASTICSEARCH}
     * @throws DotRuntimeException if Elasticsearch can't be asked or doesn't answer in time
     */
    @Override
    public SearchClusterHealth getClusterHealthSummary() {
        final ClusterHealthRequest request = new ClusterHealthRequest(getClusterPrefix() + "*");
        request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
        final int timeLimit = SearchClusterHealth.timeoutMillis();
        final RequestOptions options = RequestOptions.DEFAULT.toBuilder()
                .setRequestConfig(RequestConfig.custom()
                        .setConnectTimeout(timeLimit)
                        .setSocketTimeout(timeLimit)
                        .setConnectionRequestTimeout(timeLimit)
                        .build())
                .build();

        final ClusterHealthResponse response;
        try {
            response = RestHighLevelClientProvider.getInstance().getClient()
                    .cluster().health(request, options);
        } catch (final IOException e) {
            throw new DotRuntimeException("Could not read Elasticsearch cluster health: " + e.getMessage(), e);
        }

        return SearchClusterHealth.builder()
                .engine(SearchClusterHealth.Engine.ELASTICSEARCH)
                .clusterName(response.getClusterName())
                .status(response.getStatus().toString().toLowerCase())
                .timedOut(response.isTimedOut())
                .numberOfNodes(response.getNumberOfNodes())
                .numberOfDataNodes(response.getNumberOfDataNodes())
                .activePrimaryShards(response.getActivePrimaryShards())
                .activeShards(response.getActiveShards())
                .relocatingShards(response.getRelocatingShards())
                .initializingShards(response.getInitializingShards())
                .unassignedShards(response.getUnassignedShards())
                .delayedUnassignedShards(response.getDelayedUnassignedShards())
                .numberOfPendingTasks(response.getNumberOfPendingTasks())
                .numberOfInFlightFetch(response.getNumberOfInFlightFetch())
                .taskMaxWaitingInQueueMillis(response.getTaskMaxWaitingTime().millis())
                .activeShardsPercent(response.getActiveShardsPercent())
                .build();
    }

	/**
	 * This method will update the number of
	 * replicas on a given index
	 * @param indexName
	 * @param replicas
	 * @throws DotDataException
	 */
    public synchronized void updateReplicas (final String indexName, final int replicas) throws DotDataException {

		if (!ClusterUtils.isReplicasSet() || !StringUtils
				.isNumeric(Config.getStringProperty("ES_INDEX_REPLICAS", null))) {
			AdminLogger.log(this.getClass(), "updateReplicas",
					"Replicas can only be updated when an Enterprise License is used and ES_INDEX_REPLICAS is set to a specific value.");
			throw new DotDataException(
					"Replicas can only be updated when an Enterprise License is used and ES_INDEX_REPLICAS is set to a specific value.");
		}

    	AdminLogger.log(this.getClass(), "updateReplicas", "Trying to update replicas to index: " + indexName);

		final ClusterIndexHealth health = getClusterHealth().get(getNameWithClusterIDPrefix(indexName));
		if(health ==null){
			return;
		}

		final int curReplicas = health.numberOfReplicas();

		if(curReplicas != replicas){
			final Map<String,Integer> newSettings = new HashMap<>();
	        newSettings.put("number_of_replicas", replicas);

			UpdateSettingsRequest request = new UpdateSettingsRequest(getNameWithClusterIDPrefix(indexName));
			request.settings(newSettings);
			request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
			Sneaky.sneak(()->RestHighLevelClientProvider.getInstance().getClient()
					.indices().putSettings(request, RequestOptions.DEFAULT));
		}

		AdminLogger.log(this.getClass(), "updateReplicas", "Replicas updated to index: " + indexName);
    }

    public void createAlias(String indexName, String alias) {
        try{
            // checking for existing alias
            if(getAliasToIndexMap(APILocator.getSiteSearchAPI().listIndices()).get(alias)==null) {
                IndicesAliasesRequest request = new IndicesAliasesRequest();
				request.addAliasAction(IndicesAliasesRequest.AliasActions.add().alias(
                        getNameWithClusterIDPrefix(alias))
						.index(getNameWithClusterIDPrefix(indexName)));
				request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
				RestHighLevelClientProvider.getInstance().getClient().indices()
						.updateAliases(request, RequestOptions.DEFAULT);
            }
         } catch (Exception e) {
             Logger.error(ESIndexAPI.class, e.getMessage(), e);
             throw new RuntimeException(e);
         }
    }

    public Map<String,String> getIndexAlias(List<String> indexNames) {
        return getIndexAlias(indexNames.toArray(new String[indexNames.size()]));
    }

	public Map<String,String> getIndexAlias(String[] indexNames) {

		final String[] indexNamesWithPrefix = new String[indexNames.length];
		for (int i = 0; i < indexNames.length; i++){
			indexNamesWithPrefix[i] = getNameWithClusterIDPrefix(indexNames[i]);
		}
		final int batchSize = 40;
		int limit = 0;

		//stores the offset to iterate
		int currentOffset = 0;
		//stores arrays of 50 elements or less
		final ArrayList<String[]> partitionLists = new ArrayList<String[]>();

		//fill the partition list
		while (currentOffset < indexNamesWithPrefix.length) {
			//update the limit to the next iteration
			limit = Math.min(batchSize, indexNamesWithPrefix.length - currentOffset);
			final String[] partition = new String[limit];
			//loop to fill the partition
			for (int i = 0; i < limit; i++) {
				partition[i] = indexNamesWithPrefix[currentOffset];
				currentOffset++;
			}
			partitionLists.add(partition);
		}

		final Map<String,String> alias=new HashMap<>();

		//iterates the partition list
		for (final String[] portionElement : partitionLists ) {

			final GetAliasesRequest request = new GetAliasesRequest();

			//set the limited values
			request.indices(portionElement);
			// Tolerate names in the batch that are absent on this engine. During the ES→OS
			// migration the caller (e.g. the Site Search portlet, which passes the MERGED
			// ES∪OS index list from getIndicesStats) can hand this ES-only read OpenSearch-side
			// names (e.g. .os content indices) that do not exist on ES. Without lenient options a
			// single missing index throws index_not_found and drops EVERY alias in the batch — the
			// Site Search alias column went blank after a phase switch (issue #36360, I-3).
			request.indicesOptions(IndicesOptions.lenientExpandOpen());

			final GetAliasesResponse response = Sneaky.sneak(()->
					RestHighLevelClientProvider.getInstance().getClient()
							.indices().getAlias(request, RequestOptions.DEFAULT));

			response.getAliases().forEach((indexName, value) -> {
				if(UtilMethods.isSet(value)) {
					final String aliasName = value.iterator().next().alias();
					alias.put(removeClusterIdFromName(indexName), removeClusterIdFromName(aliasName));
				}
			});
		}

		return alias;
	}

    public String getIndexAlias(String indexName) {
        return getIndexAlias(new String[]{indexName}).get(indexName);
    }

    public Map<String,String> getAliasToIndexMap(List<String> indices) {
        Map<String,String> map=getIndexAlias(indices);
        Map<String,String> mapReverse=new HashMap<>();
        for (String idx : map.keySet())
            mapReverse.put(map.get(idx), idx);
        return mapReverse;
    }

    public void closeIndex(String indexName) {
    	AdminLogger.log(this.getClass(), "closeIndex", "Trying to close index: " + indexName);

		final CloseIndexRequest request = new CloseIndexRequest(getNameWithClusterIDPrefix(indexName));
		request.setTimeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
        Sneaky.sneak(()->RestHighLevelClientProvider.getInstance().getClient()
				.indices().close(request, RequestOptions.DEFAULT));

        AdminLogger.log(this.getClass(), "closeIndex", "Index: " + indexName + " closed");
    }

    public void openIndex(String indexName) {
    	AdminLogger.log(this.getClass(), "openIndex", "Trying to open index: " + indexName);

        final OpenIndexRequest request = new OpenIndexRequest(getNameWithClusterIDPrefix(indexName));
		request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
		Sneaky.sneak(()->RestHighLevelClientProvider.getInstance().getClient()
				.indices().open(new OpenIndexRequest(getNameWithClusterIDPrefix(indexName)), RequestOptions.DEFAULT));

        AdminLogger.log(this.getClass(), "openIndex", "Index: " + indexName + " opened");
    }

    /**
     * Obtain a list of dotCMS indexes
     * @param expandToOpenIndices open indices must be returned
     * @param expandToClosedIndices closed indices must be returned
     * @return List of indices names sorted by creation date
     */
    public List<String> getIndices(final boolean expandToOpenIndices, final boolean expandToClosedIndices) {

        return new ArrayList<>(this.getIndices(
                expandToOpenIndices,
                expandToClosedIndices,
                IndexType.WORKING.getPattern(),
                IndexType.LIVE.getPattern()
        ));
    }


	private Collection<String> getIndices(
			final boolean expandToOpenIndices,
			final boolean expandToClosedIndices,
			final String... indices) {

		final List<String> indexes = new ArrayList<>();
		try {

			GetIndexRequest request = new GetIndexRequest(indices);

			request.indicesOptions(
					IndicesOptions.fromOptions(
							false, true,
							expandToOpenIndices,
							expandToClosedIndices
					)
			);

			//Searching for working indexes
			indexes.addAll(Arrays.asList(
					RestHighLevelClientProvider.getInstance().getClient().indices()
							.get(request, RequestOptions.DEFAULT).getIndices()));

			return indexes.stream()
					.filter(this::hasClusterPrefix)
					.map(this::removeClusterIdFromName)
					.sorted(new IndexSortByDate())
					.collect(Collectors.toList());

		} catch (ElasticsearchStatusException | IOException e) {
			Logger.warnAndDebug(ContentletIndexAPIImpl.class, "The list of indexes cannot be returned. Reason: " + e.getMessage(), e);
		}

		return indexes;
	}

	/**
	 * Gets a {@link List} of all live/working indices names - without the cluster-id prefix - sorted by creation date desc
	 *
	 * @return the list
	 */

	public List<String> getLiveWorkingIndicesSortedByCreationDateDesc() {
		final List<String> indexes = new ArrayList<>();
		try {

			GetIndexRequest request = new GetIndexRequest(IndexType.WORKING.getPattern(),
					IndexType.LIVE.getPattern());

			request.indicesOptions(
					IndicesOptions.fromOptions(
							false, true, true,
							true
					)
			);

			indexes.addAll(Arrays.asList(
					RestHighLevelClientProvider.getInstance().getClient().indices()
							.get(request, RequestOptions.DEFAULT).getIndices()));

			return indexes.stream()
					.filter(this::hasClusterPrefix)
					.map(this::removeClusterIdFromName)
					.sorted(new IndexSortByDate())
					.collect(Collectors.toList());
		} catch (ElasticsearchStatusException | IOException e) {
			Logger.warnAndDebug(ContentletIndexAPIImpl.class, "The list of indexes cannot be returned. Reason: " + e.getMessage(), e);
		}

		return indexes;
	}

	public List<String> getClosedIndexes() {

        return getIndices(false, true);
    }

    public Status getIndexStatus(String indexName) throws DotDataException {
    	List<String> currentIdx = iapi.get().getCurrentIndex();
		List<String> newIdx =iapi.get().getNewIndex();

		boolean active =currentIdx.contains(getNameWithClusterIDPrefix(indexName));
		boolean building =newIdx.contains(getNameWithClusterIDPrefix(indexName));

		if(active) return Status.ACTIVE;
		else if(building) return Status.PROCESSING;
		else return Status.INACTIVE;

    }

	/**
	 * Creates a snapshot zip file using the index and creating a repository on
	 * the path.repo location. This file structure will remain on the file system.
	 * The snapshot name is usually the same as the index name.
	 *
	 * @param repositoryName
	 *            repository name
	 * @param snapshotName
	 *            snapshot name
	 * @param indexName
	 *            index name
	 * @return
	 *            zip file with the repository and snapshot
	 * @throws IllegalArgumentException
	 *            for invalid repository and snapshot names
	 * @throws IOException
	 *            for problems writing the files to the repository path
     *
     * @deprecated Use ES Snapshot via ES REST API instead {@see <a href="https://www.elastic.co/guide/en/elasticsearch/reference/6.7/modules-snapshots.html">}.
	 */

	@Deprecated
	public File createSnapshot(String repositoryName, String snapshotName, String indexName)
			throws IOException, IllegalArgumentException, DotStateException, ElasticsearchException {
		checkArgument(snapshotName!=null,"There is no valid snapshot name.");
		checkArgument(indexName!=null,"There is no valid index name.");

		// initial repository under the complete path
		createRepository(getESRepositoryPath(), repositoryName, true);
		// if the snapshot exists on the repository
		if (isSnapshotExist(repositoryName, snapshotName)) {
			Logger.warn(this.getClass(), snapshotName + " snapshot already exists");
		} else {
			final CreateSnapshotRequest request = new CreateSnapshotRequest(repositoryName,snapshotName);
			request.waitForCompletion(true);
			request.indices(getNameWithClusterIDPrefix(indexName));

			CreateSnapshotResponse response = RestHighLevelClientProvider.getInstance().getClient()
					.snapshot().create(request, RequestOptions.DEFAULT);
			if (response.status().equals(RestStatus.OK)) {
				Logger.debug(this.getClass(), () -> "Snapshot was created:" + snapshotName);
			} else {
				Logger.error(this.getClass(), response.status().toString());
				throw new ElasticsearchException("Could not create snapshot");
			}
		}
		// this will be the zip file using the same name of the directory path

		File toFile = new File(getDotCMSRepoPath());
		if (!toFile.exists()) {
			toFile.mkdirs();
		}

		String fileName = indexName + "_" + DateUtil.format(new Date(), "yyyy-MM-dd_hh-mm-ss");

		File toZipFile = new File(toFile.getParent() + File.separator + fileName + ".zip");
		try (ZipOutputStream zipOut = new ZipOutputStream(Files.newOutputStream(toZipFile.toPath()))) {
			ZipUtil.zipDirectory(toFile.getAbsolutePath(), zipOut);
			return toZipFile;
		}
	}


    /**
	 * Restores snapshot validating that such snapshot name exists on the
	 * repository
	 *
	 * @param repositoryName
	 *            Repository name
	 * @param snapshotName
	 *            Snapshot name, most exists on the repository
	 * @return Is true if the snapshot was restored
	 * @throws InterruptedException
	 *             if the current thread was interrupted while waiting
	 * @throws ExecutionException
	 *             if the computation threw an exception
	 */
	private boolean restoreSnapshot(String repositoryName, String snapshotName) {
		if (!isSnapshotExist(repositoryName, snapshotName)
				&& ESIndexAPI.BACKUP_REPOSITORY.equals(repositoryName)) {
			snapshotName = BACKUP_REPOSITORY; //When restoring a snapshot created straight from a live index, the snapshotName is also: backup
		}

		if (isRepositoryExist(repositoryName) && isSnapshotExist(repositoryName, snapshotName)) {
			GetSnapshotsRequest getSnapshotsRequest = new GetSnapshotsRequest(repositoryName);
			GetSnapshotsResponse getSnapshotsResponse = Sneaky.sneak(()->
					RestHighLevelClientProvider.getInstance().getClient().snapshot().
					get(getSnapshotsRequest, RequestOptions.DEFAULT));


			final List<SnapshotInfo> snapshots = getSnapshotsResponse.getSnapshots();
			for(SnapshotInfo snapshot: snapshots){
				List<String> indices = snapshot.indices();
				for(String index: indices){
					if(!isIndexClosed(index)){
                        throw new DotStateException("Index \"" + removeClusterIdFromName(index)
                                + "\" is not closed and can not be restored");
					}
				}
			}
			RestoreSnapshotRequest restoreSnapshotRequest =
					new RestoreSnapshotRequest(repositoryName, snapshotName).waitForCompletion(true);
			RestoreSnapshotResponse response = Sneaky.sneak(()->
					RestHighLevelClientProvider.getInstance().getClient()
							.snapshot().restore(restoreSnapshotRequest, RequestOptions.DEFAULT));

			if (response.status() != RestStatus.OK) {
				Logger.error(this.getClass(),
						"Problems restoring snapshot " + snapshotName + " with status: " + response.status().name());
			} else {
				Logger.debug(this.getClass(), "Snapshot was restored.");
				return true;
			}
		}
		return false;
	}


	/**
	 * Uploads and restore a snapshot by using a zipped repository from a input
	 * stream as source. The file name most comply to the format
	 * <index_name>.zip as the <index_name> will be used to identify the index
	 * name to be restored. The zip file contains the repository information,
	 * this includes the snapshot name. The index name is used to restore the
	 * snapshot, a repository might contain several snapshot thus the need to
	 * identify a snapshot by index name.  The repository is deleted after the
	 * restore is done.
	 *
	 * @param inputFile
	 *            stream with the zipped repository file
     *
	 * @return true if the snapshot was restored
	 * @throws InterruptedException
	 *             if the current thread was interrupted while waiting
	 * @throws ExecutionException
	 *             if the computation threw an exception
	 * @throws ZipException
	 * 			   for problems during the zip extraction process
	 * @throws IOException
	 *             for problems writing the temporal zip file or the temporal zip contents
     *
     * @deprecated Use ES Snapshot via ES REST API instead {@see <a href="https://www.elastic.co/guide/en/elasticsearch/reference/6.7/modules-snapshots.html">}.
	 */
	@Deprecated
	public boolean uploadSnapshot(InputStream inputFile)
			throws InterruptedException, ExecutionException, ZipException, IOException {
		return uploadSnapshot(inputFile, true);
	}

	/**
	 * Uploads and restore a snapshot by using a zipped repository from a input
	 * stream as source. The file name most comply to the format
	 * <index_name>.zip as the <index_name> will be used to identify the index
	 * name to be restored. The zip file contains the repository information,
	 * this includes the snapshot name. The index name is used to restore the
	 * snapshot, a repository might contain several snapshot thus the need to
	 * identify a snapshot by index name.
	 *
	 * @param inputFile
	 *            stream with the zipped repository file
	 * @param cleanRepository
	 * 	          defines if the respository should be deleted after the restore.
	 *
	 * @return true if the snapshot was restored
	 * @throws InterruptedException
	 *             if the current thread was interrupted while waiting
	 * @throws ExecutionException
	 *             if the computation threw an exception
	 * @throws ZipException
	 * 			   for problems during the zip extraction process
	 * @throws IOException
	 *             for problems writing the temporal zip file or the temporal zip contents
     *
     * @deprecated Use ES Snapshot via ES REST API instead {@see <a href="https://www.elastic.co/guide/en/elasticsearch/reference/6.7/modules-snapshots.html">}.
	 */

	@Deprecated
	public boolean uploadSnapshot(InputStream inputFile, boolean cleanRepository)
			throws InterruptedException, ExecutionException, ZipException, IOException {
		File outFile = null;
		AdminLogger.log(this.getClass(), "uploadSnapshot", "Trying to restore snapshot index");
		// creates specific backup path (if it shouldn't exist)
		final String DOTCMS_REPO_PATH = getDotCMSRepoPath();
		File toDirectory = new File(DOTCMS_REPO_PATH);
		if (!toDirectory.exists()) {
			toDirectory.mkdirs();
		}
		// zip file extraction
		outFile = File.createTempFile(SNAPSHOT_PREFIX, null, toDirectory);
		FileUtils.copyStreamToFile(outFile, inputFile, null);
		ZipFile zipIn = new ZipFile(outFile);
		return uploadSnapshot(zipIn, toDirectory.getAbsolutePath(), cleanRepository);
	}

	/**
	 * Uploads and restore a snapshot using a zipped repository file and the
	 * index name to restore from the repository.
	 *
	 * @param zip
	 *            zip file containing the repository file structure
	 * @param toDirectory
	 *            place to extract the zip file
     *
	 * @return true if the snapshot was restored
     *
	 * @throws InterruptedException
	 *             if the current thread was interrupted while waiting
	 * @throws ExecutionException
	 *             if the computation threw an exception
	 * @throws ZipException
	 * 			   for problems during the zip extraction process
	 * @throws IOException
	 *             for problems writing the temporal zip file or the temporal zip contents
     *
     * @deprecated Use ES Snapshot via ES REST API instead {@see <a href="https://www.elastic.co/guide/en/elasticsearch/reference/6.7/modules-snapshots.html">}.
	 */

	@Deprecated
	public boolean uploadSnapshot(ZipFile zip, String toDirectory, boolean cleanRepository)
			throws InterruptedException, ExecutionException, ZipException, IOException {
		ZipUtil.extract(zip, new File(toDirectory));
		File zipDirectory = null;
		try{
			zipDirectory = new File(toDirectory);
			String snapshotName = esIndexHelper.findSnapshotName(zipDirectory);
			if (snapshotName == null) {
				Logger.error(this.getClass(), "No snapshot file on the zip.");
				throw new ElasticsearchException("No snapshot file on the zip.");
			}
			if (!isRepositoryExist(BACKUP_REPOSITORY)) {
				// initial repository under the complete path
				createRepository(getESRepositoryPath(), BACKUP_REPOSITORY, true);
			}
			return restoreSnapshot(BACKUP_REPOSITORY, snapshotName);
		} catch (Exception e) {
		    Logger.warn(ESIndexAPI.class, e.getMessage(), e);
		    return false;
        }finally{
			File tempZip = new File(zip.getName());
			if(zip!=null && tempZip.exists()){
				tempZip.delete();
			}
			if(cleanRepository){
				deleteRepository(BACKUP_REPOSITORY, false);
			}
		}
	}

	/**
	 * Validates if a repository name exists on the ES client, using the data
	 * directory and the path.repo
	 *
	 * @param repositoryName
	 *            valid not null repository name
	 * @return true if the repository exists
	 */
	private boolean isRepositoryExist(String repositoryName) {
		boolean result = false;

		GetRepositoriesRequest request = new GetRepositoriesRequest();
		GetRepositoriesResponse response = Sneaky.sneak(()->
				RestHighLevelClientProvider.getInstance().getClient().snapshot()
				.getRepository(request, RequestOptions.DEFAULT));

		List<RepositoryMetadata> repositories = response.repositories();

		if (repositories.size() > 0) {
			for (RepositoryMetadata repo : repositories) {
				result = repo.name().equals(repositoryName);
				if (result){
					break;
				}
			}
		}
		return result;
	}

	/**
	 * Creates a new repository for snapshots.  The snapshot name is usually the index name.
	 *
	 * @param path
	 *            path to repository, this should be within the repo.path
	 *            location
	 * @param repositoryName
	 *            repository name, if empty "catchall" in used by ES
	 * @param compress
	 *            if the repository should be compressed
	 * @throws IllegalArgumentException
	 *            if the path to the repository doesn't exists
	 * @return
	 *            true if the repository was created
	 */
	private boolean createRepository(String path, String repositoryName, boolean compress)
			throws IllegalArgumentException, DotStateException {
		boolean result = false;

		if (!isRepositoryExist(repositoryName)) {
			Settings settings = Settings.builder().put("location", path).put("compress", compress)
					.build();

			PutRepositoryRequest request = new PutRepositoryRequest();
			request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
			request.settings(settings);
			request.name(repositoryName);
			request.type(FsRepository.TYPE);

			AcknowledgedResponse response = Sneaky.sneak(()->
					RestHighLevelClientProvider.getInstance().getClient().snapshot()
					.createRepository(request, RequestOptions.DEFAULT));

			if(result = response.isAcknowledged()){
				Logger.debug(this.getClass(), "Repository was created.");
			}else{
				//throw new DotStateException("Error creating respository on [" + path + "] named " + repositoryName);
				throw new DotIndexRepositoryException("Error creating respository on [" + path + "] named " + repositoryName,"error.creating.index.repository",path,repositoryName);
			}
		} else {
			Logger.warn(this.getClass(), repositoryName + " repository already exists");
		}
		return result;
	}

	/**
	 * Validates if a snapshot exist in a given repository usually the index name
	 *
	 * @param repositoryName
	 *            this repository should exists
	 * @param snapshotName
	 *            snapshot name
	 * @return true is the snapshot exists
	 */
	private boolean isSnapshotExist(String repositoryName, String snapshotName) {
		boolean result = false;
		GetSnapshotsRequest request = new GetSnapshotsRequest(repositoryName);
		request.masterNodeTimeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));

		GetSnapshotsResponse response = Sneaky.sneak(()->
				RestHighLevelClientProvider.getInstance().getClient().snapshot()
				.get(request, RequestOptions.DEFAULT));

		List<SnapshotInfo> snapshotInfo = response.getSnapshots();

		if (snapshotInfo.size() > 0) {
			for (SnapshotInfo snapshot : snapshotInfo){
				result = snapshot.snapshotId().getName().equals(snapshotName);
				if(result){
					break;
				}
			}
		}
		return result;
	}

	/**
	 * Deletes repository deleting the file system structure as well, beware
	 * various snapshot might be stored on the repository, this can not be
	 * undone.
	 *
	 * @param repositoryName repository name
	 * @return true if the repository is deleted
	 */
	public boolean deleteRepository(String repositoryName) {
		return deleteRepository(repositoryName, true);
	}

	/**
	 * Waits for the search cluster to answer, retrying every 5 seconds up to
	 * {@code ES_CONNECTION_ATTEMPTS} times (24 by default, about 2 minutes). If the cluster
	 * never answers, dotCMS is shut down; the final message points at the TLS settings in
	 * case the cause is a server certificate that is not trusted.
	 *
	 * @return true once the cluster has answered
	 */
    public boolean waitUtilIndexReady() {
        com.dotcms.content.index.domain.ClusterStats stats = null;
        for (int i = 0; i < Config.getIntProperty("ES_CONNECTION_ATTEMPTS", 24); i++) {
            try {
                stats = getClusterStats();
                break;
            } catch (Exception e) {
                Logger.error(this.getClass(), "Elasticsearch Attempt #" + (i + 1) + " : " + e.getMessage());
            }
            Try.run(() -> Thread.sleep(5000));
        }
        if (stats == null) {
            Logger.fatal(this.getClass(), "No Elasticsearch, dying an ugly death. For https endpoints, check that"
                    + " the server is reachable and, when ES_TLS_CERT_REQUIRED=true, that its certificate is trusted"
                    + " by the JVM trust store (or import its CA). In the OpenSearch migration phases the OpenSearch client"
                    + " has its own setting, OS_TLS_CERT_REQUIRED");
            com.dotcms.shutdown.SystemExitManager.immediateExit(1, "Elasticsearch connection failed after maximum attempts");
        }
        return true;

    }
	
	
	
	
	/**
	 * Deletes repository, by setting cleanUp to true the repository will be
	 * removed from file system, beware various snapshot might be stored on the
	 * repository, this can not be undone.
	 *
	 * @param repositoryName repository name
	 * @param cleanUp true to remove files from file system after deleting the repository
	 *        reference.
	 * @return true if the repository is deleted
	 */
	public boolean deleteRepository(String repositoryName, boolean cleanUp) {

		boolean result = false;
		if (isRepositoryExist(repositoryName)) {
			try {
				DeleteRepositoryRequest request = new DeleteRepositoryRequest(repositoryName);
				request.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));

				AcknowledgedResponse response =
						RestHighLevelClientProvider.getInstance().getClient()
								.snapshot().deleteRepository(request, RequestOptions.DEFAULT);

				if (response.isAcknowledged()) {
					Logger.info(this.getClass(), repositoryName + " repository has been deleted.");
					result = true;
				}
			} catch (Exception e) {
				Logger.error(this.getClass(), e.getMessage());
			}
			if (cleanUp) {
				final String REPO_PATH = getDotCMSRepoPath();
				File toDelete = new File(REPO_PATH);
				try {
					org.apache.commons.io.FileUtils.cleanDirectory(toDelete);
				} catch (IOException e) {
					Logger.error(this.getClass(), "The files on " + toDelete.getAbsolutePath() + " were not deleted.");
				}
			} else {
				Logger.warn(this.getClass(), "No files were deleted");
			}
		}
		return result;
	}

	public String getESRepositoryPath(){
		ClusterGetSettingsRequest clusterGetSettingsRequest = new ClusterGetSettingsRequest();
		clusterGetSettingsRequest.includeDefaults(true);
		ClusterGetSettingsResponse clusterGetSettingsResponse = Sneaky.sneak(()->
				RestHighLevelClientProvider.getInstance().getClient()
				.cluster().getSettings(clusterGetSettingsRequest, RequestOptions.DEFAULT));

		final String repoPathFromConfig = clusterGetSettingsResponse.getSetting(REPOSITORY_PATH);
		return repoPathFromConfig.substring(1, repoPathFromConfig.length()-1);
	}

	public String getDotCMSRepoPath(){
		return Config.getStringProperty("ES_REPO_PATH",
				ConfigUtils.getDynamicContentPath() + File.separator + "esrepo");
	}

	@SuppressWarnings("unchecked")
	public com.dotcms.content.index.domain.ClusterStats getClusterStats() {
		final Request request = new Request("GET", "/_nodes/stats");
		final Map<String, Object> jsonMap = performLowLevelRequest(request);

		final String clusterName = (String) jsonMap.get("cluster_name");
		final List<com.dotcms.content.index.domain.NodeStats> nodeStatsList = new ArrayList<>();
		final Map<String, Object> nodes = (Map<String, Object>)jsonMap.get("nodes");

		nodes.forEach((key, value)-> {
			final Map<String, Object> stats = (Map<String, Object>) value;
			final String name = (String) stats.get("name");
			final String transportAddress = (String) stats.get("transport_address");
			final String host = (String) stats.get("host");

			final Map<String, Object> indexStats = (Map<String, Object>) stats.get("indices");
            final Object docCount = ((Map<String, Object>) indexStats.get("docs"))
                    .get("count");

            final Object sizeObj = ((Map<String, Object>) indexStats.get("store"))
					.get("size_in_bytes");

			final List<String> roles = (List<String>) stats.get("roles");
			final boolean isMaster = roles.contains("master");
			final long docCountLong = Long.parseLong(docCount != null ? docCount.toString() : "0");
			final long sizeLong = Long.parseLong(sizeObj != null ? sizeObj.toString() : "0");

			nodeStatsList.add(com.dotcms.content.index.domain.NodeStats.builder()
					.name(name)
					.transportAddress(transportAddress)
					.host(host)
					.master(isMaster)
					.docCount(docCountLong)
					.sizeRaw(sizeLong)
					.size(new ByteSizeValue(sizeLong).toString())
					.build());
		});

		return com.dotcms.content.index.domain.ClusterStats.builder()
				.clusterName(clusterName)
				.nodeStats(nodeStatsList)
				.build();
	}

	Map performLowLevelRequest(Request request) {
		return performLowLevelRequest(request, Map.class);
	}

	<T> T performLowLevelRequest(Request request, Class<T> mappingClass) {
		final RestClient lowLevelClient = RestHighLevelClientProvider.getInstance().getClient()
				.getLowLevelClient();
		final Response response = Sneaky.sneak(() -> lowLevelClient.performRequest(request));
		final ObjectMapper mapper = new ObjectMapper();
		return Sneaky.sneak(() -> mapper
				.readValue(response.getEntity().getContent(), mappingClass));
	}

}

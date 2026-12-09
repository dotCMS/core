package com.dotcms.content.elasticsearch.business;

import static com.dotcms.content.elasticsearch.business.ESContentletAPIImpl.MAX_LIMIT;
import static com.dotcms.variant.VariantAPI.DEFAULT_VARIANT;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.AUTO_ASSIGN_WORKFLOW;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.TITLE_IMAGE_KEY;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_ACTION_KEY;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_ASSIGN_KEY;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_BULK_KEY;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_COMMENTS_KEY;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_IN_PROGRESS;
import static com.dotmarketing.util.StringUtils.lowercaseStringExceptMatchingTokens;

import com.dotcms.business.WrapInTransaction;
import com.dotcms.content.business.json.ContentletJsonAPI;
import com.dotcms.content.business.json.ContentletJsonHelper;
import com.dotcms.content.index.ContentFactoryIndexOperations;
import com.dotcms.content.index.PhaseRouter;
import com.dotcms.content.index.IndexContentletScroll;
import com.dotcms.content.index.domain.SearchHit;
import com.dotcms.content.index.domain.SearchHits;
import com.dotcms.content.index.opensearch.ContentFactoryIndexOperationsOS;
import com.dotcms.content.model.annotation.IndexLibraryIndependent;
import com.dotcms.content.model.annotation.IndexRouter;
import com.dotcms.content.model.annotation.IndexRouter.IndexAccess;
import com.dotcms.contenttype.business.StoryBlockReferenceResult;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.enterprise.license.LicenseManager;
import com.dotcms.notifications.bean.NotificationLevel;
import com.dotcms.notifications.bean.NotificationType;
import com.dotcms.notifications.business.NotificationAPI;
import com.dotcms.repackage.net.sf.hibernate.ObjectNotFoundException;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotcms.system.SimpleMapAppContext;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.DotPreconditions;
import com.dotcms.util.I18NMessage;
import com.dotcms.util.pagination.OrderDirection;
import com.dotcms.util.transform.TransformerLocator;
import com.dotcms.variant.model.Variant;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotcms.business.interceptor.RequestCostHandler;
import com.dotcms.cost.RequestCost;
import com.dotcms.cost.RequestPrices.Price;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.business.IdentifierCache;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.query.ComplexCriteria;
import com.dotmarketing.business.query.Criteria;
import com.dotmarketing.business.query.GenericQueryFactory.Query;
import com.dotmarketing.business.query.SimpleCriteria;
import com.dotmarketing.business.query.ValidationException;
import com.dotmarketing.cache.FieldsCache;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.db.DotDatabaseMetaData;
import com.dotmarketing.common.db.Params;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.common.util.SQLUtil;
import com.dotmarketing.portlets.containers.business.ContainerSortBy;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.db.commands.DatabaseCommand.QueryReplacements;
import com.dotmarketing.db.commands.UpsertCommand;
import com.dotmarketing.db.commands.UpsertCommandFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletCache;
import com.dotmarketing.portlets.contentlet.business.ContentletFactory;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.workflows.business.WorkFlowFactory;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.NumberUtil;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.RegEX;
import com.dotmarketing.util.RegExMatch;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.primitives.Ints;
import com.liferay.portal.model.User;
import io.vavr.Lazy;
import io.vavr.control.Try;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang.StringUtils;

/**
 * Implementation class for the {@link ContentletFactory} interface. This class
 * represents the data layer used to query contentlet data from the database.
 *
 * @author root
 * @version 1.0
 * @since Mar 22, 2012
 *
 */

@IndexLibraryIndependent
@IndexRouter(
        access = {IndexAccess.READ}
)
public class ESContentFactoryImpl implements ContentletFactory {

    private static final String REFRESH_BLOCK_EDITOR_REFERENCES = "REFRESH_BLOCK_EDITOR_REFERENCES";
    private static final String[] ES_FIELDS = {"inode", "identifier"};
    public static final int ES_TRACK_TOTAL_HITS_DEFAULT = 10000000;
    public static final String ES_TRACK_TOTAL_HITS = "ES_TRACK_TOTAL_HITS";
    private static final Lazy<Integer> SCROLL_KEEP_ALIVE_MINUTES = Lazy.of(() ->
            Config.getIntProperty("ES_SCROLL_KEEP_ALIVE_MINUTES", 5));
    private static final Lazy<Integer> SCROLL_BATCH_SIZE = Lazy.of(() ->
            Config.getIntProperty("ES_SCROLL_BATCH_SIZE", 1000));
    private static final String[] UPSERT_INODE_EXTRA_COLUMNS = {"owner", "idate", "type"};

    private static final String[] UPSERT_EXTRA_COLUMNS = {"show_on_menu", "title", "mod_date", "mod_user",
            "sort_order", "friendly_name", "structure_inode", "disabled_wysiwyg", "identifier",
            "language_id", "contentlet_as_json", "variant_id",
            "date1", "date2", "date3", "date4", "date5", "date6", "date7", "date8",
            "date9", "date10", "date11", "date12", "date13", "date14", "date15", "date16", "date17",
            "date18", "date19", "date20", "date21", "date22", "date23", "date24", "date25", "text1",
            "text2", "text3", "text4", "text5", "text6", "text7", "text8", "text9", "text10",
            "text11", "text12", "text13", "text14", "text15", "text16", "text17", "text18",
            "text19", "text20", "text21", "text22", "text23", "text24", "text25", "text_area1",
            "text_area2", "text_area3", "text_area4", "text_area5", "text_area6", "text_area7",
            "text_area8", "text_area9", "text_area10", "text_area11", "text_area12", "text_area13",
            "text_area14", "text_area15", "text_area16", "text_area17", "text_area18",
            "text_area19", "text_area20", "text_area21", "text_area22", "text_area23",
            "text_area24", "text_area25", "integer1", "integer2", "integer3", "integer4",
            "integer5", "integer6", "integer7", "integer8", "integer9", "integer10", "integer11",
            "integer12", "integer13", "integer14", "integer15", "integer16", "integer17",
            "integer18", "integer19", "integer20", "integer21", "integer22", "integer23",
            "integer24", "integer25", "float1", "float2", "float3", "float4", "float5", "float6",
            "float7", "float8", "float9", "float10", "float11", "float12", "float13", "float14",
            "float15", "float16", "float17", "float18", "float19", "float20", "float21", "float22",
            "float23", "float24", "float25", "bool1", "bool2", "bool3", "bool4", "bool5", "bool6",
            "bool7", "bool8", "bool9", "bool10", "bool11", "bool12", "bool13", "bool14", "bool15",
            "bool16", "bool17", "bool18", "bool19", "bool20", "bool21", "bool22", "bool23",
            "bool24", "bool25"};

    private static final String[] UPSERT_EXTRA_COLUMNS_ORACLE = {"show_on_menu", "title", "mod_date", "mod_user",
            "sort_order", "friendly_name", "structure_inode", "disabled_wysiwyg", "identifier",
            "language_id", "contentlet_as_json", "variant_id",
            "date1", "date2", "date3", "date4", "date5", "date6", "date7", "date8",
            "date9", "date10", "date11", "date12", "date13", "date14", "date15", "date16", "date17",
            "date18", "date19", "date20", "date21", "date22", "date23", "date24", "date25", "text1",
            "text2", "text3", "text4", "text5", "text6", "text7", "text8", "text9", "text10",
            "text11", "text12", "text13", "text14", "text15", "text16", "text17", "text18",
            "text19", "text20", "text21", "text22", "text23", "text24", "text25", "text_area1",
            "text_area2", "text_area3", "text_area4", "text_area5", "text_area6", "text_area7",
            "text_area8", "text_area9", "text_area10", "text_area11", "text_area12", "text_area13",
            "text_area14", "text_area15", "text_area16", "text_area17", "text_area18",
            "text_area19", "text_area20", "text_area21", "text_area22", "text_area23",
            "text_area24", "text_area25", "integer1", "integer2", "integer3", "integer4",
            "integer5", "integer6", "integer7", "integer8", "integer9", "integer10", "integer11",
            "integer12", "integer13", "integer14", "integer15", "integer16", "integer17",
            "integer18", "integer19", "integer20", "integer21", "integer22", "integer23",
            "integer24", "integer25", "\"float1\"", "\"float2\"", "\"float3\"", "\"float4\"",
            "\"float5\"", "\"float6\"", "\"float7\"", "\"float8\"", "\"float9\"", "\"float10\"",
            "\"float11\"", "\"float12\"", "\"float13\"", "\"float14\"",
            "\"float15\"", "\"float16\"", "\"float17\"", "\"float18\"", "\"float19\"", "\"float20\"",
            "\"float21\"", "\"float22\"", "\"float23\"", "\"float24\"", "\"float25\"", "bool1",
            "bool2", "bool3", "bool4", "bool5", "bool6", "bool7", "bool8", "bool9", "bool10",
            "bool11", "bool12", "bool13", "bool14", "bool15", "bool16", "bool17", "bool18", "bool19",
            "bool20", "bool21", "bool22", "bool23", "bool24", "bool25"};

    private static final String[] UPSERT_EXTRA_COLUMNS_MYSQL = {"show_on_menu", "title", "mod_date", "mod_user",
            "sort_order", "friendly_name", "structure_inode", "disabled_wysiwyg", "identifier",
            "language_id", "contentlet_as_json", "variant_id",
            "date1", "date2", "date3", "date4", "date5", "date6", "date7", "date8",
            "date9", "date10", "date11", "date12", "date13", "date14", "date15", "date16", "date17",
            "date18", "date19", "date20", "date21", "date22", "date23", "date24", "date25", "text1",
            "text2", "text3", "text4", "text5", "text6", "text7", "text8", "text9", "text10",
            "text11", "text12", "text13", "text14", "text15", "text16", "text17", "text18",
            "text19", "text20", "text21", "text22", "text23", "text24", "text25", "text_area1",
            "text_area2", "text_area3", "text_area4", "text_area5", "text_area6", "text_area7",
            "text_area8", "text_area9", "text_area10", "text_area11", "text_area12", "text_area13",
            "text_area14", "text_area15", "text_area16", "text_area17", "text_area18",
            "text_area19", "text_area20", "text_area21", "text_area22", "text_area23",
            "text_area24", "text_area25", "integer1", "integer2", "integer3", "integer4",
            "integer5", "integer6", "integer7", "integer8", "integer9", "integer10", "integer11",
            "integer12", "integer13", "integer14", "integer15", "integer16", "integer17",
            "integer18", "integer19", "integer20", "integer21", "integer22", "integer23",
            "integer24", "integer25", "float1", "float2", "float3", "`float4`", "float5", "float6",
            "float7", "`float8`", "float9", "float10", "float11", "float12", "float13", "float14",
            "float15", "float16", "float17", "float18", "float19", "float20", "float21", "float22",
            "float23", "float24", "float25", "bool1", "bool2", "bool3", "bool4", "bool5", "bool6",
            "bool7", "bool8", "bool9", "bool10", "bool11", "bool12", "bool13", "bool14", "bool15",
            "bool16", "bool17", "bool18", "bool19", "bool20", "bool21", "bool22", "bool23",
            "bool24", "bool25"};

    private static final int MAX_FIELDS_ALLOWED = 25;
    private static final Lazy<Integer> OLD_CONTENT_BATCH_SIZE = Lazy.of(
            () -> Config.getIntProperty("OLD_CONTENT_BATCH_SIZE", 100));
    private static final Lazy<Long> OLD_CONTENT_JOB_PAUSE_MS = Lazy.of(
            () -> Config.getLongProperty("OLD_CONTENT_JOB_PAUSE_MS", 200));
    private static final Lazy<Integer> OLD_CONTENT_BATCHES_BEFORE_PAUSE = Lazy.of(
            () -> Config.getIntProperty("OLD_CONTENT_BATCHES_BEFORE_PAUSE", 10));

    /**
     * Rewrites {@code contentlet.mod_user} from one user to another and returns the inodes of
     * the rewritten rows that are a current (working or live) version. Reading the rows back
     * from the same statement, rather than enumerating them first, makes the result exactly the
     * set the {@code UPDATE} touched, however many concurrent writes land in between. Takes the
     * replacement user id, then the user id being replaced.
     */
    private static final String REWRITE_MOD_USER_RETURNING_CURRENT_INODES_SQL =
            "WITH rewritten AS ("
                    + "UPDATE contentlet SET mod_user = ? WHERE mod_user = ? RETURNING inode) "
                    + "SELECT r.inode FROM rewritten r WHERE EXISTS ("
                    + "SELECT 1 FROM contentlet_version_info cvi "
                    + "WHERE cvi.working_inode = r.inode OR cvi.live_inode = r.inode)";

    /**
     * Rewrites {@code contentlet_version_info.locked_by} from one user to another and returns
     * the {@code identifier}, {@code lang} and {@code variant_id} of every rewritten row. Takes
     * the replacement user id, then the user id being replaced.
     */
    private static final String REWRITE_LOCKED_BY_RETURNING_VERSION_INFOS_SQL =
            "UPDATE contentlet_version_info SET locked_by = ? WHERE locked_by = ? "
                    + "RETURNING identifier, lang, variant_id";

    private final ContentletCache contentletCache;
	private final LanguageAPI languageAPI;
    /**
     * Phase-aware router for every index read this factory performs.
     *
     * <p>These read call sites are the funnel for essentially all content search in the product:
     * {@code /api/content/_search}, {@code ContentletAPI} search and count, Velocity
     * {@code $dotcontent.pull}, URL maps, Site Search, scroll consumers and the admin content
     * browser. They used to pick a provider with a bare ternary and call it directly, which left
     * the router's Phase 2 fallback to Elasticsearch unreachable from the busiest read path in
     * the product — with OpenSearch down, a search returned a well-formed empty result rather
     * than the data Elasticsearch was holding the whole time (issue #37413). The router is now
     * the only way a provider is selected here; do not reintroduce a second mechanism.</p>
     */
    private final PhaseRouter<ContentFactoryIndexOperations> indexRouter;

    private static final ObjectMapper mapper = DotObjectMapperProvider.getInstance()
            .getDefaultObjectMapper();

    @VisibleForTesting
    public static final String CACHE_404_CONTENTLET = "CACHE_404_CONTENTLET";

    private static final Contentlet cache404Content = new Contentlet() {
        @Override
        public String getInode() {
            return CACHE_404_CONTENTLET;
        }
    };

	@VisibleForTesting
	public static final String LUCENE_RESERVED_KEYWORDS_REGEX = "OR|AND|NOT|TO";
    private static final Set<String> REMOVABLE_KEY_SET = CollectionsUtils.set(WORKFLOW_ACTION_KEY,
            WORKFLOW_ASSIGN_KEY, WORKFLOW_COMMENTS_KEY, WORKFLOW_BULK_KEY,
            WORKFLOW_IN_PROGRESS, AUTO_ASSIGN_WORKFLOW, TITLE_IMAGE_KEY, "_use_mod_date",
            Contentlet.SAVE_WARNINGS_KEY);

    /**
	 * Default factory constructor that initializes the connection with the
	 * Elastic index.
	 */
	public ESContentFactoryImpl() {
        this(new ContentFactoryIndexOperationsES(CacheLocator.getESQueryCache()),
                new ContentFactoryIndexOperationsOS());
	}

    /**
     * Constructor that accepts both index-operation providers, so a test can substitute one of
     * them — typically an OpenSearch provider that fails on every read, to exercise the Phase 2
     * fallback to Elasticsearch.
     *
     * <p>This exists only for testing: production code must use {@link #ESContentFactoryImpl()},
     * which supplies the real providers. It carries no behaviour of its own — provider selection
     * for reads is decided by {@link com.dotcms.content.index.PhaseRouter}, not here.</p>
     *
     * @param indexOperationsES the Elasticsearch provider
     * @param indexOperationsOS the OpenSearch provider
     */
    @VisibleForTesting
    ESContentFactoryImpl(final ContentFactoryIndexOperations indexOperationsES,
            final ContentFactoryIndexOperations indexOperationsOS) {
        this.contentletCache = CacheLocator.getContentletCache();
        this.languageAPI     =  APILocator.getLanguageAPI();
        this.indexRouter = new PhaseRouter<>(indexOperationsES, indexOperationsOS);
    }

	@Override
	public Object loadField(String inode, String fieldContentlet) throws DotDataException {
	    String sql="SELECT "+fieldContentlet+" FROM contentlet WHERE inode=?";
	    DotConnect dc=new DotConnect();
	    dc.setSQL(sql);
	    dc.addParam(inode);
	    List<?> results=dc.loadResults();
	    if(results.isEmpty()) return null;
	    Map<?,?> m=(Map<?,?>)results.get(0);
	    return m.get(fieldContentlet);
	}

    /**
     * {@inheritDoc}
     */
    @Override
    public Object loadJsonField(final String inode,
            final com.dotcms.contenttype.model.field.Field field) throws DotDataException {

        String loadJsonFieldValueSQL = null;
        if (DbConnectionFactory.isPostgres()) {
            loadJsonFieldValueSQL = String
                    .format("SELECT contentlet_as_json->'fields'->'%s'->>'value' as value  FROM contentlet WHERE contentlet_as_json @> '{\"fields\":{\"%s\":{}}}' and inode = ? ",
                            field.variable(), field.variable());
        } else {
            if (DbConnectionFactory.isMsSql()) {
                loadJsonFieldValueSQL = String
                        .format("SELECT JSON_VALUE(contentlet_as_json,'$.fields.%s.value') as value FROM contentlet WHERE JSON_VALUE(contentlet_as_json,'$.fields.%s.value') IS NOT null AND inode = ? ",
                                field.variable(), field.variable());
            }
        }
        //if we were able to set the query, then give it a try executing it.
        if (UtilMethods.isSet(loadJsonFieldValueSQL)) {
            //if the attribute is missing for some reason, ms-sql might not like it. we better try-catch this.
            final String finalQuery = loadJsonFieldValueSQL;
            return Try.of(() -> new DotConnect().setSQL(finalQuery).addParam(inode).getString("value"))
                    .onFailure(throwable -> {
                        Logger.warnAndDebug(ESContentFactoryImpl.class, String.format(
                                "There was an error fetching field variable `%s` from inode `%s` null has been returned.",
                                field.variable(), inode), throwable);
                    }).getOrNull();
        } else {
            //If the db engine does not provide json support
            //We can try parsing the fields directly.
            final String json = new DotConnect()
                    .setSQL("SELECT contentlet_as_json FROM contentlet WHERE inode=?")
                    .addParam(inode).getString("contentlet_as_json");
            final Optional<String> fieldValue = ContentletJsonHelper.INSTANCE.get()
                    .fieldValue(json, field.variable());
            return fieldValue.orElse(null);
        }
    }

	@Override
	public void cleanField(String structureInode, Field field) throws DotDataException, DotStateException, DotSecurityException {
	    StringBuffer sql = new StringBuffer("update contentlet set " );
        if(field.getFieldContentlet().contains("float")){
        	if(DbConnectionFactory.isMySql())
       		 	sql.append(field.getFieldContentlet() + " = ");
       	    else
       	    	sql.append("\""+field.getFieldContentlet()+"\"" + " = ");
        }else{
            sql.append(field.getFieldContentlet() + " = ");
        }
        if(field.getFieldContentlet().contains("bool")){
            sql.append(DbConnectionFactory.getDBFalse());
        }else if(field.getFieldContentlet().contains("date")){
            sql.append(DbConnectionFactory.getDBDateTimeFunction());
        }else if(field.getFieldContentlet().contains("float")){
            sql.append(0.0);
        }else if(field.getFieldContentlet().contains("integer")){
            sql.append(0);
        }else{
            sql.append("''");
        }

        sql.append(" where structure_inode = ?");
        DotConnect dc = new DotConnect();
        dc.setSQL(sql.toString());
        dc.addParam(structureInode);
        dc.loadResult();
        //we could do a select here to figure out exactly which guys to evict
        contentletCache.clearCache();
	}

	@Override
	public long contentletCount() throws DotDataException {
	    DotConnect dc = new DotConnect();
        dc.setSQL("select count(*) as count from contentlet");
        List<Map<String,String>> results = dc.loadResults();
        long count = Long.parseLong(results.get(0).get("count"));
        return count;
	}

	@Override
	public long contentletIdentifierCount() throws DotDataException {
	    DotConnect dc = new DotConnect();
        if(DbConnectionFactory.isOracle()){
            dc.setSQL("select count(*) as count from (select distinct identifier from contentlet)");
        }else{
            dc.setSQL("select count(*) as count from (select distinct identifier from contentlet) as t");
        }

        List<Map<String,String>> results = dc.loadResults();
        long count = Long.parseLong(results.get(0).get("count"));
        return count;
	}

	/**
	 * Searches the content database using the supplied structure's field definitions.
	 */
	@Override
	public List<Map<String, Serializable>> DBSearch(Query query, List<Field> fields, String structureInode) throws ValidationException,
			DotDataException {
	    Map<String, Field> velVarfieldsMap = null;
        Map<String, Field> fieldsMap = null;
        try {
            fieldsMap = new HashMap<>();
            for (final Field field : fields) {
                fieldsMap.put(field.getFieldContentlet(), field);
            }
        } catch (Exception e) {
            Logger.error(ESContentFactoryImpl.class,e.getMessage(),e);
            throw new DotDataException(e.getMessage(), e);
        }
        try {
            velVarfieldsMap = new HashMap<>();
            for (final Field field : fields) {
                velVarfieldsMap.put(field.getVelocityVarName(), field);
            }
        } catch (Exception e) {
            Logger.error(ESContentFactoryImpl.class,e.getMessage(),e);
            throw new DotDataException(e.getMessage(), e);
        }
        List<Map<String, Serializable>> res = new ArrayList<>();
        Criteria c = query.getCriteria();
        StringBuilder bob = new StringBuilder();
        List<Object> params = null;

        bob.append("SELECT ");
        if(UtilMethods.isSet(query.getSelectAttributes())){
            String title = "inode";
            for (Field f : fields) {
                if(f.isListed()){
                    title = f.getFieldContentlet();
                    break;
                }
            }
            boolean first = true;
            for (String att : query.getSelectAttributes()) {
                if(!first){
                    bob.append(",");
                }
                if(velVarfieldsMap.get(att) != null){
                    bob.append(velVarfieldsMap.get(att).getFieldContentlet());
                }else{
                    bob.append(att);
                }
                first = false;
            }
            bob.append("," + title);
        }else{
            bob.append("*");
        }
        bob.append(" FROM contentlet WHERE structure_inode = '" + structureInode + "'");
        if(c != null){
            params = new ArrayList<>();
            if(c instanceof SimpleCriteria){
                bob.append(" AND ");
                String att = velVarfieldsMap.get(((SimpleCriteria) c).getAttribute()) != null ? velVarfieldsMap.get(((SimpleCriteria) c).getAttribute()).getFieldContentlet() : ((SimpleCriteria) c).getAttribute();
                bob.append(att + " " + ((SimpleCriteria) c).getOperator() + " ?");
                params.add(((SimpleCriteria) c).getValue());
            }else if(c instanceof ComplexCriteria){
                bob.append(" AND ");
                List<Criteria> criteriaList = ((ComplexCriteria) c).getCriteria();
                boolean open = false;
                for (Criteria criteria : criteriaList) {
                    if(criteria instanceof SimpleCriteria){
                        if(((ComplexCriteria)c).getPreceedingOperator(criteria) != null){
                            bob.append(" " + ((ComplexCriteria)c).getPreceedingOperator(criteria) + " ");
                            bob.append("(structure_inode = '" + structureInode + "' AND ");
                            open = true;
                        }
                        String att = velVarfieldsMap.get(((SimpleCriteria) criteria).getAttribute()) != null ? velVarfieldsMap.get(((SimpleCriteria) criteria).getAttribute()).getFieldContentlet() : ((SimpleCriteria) criteria).getAttribute();
                        bob.append(att + " " + ((SimpleCriteria) criteria).getOperator() + " ?");
                        if(open){
                            bob.append(")");
                            open = false;
                        }
                        params.add(((SimpleCriteria) criteria).getValue());
                    }else if(criteria instanceof ComplexCriteria){
                        if(((ComplexCriteria)c).getPreceedingOperator(criteria) != null){
                            bob.append(" " + ((ComplexCriteria)c).getPreceedingOperator(criteria) + " ");
                        }
                        bob.append(" (structure_inode = '" + structureInode + "' AND ");
                        buildComplexCriteria(structureInode, velVarfieldsMap, (ComplexCriteria)criteria, bob, params);
                        bob.append(")");
                    }
                }
            }
        }
        bob.append(";");
        DotConnect dc = new DotConnect();
        dc.setSQL(bob.toString());
        if(params != null){
            for (Object value : params) {
                dc.addParam(value);
            }
        }
        if(query.getStart() > 0){
            dc.setStartRow(query.getStart());
        }
        if(query.getLimit() > 0){
            dc.setStartRow(query.getLimit());
        }
        List<Map<String, String>> dbrows = dc.loadResults();
        for (Map<String, String> row : dbrows) {
            Map<String, Serializable> m = new HashMap<>();
            for (String colkey : row.keySet()) {
                if(colkey.startsWith("bool")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), Boolean.valueOf(row.get(colkey)));
                    }
                }else if(colkey.startsWith("float")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), Float.valueOf(row.get(colkey)));
                    }
                }else if(colkey.startsWith("date")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), row.get(colkey));
                    }
                }else if(colkey.startsWith("integer")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), Integer.valueOf(row.get(colkey)));
                    }
                }else if(colkey.startsWith("text")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), row.get(colkey));
                    }
                }else if(colkey.equals("working")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), Boolean.valueOf(row.get(colkey)));
                    }
                }else if(colkey.startsWith("deleted")){
                    if(fieldsMap.get(colkey) != null){
                        m.put(fieldsMap.get(colkey).getVelocityVarName(), Boolean.valueOf(row.get(colkey)));
                    }
                }else{
                    m.put(colkey, row.get(colkey));
                }
            }
            if(m.get("title") == null || !UtilMethods.isSet(m.get("title").toString())){
                boolean found = false;
                for (Field f : fields) {
                    if(f.isListed()){
                        m.put("title", row.get(f.getFieldContentlet()));
                        found = true;
                        break;
                    }
                }
                if(!found){
                    m.put("title", row.get("inode"));
                }
            }
            res.add(m);
        }
        return res;
	}

	/**
	 *
	 * @param structureInode
	 * @param velVarfieldsMap
	 * @param criteriaToBuildOut
	 * @param bob
	 * @param params
	 */
	private void buildComplexCriteria(String structureInode, Map<String, Field> velVarfieldsMap, ComplexCriteria criteriaToBuildOut, StringBuilder bob, List<Object> params){
        List<Criteria> cs = criteriaToBuildOut.getCriteria();
        boolean first = true;
        boolean open = false;
        for (Criteria criteria : cs) {
            if(criteria instanceof SimpleCriteria){
                if(!first){
                    bob.append(" " + criteriaToBuildOut.getPreceedingOperator(criteria) + " ");
                    bob.append("(structure_inode = '" + structureInode + "' AND ");
                    open = true;
                }
                String att = velVarfieldsMap.get(((SimpleCriteria) criteria).getAttribute()) != null ?
                                    velVarfieldsMap.get(((SimpleCriteria) criteria).getAttribute()).getFieldContentlet() :
                                    ((SimpleCriteria) criteria).getAttribute();
                bob.append(att + " " + ((SimpleCriteria) criteria).getOperator() + " ?");
                if(open){
                    bob.append(")");
                    open = false;
                }
                params.add(((SimpleCriteria) criteria).getValue());
            }else if(criteria instanceof ComplexCriteria){
                if(!first){
                    bob.append(" " + criteriaToBuildOut.getPreceedingOperator(criteria) + " ");
                }
                bob.append(" (structure_inode = '" + structureInode + "' AND ");
                buildComplexCriteria(structureInode, velVarfieldsMap, (ComplexCriteria)criteria, bob, params);
                bob.append(") ");
            }
            first = false;
        }
    }

	@Override
	public void delete(List<Contentlet> contentlets) throws DotDataException {
		delete(contentlets, true);
	}

	@Override
	public void delete(List<Contentlet> contentlets, boolean deleteIdentifier) throws DotDataException {
        /*
         The first thing to do is to clean up the trees for the given Contentles
         */
        final int maxRecords = 500;
        List<String> inodes = new ArrayList<>();

        for ( Contentlet contentlet : contentlets ) {
            inodes.add("'" + contentlet.getInode() + "'");

            //Another group of 500 contentles ids is ready...
            if ( inodes.size() >= maxRecords ) {
                deleteTreesForInodes( inodes );
                inodes = new ArrayList<>();
            }
        }

        //And if is something left...
        if ( !inodes.isEmpty() ) {
            deleteTreesForInodes( inodes );
        }

        //Now workflows, and versions
        Set<String> identsDeleted = new HashSet<>();
        for (final Contentlet contentlet : contentlets) {
            contentletCache.remove(contentlet.getInode());

            // delete workflow task for contentlet
            final WorkFlowFactory workFlowFactory = FactoryLocator.getWorkFlowFactory();
            workFlowFactory.deleteWorkflowTaskByContentletIdAndLanguage(
                    contentlet.getIdentifier(), contentlet.getLanguageId());

            //Remove the tag references to this Contentlet
            APILocator.getTagAPI().deleteTagInodesByInode(contentlet.getInode());

            if(InodeUtils.isSet(contentlet.getInode())){
                APILocator.getPermissionAPI().removePermissions(contentlet);

                Optional<ContentletVersionInfo> verInfo=APILocator.getVersionableAPI()
                        .getContentletVersionInfo(contentlet.getIdentifier(),
                                contentlet.getLanguageId(), contentlet.getVariantId());

                if(verInfo.isPresent()) {
                    if(UtilMethods.isSet(verInfo.get().getLiveInode())
                            && verInfo.get().getLiveInode().equals(contentlet.getInode()))
                        try {
                            APILocator.getVersionableAPI().removeLive(contentlet);
                        } catch (Exception e) {
                            throw new DotDataException(e.getMessage(),e);
                        }
                    if(verInfo.get().getWorkingInode().equals(contentlet.getInode()))
                        APILocator.getVersionableAPI()
                                .deleteContentletVersionInfoByLanguage(contentlet);
                }
                delete(contentlet.getInode());
            }
            //Removes content from index
            APILocator.getContentletIndexAPI().removeContentFromIndex(contentlet);
        }
        if (deleteIdentifier) {
	        for (Contentlet c : contentlets) {
	            if(InodeUtils.isSet(c.getInode())){
	                Identifier ident = APILocator.getIdentifierAPI().find(c.getIdentifier());
	                if(ident==null || UtilMethods.isEmpty(ident.getId())) {
	                    continue;
	                }
	                String si = ident.getId();
	                if(!identsDeleted.contains(si)){
	                    APILocator.getIdentifierAPI().delete(ident);
	                    identsDeleted.add(si);
	                }
	            }
	        }
        }
	}

    private void delete(final String inode) throws DotDataException {
        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL("delete from contentlet where inode=?");
        dotConnect.addParam(inode);
        dotConnect.loadResult();
        checkOrphanInode (inode);
    }

    /**
     * If the orphan exists will be deleted.
     * @param inode String
     */
    private void checkOrphanInode(final String inode) throws DotDataException {
         new DotConnect().setSQL("delete from inode where inode = ?").addParam(inode).loadResult();
    }

    /**
     * Deletes from the tree and multi_tree tables Contentles given a list of
     * inodes.
     *
     * @param inodes
     *            List of contentles inodes
     */
    private void deleteTreesForInodes(List<String> inodes) throws DotDataException {
        final DotConnect dotConnect = new DotConnect();
        try {
            final String sInodeIds = StringUtils.join(inodes, ",");

            // workaround for dbs where we can't have more than one constraint
            // or triggers
            dotConnect.executeStatement("delete from tree where child in (" + sInodeIds
                    + ") or parent in (" + sInodeIds + ")");

            // workaround for dbs where we can't have more than one constraint
            // or triggers
            APILocator.getMultiTreeAPI().deleteMultiTreesForIdentifiers(inodes);
        } catch (SQLException e) {
            throw new DotDataException("Error deleting tree and multi-tree.", e);
        }
    }

    /**
     * Deletes all the Contentlet versions that are older than the specified date.
     *
     * @param deleteFrom The date as of which all contents older than that will be deleted.
     *
     * @return The number of records deleted by this operation.
     *
     * @throws DotDataException An error occurred when interacting with the data source.
     */
    @Override
    public int deleteOldContent(final Date deleteFrom) throws DotDataException {

        return new DropOldContentletRunner(deleteFrom).deleteOldContent();
    }


	@Override
	public void deleteVersion(final Contentlet contentlet) throws DotDataException {
	    final String conInode = contentlet.getInode();
        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL("delete from tree where child = ? or parent = ?");
        dotConnect.addParam( conInode );
        dotConnect.addParam( conInode );
        dotConnect.loadResult();

        // workaround for dbs where we can't have more than one constraint
        // or triggers
        APILocator.getMultiTreeAPI().deleteMultiTreesRelatedToIdentifier(conInode);

        contentletCache.remove(conInode);

        delete(conInode);

        Contentlet anyVersionContentlet = null;
        try {
            anyVersionContentlet = findContentletByIdentifierAnyLanguage(
                    contentlet.getIdentifier());
        } catch(DotSecurityException e) {
            Logger.debug(this,"Unable to find content in any version", e);
        }

        if(!UtilMethods.isSet(anyVersionContentlet) ||
                !UtilMethods.isSet(anyVersionContentlet.getIdentifier())) {
            APILocator.getPermissionAPI().removePermissions(contentlet);
        }
	}

    @Override
    public Optional<Contentlet> findInDb(final String inode) {
        return findInDb(inode, false);
    }


    /**
     * Find in DB a {@link Contentlet}
     *
     * @param inode {@link Contentlet}'s inode
     * @param ignoreStoryBlock if it is true then the StoryBlock are not hydrated
     * @return The Contentlet, or an empty {@link Optional} if there is none with that inode.
     */
    // The cache-miss surcharge for the single-contentlet path. Reaching this method IS the
    // miss - find() has already charged the CONTENT_FROM_CACHE base fee, so a warm find
    // costs 1 and a cold one costs 11. Annotations are not inherited, so the @RequestCost on
    // ContentletFactory's findInDb default does nothing here; this needs its own.
    @RequestCost(Price.CONTENT_FROM_DB)
    @Override
    public Optional<Contentlet> findInDb(final String inode, final boolean ignoreStoryBlock) {
        try {
            if (inode != null) {
                final DotConnect dotConnect = new DotConnect();
                dotConnect.setSQL("select contentlet.*, inode.owner from contentlet, inode where contentlet.inode=? and contentlet.inode=inode.inode");
                dotConnect.addParam(inode);

                final List<Map<String, Object>> result = dotConnect.loadObjectResults();

                if (UtilMethods.isSet(result)) {
                    return Optional.ofNullable(
                            TransformerLocator.createContentletTransformer(result, ignoreStoryBlock).asList().get(0));
                }
            }
        } catch (DotDataException e) {
            if (!(e.getCause() instanceof ObjectNotFoundException)) {
                throw new DotRuntimeException(e);
            }
        }

        return Optional.empty();

    }

    @Override
    public Contentlet find(final String inode) throws DotStateException, DotDataException, DotSecurityException {
        return find(inode, false);
    }

    /**
     * Finds a {@link Contentlet} by inode, in the contentlet cache first and in the database when
     * it is not cached. The cache always holds the Story Block values as they are stored.
     *
     * @param inode            The {@link Contentlet}'s inode.
     * @param ignoreStoryBlock If {@code true}, the Contentlet is returned with its Story Block
     *                         values as stored, which is the cached instance on a cache hit. If
     *                         {@code false}, the references in them are refreshed for the user of
     *                         the current request on a copy.
     *
     * @return The {@link Contentlet}, or {@code null} if there is none with that inode.
     *
     * @throws DotStateException    The Contentlet could not be read.
     * @throws DotDataException     An error occurred when reading the database.
     * @throws DotSecurityException An error occurred when hydrating the Story Block references.
     */
    public Contentlet find(final String inode, final boolean ignoreStoryBlock) throws DotStateException, DotDataException, DotSecurityException {
        Contentlet contentlet = contentletCache.get(inode);
        if (contentlet != null && InodeUtils.isSet(contentlet.getInode())) {
            if (CACHE_404_CONTENTLET.equals(contentlet.getInode())) {
                return null;
            }
            // The cached instance is what the database branch below would cache and return
            return ignoreStoryBlock ? contentlet : processCachedContentlet(contentlet);
        }

        final Optional<Contentlet> dbContentlet = this.findInDb(inode, true);
        if (dbContentlet.isPresent()) {
            contentlet = dbContentlet.get();
            contentletCache.add(contentlet.getInode(), contentlet);
            return ignoreStoryBlock ? contentlet : this.hydrateStoryBlocks(contentlet, true);
        } else {
            contentletCache.add(inode, cache404Content);
            return null;
        }

    }
    @Override
    public Contentlet find(final String inode, String variant) throws DotStateException, DotDataException, DotSecurityException {
        Contentlet contentlet = contentletCache.get(inode);
        if (contentlet != null && InodeUtils.isSet(contentlet.getInode())) {
            if (CACHE_404_CONTENTLET.equals(contentlet.getInode())) {
                return null;
            }
            return processCachedContentlet(contentlet);
        }

        // Same row as findInDb(inode, variant), loaded with the stored Story Block values
        final Optional<Contentlet> dbContentlet = this.findInDb(inode, true)
                .filter(found -> found.getVariantId().equals(variant));
        if (dbContentlet.isPresent()) {
            contentlet = dbContentlet.get();
            contentletCache.add(contentlet.getInode(), contentlet);
            return this.hydrateStoryBlocks(contentlet, true);
        } else {
            contentletCache.add(inode, cache404Content);
            return null;
        }

    }

    /**
     * Cached Contentlets containing a Story Block field may be referencing other Contentlets in it that don't really
     * represent their latest version. This can cause problems in the front-end because the Story Block has outdated
     * versions of them and will display the incorrect information.
     * <p>This method makes sure that, if required, the referenced Contentlets in the Story Block field reflect their
     * expected version so that they match the official live version.</p>
     *
     * @param cachedContentlet The {@link Contentlet} object coming from the dotCMS Cache.
     *
     * @return The {@link Contentlet} object with the Story Block field(s) and the updated version of their referenced
     * Contentlets, if applicable.
     */
    private Contentlet processCachedContentlet(final Contentlet cachedContentlet) {
        return this.hydrateStoryBlocks(cachedContentlet, false);
    }

    /**
     * Puts a {@link Contentlet} just loaded from the database, with its Story Block values as
     * stored, in the contentlet cache, and returns what the current reader gets for it.
     *
     * @param storedContentlet The Contentlet loaded without refreshing its Story Block references.
     *
     * @return See {@link #hydrateStoryBlocks(Contentlet, boolean)}.
     */
    private Contentlet cacheAndHydrate(final Contentlet storedContentlet) {
        contentletCache.add(storedContentlet.getInode(), storedContentlet);
        return this.hydrateStoryBlocks(storedContentlet, true);
    }

    /**
     * Returns the {@link Contentlet} the current reader gets for one kept in the contentlet cache.
     * When its Content Type has Story Block fields, the Contentlets referenced in them are
     * refreshed for the user of the current request on a <b>copy</b>: the cached instance keeps the
     * Story Block values as they are stored, so what one reader gets never reaches another one.
     *
     * <p>When {@code REFRESH_BLOCK_EDITOR_REFERENCES} is disabled, cached reads do not refresh the
     * references, but the reader's READ permission on each of them still decides whether the data
     * stored with it is returned.</p>
     *
     * @param storedContentlet The Contentlet as stored and cached.
     * @param alwaysRefresh    If {@code true}, the references are refreshed even when
     *                         {@code REFRESH_BLOCK_EDITOR_REFERENCES} is disabled. Used right after
     *                         loading from the database, where they were always refreshed.
     *
     * @return The copy for the reader, or the given Contentlet when it has no Story Block fields.
     */
    private Contentlet hydrateStoryBlocks(final Contentlet storedContentlet, final boolean alwaysRefresh) {
        final ContentType contentType = storedContentlet.getContentType();
        if (null == contentType || !contentType.hasStoryBlockFields()) {
            return storedContentlet;
        }
        final Contentlet readerCopy = this.copyForReader(storedContentlet);
        final StoryBlockReferenceResult result =
                alwaysRefresh || Config.getBooleanProperty(REFRESH_BLOCK_EDITOR_REFERENCES, true)
                        ? APILocator.getStoryBlockAPI().refreshReferences(readerCopy)
                        : APILocator.getStoryBlockAPI().limitReferencesToReader(readerCopy);
        if (result.isRefreshed()) {
            Logger.debug(this, () -> String.format("Refreshed Story Block dependencies for Contentlet: '%s'",
                    storedContentlet.getIdentifier()));
        }
        return (Contentlet) result.getValue();
    }

    /**
     * Copies a cached {@link Contentlet} for one reader: its properties, plus the state that is not
     * kept in its property map (variant, index policies).
     */
    private Contentlet copyForReader(final Contentlet storedContentlet) {
        final Contentlet readerCopy = new Contentlet(storedContentlet);
        readerCopy.setVariantId(storedContentlet.getVariantId());
        readerCopy.setIndexPolicyDependencies(storedContentlet.getIndexPolicyDependencies());
        readerCopy.setLowIndexPriority(storedContentlet.isLowIndexPriority());
        return readerCopy;
    }

	@Override
	public List<Contentlet> findAllCurrent() throws DotDataException {
		throw new DotDataException("findAllCurrent() will blow your stack off, use findAllCurrent(offset, limit)");
	}

    @Override
    public List<Contentlet> findAllCurrent(final int offset, final int limit) throws DotDataException {

        final int ultimateLimit = Math.min(limit, MAX_LIMIT);
        final List<Contentlet> contentlets = new ArrayList<>();

        try {
            final DotConnect dotConnect = new DotConnect();
            dotConnect.setSQL("SELECT working_inode FROM contentlet_version_info LIMIT ? OFFSET ?");
            dotConnect.addParam(ultimateLimit);
            dotConnect.addParam(offset);

            final List<Map<String, Object>> results = dotConnect.loadObjectResults();
            for (final Map<String, Object> result : results) {
                final Contentlet contentlet = find((String) result.get("working_inode"));
                // Filter out null entries - content may have been deleted but version info not yet cleaned up
                if (contentlet != null) {
                    contentlets.add(contentlet);
                }
            }
        } catch (Exception e) {
            throw new DotDataException("Error finding all current contentlets", e);
        }

        return contentlets;
    }

	@Override
	public List<Contentlet> findAllUserVersions(final Identifier identifier) throws DotDataException, DotStateException, DotSecurityException {
        if(!InodeUtils.isSet(identifier.getId())) {
            return Collections.emptyList();
        }

        final DotConnect dotConnect = new DotConnect();
        final StringBuilder query = new StringBuilder();
        query.append("select inode, owner from inode, contentlet_version_info vi ")
                .append("where vi.identifier=inode.identifier and ")
                .append("inode.inode<>vi.workingInode and ")
                .append("mod_user <> 'system' and inode.identifier = ? ")
                .append("and type='contentlet' order by mod_date desc");

        dotConnect.setSQL(query.toString());
        dotConnect.addParam(identifier.getId());

        List results = dotConnect.loadObjectResults();

        return results == null ? Collections.emptyList()
                : TransformerLocator.createContentletTransformer(results).asList();

	}

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier) throws DotDataException {
        return findAllVersions(identifier, true);
    }

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier, final boolean bringOldVersions) throws DotDataException {
        return findAllVersions(identifier, bringOldVersions, null);
    }

    @Override
    public  List<Contentlet> findAllVersions(final Identifier identifier, final Variant variant)
            throws DotDataException {
        DotPreconditions.notNull(identifier, () -> "Identifier cannot be null");
        DotPreconditions.notNull(variant, () -> "Variant cannot be null");

        if (APILocator.getContentletJsonAPI().isJsonSupportedDatabase()){
            return findContentlets(getContentletInodesFromJsonField(identifier, variant).stream()
                    .map(map -> map.get("inode").toString())
                    .collect(Collectors.toList()));
        } else {
            return findAllVersions(identifier);
        }
    }

    private static Collection<Map<String, Object>> getContentletInodesFromJsonField
            (final Identifier identifier, final Variant variant) throws DotDataException {

        return new DotConnect()
                .setSQL("select inode from contentlet where identifier = ? and variant_id = ?  order by mod_date desc")
                .addParam(identifier.getId())
                .addParam(variant.name())
                .loadResults();
    }

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier,
            final boolean bringOldVersions, final Integer maxResults) throws DotDataException {
        return findAllVersions(identifier, bringOldVersions, null != maxResults ? maxResults : 0, 0);
	}

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier,
                                            final boolean bringOldVersions, final int limit,
                                            final int offset) throws DotDataException {
        return findAllVersions(identifier, bringOldVersions, limit, offset, "mod_date", OrderDirection.DESC);
    }

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier,
                                            final boolean bringOldVersions, final int limit,
                                            final int offset, final OrderDirection orderDirection) throws DotDataException {
        return findAllVersions(identifier, bringOldVersions, limit, offset, "mod_date", orderDirection);
    }

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier, final long languageId,
                                            final boolean bringOldVersions, final int limit,
                                            final int offset, final OrderDirection orderDirection) throws DotDataException {
        return findAllVersions(identifier, languageId, bringOldVersions, limit, offset, "mod_date", orderDirection);
    }

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier,
                                            final boolean bringOldVersions, final int limit, final int offset, final String orderBy,
                                            final OrderDirection orderDirection) throws DotDataException {
        return findAllVersions(identifier, -1L, bringOldVersions, limit, offset, orderBy, orderDirection);
    }

    @Override
    public List<Contentlet> findAllVersions(final Identifier identifier, final long languageId,
                                            final boolean bringOldVersions, final int limit, final int offset,
                                            final String orderBy, final OrderDirection orderDirection) throws DotDataException {
        if (!InodeUtils.isSet(identifier.getId())) {
            return List.of();
        }
        final DotConnect dc = new DotConnect();
        final StringBuilder query = new StringBuilder();
        if (bringOldVersions) {
            query.append("SELECT inode FROM contentlet WHERE identifier = ? ");
            if (languageId > 0) {
                query.append("AND language_id = ? ");
            }
            final String sanitizedOrderBy = SQLUtil.sanitizeSortBy(orderBy);
            if (UtilMethods.isSet(sanitizedOrderBy)) {
                query.append("ORDER BY ")
                        .append(sanitizedOrderBy).append(" ")
                        .append(SQLUtil.sanitizeCondition(orderDirection.name()));
            }
        } else {
            query.append("SELECT inode FROM contentlet c INNER JOIN contentlet_version_info cvi ")
                    .append("ON (c.inode = cvi.working_inode OR c.inode = cvi.live_inode) ")
                    .append("WHERE c.identifier = ? ");
            if (languageId > 0) {
                query.append("AND language_id = ? ");
            }
            final String sanitizedOrderBy = SQLUtil.sanitizeSortBy(orderBy);
            if (UtilMethods.isSet(sanitizedOrderBy)) {
                query.append("ORDER BY c.")
                        .append(sanitizedOrderBy).append(" ")
                        .append(SQLUtil.sanitizeCondition(orderDirection.name()));
            }
        }
        dc.setSQL(query.toString());
        dc.addObject(identifier.getId());
        if (languageId > 0) {
            dc.addParam(languageId);
        }
        if (limit > 0) {
            dc.setMaxRows(limit);
        }
        if (offset > 0) {
            dc.setStartRow(offset);
        }
        final List<Map<String, Object>> results = dc.loadObjectResults();
        final List<String> inodes = results.stream().map(
                        row -> row.get("inode").toString())
                .collect(Collectors.toList());
        return findContentlets(inodes);
    }

    /**
     * Find all versions for  the given set of identifiers
     * @param identifiers
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Override
    public List<Contentlet> findLiveOrWorkingVersions(final Set<String> identifiers)
            throws DotDataException, DotSecurityException {
        if(identifiers == null || identifiers.isEmpty()) {
            return List.of();
        }
        final DotConnect dc = new DotConnect();
        final String query =  "SELECT inode FROM contentlet c INNER JOIN contentlet_version_info cvi \n"
                + "ON (c.inode = cvi.working_inode OR c.inode = cvi.live_inode) \n"
                + "WHERE c.identifier IN (?) order by c.mod_date desc";
        final String parameterPlaceholders = DotConnect.createParametersPlaceholder(identifiers.size());
        dc.setSQL(query.replace("?", parameterPlaceholders));
        for (  final String identifier : identifiers) {
            dc.addParam(identifier);
        }
        @SuppressWarnings("unchecked")
        final List<Map<String,Object>> list = dc.loadResults();
        final List<String> inodes = list.stream().map(map -> map.get("inode").toString())
                .collect(Collectors.toList());
        return findContentlets(inodes);
    }

    @Override
    public List<Contentlet> findByStructure(String structureInode, int limit, int offset)
            throws DotDataException, DotStateException, DotSecurityException {
        return findByStructure(structureInode, null, limit, offset);
    }

    @Override
    public List<Contentlet> findByStructure(String structureInode, Date maxDate, int limit,
            int offset) throws DotDataException, DotStateException, DotSecurityException {
        final DotConnect dotConnect = new DotConnect();
        final StringBuilder select = new StringBuilder();
        select.append("select contentlet.*, inode.owner ").append(
                "from contentlet, contentlet_version_info, inode ")
                .append("where structure_inode = '")
                .append(structureInode).append("' " );

        if (maxDate != null){
            final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            if (DbConnectionFactory.isOracle()) {
                select.append(" AND mod_date<=to_date('");
                select.append(format.format(maxDate));
                select.append("', 'YYYY-MM-DD HH24:MI:SS')");
            } else if (DbConnectionFactory.isMsSql()){
                    select.append(" AND mod_date <= CAST('");
                    select.append(format.format(maxDate));
                    select.append("' AS DATETIME)");
            } else {
                select.append(" AND mod_date<='");
                select.append(format.format(maxDate));
                select.append("'");
            }
        }

        select.append(" and contentlet_version_info.identifier=contentlet.identifier ")
                .append(" and contentlet_version_info.working_inode=contentlet.inode ")
                .append(" and contentlet.inode = inode.inode");
        dotConnect.setSQL(select.toString());

        if (offset > 0) {
            dotConnect.setStartRow(offset);
        }
        if (limit > 0) {
            dotConnect.setMaxRows(limit);
        }

        final List<Contentlet> contentlets = TransformerLocator.createContentletTransformer
                (dotConnect.loadObjectResults(), true).asList();

        return contentlets.stream().map(this::cacheAndHydrate).collect(Collectors.toList());
    }

    @Override
    public int countByType(ContentType contentType, boolean includeAllVersion){
        final DotConnect dotConnect = new DotConnect();
        if(includeAllVersion){
            dotConnect.setSQL(" select count(c.inode) as x \n" +
                    " from contentlet c \n" +
                    " where c.structure_inode =  ? ");
        } else {
           dotConnect.setSQL(" select count(c.inode) as x\n" +
                   " from contentlet c \n" +
                   " join structure s \n" +
                   " on c.structure_inode  = s.inode \n" +
                   " join contentlet_version_info cvi\n" +
                   " on cvi.identifier = c.identifier and cvi.working_inode = c.inode  \n" +
                   " join inode i  \n" +
                   " on c.inode = i.inode \n" +
                   " where s.inode = ? \n ");
        }
        dotConnect.addParam(contentType.inode());
        return dotConnect.getInt("x");
    }

	@Override
	public Contentlet findContentletByIdentifier(String identifier, Boolean live, Long languageId) throws DotDataException {
        return findContentletByIdentifier(identifier, live, languageId, DEFAULT_VARIANT.name());
    }

    @Override
    public Contentlet findContentletByIdentifier(final String identifier, final Boolean live,
            final Long languageId, final String variantId) throws DotDataException {

        final Optional<ContentletVersionInfo> cvi = APILocator.getVersionableAPI()
                .getContentletVersionInfo(identifier, languageId, variantId);

        if(cvi.isEmpty() || UtilMethods.isEmpty(cvi.get().getIdentifier())
                || (live && UtilMethods.isEmpty(cvi.get().getLiveInode()))) {
            return null;
        }
        return Try.of(()->find((live?cvi.get().getLiveInode():cvi.get().getWorkingInode())))
                .getOrElseThrow(DotRuntimeException::new);
	}

    public Contentlet findContentletByIdentifier(final String identifier, final long languageId, final String variantId, final Date timeMachineDate)
            throws DotDataException {

        final String variant = UtilMethods.isSet(variantId) ? variantId : DEFAULT_VARIANT.name();
        // Perhaps we should exclude here contents with only a working version and no live version whatsoever
        // To match what we did in the old time machine days
        // This logic is tied with a fragment of VTL code in ContainerLoader.java check it out
        // Since it basically iterates over the results of this method checks the sysPublishDate and sysExpireDate
        // and then adds the contentlet to the container if a live version is found and the dates are correct
        // But for the new time machine we allow the user to see the working version dropped on the container
        final String query = "SELECT c.*, ci.owner \n"
                + "FROM contentlet c\n"
                + "INNER JOIN identifier i ON i.id = c.identifier\n"
                + "INNER JOIN contentlet_version_info cvi ON cvi.identifier = c.identifier\n"
                + "INNER JOIN inode ci ON ci.inode = c.inode\n"
                + " WHERE ((? AT TIME ZONE 'UTC') >= (i.syspublish_date AT TIME ZONE 'UTC') OR i.syspublish_date IS NULL)"
                + " AND ((? AT TIME ZONE 'UTC') <= (i.sysexpire_date AT TIME ZONE 'UTC') OR i.sysexpire_date IS NULL)"
                + "   AND cvi.working_inode = c.inode \n"
                + "   AND cvi.lang  = ?\n"
                + "   AND cvi.deleted = false\n"
                + "   AND c.identifier = ?\n"
                + "   AND cvi.variant_id = ?\n"
                // at least one of the dates must be set
                + "   AND (i.syspublish_date IS NOT NULL OR i.sysexpire_date IS NOT NULL)\n"
                + ";";

        final DotConnect dotConnect = new DotConnect().setSQL(query)
                .addParam(timeMachineDate)
                .addParam(timeMachineDate)
                .addParam(languageId)
                .addParam(identifier)
                .addParam(variant);

        List<Contentlet> con = TransformerLocator.createContentletTransformer(dotConnect.loadObjectResults()).asList();
                return con.isEmpty() ? null : con.get(0);
    }

	@Override
    public Contentlet findContentletByIdentifierAnyLanguage(final String identifier) throws DotDataException, DotSecurityException {

	    // Looking content up this way can avoid any DB hits as these calls are all cached.
	    return findContentletByIdentifierAnyLanguage(identifier, false);

    }

    @Override
    public Contentlet findContentletByIdentifierAnyLanguage(final String identifier,
            final String variant) throws DotDataException, DotSecurityException {

        // Looking content up this way can avoid any DB hits as these calls are all cached.
        return findContentletByIdentifierAnyLanguage(identifier, variant, false);

    }

    @Override
    public Contentlet findContentletByIdentifierAnyLanguage(final String identifier, final boolean includeDeleted) throws DotDataException, DotSecurityException {
        final Optional<ContentletVersionInfo> contentVersionDeleted = FactoryLocator.getVersionableFactory()
                .findAnyContentletVersionInfo(identifier, true);

        final Optional<ContentletVersionInfo> contentVersionNotDeleted = FactoryLocator.getVersionableFactory()
                .findAnyContentletVersionInfo(identifier, false);

        if (contentVersionNotDeleted.isPresent()) {
            return find(contentVersionNotDeleted.get().getWorkingInode(), contentVersionNotDeleted.get().getVariant());
        } else if (contentVersionDeleted.isPresent() && includeDeleted) {
            return find(contentVersionDeleted.get().getWorkingInode());
        } else if (contentVersionDeleted.isPresent() && !includeDeleted) {
            Logger.warn(this, String.format("Contentlet with ID '%s' exists, but is marked as 'Archived'.",
                    identifier));
        }

        return null;
    }

    @Override
    public Contentlet findContentletByIdentifierAnyLanguage(final String identifier, String variant, final boolean includeDeleted) throws DotDataException, DotSecurityException {
        final Optional<ContentletVersionInfo> contentVersionDeleted = FactoryLocator.getVersionableFactory()
                .findAnyContentletVersionInfo(identifier, variant, true);

        final Optional<ContentletVersionInfo> contentVersionNotDeleted = FactoryLocator.getVersionableFactory()
                .findAnyContentletVersionInfo(identifier, variant, false);

        if (contentVersionNotDeleted.isPresent()) {
            return find(contentVersionNotDeleted.get().getWorkingInode(), variant);
        } else if (contentVersionDeleted.isPresent() && includeDeleted) {
            return find(contentVersionDeleted.get().getWorkingInode(), variant);
        } else if (contentVersionDeleted.isPresent() && !includeDeleted) {
            Logger.warn(this, String.format("Contentlet with ID '%s' exists, but is marked as 'Archived'.",
                    identifier));
        }

        return null;
    }

	@Override
	public Contentlet findContentletForLanguage(long languageId, Identifier identifier) throws DotDataException {
		return findContentletByIdentifier(identifier.getId(), false, languageId);
	}

  @Override
  public List<Contentlet> findContentlets(final List<String> inodes) throws DotDataException {

    // Single pass: the cache lookup already knows which inodes missed, so collect them here
    // rather than re-deriving the difference afterwards. A hit only counts when the cached
    // inode matches the requested one: the cache stores the CACHE_404_CONTENTLET sentinel
    // under the requested key after a failed single-item lookup, and treating it as a hit
    // would silently drop that inode from the result instead of falling through to the DB
    // (the old CollectionUtils.subtract over conMap's keys had the same inode-equality
    // semantics, since the sentinel's inode never matches a requested inode).
    final HashMap<String, Contentlet> conMap = new HashMap<>();
    final List<String> missingCons = new ArrayList<>();
    for (final String i : inodes) {
      final Contentlet contentlet = contentletCache.get(i);
      if (contentlet != null && i.equals(contentlet.getInode())) {
        conMap.put(i, processCachedContentlet(contentlet));
      } else {
        missingCons.add(i);
      }
    }

    // This is the bulk loader behind every search result (GraphQL, /api/content,
    // /api/es/search, page render) and it bypasses ESContentletAPIImpl.find(), so nothing
    // else meters it. Base fee per contentlet asked for; the cache misses pay a surcharge
    // below. Note the surcharge is per missed ROW, not per SQL statement - the 200-row
    // batching is our implementation detail and is deliberately not priced.
    RequestCostHandler.incrementCost(Price.CONTENT_FROM_CACHE,
            ESContentFactoryImpl.class, "findContentlets", new Object[]{}, inodes.size());

    if (!missingCons.isEmpty()) {
        RequestCostHandler.incrementCost(Price.CONTENT_FROM_DB,
                ESContentFactoryImpl.class, "findContentlets", new Object[]{}, missingCons.size());

        final String contentletBase =
                "select contentlet.*, contentlet_1_.owner  from contentlet join inode contentlet_1_ "
                        + " on contentlet_1_.inode = contentlet.inode and contentlet_1_.type = 'contentlet' where  contentlet.inode in ('";

        for (int init = 0; init < missingCons.size(); init += 200) {
            int end = Math.min(init + 200, missingCons.size());
            final DotConnect dotConnect = new DotConnect();
            final StringBuilder query = new StringBuilder().append(contentletBase)
                    .append(StringUtils.join(missingCons.subList(init, end), "','"))
                    .append("') order by contentlet.mod_date DESC");

            dotConnect.setSQL(query.toString());

            final List<Contentlet> result = TransformerLocator
                    .createContentletTransformer(dotConnect.loadObjectResults(), true).asList();

            result.forEach(contentlet -> conMap.put(contentlet.getInode(), this.cacheAndHydrate(contentlet)));
        }
    }

      return inodes.stream().map(inode -> conMap.get(inode)).filter(Objects::nonNull)
              .collect(Collectors.toList());
  }

	/**
	 *
	 * @param hostId
	 * @param limit
	 * @param offset
	 * @return
	 * @throws DotDataException
	 */
	public List<Contentlet> findContentletsByHost(final String hostId, final int limit,
            final int offset) {
		try {
            final List<String> inodes = indexRouter.read("search",
                    impl -> impl.search("+conhost:" + hostId, limit, offset));
            return findContentlets(inodes);
		} catch (Exception e) {
			throw new RuntimeException(e.getMessage(), e);
		}
	}

    @Override
	public List<Contentlet> findContentletsByIdentifier(String identifier, Boolean live, Long languageId) throws DotDataException, DotStateException, DotSecurityException {
        final StringBuilder queryBuffer = new StringBuilder();
        final DotConnect dotConnect = new DotConnect();
        queryBuffer.append("select contentlet.*, contentlet_1_.owner ")
                   .append("from contentlet, inode contentlet_1_, contentlet_version_info contentvi ")
                   .append("where contentlet_1_.type = 'contentlet' and contentlet.inode = contentlet_1_.inode and ")
                   .append("contentvi.identifier=contentlet.identifier and ")
                   .append(((live!=null && live.booleanValue()) ?
                            "contentvi.live_inode":"contentvi.working_inode"))
                   .append(" = contentlet_1_.inode ");

        if(languageId!=null){
            queryBuffer.append(" and contentvi.lang = ? ");
        }

        queryBuffer.append(" and contentlet.identifier = ? ");

        dotConnect.setSQL(queryBuffer.toString());
        if(languageId!=null){
            dotConnect.addParam(languageId.longValue());
        }
        dotConnect.addParam(identifier);
        final List<Contentlet> result = TransformerLocator
                .createContentletTransformer(dotConnect.loadObjectResults(), true).asList();

        return result.stream().map(this::cacheAndHydrate).collect(Collectors.toList());
	}

	@Override
	public List<Contentlet> findContentletsWithFieldValue(final String structureInode, final Field field) throws DotDataException {
	    final List<Contentlet> contentlets = new ArrayList<>();

        try {

            if ((field == null) || (!InodeUtils.isSet(field.getInode())))
                return contentlets;

            DotConnect dotConnect = new DotConnect();
            final StringBuilder query = new StringBuilder();
            query.append("from contentlet, inode, contentlet_version_info contentletvi")
                    .append(" where contentlet.identifier=contentletvi.identifier ")
                    .append(" and contentletvi.live_inode=contentlet.inode ")
                    .append(" and inode.inode=contentlet.inode ")
                    .append(" and structure_inode= '")
                    .append(structureInode)
                    .append("' and ")
                    .append(field.getFieldContentlet())
                    .append(" is not null and ")
                    .append(field.getFieldContentlet())
                    .append("<>''");

            dotConnect.setSQL("select count(*) as count " + query);
            final List<Map<String, String>> resultCount = dotConnect.loadResults();
            final int count = Integer.parseInt(resultCount.get(0).get("count"));
            final int limit = 500;

            dotConnect = new DotConnect();
            dotConnect.setSQL("select * " + query + " order by " + field.getFieldContentlet());
            dotConnect.setMaxRows(limit);
            for (int offset = 0; offset < count; offset+=limit) {
                if (offset > 0)
                    dotConnect.setStartRow(offset);

                contentlets.addAll(TransformerLocator
                        .createContentletTransformer(dotConnect.loadObjectResults()).asList());
            }
        } catch (Exception e) {
            throw new DotDataException(e.getMessage(),e);
        }

        return contentlets;
	}

	@Override
	public List<Contentlet> findPageContentlets(final String HTMLPageIdentifier,
            final String containerIdentifier, String orderby, final boolean working,
            long languageId) throws DotDataException, DotStateException, DotSecurityException {

        if(Config.getBooleanProperty("FIND_PAGE_CONTENTLETS_FROM_CACHE", false)){
            return findPageContentletFromCache(HTMLPageIdentifier, containerIdentifier, orderby, working, languageId);
        }

        final StringBuilder condition = new StringBuilder();
        if (working) {
            condition.append("contentletvi.working_inode=contentlet.inode")
                     .append(" and contentletvi.deleted = ")
                     .append(DbConnectionFactory.getDBFalse());
        }
        else {
            condition.append("contentletvi.live_inode=contentlet.inode")
                     .append(" and contentletvi.deleted = ")
                     .append(DbConnectionFactory.getDBFalse());
        }

        if (languageId == 0) {
            languageId = languageAPI.getDefaultLanguage().getId();
            condition.append(" and contentletvi.lang = ").append(languageId);
        }else if(languageId == -1){
            Logger.debug(this, "LanguageId is -1 so we will not use a language to pull contentlets");
        }else{
            condition.append(" and contentletvi.lang = ").append(languageId);
        }

        // Only a supported container sort resolves to a column; anything else uses the page order
        final String effectiveOrderBy = ContainerSortBy.resolveOrDefault(orderby, containerIdentifier);
        final StringBuilder query = new StringBuilder();
        query.append("SELECT contentlet.*, contentlet_1_.owner FROM contentlet JOIN inode contentlet_1_ ON (contentlet.inode=contentlet_1_.inode) ")
                .append(" JOIN multi_tree ON (multi_tree.child = contentlet.identifier) ")
                .append(" JOIN contentlet_version_info contentletvi ON (contentlet.identifier=contentletvi.identifier) ")
                .append(" where multi_tree.parent1 = ? and multi_tree.parent2 = ? and ")
                .append(condition.toString())
                .append(" order by ")
                .append(effectiveOrderBy);

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(query.toString());
        dotConnect.addParam(HTMLPageIdentifier);
        dotConnect.addParam(containerIdentifier);

        final List<Contentlet> result = TransformerLocator
                .createContentletTransformer(dotConnect.loadObjectResults(), true).asList();

        return result.stream().map(this::cacheAndHydrate).collect(Collectors.toList());
	}


    /**
     * Cache-backed variant of
     * {@link #findPageContentlets(String, String, String, boolean, long)}. The query only collects
     * the inodes placed in the page container and applies no order, so {@code orderby} is not used.
     */
	public List<Contentlet> findPageContentletFromCache(final String HTMLPageIdentifier,
            final String containerIdentifier, final String orderby, final boolean working,
            long languageId) throws DotDataException, DotStateException, DotSecurityException {
        StringBuilder condition = new StringBuilder();

        languageId = (languageId==0) ?  languageAPI.getDefaultLanguage().getId() : languageId;

        condition
            .append("select contentlet_version_info.{0} as mynode from contentlet_version_info, multi_tree ")
            .append(" where ")
            .append(" contentlet_version_info.identifier =  multi_tree.child " )
            .append(" and contentlet_version_info.deleted = ? ")
            .append(" and multi_tree.parent1 = ? ")
            .append(" and multi_tree.parent2 = ? ");
        if (languageId > 0) {
            condition.append(" and contentlet_version_info.lang = ").append(languageId);
        }

        final int marker = condition.indexOf("{0}");
        if(working){
            condition.replace(marker, marker+3,"working_inode");
        }else{
            condition.replace(marker, marker+3,"live_inode");
        }

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(condition.toString());
        dotConnect.addParam(false);
        dotConnect.addParam(HTMLPageIdentifier);
        dotConnect.addParam(containerIdentifier);

        final List<Map<String,Object>> results = dotConnect.loadObjectResults();
        final List<Contentlet> contentlets = new ArrayList<>();
        for(final Map<String,Object> resultMap:results){
            final Contentlet contentlet = find((String) resultMap.get("mynode"));
            if(contentlet!=null && contentlet.getInode()!=null){
                contentlets.add(contentlet);
            }
        }
        return contentlets;
    }





	@Override
	public List<Contentlet> getContentletsByIdentifier(String identifier) throws DotDataException, DotStateException, DotSecurityException {
	    return getContentletsByIdentifier(identifier, null);
	}

	@Override
	public List<Contentlet> getContentletsByIdentifier(final String identifier, final Boolean live)
            throws DotDataException, DotStateException, DotSecurityException {

	    final StringBuilder queryBuffer = new StringBuilder();
        queryBuffer.append("SELECT contentlet.*, contentlet_1_.owner ")
                   .append(" FROM contentlet JOIN inode contentlet_1_ ON (contentlet.inode = contentlet_1_.inode) ")
        		   .append(" JOIN contentlet_version_info contentletvi ON (contentlet.identifier=contentletvi.identifier) ")
                   .append(" WHERE ")
                   .append((live!=null && live.booleanValue() ?
                           "contentletvi.live_inode" : "contentletvi.working_inode"))
                   .append(" = contentlet.inode and contentlet.identifier = ? ");

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(queryBuffer.toString());
        dotConnect.addParam(identifier);

        final List<Contentlet> result = TransformerLocator
                .createContentletTransformer(dotConnect.loadObjectResults(), true).asList();

        return result.stream().map(this::cacheAndHydrate).collect(Collectors.toList());
	}

	@Override
	public Identifier getRelatedIdentifier(final Contentlet contentlet, final String relationshipType) throws DotDataException {

        final StringBuilder sql = new StringBuilder();
        sql.append("SELECT identifier.* from identifier identifier, tree tree, inode inode ")
                .append("where tree.parent = ? and inode.type ='identifier' and ")
                .append("tree.child = identifier.id and inode.inode = identifier.id ")
                .append(" and tree.relation_type = ?");

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(sql.toString());
        dotConnect.addParam(contentlet.getInode());
        dotConnect.addParam(relationshipType);

        return TransformerLocator
                .createIdentifierTransformer(dotConnect.loadObjectResults()).asList().get(0);
	}

	@Override
	public List<Link> getRelatedLinks(Contentlet contentlet) throws DotDataException {

        final StringBuilder sql = new StringBuilder();
        sql.append("SELECT links.* from links links, tree tree, inode inode ")
                .append("where tree.parent = ? and tree.child = links.inode and ")
                .append("inode.inode = links.inode and inode.type ='links'");

        final DotConnect dotConnect = new DotConnect();
        dotConnect.setSQL(sql.toString());

        dotConnect.addParam(contentlet.getInode());

        return TransformerLocator
                .createLinkTransformer(dotConnect.loadObjectResults()).asList();
	}

	@Override
	public long indexCount(final String query) {
	    final String qq = LuceneQueryDateTimeFormatter
                .findAndReplaceQueryDates(translateQuery(query, null).getQuery());
        return indexRouter.read("indexCount", impl -> impl.indexCount(qq));
    }

    @Override
    public SearchHits indexSearch(final String query, final int limit, final int offset, String sortBy) {

        final String formattedQuery = LuceneQueryDateTimeFormatter
                .findAndReplaceQueryDates(translateQuery(query, sortBy).getQuery());

        return indexRouter.read("searchHits",
                impl -> impl.searchHits(formattedQuery, limit, offset, sortBy));

    }

    /**
     * Performs a scroll-based search to retrieve all results matching the query.
     * <p>
     * Results are fetched in batches using the ElasticSearch Scroll API. The batch size
     * is configurable via the {@code ES_SCROLL_BATCH_SIZE} property (default: 1000).
     * This helps manage memory usage when dealing with large result sets.
     * </p>
     *
     * @param query Lucene query string
     * @param sortBy Sort criteria (e.g., "title asc", "moddate desc")
     * @return PaginatedArrayList containing all search results
     */
    PaginatedArrayList<ContentletSearch> indexSearchScroll(final String query, String sortBy) {
       return indexRouter.read("indexSearchScroll",
               impl -> impl.indexSearchScroll(query, sortBy, SCROLL_BATCH_SIZE.get()));
    }

    /**
     * Creates an ESContentletScroll instance for scroll-based queries.
     * <p>
     * The Scroll API is designed for efficiently retrieving large result sets that exceed
     * ElasticSearch's max_result_window limit. Use this when you need to iterate through
     * thousands of results.
     * </p>
     * <p>
     * <strong>IMPORTANT:</strong> Always use try-with-resources to ensure scroll contexts
     * are properly cleaned up:
     * </p>
     * <pre>
     * try (ESContentletScroll scroll = factory.createScrollQuery(query, user, false, 100)) {
     *     List&lt;ContentletSearch&gt; batch = scroll.initialize();
     *     while (!batch.isEmpty()) {
     *         // process batch
     *         batch = scroll.nextBatch();
     *     }
     * }
     * </pre>
     *
     * @param luceneQuery Lucene query string to search for contentlets
     * @param user User for permission checking
     * @param respectFrontendRoles Whether to respect frontend roles
     * @param batchSize Number of results to retrieve per batch (page size)
     * @param sortBy Sort criteria (e.g., "title asc", "moddate desc")
     * @return ESContentletScroll instance for iterating through results
     */
    @Override
    public IndexContentletScroll createScrollQuery(final String luceneQuery, final User user,
                                                  final boolean respectFrontendRoles, final int batchSize,
                                                  final String sortBy) {
       // Routed for provider selection only: the fallback here can never fire, and that is
       // correct rather than an oversight. Both provider implementations just construct a
       // cursor -- no I/O, nothing to throw -- and the requests happen later, inside that
       // cursor, outside the router. A mid-scroll fallback is impossible in principle anyway:
       // an OpenSearch scroll id is meaningless to Elasticsearch, so a half-drained scroll
       // cannot be resumed on the other engine. Residual gap: a consumer already iterating a
       // scroll when OpenSearch dies still fails (issue #37413, AC-002 documented exclusion).
       return indexRouter.read("createScrollQuery", impl -> impl.createScrollQuery(
               luceneQuery, user, respectFrontendRoles, batchSize, sortBy));
    }

    /**
     * Creates an ESContentletScroll instance with default sort by "title asc".
     *
     * @param luceneQuery Lucene query string to search for contentlets
     * @param user User for permission checking
     * @param respectFrontendRoles Whether to respect frontend roles
     * @param batchSize Number of results to retrieve per batch (page size)
     * @return ESContentletScroll instance for iterating through results
     */
    @Override
    public IndexContentletScroll createScrollQuery(final String luceneQuery, final User user,
                                                  final boolean respectFrontendRoles, final int batchSize) {
        return createScrollQuery(luceneQuery, user, respectFrontendRoles, batchSize, "title asc");
    }

    @Override
	public void removeUserReferences(String userId) throws DotDataException, DotStateException, DotSecurityException {
	   User systemUser =  APILocator.getUserAPI().getSystemUser();
       User userToReplace = APILocator.getUserAPI().loadUserById(userId);
	   updateUserReferences(userToReplace,systemUser.getUserId(), systemUser );
	}

    /**
     * Replaces every reference to {@code userToReplace} in {@code contentlet.mod_user} and
     * {@code contentlet_version_info.locked_by} with {@code replacementUserId}, and keeps the
     * caches on every node and the search index consistent with that rewrite.
     * <p>
     * Each rewrite statement returns the rows it touched, so the set of cached objects to evict
     * and documents to reindex is exactly what the database rewrote: it never depends on what
     * the search index happens to return, nor on a separate enumeration that a concurrent write
     * could outdate (issue #37116). Eviction runs in a synchronous commit listener, so by the
     * time the caller's transaction returns no node serves the deleted user's id any more. The
     * reindex stays asynchronous and notifies {@code user} when it ends.
     *
     * @param userToReplace     the user whose references will be replaced
     * @param replacementUserId the id of the user that takes over those references
     * @param user              the user requesting the operation
     * @throws DotDataException     There is a data inconsistency
     * @throws DotSecurityException The user cannot perform the operation
     */
	public void updateUserReferences(final User userToReplace, final String replacementUserId, final User user) throws DotDataException, DotStateException, DotSecurityException {
        try {
            final List<String> inodesToRefresh =
                    rewriteModUser(userToReplace.getUserId(), replacementUserId);
            final List<Map<String, Object>> versionInfosLockedBy =
                    rewriteLockedBy(userToReplace.getUserId(), replacementUserId);

            HibernateUtil.addSyncCommitListener(() ->
                    evictReplacedUserReferences(inodesToRefresh, versionInfosLockedBy));
            HibernateUtil.addCommitListener(() ->
                    reindexReplacedUserContent(userToReplace, user, inodesToRefresh));
        } catch (DotDataException e) {
            Logger.error(this.getClass(),e.getMessage(),e);
            throw new DotDataException(e.getMessage(), e);
        }
    }

    /**
     * Replaces {@code userId} with {@code replacementUserId} as the modifying user of every
     * Contentlet version, and returns the inodes of the rewritten rows that are a current
     * (working or live) version. Only current versions are returned: those are the ones the
     * index holds and the ones listings serve from cache, and bounding the result to them keeps
     * the list proportional to the amount of current content rather than to the full version
     * history.
     *
     * @param userId            the user whose references are replaced
     * @param replacementUserId the user that takes them over
     * @return the inodes of the rewritten current versions, possibly empty, never {@code null}
     * @throws DotDataException the statement failed
     */
    private List<String> rewriteModUser(final String userId, final String replacementUserId)
            throws DotDataException {
        final DotConnect dc = new DotConnect();
        dc.setSQL(REWRITE_MOD_USER_RETURNING_CURRENT_INODES_SQL);
        dc.addParam(replacementUserId);
        dc.addParam(userId);
        return dc.loadObjectResults().stream()
                .map(row -> (String) row.get("inode"))
                .filter(UtilMethods::isSet)
                .collect(Collectors.toList());
    }

    /**
     * Replaces {@code userId} with {@code replacementUserId} as the lock holder of every locked
     * version-info row, and returns the rewritten rows as maps with the {@code identifier},
     * {@code lang} and {@code variant_id} columns, so the matching
     * {@link ContentletVersionInfo} cache entries can be evicted.
     *
     * @param userId            the user whose locks are handed over
     * @param replacementUserId the user that takes them over
     * @return the rewritten rows, possibly empty, never {@code null}
     * @throws DotDataException the statement failed
     */
    private List<Map<String, Object>> rewriteLockedBy(final String userId,
            final String replacementUserId) throws DotDataException {
        final DotConnect dc = new DotConnect();
        dc.setSQL(REWRITE_LOCKED_BY_RETURNING_VERSION_INFOS_SQL);
        dc.addParam(replacementUserId);
        dc.addParam(userId);
        return dc.loadObjectResults();
    }

    /**
     * Drops from the caches every object that still carries the replaced user's id: the
     * Contentlets in {@code inodes}, the {@link ContentletVersionInfo} entries in
     * {@code versionInfosLockedBy}, and the whole Site cache. Sites are Contentlets but are
     * served from their own cache keyed by id and name, so the inode evictions never reach
     * them; they are few and cheap to reload, so the cache is cleared rather than searched.
     * Runs synchronously at commit so the caller's transaction does not return while any
     * node can still serve the stale id; cache removals propagate to the other nodes through
     * the cache transport like any other eviction.
     *
     * @param inodes               the current Contentlet versions the replaced user modified
     * @param versionInfosLockedBy the version-info rows the replaced user had locked
     */
    private void evictReplacedUserReferences(final List<String> inodes,
            final List<Map<String, Object>> versionInfosLockedBy) {
        // Each cache gets its own try block so one failing eviction cannot skip the others
        try {
            for (final String inode : inodes) {
                contentletCache.remove(inode);
            }
        } catch (final Exception e) {
            Logger.error(this, String.format("Unable to evict %d cached Contentlets that referenced "
                    + "a replaced user. Flush the Contentlet cache to clear them.", inodes.size()), e);
        }
        try {
            final IdentifierCache identifierCache = CacheLocator.getIdentifierCache();
            for (final Map<String, Object> row : versionInfosLockedBy) {
                final Object variantId = row.get("variant_id");
                identifierCache.removeContentletVersionInfoToCache(
                        (String) row.get("identifier"),
                        ((Number) row.get("lang")).longValue(),
                        null != variantId ? variantId.toString() : DEFAULT_VARIANT.name());
            }
        } catch (final Exception e) {
            Logger.error(this, String.format("Unable to evict %d cached locks that named a replaced "
                    + "user. Flush the Identifier cache to clear them.", versionInfosLockedBy.size()), e);
        }
        try {
            CacheLocator.getHostCache().clearCache();
        } catch (final Exception e) {
            Logger.error(this, "Unable to clear the Site cache after replacing a user. "
                    + "Flush the caches to clear it.", e);
        }
    }

    /**
     * Reloads the given working/live Contentlets from the database, now carrying the
     * replacement user id, and re-indexes them in batches of 100. Runs after commit so the
     * reload sees the rewritten rows. The inodes come from the database enumeration done
     * before the rewrite rather than from an index query, so content the index had lost track
     * of is reindexed too. A Contentlet deleted between enumeration and this run is skipped.
     *
     * @param userToReplace The user whose references will be removed.
     * @param user          The user performing this operation.
     * @param inodes        The current Contentlet versions to reload and reindex.
     */
    private void reindexReplacedUserContent(final User userToReplace, final User user,
            final List<String> inodes) {
        final NotificationAPI notificationAPI = APILocator.getNotificationAPI();

        try {
            if (UtilMethods.isSet(inodes)) {
                final ContentletIndexAPIImpl indexAPI = new ContentletIndexAPIImpl();
                final IdentifierCache identifierCache = CacheLocator.getIdentifierCache();
                List<Contentlet> contentToIndex = new ArrayList<>();
                final int totalCount = inodes.size();
                final int batchSize = 100;
                int completed = 0;
                for (final String inode : inodes) {
                    // IMPORTANT: Remove contentlet from cache first
                    contentletCache.remove(inode);

                    final Contentlet content = find(inode);
                    if (null == content) {
                        continue;
                    }

                    identifierCache.removeContentletVersionInfoToCache(content.getIdentifier(),
                            content.getLanguageId(), content.getVariantId());
                    identifierCache.removeFromCacheByIdentifier(content.getIdentifier());

                    contentToIndex.add(content);
                    if (contentToIndex.size() >= batchSize) {
                        indexAPI.addContentToIndex(contentToIndex);
                        completed += contentToIndex.size();
                        contentToIndex = new ArrayList<>();
                        Logger.info(this, String.format(
                                "Reindexing related content after deletion of user '%s/%s'. Completed: %d out of %d",
                                userToReplace.getUserId(),
                                userToReplace.getFullName(),
                                completed,
                                totalCount
                        ));
                    }
                }
                // index remaining records if any
                if (!contentToIndex.isEmpty()) {
                    indexAPI.addContentToIndex(contentToIndex);
                }

                Logger.info(this, String.format("Reindexing of updated related content after " +
                    "deleting user '%s' has finished successfully.", userToReplace.getUserId()
                    + "/" + userToReplace.getFullName()));

                notificationAPI.generateNotification(
                    new I18NMessage("notification.contentapi.update.user.references"),
                    new I18NMessage(
                        "notification.contentapi.reindex.related.content.success", null,
                        userToReplace.getUserId()
                            + "/" + userToReplace.getFullName()),
                    null, // no actions
                    NotificationLevel.INFO,
                    NotificationType.GENERIC,
                    user.getUserId(),
                    user.getLocale()
                );


            }
        } catch (Exception e) {
            Logger.error(this.getClass(), String.format("Unable to reindex updated related content for " +
                "deleted " + "user '%s'. " + "Please run a full Reindex.", userToReplace.getUserId()
                + "/" + userToReplace.getFullName()), e);

            try {
                notificationAPI.generateNotification(
                    new I18NMessage("notification.contentapi.update.user.references"),
                    new I18NMessage(
                        "notification.contentapi.reindex.related.content.error", null,
                        userToReplace.getUserId()
                            + "/" + userToReplace.getFullName()),
                    null, // no actions
                    NotificationLevel.ERROR,
                    NotificationType.GENERIC,
                    user.getUserId(),
                    user.getLocale()
                );
            } catch (DotDataException e1) {
                Logger.error(this, "Unable to send error Notification", e);
            }
        }
    }

	@Override
    public Contentlet save(final Contentlet contentlet) throws DotDataException, DotStateException, DotSecurityException {
	    return save(contentlet,null);
	}

	@Override
    public Contentlet save(final Contentlet contentlet, final String existingInode)
            throws DotDataException, DotStateException, DotSecurityException {

        final String inode = getInode(existingInode, contentlet);
        setUpContentletAsJson(contentlet, inode);
        upsertContentlet(contentlet, inode);
        contentlet.setInode(inode);
        final Contentlet toReturn = findInDb(inode).orElseThrow(()->
                new DotStateException(String.format("Contentlet with inode '%s' not found in DB", inode)));

        if(UtilMethods.isNotSet(contentlet.getIdentifier())) {
            toReturn.setFolder(contentlet.getFolder());
            toReturn.setHost(contentlet.getHost());
        }

        REMOVABLE_KEY_SET.forEach(key -> toReturn.getMap().remove(key));
        contentlet.getMap().remove(Contentlet.CONTENTLET_AS_JSON);
        contentletCache.remove(inode);
        final Identifier identifier = APILocator.getIdentifierAPI().find(contentlet);
        CacheLocator.getCSSCache().remove(identifier.getHostId(), identifier.getPath(), true);
        CacheLocator.getCSSCache().remove(identifier.getHostId(), identifier.getPath(), false);
        return toReturn;
    }

    private void setUpContentletAsJson(final Contentlet contentlet, final String inode) {
        final ContentletJsonAPI contentletJsonAPI = APILocator.getContentletJsonAPI();
        if (contentletJsonAPI.isPersistContentAsJson()) {
            final Map<String, Object> map = new HashMap<>(contentlet.getMap());
                try {

                    if (UtilMethods.isNotSet((String) map.get("inode")) && UtilMethods
                            .isSet(inode)) {
                        map.put("inode", inode);
                    }

                    final String asJson = contentletJsonAPI.toJson(new Contentlet(map));
                    Logger.debug(ESContentletAPIImpl.class, asJson);
                    //attach the json so it can be grabbed by the upsert downstream
                    contentlet.setProperty(Contentlet.CONTENTLET_AS_JSON, asJson);

                } catch (DotDataException | JsonProcessingException e) {
                    final String error = String
                            .format("Error converting from json to contentlet with id: %s and inode: %s ",
                                    contentlet.getIdentifier(), contentlet.getInode());
                    Logger.error(ESContentletAPIImpl.class, error, e);
                    throw new DotRuntimeException(error, e);
                }
        }

    }

    private void upsertContentlet(final Contentlet contentlet, final String inode) throws DotDataException {
        final UpsertCommand upsertContentletCommand = UpsertCommandFactory.getUpsertCommand();
        final SimpleMapAppContext replacements = new SimpleMapAppContext();

        replacements.setAttribute(QueryReplacements.TABLE, "contentlet");
        replacements.setAttribute(QueryReplacements.CONDITIONAL_COLUMN, "inode");
        replacements.setAttribute(QueryReplacements.CONDITIONAL_VALUE, inode);
        replacements.setAttribute(QueryReplacements.EXTRA_COLUMNS,
                DbConnectionFactory.isMySql() ? UPSERT_EXTRA_COLUMNS_MYSQL
                        : DbConnectionFactory.isOracle() ? UPSERT_EXTRA_COLUMNS_ORACLE
                                : UPSERT_EXTRA_COLUMNS);

        if (DbConnectionFactory.isPostgres()) {
            replacements
                    .setColumnFormatFunctions(ImmutableMap
                            .of(ContentletJsonAPI.CONTENTLET_AS_JSON, col -> col + " ::jsonb"));
        }

        List<Object> parameters = new ArrayList<>();
        parameters.add(inode);
        parameters.addAll(getParamsToSaveUpdateContent(contentlet));
        upsertContentletCommand.execute(new DotConnect(), replacements, parameters.toArray());
    }

    private String getInode(final String existingInode, final Contentlet contentlet)
            throws DotDataException {

        final String inode;
        if(UtilMethods.isSet(existingInode)){
            inode = existingInode;
        } else if (UtilMethods.isSet(contentlet.getInode())){
            inode = contentlet.getInode();
        } else {
            inode = UUIDGenerator.generateUuid();
        }

        if (findInDb(inode).isEmpty()) {
            final UpsertCommand upsertInodeCommand = UpsertCommandFactory.getUpsertCommand();
            final SimpleMapAppContext replacements = new SimpleMapAppContext();

            replacements.setAttribute(QueryReplacements.TABLE, "inode");
            replacements.setAttribute(QueryReplacements.CONDITIONAL_COLUMN, "inode");
            replacements.setAttribute(QueryReplacements.CONDITIONAL_VALUE, inode);
            replacements.setAttribute(QueryReplacements.EXTRA_COLUMNS, UPSERT_INODE_EXTRA_COLUMNS);
            replacements.setAttribute(QueryReplacements.DO_NOTHING_ON_CONFLICT, true);

            upsertInodeCommand
                    .execute(new DotConnect(), replacements, inode, contentlet.getOwner(),
                            new Timestamp(new Date().getTime()),
                            "contentlet");
        }

        return inode;
    }

	private List<Object> getParamsToSaveUpdateContent(final Contentlet contentlet)
            throws DotDataException {

        final String jsonContentlet = contentlet.getStringProperty(Contentlet.CONTENTLET_AS_JSON);

        final List<Object> upsertValues = new ArrayList<>();

        upsertValues.add(contentlet.getStringProperty("showOnMenu") != null && contentlet
                .getStringProperty("showOnMenu").contains("true") ? Boolean.TRUE
                : Boolean.FALSE);

        // if the title was not intentionally set to null.
        final boolean allowTitle =
                null == contentlet.getNullProperties() || !contentlet.getNullProperties()
                        .contains(Contentlet.TITTLE_KEY);

        String name = (String) contentlet.getMap().get(Contentlet.TITTLE_KEY);

        //insert title
        upsertValues.add(name);
        upsertValues.add(new Timestamp(contentlet.getModDate().getTime()));
        upsertValues.add(contentlet.getModUser());
        upsertValues.add(Long.valueOf(contentlet.getSortOrder()).intValue());

        //insert friendly name
        upsertValues.add(name);


        upsertValues.add(contentlet.getContentTypeId());

        addWysiwygParam(contentlet, upsertValues);

        upsertValues.add(UtilMethods.isSet(contentlet.getIdentifier())?contentlet.getIdentifier():null);
        upsertValues.add(contentlet.getLanguageId());
        upsertValues.add(jsonContentlet);
        upsertValues.add(contentlet.getVariantId());

        if (APILocator.getContentletJsonAPI().isPersistContentletInColumns()) {
            final Map<String, Object> fieldsMap = getFieldsMap(contentlet);
            try {
                addDynamicFields(upsertValues, fieldsMap, "date");
                addDynamicFields(upsertValues, fieldsMap, "text");
                addDynamicFields(upsertValues, fieldsMap, "text_area");
                addDynamicFields(upsertValues, fieldsMap, "integer");
                addDynamicFields(upsertValues, fieldsMap, "float");
                addDynamicFields(upsertValues, fieldsMap, "bool");
            } catch (JsonProcessingException e) {
                throw new DotDataException(e);
            }
        } else {
            // Dynamic columns are emptied out so they don't get to save anything.
            // We're pretty much relying on the stuff we store as json
            nullOutDynamicFields(upsertValues, "date");
            nullOutDynamicFields(upsertValues, "text");
            nullOutDynamicFields(upsertValues, "text_area");
            nullOutDynamicFields(upsertValues, "integer");
            nullOutDynamicFields(upsertValues, "float");
            nullOutDynamicFields(upsertValues, "bool");
        }
        return upsertValues;
    }

    private void addWysiwygParam(final Contentlet contentlet, final List<Object> upsertValues) {
        final List<String> wysiwygFields = contentlet.getDisabledWysiwyg();
        if( wysiwygFields != null && wysiwygFields.size() > 0 ) {
            final StringBuilder wysiwyg = new StringBuilder();
            int j = 0;
            for(final String wysiwygField : wysiwygFields ) {
                wysiwyg.append(wysiwygField);
                j++;
                if( j < wysiwygFields.size() ) wysiwyg.append(",");
            }
            upsertValues.add(wysiwyg.toString());
        } else{
            upsertValues.add(null);
        }
    }

    /**
     * Add dates, text, text_area and integer fields from the contentlet's fields map to the {@link DotConnect} object
     * @param upsertValues
     * @param fieldsMap
     * @param prefix
     */
    private void addDynamicFields(final List<Object> upsertValues, final Map<String, Object> fieldsMap, final String prefix)
            throws JsonProcessingException {
        Object defaultValue = null;

        if (prefix.equals("integer") || prefix.equals("float")){
            defaultValue = 0;
        } else if (prefix.equals("bool")){
            defaultValue = Boolean.FALSE;
        }

        for (int i = 1; i <= MAX_FIELDS_ALLOWED; i++) {
            if (fieldsMap.containsKey(prefix + i)) {
                if (prefix.equals("date") && UtilMethods.isSet(fieldsMap.get(prefix + i))){
                    upsertValues.add(new Timestamp(((Date) fieldsMap.get(prefix + i)).getTime()));
                } else{
                    if (prefix.startsWith("text") && fieldsMap.get(prefix + i) instanceof Map){
                        upsertValues.add(mapper.writeValueAsString(fieldsMap.get(prefix + i)));
                    }else{
                        upsertValues.add(fieldsMap.get(prefix + i));
                    }
                }

            } else {
                upsertValues.add(defaultValue);
            }
        }
    }

    /**
     * Sets default values where
     * 0 is set where there is supposed to be any numeric val,
     * false is set where there was supposed to be a bool val and null everywhere else.
     * @param upsertValues
     * @param prefix
     */
    private void nullOutDynamicFields(final List<Object> upsertValues,  final String prefix){
        Object defaultValue = null;
        if ("integer".equals(prefix) || "float".equals(prefix)){
            defaultValue = 0;
        } else if ("bool".equals(prefix)){
            defaultValue = Boolean.FALSE;
        }

        for (int i = 1; i <= MAX_FIELDS_ALLOWED; i++) {
            upsertValues.add(defaultValue);
        }

    }

    private Map<String, Object> getFieldsMap(final Contentlet contentlet) throws DotDataException {
        final Map<String, Object> fieldsMap = new HashMap<>();
        final List<Field> fields = FieldsCache.getFieldsByStructureInode(contentlet.getContentTypeId());
        for (Field field : fields) {
            if (field.getFieldType().equals(Field.FieldType.HOST_OR_FOLDER.toString())) {
                continue;
            }
            if (field.getFieldType().equals(Field.FieldType.BINARY.toString())) {
                continue;
            }

            if(!APILocator.getFieldAPI().valueSettable(field)){
                continue;
            }
            Object value;
            value = contentlet.get(field.getVelocityVarName());

            try {
                if(value != null && value instanceof Timestamp){
                    value = new Date(((Timestamp)value).getTime());
                }

                fieldsMap.put(field.getFieldContentlet(), value);
            } catch (final IllegalArgumentException e) {
                throw new DotDataException("Unable to set field value",e);
            }
        }

        return Collections.unmodifiableMap(fieldsMap);
    }

    /**
	 *
	 * @param contentlets
	 * @throws DotDataException
	 * @throws DotStateException
	 * @throws DotSecurityException
	 */
	public void save(List<Contentlet> contentlets) throws DotDataException, DotStateException, DotSecurityException {
		for(Contentlet con : contentlets) {
            save(con);
        }
	}

	@Override
	public List<Contentlet> search(String query, int limit, int offset, String sortBy) throws DotDataException, DotStateException, DotSecurityException {
	    SearchHits hits = indexSearch(query, limit, offset, sortBy);
	    List<String> inodes=new ArrayList<>();
	    for(SearchHit h : hits){
            inodes.add(Try.of(()->h.getSourceAsMap().get("inode").toString()).getOrNull());
        }
	    return findContentlets(inodes);
	}

	@Override
	public void UpdateContentWithSystemHost(final String hostIdentifier) throws DotDataException {
		final Host systemHost = APILocator.getHostAPI().findSystemHost();
		for (int i = 0; i < 10000; i++) {
			final int offset = i * 1000;
			final List<Contentlet> contentlets = findContentletsByHost(hostIdentifier, 1000, offset);
			for (final Contentlet contentlet : contentlets)
				contentlet.setHost(systemHost.getIdentifier());
		}
	}

	@Override
	public void removeFolderReferences(final Folder folder) throws DotDataException, DotStateException, DotSecurityException {
	    Identifier folderId = null;
        try{
            folderId = APILocator.getIdentifierAPI().find(folder.getIdentifier());
        }catch(Exception e){
            Logger.debug(this, e, () -> "Unable to get parent folder for folder = " + folder.getInode());
        }
        final DotConnect dc = new DotConnect();
        dc.setSQL("select identifier,inode from identifier,contentlet where identifier.id = contentlet.identifier and parent_path = ? and host_inode=?");
        dc.addParam(folderId.getPath());
        dc.addParam(folder.getHostId());
        final List<HashMap<String, String>> contentInodes = dc.loadResults();
        dc.setSQL("update identifier set parent_path = ? where asset_type='contentlet' and parent_path = ? and host_inode=?");
        dc.addParam("/");
        dc.addParam(folderId.getPath());
        dc.addParam(folder.getHostId());
        dc.loadResult();
        for(final HashMap<String, String> ident:contentInodes){
             final String inode = ident.get("inode");
             contentletCache.remove(inode);
             final Contentlet content = find(inode);
             new ContentletIndexAPIImpl().addContentToIndex(content);
        }
	}

    /**
     * This method filters out some content types depending on the license level
     * <p>
     * A copy of this method lives in
     * {@code TranslatedQuery.getQueryWithValidContentTypes(String)}; keep the two in sync.
     *
     * @param query String with the lucene query where the filter will be applied
     * @return String Query excluding non allowed content types
     */
    private static String getQueryWithValidContentTypes(final String query){
        if (!LicenseManager.getInstance().isEnterprise()) {
            // The exclusions go before the caller's query: appended after it, a query ending in
            // an unbalanced escape would consume the space that separates the two.
            final StringBuilder queryBuilder = new StringBuilder();
            queryBuilder.append("-baseType:" + BaseContentType.PERSONA.getType() + " ");
            queryBuilder.append("-basetype:" + BaseContentType.FORM.getType() + " ");
            return queryBuilder.append(query).toString();
        }

        return query;
    }

	/**
	 * Takes a dotCMS-generated query and translates it into valid terms and
	 * keywords for accessing the Elastic index.
	 *
	 * @param query
	 *            - The Lucene query.
	 * @param sortBy
	 *            - The parameter used to order the results.
	 * @return The translated query used to search content in our Elastic index.
	 */
	    public static TranslatedQuery translateQuery(String query, String sortBy) {

            query = getQueryWithValidContentTypes(query);

	        TranslatedQuery result = CacheLocator.getContentletCache()
                    .getTranslatedQuery(query + " --- " + sortBy);

	        if(result != null) {
                result.setQuery(lowercaseStringExceptMatchingTokens(result.getQuery(),
                        LUCENE_RESERVED_KEYWORDS_REGEX));
                return result;
            }

	        result = new TranslatedQuery();

	        String originalQuery = query;
	        Structure st;
	        String stInodestr = "structureInode";
	        String stInodeStrLowered = "structureinode";
	        String stNameStrLowered = "structurename";
	        String contentTypeInodeStr = "contentTypeInode";

	        if (query.contains(stNameStrLowered))
	            query = query.replace(stNameStrLowered,"structureName");

	        if (query.contains(stInodeStrLowered))
	            query = query.replace(stInodeStrLowered,stInodestr);

            if (query.toLowerCase().contains(contentTypeInodeStr.toLowerCase()))
                query = query.replace(contentTypeInodeStr,stInodestr);

	        if (query.contains(stInodestr)) {
	            // get structure information
	            int index = query.indexOf(stInodestr) + stInodestr.length() + 1;
	            String inode = null;
	            try {
	                final int end = query.indexOf(" ", index);
	                inode = end < 0 ? query.substring(index) : query.substring(index, end);
	            } catch (StringIndexOutOfBoundsException e) {
	                Logger.debug(ESContentFactoryImpl.class, e.toString());
	                inode = query.substring(index);
	            }
	            st = CacheLocator.getContentTypeCache().getStructureByInode(inode);
	            if (!InodeUtils.isSet(st.getInode()) || !UtilMethods.isSet(st.getVelocityVarName())) {
	                Logger.error(ESContentFactoryImpl.class,
	                        "Unable to find Structure or Structure Velocity Variable Name from passed in structureInode Query : "
	                                + query);

	                result.setQuery(query);
	                result.setSortBy(sortBy);

	                return result;
	            }

	            // replace structureInode
	            query = query.replace("structureInode:"+inode, "structureName:" + st.getVelocityVarName());

	            // handle the field translation
	            List<Field> fields = FieldsCache.getFieldsByStructureVariableName(st.getVelocityVarName());
	            Map<String, Field> fieldsMap;
	            try {
	                fieldsMap = new HashMap<>();
	                for (final Field field : fields) {
	                    fieldsMap.put(field.getFieldContentlet(), field);
	                }
	            } catch (Exception e) {
	                Logger.error(ESContentFactoryImpl.class, e.getMessage(), e);
	                result.setQuery(query);
	                result.setSortBy(sortBy);
	                return result;
	            }
	            String[] matcher = { "date", "text", "text_area", "integer", "float", "bool" };
	            for (String match : matcher) {
	                if (query.contains(match)) {
	                    List<RegExMatch> mathes = RegEX.find(query, match + "([1-9][1-5]?):");
	                    for (RegExMatch regExMatch : mathes) {
	                        String oldField = regExMatch.getMatch().substring(0, regExMatch.getMatch().indexOf(":"));
	                        query = query.replace(oldField, st.getVelocityVarName() + "."
	                                + fieldsMap.get(oldField).getVelocityVarName());
	                    }
	                }
	            }

	            // handle categories
	            String catRegExpr = "((c(([a-f0-9]{8,8})\\-([a-f0-9]{4,4})\\-([a-f0-9]{4,4})\\-([a-f0-9]{4,4})\\-([a-f0-9]{12,12}))c:on)|(c[0-9]*c:on))";//DOTCMS-4564
	            if (RegEX.contains(query, catRegExpr)) {
	                List<RegExMatch> mathes = RegEX.find(query, catRegExpr);
	                for (RegExMatch regExMatch : mathes) {
	                    try {
	                        String catInode = regExMatch.getGroups().get(0).getMatch().substring(1, regExMatch.getGroups().get(0).getMatch().indexOf("c:on"));
	                        query = query.replace(regExMatch.getMatch(), "categories:"
	                                + APILocator.getCategoryAPI().find(catInode,
	                                        APILocator.getUserAPI().getSystemUser(), true).getCategoryVelocityVarName());
	                    } catch (Exception e) {
	                        Logger.error(ESContentFactoryImpl.class, e.getMessage() + " : Error loading category", e);
	                        result.setQuery(query);
	                        result.setSortBy(sortBy);
	                        return result;
	                    }
	                }
	            }

	            result.setSortBy(translateQuerySortBy(sortBy, originalQuery));
	        }



            //Pad Numbers
            final List<RegExMatch> numberMatches = RegEX.find(query, "(\\w+)\\.(\\w+):([0-9]+\\.?[0-9]+ |\\.?[0-9]+ |[0-9]+\\.?[0-9]+$|\\.?[0-9]+$)");
            if(numberMatches != null && numberMatches.size() > 0){
                for (final RegExMatch numberMatch : numberMatches) {
                    final List<Field> fields = FieldsCache.getFieldsByStructureVariableName(numberMatch.getGroups().get(0).getMatch());
                    for (final Field field : fields) {
                        if(field.getVelocityVarName().equalsIgnoreCase(numberMatch.getGroups().get(1).getMatch())){
                            if (field.getFieldContentlet().startsWith("float")) {
                                query = query.replace(numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + numberMatch.getGroups().get(2).getMatch().trim(),
                                        numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + NumberUtil.pad(Float.parseFloat(numberMatch.getGroups().get(2).getMatch().trim())) + " ");
                            }else if(field.getFieldContentlet().startsWith("integer")) {
                                query = query.replace(numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + numberMatch.getGroups().get(2).getMatch().trim(),
                                        numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + NumberUtil.pad(Long.parseLong(numberMatch.getGroups().get(2).getMatch().trim())) + " ");
                            }else if(field.getFieldContentlet().startsWith("bool")) {
                                final String oldSubQuery = numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + numberMatch.getGroups().get(2).getMatch();
                                final String oldFieldBooleanValue = oldSubQuery.substring(oldSubQuery.indexOf(":")+1,oldSubQuery.indexOf(":") + 2);
                                String newFieldBooleanValue="";
                                if(oldFieldBooleanValue.equals("1") || oldFieldBooleanValue.equals("true"))
                                    newFieldBooleanValue = "true";
                                else if(oldFieldBooleanValue.equals("0") || oldFieldBooleanValue.equals("false"))
                                    newFieldBooleanValue = "false";
                                query = query.replace(numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + numberMatch.getGroups().get(2).getMatch(),
                                        numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":" + newFieldBooleanValue + " ");
                            }
                        }
                    }
                }
            }

            if (UtilMethods.isSet(sortBy)) {
                result.setSortBy(translateQuerySortBy(sortBy, query));
            }

	        // DOTCMS-6247
	        query = lowercaseStringExceptMatchingTokens(query, LUCENE_RESERVED_KEYWORDS_REGEX);

            //Pad NumericalRange Numbers
            final List<RegExMatch> numberRangeMatches = RegEX.find(query, "(\\w+)\\.(\\w+):\\[(([0-9]+\\.?[0-9]+ |\\.?[0-9]+ |[0-9]+\\.?[0-9]+|\\.?[0-9]+) to ([0-9]+\\.?[0-9]+ |\\.?[0-9]+ |[0-9]+\\.?[0-9]+|\\.?[0-9]+))\\]");
            if(numberRangeMatches != null && numberRangeMatches.size() > 0){
                for (final RegExMatch numberMatch : numberRangeMatches) {
                    final List<Field> fields = FieldsCache.getFieldsByStructureVariableName(numberMatch.getGroups().get(0).getMatch());
                    for (final Field field : fields) {
                        if(field.getVelocityVarName().equalsIgnoreCase(numberMatch.getGroups().get(1).getMatch())){
                            if (field.getFieldContentlet().startsWith("float")) {
                                query = query.replace(numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":[" + numberMatch.getGroups().get(3).getMatch().trim() + " to " + numberMatch.getGroups().get(4).getMatch().trim() +"]",
                                        numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":[" + NumberUtil.pad(Float.parseFloat(numberMatch.getGroups().get(3).getMatch().trim())) + " TO " + NumberUtil.pad(Float.parseFloat(numberMatch.getGroups().get(4).getMatch().trim())) + "]");
                            }else if(field.getFieldContentlet().startsWith("integer")) {
                                query = query.replace(numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":[" + numberMatch.getGroups().get(3).getMatch().trim() + " to " + numberMatch.getGroups().get(4).getMatch().trim() +"]",
                                        numberMatch.getGroups().get(0).getMatch() + "." + numberMatch.getGroups().get(1).getMatch() + ":[" + NumberUtil.pad(Long.parseLong(numberMatch.getGroups().get(3).getMatch().trim())) + " TO " + NumberUtil.pad(Long.parseLong(numberMatch.getGroups().get(4).getMatch().trim())) + "]");
                            }
                        }
                    }
                }
            }


	        result.setQuery(query.trim());

	        CacheLocator.getContentletCache().addTranslatedQuery(
                    originalQuery + " --- " + sortBy, result);

	        return result;
	    }

    /**
	     *
	     * @param sortBy
	     * @param originalQuery
	     * @return
	     */
	    private static String translateQuerySortBy(String sortBy, String originalQuery) {

	        if(sortBy == null)
	            return null;

	        List<RegExMatch> matches = RegEX.find(originalQuery,  "structureName:([^\\s)]+)");
	        List<Field> fields = null;
	        Structure structure = null;
	        if(!matches.isEmpty()) {
	            String structureName = matches.get(0).getGroups().get(0).getMatch();
	            fields = FieldsCache.getFieldsByStructureVariableName(structureName);
	            structure = CacheLocator.getContentTypeCache().getStructureByVelocityVarName(structureName);
	        } else {
	            matches = RegEX.find(originalQuery, "structureInode:([^\\s)]+)");
	            if(!matches.isEmpty()) {
	                String structureInode = matches.get(0).getGroups().get(0).getMatch();
	                fields = FieldsCache.getFieldsByStructureInode(structureInode);
	                structure = CacheLocator.getContentTypeCache().getStructureByInode(structureInode);
	            }
	        }

	        if(fields == null)
	            return sortBy;

	        Map<String, Field> fieldsMap;
	        try {
	            fieldsMap = new HashMap<>();
	            for (final Field field : fields) {
	                fieldsMap.put(field.getFieldContentlet(), field);
	            }
	        } catch (Exception e) {
	            Logger.error(ESContentFactoryImpl.class, e.getMessage(), e);
	            return sortBy;
	        }

	        String[] matcher = { "date", "text", "text_area", "integer", "float", "bool" };
	        List<RegExMatch> mathes;
	        String oldField, oldFieldTrim, newField;
	        for (String match : matcher) {
	            if (sortBy.contains(match)) {
	                mathes = RegEX.find(sortBy, match + "([1-9][1-5]?)");
	                for (RegExMatch regExMatch : mathes) {
	                    oldField = regExMatch.getMatch();
	                    oldFieldTrim = oldField.replaceAll("[,\\s]", "");
	                    if(fieldsMap.get(oldFieldTrim) != null) {
	                        newField = oldField.replace(oldFieldTrim, structure.getVelocityVarName() + "." + fieldsMap.get(oldFieldTrim).getVelocityVarName());
	                        sortBy = sortBy.replace(oldField, newField);
	                    }
	                }
	            }
	        }

	        return sortBy;
	    }

    /**
         *
         */
		public List<Map<String, String>> getMostViewedContent(String structureInode, Date startDate, Date endDate, User user) throws DotDataException {

			List<Map<String, String>> result = new ArrayList<>();

			String sql = " select content_ident, sum(num_views) " +
					" from " +
					" ( select clickstream_request.associated_identifier as content_ident, count(clickstream_request.associated_identifier) as num_views " +
					" from contentlet, clickstream_request, contentlet_version_info " +
					" where contentlet.structure_inode = ? " +
					" and contentlet.inode=contentlet_version_info.live_inode " +
					" and contentlet_version_info.deleted = " + DbConnectionFactory.getDBFalse() +
					" and clickstream_request.associated_identifier = contentlet.identifier " +
					" and clickstream_request.timestampper between ? and ? " + // startDate and endDate
					" group by clickstream_request.associated_identifier " +
					" UNION ALL " +
					" select analytic_summary_content.inode as content_ident, sum(analytic_summary_content.hits) as num_views " +
					" from analytic_summary_content, analytic_summary , analytic_summary_period, contentlet,  contentlet_version_info " +
					" where analytic_summary_content.summary_id = analytic_summary.id " +
					" and analytic_summary.summary_period_id = analytic_summary_period.id " +
					" and analytic_summary_period.full_date between ? and ? " + // startDate and endDate
					" and contentlet.structure_inode = ? " +
					" and contentlet.inode= contentlet_version_info.live_inode " +
					" and contentlet_version_info.deleted = " + DbConnectionFactory.getDBFalse() +
					" and analytic_summary_content.inode = contentlet.identifier " +
					" group by content_ident  ) consolidated_tab " +
					" group by content_ident order by sum desc; ";

			DotConnect dc = new DotConnect();
	        dc.setSQL(sql);
	        dc.addParam(structureInode);
	        dc.addParam(startDate);
	        dc.addParam(endDate);
	        dc.addParam(startDate);
	        dc.addParam(endDate);
	        dc.addParam(structureInode);

	        List<Map<String, String>> contentIdentifiers = dc.loadResults();

	        PermissionAPI perAPI = APILocator.getPermissionAPI();
	        IdentifierAPI identAPI = APILocator.getIdentifierAPI();

	        for(Map<String, String> ident:contentIdentifiers){
	        	Identifier identifier = identAPI.find(ident.get("content_ident"));
	        	if(perAPI.doesUserHavePermission(identifier, PermissionAPI.PERMISSION_READ, user)){
	        		Map<String, String> h = new HashMap<>();
	        		h.put("identifier", ident.get("content_ident"));
	        		h.put("numberOfViews", ident.get("numberOfViews"));
	        		result.add(h);
	        	}
	        }

			return result;
		}

	/**
	 * Finds every content in the system associated to the specified Content
	 * Type Inode and field and removes it completely.
	 *
	 * @param structureInode
	 *            - The Inode of the Content Type whose field will be deleted.
	 * @param field
	 *            - The {@link Field} that will be removed.
     * @param maxDate
     *            - Date used to filter contents whose mod_date is less than or equals to
	 * @throws DotDataException
	 *             An error occurred when updating the contents.
	 */
    public void clearField(String structureInode, Date maxDate, Field field) throws DotDataException {
        // we are not a db field;
        if(field.getFieldContentlet() == null  || ! (field.getFieldContentlet().matches("^.*\\d+$"))){
          return;
        }
        final Connection conn = DbConnectionFactory.getConnection();

        final Queries queries = getQueries(field, maxDate);
        final Queries jsonFieldQueries = getJsonFieldQueries(field, maxDate);

        final ImmutableSet.Builder<String> builder = ImmutableSet.builder();

        builder.addAll(applyQueries(queries, structureInode, field, conn));
        builder.addAll(applyQueries(jsonFieldQueries, structureInode, field, conn));

        builder.build().forEach(contentletCache::remove);
    }

    /**
     * Given a connection and a Queries object this method executes the select collect the target inodes and then applies the update over them
     * @param queries queries
     * @param structureInode content-type
     * @param field field
     * @param conn dotConnect
     * @return a set with the affected inodes
     * @throws DotDataException
     */
    private Set<String> applyQueries(final Queries queries, final String structureInode, final Field field, final Connection conn) throws DotDataException {
        //NullQueries is the object sent when we're running on a db that does not support json Fields
        if(queries instanceof NullQueries){
            return ImmutableSet.of();
        }
        final ImmutableSet.Builder<String> builder = ImmutableSet.builder();
        try(PreparedStatement selectStatement = conn.prepareStatement(queries.getSelect())) {
            selectStatement.setObject(1, structureInode);
            final int BATCH_SIZE = 200;

            try(ResultSet rs = selectStatement.executeQuery())
            {
            	final PreparedStatement updateStatement = conn.prepareStatement(queries.getUpdate());
                for (int i = 1; rs.next(); i++) {
                    String contentInode = rs.getString("inode");
                    builder.add(contentInode);
                    updateStatement.setString(1, contentInode);
                    updateStatement.addBatch();

                    if (i % BATCH_SIZE == 0) {
                        updateStatement.executeBatch();
                    }
                }

                updateStatement.executeBatch(); // insert remaining records
            } catch (SQLException e) {
                Logger.error(this, String.format("Error clearing field '%s' for Content Type with ID: %s",
                        field.getVelocityVarName(), structureInode), e);
                throw new DotDataException(String.format("Error clearing field '%s' for Content Type with ID: %s",
                        field.getVelocityVarName(), structureInode), e);
            }

        } catch (SQLException e) {
            throw new DotDataException(String.format("Error clearing field '%s' for Content Type with ID: %s",
                    field.getVelocityVarName(), structureInode), e);

        }
        return builder.build();
    }

    public void clearField(String structureInode, Field field) throws DotDataException {
        clearField(structureInode, null, field);
    }

    /**
     * @deprecated Use {@link ESContentFactoryImpl#getQueries(Field, Date)} instead
     * @param field
     * @return
     */
    @Deprecated
    public Queries getQueries(Field field) {
        return getQueries(field, null);
    }

    /**
     * These Queries restore the field columns to their default state prior to saving content values for each type of field
     * A Float field will be set back to its default value 0.0, a text field will be set back to an empty string a bool filed will be set to the default value false and a date is set to the current time
     * @param field
     * @return
     */
    public Queries getQueries(final Field field, final Date maxDate) {

        if(! Try.of(()->new DotDatabaseMetaData().hasColumn("contentlet",field.getFieldContentlet())).getOrElseThrow(DotRuntimeException::new)) {
            Logger.debug(ESContentletAPIImpl.class, ()-> String.format("Column named `%s` does not exist no need to perform clean up. ",field.getFieldContentlet()));
            return new NullQueries();
        }

        StringBuilder select = new StringBuilder("SELECT inode FROM contentlet ");
        StringBuilder update = new StringBuilder("UPDATE contentlet SET ");
        StringBuilder whereField = new StringBuilder();
        boolean isFloatField = field.getFieldContentlet().contains("float");

        if (isFloatField) {
            if (DbConnectionFactory.isMySql()) {
                whereField.append("`").append(field.getFieldContentlet()).append("` IS NOT NULL AND `")
                        .append(field.getFieldContentlet()).append("` != ");
            } else if ( DbConnectionFactory.isOracle() ) {
                whereField.append("'").append(field.getFieldContentlet()).append("' IS NOT NULL AND '")
                        .append(field.getFieldContentlet()).append("' != ");
            } else {
                whereField.append(field.getFieldContentlet()).append(" IS NOT NULL AND ").append(field.getFieldContentlet())
                        .append(" != ");
            }
        //https://github.com/dotCMS/core/issues/10245
        }else {
            whereField.append(field.getFieldContentlet()).append(" IS NOT NULL AND ");
            if ( field.getFieldContentlet().contains("text_area") ) {
                if ( DbConnectionFactory.isMsSql() ) {
                    whereField.append(" DATALENGTH (").append(field.getFieldContentlet()).append(")");
                } else if ( DbConnectionFactory.isOracle() ) {
                	whereField.append("LENGTH(").append(field.getFieldContentlet()).append(")");
                } else {
                    whereField.append(field.getFieldContentlet()).append(" != ");
                }
            } else {
                if (field.getFieldContentlet().contains("text") && DbConnectionFactory.isOracle()){
                    whereField.append(" TRIM(").append(field.getFieldContentlet()).append(") IS NOT NULL ");
                } else{
                    whereField.append(field.getFieldContentlet()).append(" != ");
                }
            }
        }

        if (DbConnectionFactory.isMySql()) {
            update.append("`").append(field.getFieldContentlet()).append("`").append(" = ");
        } else if ( ( DbConnectionFactory.isOracle()) && isFloatField ) {
            update.append("\"").append(field.getFieldContentlet()).append("\"").append(" = ");
        }else{
            update.append(field.getFieldContentlet()).append(" = ");
        }

        if (field.getFieldContentlet().contains("bool")) {
            update.append(DbConnectionFactory.getDBFalse());
            whereField.append(DbConnectionFactory.getDBFalse());
        } else if (field.getFieldContentlet().contains("date")) {
            update.append(DbConnectionFactory.getDBDateTimeFunction());
            whereField.append(DbConnectionFactory.getDBDateTimeFunction());
        } else if (field.getFieldContentlet().contains("float")) {
            if ( DbConnectionFactory.isOracle() ) {
                update.append("'0.0'");// Oracle implicitly converts the character value to a NUMBER value,  implicitly converts '200' to 200:
                whereField.append("'0.0'");
            } else {
                update.append(0.0);
                whereField.append(0.0);
            }
        } else if (field.getFieldContentlet().contains("integer")) {
            update.append(0);
            whereField.append(0);
        } else {
            if ((DbConnectionFactory.isMsSql() || DbConnectionFactory.isOracle()) && field.getFieldContentlet().contains("text_area")){
                update.append("''");
                whereField.append(" > 0");
            }else {
                update.append("''");
                if (!(field.getFieldContentlet().contains("text") && DbConnectionFactory.isOracle())){
                    whereField.append("''");
                }
            }
        }

        select.append(" WHERE structure_inode = ?").append(" AND (").append(whereField).append(")");

        if (maxDate != null) {
            final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            if (DbConnectionFactory.isOracle()) {
                select.append(" AND mod_date<=to_date('");
                select.append(format.format(maxDate));
                select.append("', 'YYYY-MM-DD HH24:MI:SS')");
            } else if (DbConnectionFactory.isMsSql()){
                select.append(" AND mod_date <= CAST('");
                select.append(format.format(maxDate));
                select.append("' AS DATETIME)");
            } else {
                select.append(" AND mod_date<='");
                select.append(format.format(maxDate));
                select.append("'");
            }
        }

        update.append(" WHERE inode = ?");

        return new Queries().setSelect(select.toString()).setUpdate(update.toString());

    }

    /**
     * Here the story is a bit different
     * These queries are here to take care of cleaning up all the fields referenced from within the contentlet_As_json field
     * There's no need to revert anything to a prior state. Just a removal will do.
     * @param field
     * @param maxDate
     * @return
     */
    public Queries getJsonFieldQueries(final Field field, final Date maxDate) {
        final ContentletJsonAPI contentletJsonAPI = APILocator.getContentletJsonAPI();
        if (contentletJsonAPI.isPersistContentAsJson()) {
            //If we have got this far it means we are a running postgres instance that obviously supports json.
            final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            if (DbConnectionFactory.isPostgres()) {
                final String select = String
                        .format("SELECT inode FROM contentlet WHERE structure_inode = ? AND mod_date<='%s' AND contentlet_as_json @> '{\"fields\" : {\"%s\":{}}}'",
                                format.format(maxDate),
                                field.getVelocityVarName());
                //This basically removes from the json structure the particular entry for the field
                final String update = String
                        .format("UPDATE contentlet SET contentlet_as_json = contentlet_as_json #- '{fields,%s}' WHERE inode = ?",
                                field.getVelocityVarName());
                return new Queries().setSelect(select).setUpdate(update);
            }

            if (DbConnectionFactory.isMsSql()) {
                final String select = String
                        .format("SELECT inode FROM contentlet WHERE structure_inode = ? AND mod_date<='%s' AND JSON_VALUE(contentlet_as_json,'$.fields.%s') IS NOT null ",
                                format.format(maxDate),
                                field.getVelocityVarName());

                final String update = String
                        .format("UPDATE contentlet SET contentlet_as_json = JSON_MODIFY(contentlet_as_json,'$.fields.%s',NULL) WHERE inode = ?",
                                field.getVelocityVarName());
                return new Queries().setSelect(select).setUpdate(update);
            }
        }
        //When called on non-json supported dbs return a nullified instance
        return new NullQueries();
    }


    public static class Queries {
        private String select;
        private String update;

        private Queries setSelect(String select) {
            this.select = select;
            return this;
        }

        private Queries setUpdate(String update) {
            this.update = update;
            return this;
        }

        public String getSelect() {
            return select;
        }

        public String getUpdate() {
            return update;
        }

        @Override
        public String toString() {
            return "Queries{" +
                    "select='" + select + '\'' +
                    ", update='" + update + '\'' +
                    '}';
        }
    }

    private static class NullQueries extends Queries {

        public String getSelect() {
            throw new UnsupportedOperationException();
        }

        public String getUpdate() {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * Basically this method updates the mod_date on a piece of content, given the respective inodes
     * @param inodes
     * @param user
     * @return
     * @throws DotDataException
     */
    @WrapInTransaction
    @Override
    public int updateModDate(final Set<String> inodes, final User user) throws DotDataException {
        if (inodes.isEmpty()) {
            return 0;
        }
        final String SQL_STATEMENT = "UPDATE contentlet SET mod_date = ?, mod_user = ? WHERE inode = ?";
        final Date now = DbConnectionFactory.now();
        final List<Params> updateParams = new ArrayList<>(inodes.size());
        for (final String inode : inodes) {
            updateParams.add(new Params(now, user.getUserId() ,inode));
        }
        final List<Integer> batchResult =
                Ints.asList(
                        new DotConnect().executeBatch(SQL_STATEMENT,
                                updateParams,
                                (preparedStatement, params) -> {
                                    final Date date = Date.class.cast(params.get(0));
                                    if (date instanceof java.sql.Date) {
                                        preparedStatement
                                                .setDate(1,
                                                        java.sql.Date.class.cast(date));
                                    } else if (date instanceof java.sql.Timestamp) {
                                        preparedStatement.setTimestamp(1,
                                                java.sql.Timestamp.class.cast(date));
                                    } else {
                                        Logger.error(getClass(),"Un-recognized SQL Date instance. "+date);
                                    }

                                    preparedStatement.setString(2,
                                            String.class.cast(params.get(1))
                                    );

                                    preparedStatement.setString(3,
                                            String.class.cast(params.get(2))
                                    );
                                })
                );

        final int count = batchResult.stream().reduce(0, Integer::sum);

        for(final String inode :inodes){
            contentletCache.remove(inode);
        }

        return count;
    }

}

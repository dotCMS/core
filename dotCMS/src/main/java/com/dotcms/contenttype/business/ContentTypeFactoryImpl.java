package com.dotcms.contenttype.business;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.contenttype.business.sql.ContentTypeSql;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.FieldVariable;
import com.dotcms.contenttype.model.field.HostFolderField;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.model.type.Expireable;
import com.dotcms.contenttype.model.type.FileAssetContentType;
import com.dotcms.contenttype.model.type.UrlMapable;
import com.dotcms.contenttype.transform.contenttype.DbContentTypeTransformer;
import com.dotcms.contenttype.transform.contenttype.ImplClassContentTypeTransformer;
import com.dotcms.enterprise.license.LicenseManager;
import com.dotcms.util.DotPreconditions;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DeterministicIdentifierAPI;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.DotValidationException;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.business.RelationshipAPI;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.util.SQLUtil;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.db.HibernateUtil.TransactionListenerStatus;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.workflows.business.WorkFlowFactory;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.IdentifierValidator;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityUtils;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.VelocityUtil;
import com.google.common.collect.ImmutableSet;
import io.vavr.Lazy;
import io.vavr.control.Try;
import org.apache.commons.lang.time.DateUtils;

import javax.validation.constraints.NotNull;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.dotcms.contenttype.business.ContentTypeAPIImpl.TYPES_AND_FIELDS_VALID_VARIABLE_REGEX;
import static com.dotcms.exception.ExceptionUtil.getErrorMessage;
import static com.liferay.util.StringPool.BLANK;
import static com.liferay.util.StringPool.COMMA;
import static com.liferay.util.StringPool.PERCENT;


/**
 * This is the default implementation of the {@link ContentTypeFactory} interface.
 * <p>This class provides the API with SQL-level access to retrieve different pieces of information
 * related to Content Types in dotCMS.</p>
 *
 * @author Will Ezell
 * @since Jun 29th, 2016
 */
public class ContentTypeFactoryImpl implements ContentTypeFactory {

    private static final String LOAD_CONTENTTYPE_DETAILS_FROM_CACHE = "LOAD_CONTENTTYPE_DETAILS_FROM_CACHE";
    private static final String INODE_COLUMN = "inode";

    /**
     * Maximum number of results to return when limit is -1 (no limit specified).
     * This prevents unbounded queries from consuming excessive resources.
     */
    private static final int MAX_QUERY_LIMIT = 10000;

    final ContentTypeSql contentTypeSql;
  final ContentTypeCache2 cache;

  public static final Set<String> reservedContentTypeVars = ImmutableSet.<String>builder()
                  .add("basetype")
                  .add("categories")
                  .add("conhost")
                  .add("conhostname")
                  .add("contenttype")
                  .add("deleted")
                  .add("expdate")
                  .add("host")
                  .add("identifier")
                  .add("inode")
                  .add("languageid")
                  .add("live")
                  .add("locked")
                  .add("metadata")
                  .add("moddate")
                  .add("moduser")
                  .add("originalstartdate")
                  .add("owner")
                  .add("ownercanpublish")
                  .add("ownercanread")
                  .add("ownercanwrite")
                  .add("parentpath")
                  .add("path")
                  .add("permissions")
                  .add("pubdate")
                  .add("recurrenceend")
                  .add("recurrencestart")
                  .add("shortid")
                  .add("shortinode")
                  .add("structurename")
                  .add("structuretype")
                  .add("tags")
                  .add("title")
                  .add("type")
                  .add("urlmap")
                  .add("versionts")
                  .add("wfassign")
                  .add("wfcreatedby")
                  .add("wfcurrentstepname")
                  .add("wfmoddate")
                  .add("wfscheme")
                  .add("wfstep")
                  .add("working")
                  .build();
  
  
  
  public ContentTypeFactoryImpl() {
    this.contentTypeSql = ContentTypeSql.getInstance();
    this.cache = CacheLocator.getContentTypeCache2();
  }

    /**
     * Finds a content type by id, inode or variable name, from the cache when it is there and
     * from the database otherwise, caching what the database returns.
     * <p>
     * A type this transaction has written is never read from or put into the shared cache while
     * the transaction is open, because another thread may have cached the version committed
     * before the write. Those reads come from the database inside the transaction instead, see
     * {@link WrittenInTransaction}.
     *
     * @param id the id, inode or variable name of the {@link ContentType}
     * @return the {@link ContentType}
     * @throws DotDataException when it does not exist or the database cannot be read
     */
    @Override
    public ContentType find(String id) throws DotDataException {

        final Optional<WrittenInTransaction> written = WrittenInTransaction.current()
                .filter(transaction -> transaction.wrote(id));
        ContentType type = written.isPresent()
                ? written.get().readBack(id)
                : cache.byVarOrInode(id);

        if (type == null) {

            /*
             1. If the if has UUID format lets try to find the ContentType by id.
             2. If not let's try to find it by var name.
             3. If the id is a really old inode, it will not have the UUID format but still need to catch that case.
             */
            if ( UUIDUtil.isUUID(id) ){
              type = dbById(id);
            } else {
                try {
                  type = dbByVar(id);
                } catch (NotFoundInDbException e){
                  type = dbById(id);
                }

            }

            type.fieldMap();
            Logger.debug(this.getClass(), "found type by db:" + type.name());
            if (written.isPresent()) {
                written.get().rememberReadBack(type);
            } else {
                cache.add(type);
            }
        }

        return type;
    }

    @Override
    public List<ContentType> find(final Collection<String> varNames, final String filter, final int offset, final int limit,
                                  final String orderBy) throws DotDataException {
      if (UtilMethods.isNotSet(varNames)) {
          return null;
      }
      final DotConnect dc = new DotConnect();
      String sql = UtilMethods.isSet(filter) ? ContentTypeSql.SELECT_BY_VAR_NAMES_FILTERED : ContentTypeSql.SELECT_BY_VAR_NAMES;
      sql = String.format(sql, String.join(COMMA, Collections.nCopies(varNames.size(), "?")));
      if (UtilMethods.isSet(orderBy) && !orderBy.contains(SQLUtil.DOT_NOT_SORT)) { // DOT_NOT_SORT is used to indicate no order by wanted
          final String sanitizedOrderBy = SQLUtil.sanitizeSortBy(orderBy);
          if (UtilMethods.isSet(sanitizedOrderBy)) {
              sql = sql + " ORDER BY " + sanitizedOrderBy;
          }
      }
      dc.setSQL(sql);
      varNames.forEach(varName -> dc.addParam(varName != null ? varName.toLowerCase() : null));
      if (UtilMethods.isSet(filter)) {
        dc.addParam("%" + filter + "%");
        dc.addParam("%" + filter + "%");
      }
      if (offset > 0) {
        dc.setStartRow(offset);
      }
      if (limit > 0) {
        dc.setMaxRows(limit);
      }
      final List<Map<String, Object>> results = dc.loadObjectResults();
      return new DbContentTypeTransformer(results).asList();
    }

    @Override
  public List<ContentType> findAll() throws DotDataException {
      return dbAll("structuretype,upper(name)");
  }

  /**
   * Deletes the content type's row and evicts it from the cache.
   *
   * @param type the {@link ContentType} to delete
   * @throws DotDataException when the database write fails
   */
  @Override
  public void delete(ContentType type) throws DotDataException {
      dbDelete(type);
      evictWritten(type);
  }

  @Override
  public List<ContentType> findAll(String orderBy) throws DotDataException {
      return dbAll(orderBy);
  }

  @Override
  public List<ContentType> findUrlMapped() throws DotDataException {
      try {
          return dbSearch(" url_map_pattern is not null ", BaseContentType.ANY.getType(), "mod_date", -1, 0, null, true);
      } catch (DotSecurityException e) {
          throw new DotDataException("Security validation failed: " + e.getMessage(), e);
      }
  }

  @Override
  @CloseDBIfOpened
  public List<String> findUrlMappedPattern(final String pageIdentifier) throws DotDataException {

    DotPreconditions.checkArgument(UtilMethods.isSet(pageIdentifier), "pageIdentifier is required");

    return new DotConnect()
        .setSQL("select url_map_pattern from structure where url_map_pattern is not null and page_detail=? order by url_map_pattern desc")
        .addParam(pageIdentifier)
        .loadObjectResults()
        .stream()
        .map(map -> (String) map.get("url_map_pattern"))
        .collect(Collectors.toList());
  }

  @Override
  public List<ContentType> search(String search, int baseType, String orderBy, int limit, int offset)
      throws DotDataException {
      return search(search, baseType, orderBy, limit, offset, null);
  }

    @Override
    public List<ContentType> search(String search, int baseType, String orderBy, int limit, int offset,final String siteId)
            throws DotDataException {
        try {
            return UtilMethods.isSet(siteId)
                    ? dbSearch(search, baseType, orderBy, limit, offset, List.of(siteId), true)
                    : dbSearch(search, baseType,orderBy, limit, offset, null, true);
        } catch (DotSecurityException e) {
            throw new DotDataException("Security validation failed: " + e.getMessage(), e);
        }
    }

  @Override
  public List<ContentType> search(String search, BaseContentType baseType, String orderBy,
      int limit, int offset) throws DotDataException {
    return search(search,baseType.getType(),orderBy,limit,offset);
  }

  @Override
  public List<ContentType> search(String search) throws DotDataException {
    return search(search, BaseContentType.ANY, "mod_date desc", Config.getIntProperty("PER_PAGE", 50), 0);
  }

  @Override
  public List<ContentType> search(String search, int limit) throws DotDataException {
    return search(search, BaseContentType.ANY, "mod_date desc", limit, 0);
  }

  @Override
  public List<ContentType> search(String search, String orderBy, int limit) throws DotDataException {
    return search(search, BaseContentType.ANY, orderBy, limit, 0);
  }

  @Override
  public List<ContentType> search(String search, String orderBy, int limit, int offset) throws DotDataException {
    return search(search, BaseContentType.ANY, orderBy, limit, offset);
  }

  @Override
  public List<ContentType> search(String search, String orderBy) throws DotDataException {
    return search(search, BaseContentType.ANY, orderBy, Config.getIntProperty("PER_PAGE", 50), 0);
  }

  @Override
  public List<ContentType> search(final List<String> sites, final String search, final int type,
                                  final String orderBy, final int limit, final int offset) throws DotDataException {
      return search(sites, search, type, orderBy, limit, offset, true);
  }

  @Override
  public List<ContentType> search(final List<String> sites, final String search, final int type,
                                  final String orderBy, final int limit, final int offset,
                                  final boolean includeSystemTypes) throws DotDataException {
      try {
          return dbSearch(search, type, orderBy, limit, offset, sites, includeSystemTypes);
      } catch (DotSecurityException e) {
          throw new DotDataException("Security validation failed: " + e.getMessage(), e);
      }
  }

  @Override
  public int searchCount(String search) throws DotDataException {
      try {
          return dbCount(search, BaseContentType.ANY.getType());
      } catch (DotSecurityException e) {
          throw new DotDataException("Security validation failed: " + e.getMessage(), e);
      }
  }

  @Override
  public int searchCount(String search, int baseType) throws DotDataException {
      try {
          return dbCount(search, baseType);
      } catch (DotSecurityException e) {
          throw new DotDataException("Security validation failed: " + e.getMessage(), e);
      }
  }

  @Override
  public int searchCount(String search, BaseContentType baseType) throws DotDataException {
      try {
          return dbCount(search, baseType.getType());
      } catch (DotSecurityException e) {
          throw new DotDataException("Security validation failed: " + e.getMessage(), e);
      }
  }

  @Override
  public List<ContentType> findByBaseType(BaseContentType type) throws DotDataException {
      return dbByType(type.getType());
  }


  @Override
  public ContentType findDefaultType() throws DotDataException {
      return dbSelectDefaultType();
  }

  @Override
  public List<ContentType> findByBaseType(int type) throws DotDataException {
      return dbByType(type);
  }

  /**
   * Inserts or updates the content type and returns it as stored. Inside a transaction the
   * returned type is read from the database, not from the shared cache, see
   * {@link WrittenInTransaction}.
   *
   * @param type the {@link ContentType} to save
   * @return the saved {@link ContentType}
   * @throws DotDataException when the database write fails
   */
  @Override
  public ContentType save(ContentType type) throws DotDataException {

      ContentType returnType = dbSaveUpdate(type);
      evictWritten(returnType);
      if (type instanceof UrlMapable) {
        cache.clearURLMasterPattern();
      }
      validateFields(returnType);

      return find(returnType.id());
  }

  /**
   * Makes the given content type the default one, clearing the flag on every other type.
   *
   * @param type the {@link ContentType} to make the default
   * @return the saved default {@link ContentType}
   * @throws DotDataException when the database write fails
   */
  @Override
  public ContentType setAsDefault(ContentType type) throws DotDataException {
    final ContentType oldDefault = findDefaultType();
    if (!type.equals(oldDefault)) {
        ContentType returnType = dbUpdateDefaultToTrue(type);
        evictWritten(type);
        evictWritten(oldDefault);
        return returnType;
    }

    return type;
  }

  private ContentType dbSelectDefaultType() throws DotDataException {
    DotConnect dc = new DotConnect().setSQL(ContentTypeSql.SELECT_DEFAULT_TYPE);

    return new DbContentTypeTransformer(dc.loadObjectResults()).from();
  }

  private ContentType dbUpdateDefaultToTrue(ContentType type) throws DotDataException {

    new DotConnect().setSQL(ContentTypeSql.UPDATE_ALL_DEFAULT).addParam(false).loadResult();
    type = ContentTypeBuilder.builder(type).defaultType(true).build();
    return save(type);


  }

  private List<ContentType> dbByType(int type) throws DotDataException {
    DotConnect dc = new DotConnect();
    String sql = ContentTypeSql.SELECT_BY_TYPE;
    dc.setSQL(String.format(sql, "mod_date desc")).addParam(type);

    return new DbContentTypeTransformer(dc.loadObjectResults()).asList();

  }

  private List<ContentType> dbAll(String orderBy) throws DotDataException {
    DotConnect dc = new DotConnect();
    String sql = ContentTypeSql.SELECT_ALL;
    orderBy = SQLUtil.sanitizeSortBy(orderBy);
    dc.setSQL(String.format(sql, orderBy));

    return new DbContentTypeTransformer(dc.loadObjectResults()).asList();

  }

  private ContentType dbById(@NotNull String id) throws DotDataException {
    DotConnect dc = new DotConnect();
    dc.setSQL(ContentTypeSql.SELECT_BY_INODE);
    dc.addParam(id);
    List<Map<String, Object>> results;

    results = dc.loadObjectResults();
    if (results.isEmpty()) {
      throw new NotFoundInDbException("Content Type with id:'" + id + "' not found");
    }
    return new DbContentTypeTransformer(results.get(0)).from();

  }

  @Override
  public String suggestVelocityVar(final String tryVar) throws DotDataException {

    DotConnect dc = new DotConnect();
    final String suggestedVarName = VelocityUtil.convertToVelocityVariable(tryVar, true);
    String varName = suggestedVarName;
    for (int i = 1; i < 100000; i++) {
      dc.setSQL(ContentTypeSql.SELECT_COUNT_VAR);
      dc.addParam(varName.toLowerCase());
      if (dc.getInt("test") == 0 && !reservedContentTypeVars.contains(varName.toLowerCase())) {
        return varName;
      }
      varName = suggestedVarName + i;
    }
    throw new DotDataException("Unable to suggest a variable name.  Got to:" + varName);

  }

  private ContentType dbByVar(String var) throws DotDataException {

    if (var == null) {
      throw new NotFoundInDbException("Content Type with var:" + var + " not found");
    }
    DotConnect dc = new DotConnect();
    dc.setSQL(ContentTypeSql.SELECT_BY_VAR);
    dc.addParam(var.toLowerCase());
    List<Map<String, Object>> results;

    results = dc.loadObjectResults();
    if (results.isEmpty()) {
      throw new NotFoundInDbException("Content Type with var:" + var + " not found");
    }
    return new DbContentTypeTransformer(results.get(0)).from();

  }

    /**
     * Saves the specific Content Type.
     *
     * @param saveType The {@link ContentType} being saved.
     *
     * @return The {@link ContentType} that was saved.
     *
     * @throws DotDataException An error occurred when interacting with the database.
     */
  private ContentType dbSaveUpdate(final ContentType saveType) throws DotDataException {
    final ContentTypeBuilder builder = ContentTypeBuilder
            .builder(saveType)
            .modDate(DateUtils.round(new Date(), Calendar.SECOND));

    if (!(saveType instanceof UrlMapable)) {
      builder.urlMapPattern(null);
      builder.detailPage(null);
    }
    if (!(saveType instanceof Expireable)) {
      builder.expireDateVar(null);
      builder.publishDateVar(null);
    }

    ContentType oldContentType = null;
    try {
      oldContentType = dbById(saveType.id());
    } catch (final NotFoundInDbException notThere) {
      Logger.debug(getClass(), () -> String.format("Content Type ID '%s' not found in the database", saveType.id()));
    }

    // The id generator needs to use the CT variable. Since we're gonna need it upfront generating
    // the deterministic id
    final String variable;
    if (oldContentType == null) {
    	if (UtilMethods.isSet(saveType.variable())) {
            if(doesTypeWithVariableExist(saveType.variable())) {
              throw new IllegalArgumentException("Invalid content type variable: " + saveType.variable());
            }

    		builder.variable(saveType.variable());
            variable = saveType.variable();
    	} else {
    		final String generatedVar = suggestVelocityVar(saveType.name());

    		if (!generatedVar.matches(TYPES_AND_FIELDS_VALID_VARIABLE_REGEX)) {
              throw new IllegalArgumentException("Invalid content type variable: " + generatedVar);
            }

    		builder.variable(generatedVar);
    		variable = generatedVar;
    	}
    } else {
    	builder.variable(oldContentType.variable());
        variable = oldContentType.variable();
    }

     boolean isNew = false;
     if (saveType.id() == null) {
        isNew = true;
        final DeterministicIdentifierAPI generator = APILocator.getDeterministicIdentifierAPI();
        builder.id(generator.generateDeterministicIdBestEffort(saveType, ()->variable));
     }

     ContentType retType = builder.build();

    if (oldContentType == null) {
      if(reservedContentTypeVars.contains(retType.variable().toLowerCase()) && !retType.system()){
        Logger.warn(this, "Invalid content type variable - reserved var name: " + retType.variable().toLowerCase());
        throw new IllegalArgumentException("Invalid content type variable - reserved var name: " + retType.variable().toLowerCase());
      }

      dbInodeInsert(retType);
      dbInsert(retType);

      if (isNew) {
          if (ContentTypeAPI.reservedStructureNames.contains(retType.name().toLowerCase()) && !retType.system()) {
              throw new IllegalArgumentException("cannot save a Content Type with name:" + retType.name());
          }
          if (ContentTypeAPI.reservedStructureVars.contains(retType.variable().toLowerCase()) && !retType.system()) {
              throw new IllegalArgumentException("cannot save a Content Type with variable name:" + retType.variable());
          }
      }

    } else {
    	dbInodeUpdate(retType);
    	dbUpdate(retType);
    	retType = new ImplClassContentTypeTransformer(retType).from();
    }

    final List<Field> fields = new ArrayList<>(saveType.fields());
    for (final Field requiredField : retType.requiredFields()) {
        final Optional<Field> foundField = fields
                .stream()
                .filter(x -> requiredField.variable().equalsIgnoreCase(x.variable()))
                .findFirst();
        if (foundField.isEmpty()) {
            fields.add(requiredField);
        }
    }

    final FieldAPI fieldAPI = APILocator.getContentTypeFieldAPI();
    for (Field field : fields) {
        final List<FieldVariable> fieldVariables = field.fieldVariables();

        if (oldContentType == null) {
            field = FieldBuilder.builder(field).contentTypeId(retType.id()).build();
            try {
                field = fieldAPI.save(field, APILocator.systemUser(), false);
            } catch (final DotSecurityException e) {
                Logger.error(this, String.format("Could not save Field '%s' [ %s ]: " +
                        "%s", field.name(), field.id(), getErrorMessage(e)), e);
                throw new DotStateException(e);
            }
        }
        fieldAPI.save(fieldVariables, field);
    }

    return retType;
  }

  private boolean doesTypeWithVariableExist(String variable) throws DotDataException {
    boolean typeWithVariableExists = false;

    try {
      ContentType typeWithVariable = dbByVar(variable);
      typeWithVariableExists = UtilMethods.isSet(typeWithVariable);
    } catch(NotFoundInDbException e) {
      // nothing to do - moving on
    }

    return typeWithVariableExists;
  }

  private void dbInodeUpdate(final ContentType type) throws DotDataException {
    DotConnect dc = new DotConnect();
    dc.setSQL(ContentTypeSql.UPDATE_TYPE_INODE);
    dc.addParam(type.owner());
    dc.addParam(type.id());
    dc.loadResult();
  }

  private void dbInodeInsert(final ContentType type) throws DotDataException {
    DotConnect dc = new DotConnect();
    dc.setSQL(ContentTypeSql.INSERT_TYPE_INODE);
    dc.addParam(type.id());
    dc.addParam(type.iDate());
    dc.addParam(type.owner());
    dc.loadResult();
  }

    /**
     * Updates the specified Content Type.
     *
     * @param type The {@link ContentType} to update.
     *
     * @throws DotDataException An error occurred when interacting with the database.
     */
  private void dbUpdate(final ContentType type) throws DotDataException {
    final DotConnect dc = new DotConnect();
    dc.setSQL(ContentTypeSql.UPDATE_TYPE);
    updateContentTypeFields(dc, type);
    dc.addParam(type.id());
    dc.loadResult();
  }

    /**
     * Inserts the specified Content Type.
     *
     * @param type The {@link ContentType} to insert.
     *
     * @throws DotDataException An error occurred when interacting with the database.
     */
    private void dbInsert(final ContentType type) throws DotDataException {
        final DotConnect dc = new DotConnect();
        dc.setSQL(ContentTypeSql.INSERT_TYPE);
    dc.addParam(type.id());
        updateContentTypeFields(dc, type);
        dc.loadResult();
    }

    /**
     * Takes the "updateable" attributes of a Content Type and adds them to the {@link DotConnect}
     * instance to save or update a Content Type.
     *
     * @param dc   The {@link DotConnect} instance to add the parameters to.
     * @param type The {@link ContentType} to get the attributes from.
     */
    private void updateContentTypeFields(final DotConnect dc, final ContentType type) {
    dc.addParam(type.name());
    dc.addParam(type.description());
    dc.addParam(type.defaultType());
    dc.addParam(type.detailPage());
    dc.addParam(type.baseType().getType());
    dc.addParam(type.system());
    dc.addParam(type.fixed());
    dc.addParam(type.variable());
    dc.addParam(new CleanURLMap(type.urlMapPattern()).toString());
    dc.addParam(type.host());
    dc.addParam(type.folder());
    dc.addParam(type.expireDateVar());
    dc.addParam(type.publishDateVar());
    dc.addParam(type.modDate());
    dc.addParam(type.icon());
    dc.addParam(type.sortOrder());
    dc.addParam(type.markedForDeletion());
    dc.addJSONParam(type.metadata());
  }

  private boolean dbDelete(final ContentType type) throws DotDataException {

    // default structure can't be deleted
    if (type.defaultType()) {
      throw new DotDataException("contenttype.delete.cannot.delete.default.type");
    }
    if (type.system()) {
      throw new DotDataException("contenttype.delete.cannot.delete.system.type");
    }

    //Refresh prior to delete
    final ContentType dbType = Try.of(()->dbById(type.id())).getOrNull();
    if(null == dbType){
       Logger.warn(ContentTypeFactoryImpl.class,String.format("The ContentType with id `%s` does not exist ",type.id()));
       return false;
    }

    // deleting fields
    FactoryLocator.getFieldFactory().deleteByContentType(dbType);

    // make sure folders don't refer to this structure as default fileasset structure

    updateFolderFileAssetReferences(dbType);


    // delete container structures
    APILocator.getContainerAPI().deleteContainerStructureByContentType(dbType);

    // delete contentlets
    deleteContentletsByType(dbType);

    // delete workflow schema references
    deleteWorkflowSchemeReference(dbType);

    // remove structure permissions
    APILocator.getPermissionAPI().removePermissions(dbType);


    // delete relationships
    deleteRelationships(dbType);

    // remove structure itself
    DotConnect dc = new DotConnect();
    dc.setSQL(ContentTypeSql.DELETE_TYPE_BY_INODE).addParam(dbType.id()).loadResult();
    dc.setSQL(ContentTypeSql.DELETE_INODE_BY_INODE).addParam(dbType.id()).loadResult();
    return true;
  }

  final Lazy<Boolean> LOAD_FROM_CACHE=Lazy.of(()->Config.getBooleanProperty(
          LOAD_CONTENTTYPE_DETAILS_FROM_CACHE, true));

/**
 * Performs a SQL search for Content Types based on the specified search criteria.
 *
 * @param search   Allows you to add more conditions to the query via SQL code. It's internally
 *                 sanitized by this Factory.
 * @param baseType The Base Content Type to search for.
 * @param orderBy  The order-by clause, which is internally sanitized by this Factory.
 * @param limit    The maximum number of returned items in the result set, for pagination
 *                 purposes.
 * @param offset   The requested page number of the result set, for pagination purposes.
 * @param siteIds  The list of one or more Sites to search for Content Types. You can pass down
 *                 their Identifiers or Site Keys.
 * @param includeSystemTypes When {@code false}, excludes system Content Types via a dedicated
 *                 {@code and structure.system = false} predicate. When {@code true}, behavior is
 *                 unchanged.
 *
 * @return The list of {@link ContentType} objects matching the specified search criteria.
 *
 * @throws DotDataException An error occurred when retrieving information from the database.
 */
 @CloseDBIfOpened
 private List<ContentType> dbSearch(final String search, final int baseType, String orderBy,
                                    int limit, final int offset, final List<String> siteIds,
                                    final boolean includeSystemTypes) throws DotDataException, DotSecurityException {
    if (limit == 0) {
        throw new DotDataException("The 'limit' param must be greater than 0");
    }
    limit = (limit < 0) ? MAX_QUERY_LIMIT : limit;

    // Our legacy code passes in raw sql conditions. We need to detect
    // and handle those
    final SearchCondition searchCondition = new SearchCondition(search);
    
    // SECURITY: Sanitize orderBy parameter to prevent SQL injection
    String sanitizedOrderBy = SQLUtil.sanitizeSortBy(orderBy);
    if (sanitizedOrderBy.isEmpty()) {
    	sanitizedOrderBy = ContentTypeFactory.MOD_DATE_COLUMN;
    }

    // SECURITY: Validate and prepare site parameters
    List<String> validatedSites = validateSiteIds(siteIds);
    
    // SECURITY: Create DotConnect early for connection access
    final DotConnect dc = new DotConnect();
    
    // SECURITY: Build SQL with proper parameterization (no String.format injection)
    StringBuilder sqlBuilder = new StringBuilder();
    if (LOAD_FROM_CACHE.get()) {
        sqlBuilder.append(ContentTypeSql.SELECT_ONLY_INODE_FIELD);
    } else {
        sqlBuilder.append(ContentTypeSql.SELECT_ALL_STRUCTURE_FIELDS_EXCLUDE_MARKED_FOR_DELETE);
    }
    
    sqlBuilder.append(" and (inode.inode like ? or lower(name) like ? or velocity_var_name like ?) ");
    
    // SECURITY: Add safe condition if present
    if (searchCondition.safeCondition != null) {
        sqlBuilder.append(" AND ").append(searchCondition.safeCondition.sqlCondition);
    }
    
    // SECURITY: Add community edition filtering (hardcoded values - not user input)
    if (searchCondition.isCommunityEdition) {
        sqlBuilder.append(" AND structuretype <> ").append(BaseContentType.FORM.getType())
                  .append(" AND structuretype <> ").append(BaseContentType.PERSONA.getType()).append(" ");
    }

    // Dedicated system predicate: excludes system Content Types when requested, independent of
    // the search/condition string so it combines (ANDs) with the name filter.
    if (!includeSystemTypes) {
        sqlBuilder.append(" AND coalesce(structure.system, false) = ? ");
    }

    // SECURITY: Add sites filter using parameterized LIKE clauses for substring matching
    if (!validatedSites.isEmpty()) {
        // Build multiple OR conditions with proper parameterization and escaping
        String likeConditions = validatedSites.stream()
            .map(site -> "host LIKE ? ESCAPE '\\'")
            .collect(Collectors.joining(" OR "));
        sqlBuilder.append(" AND (").append(likeConditions).append(") ");
    } else {
        // No sites specified - match all non-NULL hosts (preserves original behavior)
        sqlBuilder.append(" AND host IS NOT NULL ");
    }
    
    sqlBuilder.append(" and structuretype >= ? and structuretype <= ? ");
    
    if (LOAD_FROM_CACHE.get()) {
        sqlBuilder.append(ContentTypeSql.NON_MARKED_FOR_DELETION);
    }
    
    sqlBuilder.append(" order by ").append(sanitizedOrderBy);
    
    // SECURITY: Execute with proper parameter binding
    dc.setSQL(sqlBuilder.toString());
    dc.setMaxRows(limit);
    dc.setStartRow(offset);
    
    // Add common search parameters using helper method
    addCommonSearchParameters(dc, searchCondition);

    // Bind the system predicate parameter (order matches its position in the SQL above).
    if (!includeSystemTypes) {
        dc.addParam(false);
    }

    // Add site parameters for LIKE clauses (substring matching with escaping)
    if (!validatedSites.isEmpty()) {
        // Add escaped LIKE patterns with wildcards: %escaped_site%
        for (String site : validatedSites) {
            String escapedPattern = "%" + escapeLikePattern(site) + "%";
            dc.addParam(escapedPattern);
        }
    }
    // Note: No parameter needed for "host IS NOT NULL"
    
    // Add content type parameters
    dc.addParam(baseType);                                     // structuretype >= ?
    dc.addParam((baseType == 0) ? 100000 : baseType);        // structuretype <= ?

    Logger.debug(this, () -> "SECURE QUERY: " + dc.getSQL());

    if (LOAD_FROM_CACHE.get()) {
        return dc.loadObjectResults()
                .stream()
                .map(type -> Try.of(() -> find((String) type.get(INODE_COLUMN)))
                        .onFailure(e -> Logger.warnAndDebug(ContentTypeFactoryImpl.class,
                                String.format("Failed to retrieve Content Type with Inode '%s': %s",
                                        type.get(INODE_COLUMN), getErrorMessage(e)), e))
                        .getOrNull())
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    } else {
        return new DbContentTypeTransformer(dc.loadObjectResults()).asList();
    }
}

    
    /**
     * SECURITY: Escapes LIKE pattern special characters to prevent LIKE injection attacks.
     * This method escapes the wildcard characters %, _, and the escape character \ itself.
     * 
     * @param input The input string to escape for use in LIKE patterns
     * @return The escaped string safe for use in LIKE patterns with ESCAPE '\'
     */
    private String escapeLikePattern(String input) {
        if (input == null) {
            return null;
        }
        // Escape backslash first to avoid double-escaping
        return input.replace("\\", "\\\\")
                   .replace("%", "\\%")
                   .replace("_", "\\_");
    }

    /**
     * SECURITY: Site validation that filters out invalid site IDs.
     * Used for LIKE pattern matching queries (host LIKE ? ESCAPE '\\').
     * Behavior aligned with HostUtil.resolveSiteIds() for consistency.
     */
    private List<String> validateSiteIds(final List<String> siteIds) {
        if (UtilMethods.isNotSet(siteIds)) {
            return Collections.emptyList(); // Will match all hosts
        }
        
        List<String> validSites = new ArrayList<>();
        
        // SECURITY: Validate site IDs for LIKE pattern matching
        for (String siteId : siteIds) {
            if (siteId != null && IdentifierValidator.isValid(siteId, IdentifierValidator.SITE_PROFILE)) {
                validSites.add(siteId);
            } else {
                // SECURITY: Do not log user input to prevent log injection
                Logger.warn(this, "Invalid site identifier rejected during validation");
            }
        }
        
        return validSites;
    }

    /**
     * SECURITY: Adds common search parameters to DotConnect for both search and count queries
     */
    private void addCommonSearchParameters(DotConnect dc, SearchCondition searchCondition) throws DotSecurityException {
        // Add search parameters
        dc.addParam(searchCondition.search);                      // inode like ?
        dc.addParam(searchCondition.search.toLowerCase());        // lower(name) like ?
        dc.addParam(searchCondition.search);                      // velocity_var_name like ?
        
        // Add safe condition parameter if present
        if (searchCondition.safeCondition != null) {
            addSafeConditionParameter(dc, searchCondition.safeCondition);
        }
    }

    /**
     * SECURITY: Adds safe condition parameter with proper type conversion and validation
     */
    private void addSafeConditionParameter(DotConnect dc, SafeCondition safeCondition) throws DotSecurityException {
        // Only add parameters for non-IS NULL conditions
        if (safeCondition.value == null) {
            return; // IS NULL/IS NOT NULL conditions don't need parameters
        }
        
        if ("structuretype".equals(safeCondition.field)) {
            addStructureTypeParameter(dc, safeCondition.value);
        } else if (isBooleanField(safeCondition.field)) {
            dc.addParam(Boolean.parseBoolean(safeCondition.value));
        } else {
            dc.addParam(safeCondition.value);
        }
    }

    /**
     * SECURITY: Adds structuretype parameter with integer validation and overflow protection
     */
    private void addStructureTypeParameter(DotConnect dc, String value) throws DotSecurityException {
        try {
            // SECURITY: Validate integer range to prevent overflow
            long longValue = Long.parseLong(value);
            if (longValue < Integer.MIN_VALUE || longValue > Integer.MAX_VALUE) {
                Logger.warn(this, "Integer overflow prevented for structuretype value: " + SecurityUtils.sanitizeForLogging(value));
                throw new DotSecurityException("Invalid structuretype value: out of range");
            }
            dc.addParam((int) longValue);
        } catch (NumberFormatException e) {
            Logger.warn(this, "Invalid numeric format for structuretype: " + SecurityUtils.sanitizeForLogging(value));
            throw new DotSecurityException("Invalid structuretype value: must be a valid integer", e);
        }
    }

    /**
     * SECURITY: Checks if a field is a boolean type field
     */
    private boolean isBooleanField(String field) {
        return "system".equals(field) || "fixed".equals(field) || "default_structure".equals(field);
    }
    
    /**
     * SECURITY: Checks if a column name could be ambiguous in multi-table queries.
     * These columns exist in both the 'inode' and 'structure' tables used in ContentType queries.
     */
    private static boolean isAmbiguousColumn(String column) {
        return "inode".equals(column) || "name".equals(column);
    }

  // SECURITY: Fully parameterized count query with proper community edition handling
  private int dbCount(String search, int baseType) throws DotDataException, DotSecurityException {
    int bottom = (baseType == 0) ? 0 : baseType;
    int top = (baseType == 0) ? 100000 : baseType;
    
    SearchCondition searchCondition = new SearchCondition(search);
    DotConnect dc = new DotConnect();
    
    // SECURITY: Build parameterized count query like dbSearch approach
    StringBuilder sqlBuilder = new StringBuilder();
    sqlBuilder.append("SELECT COUNT(*) as test FROM structure, inode ");
    sqlBuilder.append("WHERE structure.inode = inode.inode AND inode.type = 'structure' ");
    sqlBuilder.append("AND (inode.inode LIKE ? OR LOWER(structure.name) LIKE ? OR structure.velocity_var_name LIKE ?) ");
    
    // SECURITY: Add safe condition if present
    if (searchCondition.safeCondition != null) {
        sqlBuilder.append(" AND ").append(searchCondition.safeCondition.sqlCondition);
    }
    
    // SECURITY: Add community edition filtering (hardcoded values - not user input)
    if (searchCondition.isCommunityEdition) {
        sqlBuilder.append(" AND structure.structuretype <> ").append(BaseContentType.FORM.getType())
                  .append(" AND structure.structuretype <> ").append(BaseContentType.PERSONA.getType()).append(" ");
    }
    
    sqlBuilder.append(" AND structure.structuretype >= ? AND structure.structuretype <= ? ");
    sqlBuilder.append(" AND structure.marked_for_deletion = ").append(DbConnectionFactory.getDBFalse());
    
    dc.setSQL(sqlBuilder.toString());
    
    // Add common search parameters using helper method
    addCommonSearchParameters(dc, searchCondition);
    
    // Add base type range parameters
    dc.addParam(bottom);                                           // structuretype >= ?
    dc.addParam(top);                                              // structuretype <= ?
    
    return dc.getInt("test");
  }

  private void updateFolderFileAssetReferences(ContentType type) throws DotDataException {
    if (!(type instanceof FileAssetContentType))
      return;
    ContentType defaultFileAssetStructure = find(FileAssetAPI.DEFAULT_FILE_ASSET_STRUCTURE_VELOCITY_VAR_NAME);
    DotConnect dc = new DotConnect();
    dc.setSQL("update folder set default_file_type = ? where default_file_type = ?");
    dc.addParam(defaultFileAssetStructure.id());
    dc.addParam(type.id());
    dc.loadResult();
  }

  private void deleteWorkflowSchemeReference(ContentType type) throws DotDataException {
    final WorkFlowFactory workFlowFactory = FactoryLocator.getWorkFlowFactory();
    workFlowFactory.forceDeleteSchemeForContentType(type.id());
  }

  private void deleteContentletsByType(ContentType type) throws DotDataException {
    // permissions have already been checked at this point
    int limit = 200;
    ContentletAPI conAPI = APILocator.getContentletAPI();
    List<Contentlet> contentlets;

    try {
      contentlets = conAPI.findByStructure(type.id(), APILocator.systemUser(), false, limit, 0);

      while (!contentlets.isEmpty()) {
        conAPI.destroy(contentlets, APILocator.systemUser(), false);
        contentlets = conAPI.findByStructure(type.id(), APILocator.systemUser(), false, limit, 0);
      }
    } catch (DotSecurityException e) {
      throw new DotDataException(e);
    }
  }

    private void deleteRelationships(ContentType type) throws DotDataException {

      final RelationshipAPI relationshipAPI = APILocator.getRelationshipAPI();
      final FieldAPI contentTypeFieldAPI = APILocator.getContentTypeFieldAPI();

      //Fetch all the relationships at once so we can delete them one by one
      final List<Relationship> relationships = relationshipAPI.byContentType(type);
      for (final Relationship rel : relationships) {
           if(rel.isRelationshipField()) {
               //Deletes the child relationship field (if exists) if the parent is deleted.
               if (UtilMethods.isSet(rel.getParentRelationName())) {
                   final Field fieldToDelete = contentTypeFieldAPI.byContentTypeIdAndVar(rel.getChildStructureInode(), rel.getParentRelationName());
                   contentTypeFieldAPI.delete(fieldToDelete);
               }
               //Deletes the parent relationship field if the child is deleted.
               if (UtilMethods.isSet(rel.getChildRelationName())) {
                   final Field fieldToDelete = contentTypeFieldAPI.byContentTypeIdAndVar(rel.getParentStructureInode(), rel.getChildRelationName());
                   contentTypeFieldAPI.delete(fieldToDelete);
               }
           }
          relationshipAPI.delete(rel);
      }

  }



  /**
   * SECURITY: Safe search condition processor that supports both text search and parameterized SQL conditions.
   * Preserves legacy functionality while preventing SQL injection through safe parameterization.
   */
  static class SearchCondition {
    final String search;
    final String condition;
    final boolean isCommunityEdition;
    final SafeCondition safeCondition;

    final String appendCondition = LicenseManager.getInstance().isCommunity() 
                    ? " and structuretype <> " + BaseContentType.FORM.getType() + " and structuretype <> " + BaseContentType.PERSONA.getType() 
                    : BLANK;
    
    SearchCondition(final String searchOrCondition) throws DotDataException {
      this.isCommunityEdition = LicenseManager.getInstance().isCommunity();
      
      if (!UtilMethods.isSet(searchOrCondition) || searchOrCondition.equals(PERCENT)) {
        this.condition = appendCondition;
        this.search = PERCENT;
        this.safeCondition = null;
      } else if (containsComparisonOperator(searchOrCondition)) {
        // SECURITY: Parse comparison operators safely with parameterization
        this.search = PERCENT;
        this.condition = searchOrCondition.toLowerCase().trim().startsWith("and")
                ? searchOrCondition + appendCondition
                : "AND " + searchOrCondition + appendCondition;
        this.safeCondition = SafeCondition.parse(searchOrCondition);
      } else {
        // Regular search term
        this.condition = appendCondition;
        this.search = PERCENT + searchOrCondition + PERCENT;
        this.safeCondition = null;
      }
    }
    
    /**
     * SECURITY: Check for comparison operators that indicate SQL condition usage
     */
    private boolean containsComparisonOperator(final String searchOrCondition) {
      return searchOrCondition.contains("<")
              || searchOrCondition.contains("=")
              || searchOrCondition.contains(">")
              || searchOrCondition.toLowerCase().contains(" like ")
              || searchOrCondition.toLowerCase().contains(" is ");
    }
    
    @Override
    public String toString() {
      return "SearchCondition [search=" + search + ", isCommunityEdition=" + isCommunityEdition + 
             ", safeCondition=" + safeCondition + "]";
    }

  }

  /**
   * SECURITY: Safe condition parser that converts comparison operators into parameterized SQL.
   * Prevents SQL injection while preserving comparison functionality.
   */
  static class SafeCondition {
    final String field;
    final String operator;
    final String value;
    final String sqlCondition;
    
    private SafeCondition(String field, String operator, String value, String sqlCondition) {
      this.field = field;
      this.operator = operator;
      this.value = value;
      this.sqlCondition = sqlCondition;
    }
    
    /**
     * SECURITY: Parse user input into safe parameterized conditions using Config-based whitelist.
     * Much simpler approach that focuses on SQL safety patterns rather than specific field hardcoding.
     */
    static SafeCondition parse(String condition) throws DotDataException {
      if (!UtilMethods.isSet(condition)) {
        return null;
      }
      
      String trimmed = condition.trim();
      if (trimmed.toLowerCase().startsWith("and ")) {
        trimmed = trimmed.substring(4).trim();
      }
      
      // SECURITY: Handle legacy integer=integer patterns for dynamic query building
      // Equal integers (1=1, 0=0, etc.) = "always true" = no condition needed
      // Different integers (1=0, 2=3, etc.) = "never matches" = empty results
      Pattern integerEqualityPattern = Pattern.compile("^\\s*(\\d+)\\s*=\\s*(\\d+)\\s*$");
      Matcher integerMatcher = integerEqualityPattern.matcher(trimmed);
      if (integerMatcher.matches()) {
        int left = Integer.parseInt(integerMatcher.group(1));
        int right = Integer.parseInt(integerMatcher.group(2));
        if (left == right) {
          Logger.debug(ContentTypeFactoryImpl.class, "SECURITY: Converting legacy '" + trimmed + "' condition to 'no condition' for safety");
          return null; // No condition needed - return all results
        } else {
          Logger.debug(ContentTypeFactoryImpl.class, "SECURITY: Converting legacy '" + trimmed + "' condition to 'never matches' for safety");
          return new SafeCondition("1", "=", "0", "1 = 0"); // Never matches condition
        }
      }
      
      // SECURITY: Simple pattern-based validation using Config properties
      // This approach focuses on SQL safety patterns rather than specific field whitelisting
      
      // Get allowed column names from Config (fallback to known safe defaults)
      Set<String> allowedColumns = getAllowedColumns();
      
      // Parse the condition using safe SQL patterns
      return parseConditionSafely(trimmed, allowedColumns);
    }
    
    /**
     * SECURITY: Gets allowed column names from the consolidated whitelist in SQLUtil
     * Uses the same whitelist as other SQL operations for consistency
     */
    private static Set<String> getAllowedColumns() {
      // SECURITY: Use consolidated whitelist from SQLUtil for consistency
      return Arrays.stream(SQLUtil.getConditionalColumnsWhitelist().toArray(new String[0]))
          .map(String::toLowerCase)
          .collect(Collectors.toSet());
    }
    
    /**
     * SECURITY: Validates column name against allowed columns whitelist
     */
    private static void validateColumn(String column, Set<String> allowedColumns) throws DotDataException {
      if (!allowedColumns.contains(column)) {
        Logger.warn(ContentTypeFactoryImpl.class, "SECURITY: Column not allowed: " + SecurityUtils.sanitizeForLogging(column));
        throw new DotDataException("Column not allowed: " + column);
      }
    }
    
    /**
     * SECURITY: Parses SQL conditions using safe patterns and validation
     * Supports: column = 'value', column = number, column IS [NOT] NULL, column LIKE 'pattern'
     */
    private static SafeCondition parseConditionSafely(String condition, Set<String> allowedColumns) throws DotDataException {
      // SECURITY: Basic SQL injection patterns to reject immediately
      if (containsDangerousPatterns(condition)) {
        Logger.warn(ContentTypeFactoryImpl.class, "SECURITY: Dangerous SQL pattern detected in condition: " + SecurityUtils.sanitizeForLogging(condition));
        throw new DotDataException("Invalid condition format");  
      }
      
      // Pattern 1: [table.]column = 'value' or [table.]column = number
      // Handles both qualified (structure.system) and unqualified (system) column names
      Pattern equalityPattern = Pattern.compile(
          "^\\s*(?:([a-zA-Z_][a-zA-Z0-9_]*)\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\s*(=|!=|<>|>|<|>=|<=)\\s*(?:'([^']*)'|(\\d+))\\s*$", 
          Pattern.CASE_INSENSITIVE
      );
      
      Matcher equalityMatcher = equalityPattern.matcher(condition);
      if (equalityMatcher.matches()) {
        String table = equalityMatcher.group(1); // Can be null for unqualified columns
        String column = equalityMatcher.group(2).toLowerCase();
        String operator = equalityMatcher.group(3);
        String stringValue = equalityMatcher.group(4);
        String numericValue = equalityMatcher.group(5);
        
        validateColumn(column, allowedColumns);
        
        String value = stringValue != null ? stringValue : numericValue;
        
        // SECURITY: Reject ambiguous columns - require explicit table qualification
        if (isAmbiguousColumn(column) && table == null) {
          Logger.warn(ContentTypeFactoryImpl.class, "SECURITY: Ambiguous column rejected: " + SecurityUtils.sanitizeForLogging(column));
          throw new DotDataException("Ambiguous column '" + column + "' - specify table prefix (e.g., 'structure." + column + "' or 'inode." + column + "')");
        }
        
        // Use table qualification if provided, otherwise use column directly
        String qualifiedColumn = (table != null) ? table.toLowerCase() + "." + column : column;
        
        String sqlCondition = qualifiedColumn + " " + operator + " ?";
        return new SafeCondition(column, operator, value, sqlCondition);
      }
      
      // Pattern 2: [table.]column IS [NOT] NULL
      Pattern nullPattern = Pattern.compile(
          "^\\s*(?:([a-zA-Z_][a-zA-Z0-9_]*)\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\s+IS\\s+(NOT\\s+)?NULL\\s*$", 
          Pattern.CASE_INSENSITIVE
      );
      
      Matcher nullMatcher = nullPattern.matcher(condition);
      if (nullMatcher.matches()) {
        String table = nullMatcher.group(1); // Can be null for unqualified columns
        String column = nullMatcher.group(2).toLowerCase();
        String notPart = nullMatcher.group(3);
        String operator = notPart != null ? "IS NOT NULL" : "IS NULL";
        
        validateColumn(column, allowedColumns);
        
        // SECURITY: Reject ambiguous columns - require explicit table qualification
        if (isAmbiguousColumn(column) && table == null) {
          Logger.warn(ContentTypeFactoryImpl.class, "SECURITY: Ambiguous column rejected: " + SecurityUtils.sanitizeForLogging(column));
          throw new DotDataException("Ambiguous column '" + column + "' - specify table prefix (e.g., 'structure." + column + "' or 'inode." + column + "')");
        }
        
        // Use table qualification if provided, otherwise use column directly
        String qualifiedColumn = (table != null) ? table.toLowerCase() + "." + column : column;
        
        String sqlCondition = qualifiedColumn + " " + operator;
        return new SafeCondition(column, operator, null, sqlCondition);
      }
      
      // Pattern 3: [table.]column LIKE 'pattern'
      Pattern likePattern = Pattern.compile(
          "^\\s*(?:([a-zA-Z_][a-zA-Z0-9_]*)\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\s+LIKE\\s+'([^']*)'\\s*$", 
          Pattern.CASE_INSENSITIVE
      );
      
      Matcher likeMatcher = likePattern.matcher(condition);
      if (likeMatcher.matches()) {
        String table = likeMatcher.group(1); // Can be null for unqualified columns
        String column = likeMatcher.group(2).toLowerCase();
        String pattern = likeMatcher.group(3);
        
        validateColumn(column, allowedColumns);
        
        // SECURITY: Reject ambiguous columns - require explicit table qualification
        if (isAmbiguousColumn(column) && table == null) {
          Logger.warn(ContentTypeFactoryImpl.class, "SECURITY: Ambiguous column rejected: " + SecurityUtils.sanitizeForLogging(column));
          throw new DotDataException("Ambiguous column '" + column + "' - specify table prefix (e.g., 'structure." + column + "' or 'inode." + column + "')");
        }
        
        // Use table qualification if provided, otherwise use column directly
        String qualifiedColumn = (table != null) ? table.toLowerCase() + "." + column : column;
        
        String sqlCondition = qualifiedColumn + " LIKE ?";
        return new SafeCondition(column, "LIKE", pattern, sqlCondition);
      }
      
      // If no patterns match, reject the condition
      Logger.warn(ContentTypeFactoryImpl.class, "SECURITY: Invalid condition format: " + SecurityUtils.sanitizeForLogging(condition));
      throw new DotDataException("Invalid condition format");
    }
    
    /**
     * SECURITY: Detects obvious SQL injection attack patterns to prevent them from reaching the database
     * Focuses on clear attack indicators rather than individual keywords that might be legitimate parameter values
     */
    private static boolean containsDangerousPatterns(String condition) {
      String lower = condition.toLowerCase();
      
      // Check for SQL comment patterns (almost never legitimate in condition values)
      if (lower.contains("--") || lower.contains("/*") || lower.contains("*/")) {
        return true;
      }
      
      // Check for statement terminators (should never appear in condition values)
      if (lower.contains(";")) {
        return true;
      }
      
      // Check for obvious multi-statement injection patterns
      if (lower.matches(".*\\b(union|select|insert|update|delete|drop|create|alter)\\s+(select|from|into|table|database)\\b.*")) {
        return true;
      }
      
      // Check for system function calls (pg_, xp_, sp_, @@)
      if (lower.contains("pg_") || lower.contains("xp_") || lower.contains("sp_") || 
          lower.contains("@@")) {
        return true;
      }
      
      // Check for obvious string escape attempts
      if (lower.contains("''") || lower.matches(".*\\bchar\\s*\\(.*")) {
        return true;
      }
      
      // Check for obvious concatenation attempts
      if (lower.matches(".*\\|\\|.*") || lower.matches(".*\\bconcat\\s*\\(.*")) {
        return true;
      }
      
      return false;
    }
    
    @Override
    public String toString() {
      return "SafeCondition[field=" + field + ", operator=" + operator + ", value=" + value + "]";
    }
  }

  static class CleanURLMap {
    final String urlMap;

    public CleanURLMap(String url) {
      this.urlMap = url;
    }

    @Override
    public String toString() {
      String ret = null;
      if (UtilMethods.isSet(urlMap)) {
        ret = this.urlMap.trim();
        if (!ret.startsWith("/")) {
          ret = "/" + ret;
        }
      }
      return ret;
    }
  }


  @Override
  public void validateFields(ContentType type) {
    List<Field> testFields = type.fields();
    if (!"forms".equals(type.variable())) {
      for (Field test : type.requiredFields()) {
        Optional<Field> optional =
            testFields.stream().filter(x -> test.variable().equalsIgnoreCase(x.variable())).findFirst();
        if (optional.isEmpty()) {
          if (test instanceof HostFolderField) {
            optional = testFields.stream().filter(x -> x instanceof HostFolderField).findFirst();
          }
        }

          if (optional.isEmpty()) {
              if (Config.getBooleanProperty("THROW_REQUIRED_FIELD_EXCEPTION", false)){
                  throw new DotValidationException("ContentType does not have the required Fields: " + test);
              } else {
                  Logger.warn(this, "ContentType: " + type.name() +" does not have the required Fields: " + test);
              }

          }

      }
    }

  }

 /**
  * Sets the content type's modification date to now and evicts it from the cache.
  *
  * @param type the {@link ContentType} whose modification date changes
  * @throws DotDataException when the database write fails
  */
 @Override
 public void updateModDate(ContentType type) throws DotDataException {
	 ContentTypeBuilder builder =
		        ContentTypeBuilder.builder(type).modDate(DateUtils.round(new Date(), Calendar.SECOND));
	 type = builder.build();
	 dbUpdateModDate(type);
	 evictWritten(type);
 }

    @Override
 public long countContentTypeAssignedToNotSystemWorkflow() throws DotDataException {
        DotConnect dc = new DotConnect();
        dc.setSQL(ContentTypeSql.COUNT_CONTENT_TYPES_USING_NOT_SYSTEM_WORKFLOW);
        final Map results = (Map) dc.loadResults().get(0);
        return Long.valueOf(results.get("count").toString());
 }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<ContentType> searchMultipleTypes(final String search, final Collection<BaseContentType> types,
                                                  final String orderBy, final int limit, final int offset,
                                                  final String siteId, final List<String> requestedContentTypes)
            throws DotDataException {
        return searchMultipleTypes(search, types, orderBy, limit, offset, siteId,
                requestedContentTypes, true);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @CloseDBIfOpened
    public List<ContentType> searchMultipleTypes(final String search, final Collection<BaseContentType> types,
                                                  final String orderBy, final int limit, final int offset,
                                                  final String siteId, final List<String> requestedContentTypes,
                                                  final boolean includeSystemTypes)
            throws DotDataException {

        if (types == null || types.isEmpty()) {
            throw new DotDataException("The 'types' parameter must not be empty");
        }

        if (limit == 0) {
            throw new DotDataException("The 'limit' param must be greater than 0");
        }

        final int effectiveLimit = (limit < 0) ? MAX_QUERY_LIMIT : limit;

        try {
            // Parse search conditions
            final SearchCondition searchCondition = new SearchCondition(search);

            // SECURITY: Sanitize orderBy parameter to prevent SQL injection
            String sanitizedOrderBy = SQLUtil.sanitizeSortBy(orderBy);
            if (sanitizedOrderBy.isEmpty()) {
                sanitizedOrderBy = ContentTypeFactory.MOD_DATE_COLUMN;
            }

            // Extract direction from original orderBy for comparator (sanitizeSortBy strips direction)
            final String orderByForComparator = extractOrderByForComparator(orderBy, sanitizedOrderBy);

            // SECURITY: Validate and prepare site parameters
            final List<String> validatedSites = UtilMethods.isSet(siteId)
                ? validateSiteIds(List.of(siteId))
                : Collections.emptyList();

            // STEP 1: Handle ensure parameter - fetch specifically requested content types first
            final List<ContentType> result = new ArrayList<>();
            final Set<String> includedIds = new HashSet<>();
            int adjustedOffset = offset;

            if (requestedContentTypes != null && !requestedContentTypes.isEmpty()) {
                Logger.debug(this, () -> String.format("Processing ensure parameter with %d requested types: %s",
                        requestedContentTypes.size(), String.join(", ", requestedContentTypes)));

                // Fetch ALL matching ensure items from offset=0, regardless of which page is
                // being requested. Use a null filter (not `search`): ensure items are guaranteed
                // to appear by user request, regardless of the active search filter — same
                // contract as the single-type path in ContentTypeAPIImpl.search().
                final List<ContentType> ensureTypes = find(requestedContentTypes, null, 0, -1, orderBy);

                // Always register ALL ensure IDs for exclusion so the UNION merge filter (STEP 3)
                // removes them from the normal paginated stream on every page.
                // For content types `id == inode`, so adding only one is sufficient.
                for (ContentType ct : ensureTypes) {
                    includedIds.add(ct.id());
                }

                if (offset == 0) {
                    // Page 1: surface ensure items in the response, capped at effectiveLimit.
                    for (ContentType ct : ensureTypes) {
                        if (result.size() < effectiveLimit) {
                            result.add(ct);
                        } else {
                            break;
                        }
                    }

                    Logger.debug(this, () -> String.format("Added %d ensure types to results", result.size()));

                    // Early return if ensure items already fill the page.
                    if (result.size() >= effectiveLimit) {
                        return result;
                    }
                } else {
                    // Pages 2+: shift the UNION offset back by the number of ensure slots that
                    // were actually consumed on page 1. When ensureTypes.size() > effectiveLimit,
                    // page 1 returns at most effectiveLimit items (early return), so the shift
                    // must use min(ensureTypes.size(), effectiveLimit), not ensureTypes.size().
                    // Using the raw ensureTypes.size() would over-shift the offset and cause
                    // duplicates between pages 2 and 3 when ensure overflows the page size.
                    final int ensureSlotsUsedOnPage1 = Math.min(ensureTypes.size(), effectiveLimit);
                    adjustedOffset = Math.max(0, offset - ensureSlotsUsedOnPage1);
                }
            }

            // STEP 2: Calculate remaining limit for the UNION query
            final int remainingLimit = effectiveLimit - result.size();

            // Build UNION query for multiple types
            final DotConnect dc = new DotConnect();
            final StringBuilder unionQuery = new StringBuilder();
            final List<Object> parameters = new ArrayList<>();

            boolean first = true;
            for (BaseContentType type : types) {
                if (!first) {
                    unionQuery.append(" UNION ALL ");
                }
                first = false;

                // Build individual SELECT for this type. Both cache and non-cache modes select the
                // full structure columns so the UNION's ORDER BY can reference the sort column(s):
                // a UNION ORDER BY may only reference SELECT-list columns. In cache mode we still
                // hydrate each row's ContentType from cache by inode (see below), so only the
                // current page's columns are materialized.
                unionQuery.append(ContentTypeSql.SELECT_ALL_STRUCTURE_FIELDS_EXCLUDE_MARKED_FOR_DELETE);

                unionQuery.append(" and (inode.inode like ? or lower(name) like ? or velocity_var_name like ?) ");

                // Add parameters for this type's search
                parameters.add(searchCondition.search);
                parameters.add(searchCondition.search.toLowerCase());
                parameters.add(searchCondition.search);

                // SECURITY: Add safe condition if present
                if (searchCondition.safeCondition != null) {
                    unionQuery.append(" AND ").append(searchCondition.safeCondition.sqlCondition);
                    if (searchCondition.safeCondition.value != null) {
                        if ("structuretype".equals(searchCondition.safeCondition.field)) {
                            parameters.add(Integer.parseInt(searchCondition.safeCondition.value));
                        } else if (isBooleanField(searchCondition.safeCondition.field)) {
                            parameters.add(Boolean.parseBoolean(searchCondition.safeCondition.value));
                        } else {
                            parameters.add(searchCondition.safeCondition.value);
                        }
                    }
                }

                // SECURITY: Add community edition filtering
                if (searchCondition.isCommunityEdition) {
                    unionQuery.append(" AND structuretype <> ").append(BaseContentType.FORM.getType())
                              .append(" AND structuretype <> ").append(BaseContentType.PERSONA.getType()).append(" ");
                }

                // Dedicated system predicate: excludes system Content Types when requested,
                // independent of the search/condition string so it combines with the name filter.
                if (!includeSystemTypes) {
                    unionQuery.append(" AND coalesce(structure.system, false) = ? ");
                    parameters.add(false);
                }

                // SECURITY: Add sites filter using parameterized LIKE clauses
                if (!validatedSites.isEmpty()) {
                    String likeConditions = validatedSites.stream()
                        .map(site -> "host LIKE ? ESCAPE '\\'")
                        .collect(Collectors.joining(" OR "));
                    unionQuery.append(" AND (").append(likeConditions).append(") ");
                    for (String site : validatedSites) {
                        String escapedPattern = "%" + escapeLikePattern(site) + "%";
                        parameters.add(escapedPattern);
                    }
                } else {
                    unionQuery.append(" AND host IS NOT NULL ");
                }

                // Add type filtering for this specific base type
                final int baseType = type.getType();
                unionQuery.append(" and structuretype >= ? and structuretype <= ? ");
                parameters.add(baseType);
                parameters.add((baseType == 0) ? 100000 : baseType);

                // Exclude ensure items at the SQL level so setMaxRows/setStartRow apply
                // to the non-ensure stream. Without this, an ensure item whose natural
                // sort position falls inside the fetch window consumes a maxRows slot
                // and then gets filtered in Java (STEP 3), leaving the page under-sized.
                if (!includedIds.isEmpty()) {
                    final List<String> excludeList = new ArrayList<>(includedIds);
                    final String notInPlaceholders = excludeList.stream()
                            .map(id -> "?")
                            .collect(Collectors.joining(","));
                    unionQuery.append(" AND inode.inode NOT IN (").append(notInPlaceholders).append(") ");
                    parameters.addAll(excludeList);
                }
            }

            // Order the whole UNION globally BEFORE pagination, in both cache and non-cache modes.
            // The UNION is wrapped in a subquery so the ORDER BY may use expressions such as
            // lower(name): a bare "UNION ... ORDER BY <expr>" is rejected by the DB, which allows
            // only output column names/ordinals there. Lower-casing the string sort column makes
            // the DB order agree with the case-insensitive Java comparator that merges the page
            // (STEP 4), even under a case-sensitive collation. The trailing inode key makes this a
            // total order (stable tie-break) so pages are disjoint and reproducible across separate
            // page requests (no reappearance).
            final String pagedQuery = "select * from (" + unionQuery + ") dotcms_multi_type_union"
                    + " order by " + buildUnionOrderBy(sanitizedOrderBy);

            // Execute the ordered query
            dc.setSQL(pagedQuery);
            // Paginate at the DB in both modes: the result is globally ordered, so setMaxRows/
            // setStartRow yield the correct global page (~perPage rows materialized, not the whole
            // set). In cache mode we then hydrate only those rows' ContentTypes from cache by inode.
            dc.setMaxRows(remainingLimit);
            dc.setStartRow(adjustedOffset);

            // Add all parameters in order
            for (Object param : parameters) {
                dc.addParam(param);
            }

            Logger.debug(this, () -> "MULTI-TYPE UNION QUERY: " + dc.getSQL());

            // Transform results
            final List<ContentType> queryResults;
            if (LOAD_FROM_CACHE.get()) {
                // The DB already returned this page globally ordered and paginated; hydrate only
                // the page's rows from cache by inode, preserving the DB order.
                queryResults = dc.loadObjectResults()
                        .stream()
                        .map(typeMap -> Try.of(() -> find((String) typeMap.get(INODE_COLUMN)))
                                .onFailure(e -> Logger.warnAndDebug(ContentTypeFactoryImpl.class,
                                        String.format("Failed to retrieve Content Type with Inode '%s': %s",
                                                typeMap.get(INODE_COLUMN), getErrorMessage(e)), e))
                                .getOrNull())
                        .filter(Objects::nonNull)
                        .collect(Collectors.toList());
            } else {
                queryResults = new DbContentTypeTransformer(dc.loadObjectResults()).asList();
            }

            // Before merging the DB page, note whether any ensure item was already added (STEP 1).
            // Without ensure items, the DB page is the authoritative ordering and must not be
            // re-sorted in Java (see STEP 4).
            final boolean ensureItemsMerged = !result.isEmpty();

            // STEP 3: Merge UNION query results with ensure types, avoiding duplicates
            for (ContentType ct : queryResults) {
                // Skip if already included from ensure parameter
                if (!includedIds.contains(ct.inode()) && !includedIds.contains(ct.id())) {
                    result.add(ct);
                    if (result.size() >= effectiveLimit) {
                        break;
                    }
                }
            }

            // STEP 4: Re-sort in Java ONLY when ensure items were merged, to interleave them with
            // the DB page under the requested order. Without ensure items the DB already returned
            // the page globally ordered (authoritative); re-sorting here would break orderby
            // columns the comparator does not model (e.g. sort_order), which is exactly what the
            // DB ordering handles correctly.
            if (ensureItemsMerged && !result.isEmpty()) {
                result.sort(createContentTypeComparator(orderByForComparator));
            }

            Logger.debug(this, () -> String.format("Final result size: %d (limit: %d)", result.size(), effectiveLimit));

            return result;

        } catch (Exception e) {
            throw new DotDataException("Failed to search multiple content types: " + e.getMessage(), e);
        }
    }

    /**
     * Extracts the orderBy parameter with direction preserved for use in the comparator.
     * Since sanitizeSortBy() strips the direction, we need to reconstruct it from the original orderBy.
     *
     * @param originalOrderBy The original orderBy parameter (e.g., "name asc", "mod_date desc")
     * @param sanitizedOrderBy The sanitized orderBy (field name only, e.g., "name", "mod_date")
     * @return The orderBy string with direction preserved (e.g., "name asc", "mod_date desc")
     */
    String extractOrderByForComparator(final String originalOrderBy, final String sanitizedOrderBy) {
        if (originalOrderBy == null || originalOrderBy.trim().isEmpty()) {
            return sanitizedOrderBy;
        }

        final String lowerOrderBy = originalOrderBy.trim().toLowerCase();
        final boolean isDescending = lowerOrderBy.contains("desc") || lowerOrderBy.startsWith("-");
        final boolean isAscending = lowerOrderBy.contains("asc");

        if (isDescending) {
            return sanitizedOrderBy + " desc";
        } else if (isAscending) {
            return sanitizedOrderBy + " asc";
        } else {
            // Default to ascending if no direction specified
            return sanitizedOrderBy + " asc";
        }
    }

    /**
     * Columns projected by the multi-type UNION subselect (see
     * {@link ContentTypeSql#SELECT_ALL_STRUCTURE_FIELDS}). Only these may be referenced by the
     * wrapping {@code ORDER BY}; anything else (e.g. whitelisted-but-unprojected values such as
     * {@code title} or {@code keywords}) would produce invalid SQL and falls back to the default.
     */
    private static final Set<String> ORDERABLE_UNION_COLUMNS = Set.of(
            "inode", "owner", "idate", "name", "description", "default_structure", "page_detail",
            "structuretype", "system", "fixed", "velocity_var_name", "url_map_pattern", "host",
            "folder", "expire_date_var", "publish_date_var", "mod_date", "icon",
            "marked_for_deletion", "sort_order", "metadata");

    /**
     * Subset of {@link #ORDERABLE_UNION_COLUMNS} that the Java comparator sorts case-insensitively;
     * the SQL {@code lower()}s these so the DB order matches the comparator when ensure items are
     * merged.
     */
    private static final Set<String> CASE_INSENSITIVE_ORDER_COLUMNS = Set.of(
            "name", "velocity_var_name", "description");

    /**
     * Builds the multi-type UNION's SQL {@code ORDER BY} body. The clause is applied to the query
     * that wraps the UNION, so it may use expressions such as {@code lower(name)}.
     * <ul>
     *     <li>Direction is parsed from a trailing {@code asc}/{@code desc} <b>or</b> a leading
     *     {@code -} shorthand (both forms {@link com.dotmarketing.common.util.SQLUtil#sanitizeSortBy}
     *     can emit); the {@code -} form is mapped to {@code desc} rather than left as invalid SQL.</li>
     *     <li>The sort column must be one projected by the subselect. Whitelisted values that are
     *     not real structure columns (e.g. {@code title}, {@code keywords}, {@code page_url}), SQL
     *     functions, or multi-column expressions fall back to the default {@code name} ordering
     *     instead of emitting invalid SQL (pre-fix, cache mode simply skipped SQL ordering).</li>
     *     <li>String columns (name, velocity var name, description) are {@code lower()}-ed so the
     *     DB order matches the case-insensitive Java comparator used when ensure items are merged.</li>
     *     <li>A trailing {@code inode} key keeps a stable total order across pages.</li>
     * </ul>
     *
     * @param sanitizedOrderBy The already-sanitized order-by (e.g. "name", "name desc", "-name").
     * @return The SQL order-by body (without the leading {@code order by} keyword).
     */
    private String buildUnionOrderBy(final String sanitizedOrderBy) {
        String work = sanitizedOrderBy == null ? "" : sanitizedOrderBy.trim();

        // Direction: leading "-" shorthand or trailing " asc"/" desc".
        boolean descending = false;
        if (work.startsWith("-")) {
            descending = true;
            work = work.substring(1).trim();
        }
        final String lower = work.toLowerCase();
        if (lower.endsWith(" desc")) {
            descending = true;
            work = work.substring(0, work.length() - " desc".length()).trim();
        } else if (lower.endsWith(" asc")) {
            work = work.substring(0, work.length() - " asc".length()).trim();
        }

        final String requestedColumn = work;
        final String normalized = com.dotcms.contenttype.util.ContentTypeFieldNames
                .normalize(requestedColumn).toLowerCase();
        final String direction = descending ? " desc" : "";

        final String orderColumn;
        if (ORDERABLE_UNION_COLUMNS.contains(normalized)) {
            orderColumn = CASE_INSENSITIVE_ORDER_COLUMNS.contains(normalized)
                    ? "lower(" + normalized + ")"
                    : normalized;
        } else {
            // Not a column projected by the subselect (function, multi-column expression, or a
            // whitelisted-but-unprojected value). Fall back to the default name ordering instead
            // of emitting invalid SQL.
            Logger.debug(this, () -> "Unsupported multi-type order-by '" + requestedColumn
                    + "', falling back to name");
            orderColumn = "lower(" + com.dotcms.contenttype.util.ContentTypeFieldNames.NAME + ")";
        }

        return orderColumn + direction + ", " + INODE_COLUMN;
    }

    /**
     * Creates a comparator for sorting ContentType objects based on the orderBy parameter.
     * Uses rule-based field name normalization from ContentTypeFieldNames for consistency.
     * Supports sorting by: name, variable, velocity_var_name, mod_date, description.
     *
     * @param orderBy The orderBy parameter (e.g., "name", "name desc", "modDate asc")
     * @return A comparator for ContentType objects
     */
    java.util.Comparator<ContentType> createContentTypeComparator(final String orderBy) {
        if (orderBy == null || orderBy.trim().isEmpty()) {
            return java.util.Comparator.comparing(ct -> ct.name() != null ? ct.name().toLowerCase() : "",
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));
        }

        // Parse orderBy to extract field and direction
        final String[] parts = orderBy.trim().toLowerCase().split("\\s+");
        final String field = com.dotcms.contenttype.util.ContentTypeFieldNames.normalize(parts[0]);
        final boolean descending = parts.length > 1 && "desc".equals(parts[1]);

        // Create base comparator based on normalized field name
        final java.util.Comparator<ContentType> comparator = createFieldComparator(field);

        // Reverse if descending
        return descending ? comparator.reversed() : comparator;
    }

    /**
     * Creates a comparator for a specific ContentType field.
     * Field name should already be normalized via ContentTypeFieldNames.normalize().
     *
     * @param normalizedField The normalized database field name (e.g., "mod_date", "velocity_var_name")
     * @return A comparator for the specified field
     */
    private java.util.Comparator<ContentType> createFieldComparator(final String normalizedField) {
        switch (normalizedField) {
            case com.dotcms.contenttype.util.ContentTypeFieldNames.NAME:
                return java.util.Comparator.comparing(
                    ct -> ct.name() != null ? ct.name().toLowerCase() : "",
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));

            case com.dotcms.contenttype.util.ContentTypeFieldNames.VELOCITY_VAR_NAME:
                return java.util.Comparator.comparing(
                    ct -> ct.variable() != null ? ct.variable().toLowerCase() : "",
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));

            case com.dotcms.contenttype.util.ContentTypeFieldNames.MOD_DATE:
                return java.util.Comparator.comparing(
                    ContentType::modDate,
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));

            case com.dotcms.contenttype.util.ContentTypeFieldNames.DESCRIPTION:
                return java.util.Comparator.comparing(
                    ct -> ct.description() != null ? ct.description().toLowerCase() : "",
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));

            case ContentTypeFactory.SORT_ORDER_COLUMN:
                return java.util.Comparator.comparingInt(ContentType::sortOrder);

            default:
                // Unknown field: warn (not debug) so a silent fall-through to name is visible, then
                // default to name to preserve a deterministic order.
                Logger.warn(this, "Unsupported field for Content Type comparator: '" + normalizedField
                        + "'; defaulting to name ordering");
                return java.util.Comparator.comparing(
                    ct -> ct.name() != null ? ct.name().toLowerCase() : "",
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));
        }
    }

 private void dbUpdateModDate(ContentType type) throws DotDataException{
	 DotConnect dc = new DotConnect();
	 dc.setSQL(ContentTypeSql.UPDATE_TYPE_MOD_DATE_BY_INODE);
	 dc.addParam(type.modDate());
	 dc.addParam(type.id());
	 dc.loadResult();
 }


    /**
     * {@inheritDoc}
     * @param type
     * @throws DotDataException
     */
   @Override
   public void markForDeletion(ContentType type) throws DotDataException {
       final DotConnect dotConnect = new DotConnect();
       dotConnect.setSQL(ContentTypeSql.MARK_FOR_DELETION);
       dotConnect.addParam(type.inode());
       dotConnect.loadResult();
       evictWritten(type);
    }

    /**
     * Evicts a content type this factory has just written from the cache and, inside a
     * transaction, records the write, so the type is read from the database until the transaction
     * commits and is evicted again once it has, see {@link WrittenInTransaction}.
     *
     * @param type the {@link ContentType} that was written
     */
    private void evictWritten(final ContentType type) {
        cache.remove(type);
        if (type != null) {
            HibernateUtil.getOrAddSyncCommitListener(WrittenInTransaction.LISTENER_TAG,
                    () -> new WrittenInTransaction(cache)).ifPresent(written -> written.add(type));
        }
    }

    /**
     * The content types written in the current transaction.
     * <p>
     * Every write evicts the type from the shared cache before the transaction commits. Another
     * thread that reads the type in that window gets the previous committed row from the database
     * and puts it back in the cache. A cache-first read later in the same transaction (the value a
     * save returns, or the type a REST endpoint answers with) would then return the type as it was
     * before the write. So while the transaction is open, reads of these types skip the shared
     * cache: they are read from the database inside the transaction and kept here until the next
     * write of the same type. After the commit the types are evicted again, on the committing
     * thread before the commit returns, so an entry another thread cached before the commit does
     * not outlive it. A reader that read the old row before the commit and caches it after this
     * eviction can still leave a stale entry; the cache administrator's own after-commit flushes
     * cover that case as before.
     * <p>
     * There is one instance per transaction, registered as a synchronous commit listener by the
     * first write. A rollback discards it with the transaction's other listeners; nothing it read
     * was put in the shared cache, so nothing needs undoing.
     * <p>
     * A transaction ended through {@code DbConnectionFactory.closeAndCommit} does not clear the
     * commit listeners, and {@code DbConnectionFactory.startTransactionIfNeeded} or
     * {@code DbConnectionFactory.setAutoCommit(false)} start one without clearing them, so a
     * record can still be registered when a later transaction starts on the same thread. The
     * record therefore remembers the connection of the transaction it belongs to: it is ignored on
     * any other connection, and the first write on another connection starts it over. A
     * transaction committed or rolled back directly on the JDBC connection and then restarted on
     * that same connection, without going through {@link HibernateUtil}, is not detected.
     */
    private static final class WrittenInTransaction implements Runnable {

        private static final String LISTENER_TAG = WrittenInTransaction.class.getName();

        private final ContentTypeCache2 cache;
        private final Map<String, ContentType> written = new HashMap<>();
        private final Map<String, ContentType> readBack = new HashMap<>();
        private Connection connection;

        private WrittenInTransaction(final ContentTypeCache2 cache) {
            this.cache = cache;
            this.connection = DbConnectionFactory.getConnection();
        }

        /**
         * Returns the current transaction's record of written types, if it has written any.
         * <p>
         * A record can outlive its transaction on a pooled thread, see the class description, so
         * it is only used while a transaction is open on the connection it was recorded on. These
         * checks run only when a record exists, so a thread that has written nothing pays one map
         * lookup.
         *
         * @return the record, empty outside a transaction, before the first write, or when the
         * registered record belongs to an earlier transaction
         */
        static Optional<WrittenInTransaction> current() {
            return HibernateUtil.<WrittenInTransaction>getSyncCommitListener(LISTENER_TAG)
                    .filter(record -> DbConnectionFactory.inTransaction()
                            && record.belongsToCurrentTransaction());
        }

        /**
         * Tells whether this record was made in the transaction open on the thread's connection.
         * The connection wrappers compare by the pooled connection they wrap, and the pool hands
         * out a new connection object on every checkout, so a connection closed at the end of an
         * earlier transaction never equals the current one.
         *
         * @return true when the record belongs to the current transaction
         */
        private boolean belongsToCurrentTransaction() {
            return this.connection.equals(DbConnectionFactory.getConnection());
        }

        /**
         * Records a write of the type and drops any copy read back before it. When the record is
         * left over from an earlier transaction, what it holds is discarded first and it is bound
         * to the current one. Only called inside a transaction.
         *
         * @param type the {@link ContentType} that was written
         */
        void add(final ContentType type) {
            if (!belongsToCurrentTransaction()) {
                this.written.clear();
                this.readBack.clear();
                this.connection = DbConnectionFactory.getConnection();
            }
            keys(type).forEach(key -> {
                this.written.put(key, type);
                this.readBack.remove(key);
            });
        }

        /**
         * Tells whether this transaction wrote the type with the given id, inode or variable name.
         *
         * @param idOrVar the id, inode or variable name
         * @return true when the transaction wrote it
         */
        boolean wrote(final String idOrVar) {
            return idOrVar != null && this.written.containsKey(idOrVar.toLowerCase());
        }

        /**
         * Returns the copy of a written type read from the database since its last write.
         *
         * @param idOrVar the id, inode or variable name
         * @return the copy, or null when it has to be read again
         */
        ContentType readBack(final String idOrVar) {
            return this.readBack.get(idOrVar.toLowerCase());
        }

        /**
         * Keeps a written type as read from the database, for later reads in this transaction.
         *
         * @param type the {@link ContentType} read from the database
         */
        void rememberReadBack(final ContentType type) {
            keys(type).forEach(key -> this.readBack.put(key, type));
        }

        /**
         * Evicts every written type from the cache once the transaction has committed. A failure
         * is logged rather than thrown: the write has already committed, and an exception here
         * would report it to the caller as failed.
         * <p>
         * Synchronous commit listeners run inside a new local transaction, where the cache
         * administrator would register another round of after-commit flushes for each removal;
         * the in-transaction removals already scheduled those. Listeners are disabled while
         * evicting, so the cache administrator runs each flush at once instead of registering
         * it: each key is removed (and broadcast to the cluster) twice, right away, and nothing
         * is left to run after this local transaction commits.
         */
        @Override
        public void run() {
            final TransactionListenerStatus status = HibernateUtil.getTransactionListenersStatus();
            HibernateUtil.setTransactionListenersStatus(TransactionListenerStatus.DISABLED);
            try {
                new HashSet<>(this.written.values()).forEach(type -> {
                    try {
                        this.cache.remove(type);
                    } catch (final RuntimeException e) {
                        Logger.warn(ContentTypeFactoryImpl.class, String.format(
                                "Unable to evict content type '%s' from the cache after commit: %s",
                                type.id(), e.getMessage()), e);
                    }
                });
            } finally {
                HibernateUtil.setTransactionListenersStatus(status);
            }
        }

        /**
         * Returns the lower-cased id and variable name the type can be looked up by.
         *
         * @param type the {@link ContentType}
         * @return its lookup keys
         */
        private static Set<String> keys(final ContentType type) {
            final Set<String> keys = new HashSet<>();
            if (type.id() != null) {
                keys.add(type.id().toLowerCase());
            }
            if (type.variable() != null) {
                keys.add(type.variable().toLowerCase());
            }
            return keys;
        }
    }

}

package com.dotmarketing.util;

import com.dotcms.business.WrapInTransaction;
import com.dotcms.contenttype.model.field.JSONField;
import com.dotcms.contenttype.model.field.LegacyFieldTypes;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.KeyValueContentType;
import com.dotcms.content.model.type.AbstractCheckBoxFieldType;
import com.dotcms.content.model.type.AbstractCustomFieldType;
import com.dotcms.content.model.type.AbstractStoryBlockFieldType;
import com.dotcms.content.model.type.AbstractTextAreaType;
import com.dotcms.content.model.type.AbstractWysiwygType;
import com.dotcms.content.model.type.hidden.AbstractHiddenFieldType;
import com.dotcms.content.model.type.radio.AbstractRadioFieldType;
import com.dotcms.content.model.type.select.AbstractMultiSelectFieldType;
import com.dotcms.content.model.type.select.AbstractSelectFieldType;
import com.dotcms.content.model.type.text.AbstractTextFieldType;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.Inode;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.cache.FieldsCache;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.structure.factories.StructureFactory;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.portlets.structure.model.Structure;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.liferay.util.FileUtil;
import java.io.File;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import com.dotcms.repackage.net.sf.hibernate.HibernateException;

/**
 * This class provides access to utility methods that will search the database
 * for data inconsistencies and fix/remove the incorrect data to ensure dotCMS
 * works as expected.
 * 
 * @author root
 * @since Mar 22, 2012
 *
 */
public class MaintenanceUtil {

	/**
	 * JSON field types whose string value lived in the contentlet table's text and text_area columns before
	 * contentlets were stored as JSON. Search and replace changes these and nothing else in
	 * {@code contentlet_as_json}: binaries, constants, dates, numbers, tags, categories and key/values are left alone,
	 * and so are image and file fields, whose value is the identifier of another asset.
	 */
	private static final List<String> CONTENTLET_JSON_TEXT_TYPES = List.of(
			AbstractTextFieldType.TYPENAME, AbstractTextAreaType.TYPENAME, AbstractWysiwygType.TYPENAME,
			AbstractStoryBlockFieldType.TYPENAME, AbstractCustomFieldType.TYPENAME,
			AbstractHiddenFieldType.TYPENAME, AbstractRadioFieldType.TYPENAME, AbstractSelectFieldType.TYPENAME,
			AbstractMultiSelectFieldType.TYPENAME, AbstractCheckBoxFieldType.TYPENAME);

	/** Story Block attributes that hold text or a link, the only attributes search and replace changes. */
	private static final Set<String> STORY_BLOCK_TEXT_ATTRIBUTES = Set.of("href", "src", "alt", "title");

	/** Matches an entry {@code f} of {@code contentlet_as_json -> 'fields'} whose value search and replace may change. */
	private static final String JSON_TEXT_FIELD_CONDITION = "jsonb_typeof(f.value -> 'value') = 'string' AND f.value ->> 'type' IN ("
			+ CONTENTLET_JSON_TEXT_TYPES.stream().map(type -> "'" + type + "'").collect(Collectors.joining(",")) + ")";

	/**
	 * Keeps a contentlet {@code UPDATE} on working versions, the same rows the text and text_area columns update
	 * changes. A live version is changed only when it is also the working version; a published version with a newer
	 * draft keeps its text until the draft is published.
	 */
	private static final String WORKING_CONTENTLET_CONDITION = "contentlet.inode = (SELECT working_inode FROM contentlet_version_info cvi "
			+ "WHERE (cvi.working_inode = contentlet.inode OR cvi.live_inode = contentlet.inode))";

	/**
	 * System fields of the built-in types and unique fields. The value of a key/value type, such as a Language
	 * Variable, is plain text that the text_area update always changed, so it is not one of them. Parameters: true,
	 * the key/value base type, the value field variable, true.
	 */
	private static final String FIND_SYSTEM_AND_UNIQUE_FIELDS_SQL =
			"SELECT field.structure_inode, field.velocity_var_name FROM field "
					+ "JOIN structure ON structure.inode = field.structure_inode "
					+ "WHERE (field.fixed = ? AND NOT (structure.structuretype = ? AND field.velocity_var_name = ?)) "
					+ "OR field.unique_ = ?";

	/** JSON fields, under their current or legacy type name. Parameters: both type names. */
	private static final String FIND_JSON_FIELDS_SQL =
			"SELECT structure_inode, velocity_var_name FROM field WHERE field_type = ? OR field_type = ?";

	/** Counts the working contentlet versions stored as JSON. */
	private static final String COUNT_WORKING_CONTENTLETS_STORED_AS_JSON_SQL =
			"SELECT COUNT(*) AS total FROM contentlet WHERE contentlet.contentlet_as_json IS NOT NULL AND "
					+ WORKING_CONTENTLET_CONDITION;

	/** Contentlet versions read per page by the {@code contentlet_as_json} search and replace. */
	private static final int CONTENTLET_JSON_PAGE_SIZE = 500;

	/**
	 * PostgreSQL query for one page of working contentlet versions whose {@code contentlet_as_json} holds the
	 * text in a field search and replace may change. Pages are keyed by inode. Parameters: text to find, last inode read.
	 */
	private static final String FIND_CONTENTLETS_WITH_TEXT_IN_JSON_SQL =
			"SELECT contentlet.inode, contentlet.identifier, contentlet.structure_inode, "
					+ "(contentlet.contentlet_as_json -> 'fields')::text AS fields FROM contentlet "
					+ "WHERE jsonb_typeof(contentlet.contentlet_as_json -> 'fields') = 'object' "
					+ "AND EXISTS (SELECT 1 FROM jsonb_each(contentlet.contentlet_as_json -> 'fields') AS f WHERE "
					+ JSON_TEXT_FIELD_CONDITION + " AND strpos(f.value ->> 'value', ?) > 0) "
					+ "AND " + WORKING_CONTENTLET_CONDITION + " "
					+ "AND contentlet.inode > ? ORDER BY contentlet.inode LIMIT " + CONTENTLET_JSON_PAGE_SIZE;

	/**
	 * Replaces the value of one field in a contentlet version's {@code contentlet_as_json}, only if it still holds the
	 * value that was read. Parameters: field variable, new value, inode, field variable, value read.
	 */
	private static final String UPDATE_CONTENTLET_JSON_FIELD_SQL =
			"UPDATE contentlet SET contentlet_as_json = jsonb_set(contentlet_as_json, ARRAY['fields', ?::text, 'value'], to_jsonb(?::text)) "
					+ "WHERE inode = ? AND contentlet_as_json -> 'fields' -> ?::text ->> 'value' = ?";

	/** Story Block and JSON field documents are read and written with numbers kept exactly as stored. */
	private static final ObjectMapper JSON_DOCUMENT_MAPPER = new ObjectMapper()
			.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
			.setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));

	/**
	 * Use to delete the velocity static store
	 */
	public static void deleteStaticFileStore(){
		deleteStaticFileStore(false);
		deleteStaticFileStore(true);
	}

	/**
	 * Use to delete the velocity static store either working or live
	 * @param live
	 */
	public static void deleteStaticFileStore(boolean live){
		String realPath = "";

		String velocityRootPath = ConfigUtils.getDynamicVelocityPath();

		if(live){
			realPath = velocityRootPath + File.separator + "live";
		}
		else{
			realPath = velocityRootPath + File.separator + "working";
		}
		File file = new File(realPath);
		if (file.isDirectory())	{
			FileUtil.deltree(file, false);
			Logger.debug(MaintenanceUtil.class,"The directory " + realPath + " has been deleted");
		}else{
			Logger.error(MaintenanceUtil.class,file.getPath() + " is not a directory");
		}
	}

	public static void deleteMenuCache(){
		String velocityRootPath =ConfigUtils.getDynamicVelocityPath();
		File file = new File(velocityRootPath + File.separator + "menus");
		if (file.isDirectory())	{
			FileUtil.deltree(file, false);
			Logger.debug(MaintenanceUtil.class,() -> "The directory " + file.getPath() + " has been deleted");
		}else{
			Logger.error(MaintenanceUtil.class,file.getPath() + " is not a directory");
		}
		CacheLocator.getNavToolCache().clearCache();
	}


	public static int cleanMultiTreeTable(){
		final String countSQL = "select count(*) as count from multi_tree t";
		final String deleteChildFromSQL ="delete from multi_tree where child not in (select i.id from identifier i)";
		final String deleteParent1FromSQL ="delete from multi_tree where parent1 not in (select i.id from identifier i)";
		final String deleteParent2FromSQL ="delete from multi_tree where parent2 not in (select i.id from identifier i)";
		DotConnect dc = new DotConnect();
		dc.setSQL(countSQL);
		List<HashMap<String, String>> result=null;
		int before = 0;
		try {
			result = dc.getResults();
			before = Integer.parseInt(result.get(0).get("count"));
			dc.setSQL(deleteChildFromSQL);
			dc.getResult();
			dc.setSQL(deleteParent1FromSQL);
			dc.getResult();
			dc.setSQL(deleteParent2FromSQL);
			dc.getResult();
			dc.setSQL(countSQL);
			result = dc.getResults();
		} catch (Exception e) {
			Logger.error(MaintenanceUtil.class, e.getMessage(), e);
		}
		int after = Integer.parseInt(result.get(0).get("count"));
		return before - after;
	}

	public static int deleteAllAssetsWithNoIdentifier(){
		int count = 0;
		count += deleteContentletsWithNoIdentifier();
		count += deleteContainersWithNoIdentifier();
		count += deleteLinksWithNoIdentifier();
		count += deleteTemplatesWithNoIdentifier();
		return count;
	}

	public static void cleanInodeTableData()throws DotDataException{
		Map map = new HashMap();
		try {
			//Including Identifier.class because it is not mapped with Hibernate anymore
			map.put(Identifier.class, null);
			map.putAll(HibernateUtil.getSession().getSessionFactory().getAllClassMetadata());

		} catch (HibernateException e) {
			throw new DotDataException(e.getMessage(),e);
		}
		Iterator it = map.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry pairs = (Map.Entry) it.next();
			Class x = (Class) pairs.getKey();
			if (!x.equals(Inode.class)){
				Object o;
				try {
					o = x.getDeclaredConstructor().newInstance();
				} catch (Exception e) {
					Logger.debug(MaintenanceUtil.class,"Unable to instaniate object", e);
					continue;
				}
				if(o instanceof Inode){
					Inode i = (Inode)o;
					String type = i.getType();
					String tableName = ((com.dotcms.repackage.net.sf.hibernate.persister.AbstractEntityPersister)map.get(x)).getTableName();
					cleanInodeTableData(tableName, type);
				}
			}
		}
		it = map.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry pairs = (Map.Entry) it.next();
			Class x = (Class) pairs.getKey();
			if (!x.equals(Inode.class)){
				Object o;
				try {
					o = x.getDeclaredConstructor().newInstance();
				} catch (Exception e) {
					Logger.debug(MaintenanceUtil.class,"Unable to instaniate object", e);
					continue;
				}
				if(o instanceof Inode){
					Inode i = (Inode)o;
					String type = i.getType();
					String tableName = ((com.dotcms.repackage.net.sf.hibernate.persister.AbstractEntityPersister)map.get(x)).getTableName();
					removeOphanedInodes(tableName, type);
				}
			}
		}
	}

	/**
	 * Will update inode type column in db
	 * @return
	 */
	public static void cleanInodeTableData(String tableName, String inodeType){
		String sql = "update inode set type = ? where inode in " +
					 "(select inode from " + tableName + ") and type <> ?";
		String inodesToDeleteSql = "select inode from inode where type = ? and inode not in " +
									"(select inode from " + tableName + ")";
		String deleteSQL = "delete from inode where type = ? and inode not in " +
							"(select inode from " + tableName + ")";
		DotConnect dc = new DotConnect();
		dc.setSQL(sql);
		dc.addParam(inodeType);
		dc.addParam(inodeType);
		dc.getResult();
	}

	protected static int cleanPermissionReferences(List<String> inodes, int offset) {
		final String BASE_DELETE_ASSETID="delete from permission where inode_id in (";
		DotConnect dc = new DotConnect();
		StringBuffer deletePermissionAssetConSQL = new StringBuffer(BASE_DELETE_ASSETID);
		int i = 0;
		List<String> inodesAux =  new ArrayList<>();
		boolean first = true;
		for (String inode : inodes) {
			inodesAux.add(inode);
			if(!first){
				deletePermissionAssetConSQL.append("," +"'"+ inode+"'");
			}else{
				deletePermissionAssetConSQL.append("'"+inode+"'");
			}
			first = false;
			 if((i % offset) == 0 && i != 0)
			 {
				 deletePermissionAssetConSQL.append(")");
				 dc.setSQL(deletePermissionAssetConSQL.toString());
				 dc.getResult();
				 deletePermissionAssetConSQL  = new StringBuffer(BASE_DELETE_ASSETID);
				 inodesAux.clear();
				 first = true;
			 }
			 i++;
		}


		if(!(inodes.size() % offset == 0) && inodesAux.size()>0)
		{
		  deletePermissionAssetConSQL.append(")");
		  dc.setSQL(deletePermissionAssetConSQL.toString());
		  dc.getResult();
		}
		return 0;
	}
	
	/**
	 * Will update inode type column in db
	 * @return
	 */
	public static void removeOphanedInodes(String tableName, String inodeType){
		String inodesToDeleteSql = "select inode from inode where type = ? and inode not in " +
									"(select inode from " + tableName + ")";
		String deleteSQL = "delete from inode where type = ? and inode not in " +
							"(select inode from " + tableName + ")";
		DotConnect dc = new DotConnect();

		dc.setSQL(inodesToDeleteSql);
		dc.addParam(inodeType);
		List<HashMap<String, String>> results =null;
		try {
			results = dc.getResults();
		} catch (DotDataException e) {
			Logger.error(MaintenanceUtil.class,e.getMessage(), e);
		}
		List<String> inodesToDelete = new ArrayList<>();
		for (HashMap<String, String> r : results) {
			inodesToDelete.add(r.get("inode"));
		}

		cleanInodesFromTree(inodesToDelete, 500);
		cleanPermissionReferences(inodesToDelete, 500);

		dc.setSQL(deleteSQL);
		dc.addParam(inodeType);
		if(tableName.contains("event")){
			Logger.debug(MaintenanceUtil.class,inodeType);
		}
		dc.getResult();
	}

	/**
	 * Delete from db all content with no identifier.  It will try to update identifiers from tree table first though
	 */
	public static int deleteContentletsWithNoIdentifier(){
		return deleteAssetsWithNoIdentifier("contentlet");
	}

	/**
	 * Delete from db all content with no identifier.  It will try to update identifiers from tree table first though
	 */
	public static int deleteContainersWithNoIdentifier(){
		return deleteAssetsWithNoIdentifier(Inode.Type.CONTAINERS.getTableName());
	}

	/**
	 * Delete from db all content with no identifier.  It will try to update identifiers from tree table first though
	 */
	public static int deleteHTMLPagesWithNoIdentifier(){
		return deleteAssetsWithNoIdentifier("htmlpage");
	}

	/**
	 * Delete from db all content with no identifier.  It will try to update identifiers from tree table first though
	 */
	public static int deleteLinksWithNoIdentifier(){
		return deleteAssetsWithNoIdentifier("links");
	}

	/**
	 * Delete from db all content with no identifier.  It will try to update identifiers from tree table first though
	 */
	public static int deleteTemplatesWithNoIdentifier(){
		return deleteAssetsWithNoIdentifier("template");
	}

	/**
	 * Will delete all content where the structure =0 or the structure doesn't exist
	 */
	public static int deleteContentletsWithNoStructure(){
		final String countSQL = "select count(*) as count from contentlet t";
		String selectSQL = "select inode from contentlet where structure_inode not in (select inode from structure)";
		DotConnect dc = new DotConnect();
		dc.setSQL(countSQL);
		List<HashMap<String, String>> result =null;
		int before = 0;
		try {
			result = dc.getResults();
			before = Integer.parseInt(result.get(0).get("count"));
			dc.setSQL(selectSQL);
			List<HashMap<String, String>> results =  dc.getResults();
			List<String> inodesToClean = new ArrayList<>();
			boolean runDelete = false;
			for (HashMap<String, String> r : results) {
				inodesToClean.add(r.get("inode"));
				runDelete = true;
			}
			if(runDelete){
				deleteAssets(inodesToClean, "contentlet", 500);
			}
			dc.setSQL(countSQL);
			result = dc.getResults();
		} catch (Exception e) {
			Logger.error(MaintenanceUtil.class,e.getMessage(), e);
		}
		int after = Integer.parseInt(result.get(0).get("count"));
		return before - after;
	}

	public static void flushCache(){
		DotCacheAdministrator cache = CacheLocator.getCacheAdministrator();
		cache.flushAll();
	}

	public static void deleteAssets(List<String> inodes, String tableName, int offset){
		if(inodes == null || inodes.size() < 1){
			return;
		}
		DotConnect dc = new DotConnect();
		StringBuffer deleteInodeSQL = new StringBuffer("delete from inode where inode in (");
		StringBuffer deleteConSQL = new StringBuffer("delete from " + tableName + " where inode in (");
		List<String> inodesAux =  new ArrayList<>();
		int i = 0;
		boolean first = true;
		for (String inode : inodes) {
			inodesAux.add(inode);
			if(!first){
				deleteInodeSQL.append("," +"'"+ inode+"'");
				deleteConSQL.append("," + "'"+inode+"'");
			}else{
				deleteInodeSQL.append("'"+inode+ "'");
				deleteConSQL.append("'"+inode+ "'");
			}
			first = false;

		 if((i % offset) == 0 && i != 0)
		 {
			 deleteInodeSQL.append(")");
			 deleteConSQL.append(")");
			 dc.setSQL(deleteConSQL.toString());
			 dc.getResult();
			 cleanInodesFromTree(inodes, offset);
			 dc.setSQL(deleteInodeSQL.toString());
			 dc.getResult();
			 deleteInodeSQL = new StringBuffer("delete from inode where inode in (");
			 deleteConSQL = new StringBuffer("delete from " + tableName + " where inode in (");
			 inodesAux.clear();
			 first = true;
		 }
		 i++;

		}
		if(!(inodes.size() % offset == 0) && inodesAux.size()>0)
		{
			deleteInodeSQL.append(")");
			deleteConSQL.append(")");
			dc.setSQL(deleteConSQL.toString());
			dc.getResult();
			cleanInodesFromTree(inodes, offset);
			dc.setSQL(deleteInodeSQL.toString());
			dc.getResult();
		}
	}

	/**
	 * Use to delete rows from tree containing a collection of inodes.
	 * Usually need to use this to delete tree records because of the foreign key to inode
	 * @param inodes
	 */
	public static void cleanInodesFromTree(List<String> inodes, int offset){
		DotConnect dc = new DotConnect();
		StringBuffer deleteTreeChildConSQL = new StringBuffer("delete from tree where child in (");
		StringBuffer deleteTreeParentConSQL = new StringBuffer("delete from tree where parent in (");
		int i = 0;
		List<String> inodesAux =  new ArrayList<>();
		boolean first = true;
		for (String inode : inodes) {
			inodesAux.add(inode);
			if(!first){
				deleteTreeChildConSQL.append("," +"'"+ inode+"'");
				deleteTreeParentConSQL.append("," +"'"+inode+"'");
			}else{
				deleteTreeChildConSQL.append("'"+inode+"'");
				deleteTreeParentConSQL.append("'"+inode+"'");
			}
			first = false;
			 if((i % offset) == 0 && i != 0)
			 {
				 deleteTreeChildConSQL.append(")");
				 deleteTreeParentConSQL.append(")");
				 dc.setSQL(deleteTreeChildConSQL.toString());
				 dc.getResult();
				 dc.setSQL(deleteTreeParentConSQL.toString());
				 dc.getResult();
				 deleteTreeChildConSQL  = new StringBuffer("delete from tree where child in (");
				 deleteTreeParentConSQL = new StringBuffer("delete from tree where parent in (");
				 inodesAux.clear();
				 first = true;
			 }
			 i++;
		}


		if(!(inodes.size() % offset == 0) && inodesAux.size()>0)
		{
		  deleteTreeChildConSQL.append(")");
		  deleteTreeParentConSQL.append(")");
		  dc.setSQL(deleteTreeChildConSQL.toString());
		  dc.getResult();
		  dc.setSQL(deleteTreeParentConSQL.toString());
		  dc.getResult();
		}
	}

	/**
	 * Will replace text in the DB within the following tables, in the working version of each versionable asset. A live
	 * version is changed when it is also the working version; a published version with a newer draft is left as is.
	 * NOTE: This is intended to replace code so we only go after columns/tables that could have HTML or Velocity code in them.
	 * Contentlet - text and text_area columns, and the text values of the {@code contentlet_as_json} column
	 * Containers - code,pre_loop and post_loop
	 * Template - body
	 * Field - field_values for the widget code
	 * Link - url
	 * Contentlets whose JSON was changed are queued for reindexing. Callers still have to flush the caches.
	 *
	 * @param textToSearchFor - Cannot be NULL or Empty String
	 * @param textToReplaceWith - Cannot be NULL
	 *
	 * @return boolean if the method found errors.  It will catch DB errors so that the replace will run everywhere it can.
	 * Invalid arguments change nothing and count as an error.
	 */
	public static boolean DBSearchAndReplace(String textToSearchFor, String textToReplaceWith){
		boolean hasErros = false;
		if(!UtilMethods.isSet(textToSearchFor)){
			Logger.debug(MaintenanceUtil.class, "Returning because text to search for is null or empty");
			return true;
		}
		if(textToReplaceWith == null){
			Logger.debug(MaintenanceUtil.class, "Returning because text to replace is null");
			return true;
		}
		DotConnect dc = new DotConnect();
		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE COLUMNS text[1-25] ON THE CONTENTLET TABLE");
		int count = 1;		
		StringBuilder SQL = new StringBuilder("UPDATE contentlet SET ");
		while(count<26){
			if(count>1){
				SQL.append(",");
			}
			if(DbConnectionFactory.isMsSql()){
				SQL.append("text" + count + " = replace(cast(text" + count + " as nvarchar(max)),?,?)");
			}else{
				SQL.append("text" + count + " = replace(text" + count + ",?,?)");
			}
			count++;
		}

		dc.setSQL(SQL.toString() + " WHERE contentlet.inode = (SELECT working_inode FROM contentlet_version_info cvi WHERE (cvi.working_inode = contentlet.inode OR cvi.live_inode =contentlet.inode)) ");
		count = 1;
		while(count<26){
			dc.addParam(textToSearchFor);
			dc.addParam(textToReplaceWith);
			count++;
		}
		try{
			dc.loadResult();
		} catch (DotDataException e) {
			hasErros = true;
			Logger.error(MaintenanceUtil.class,"Problem updating contentlet table : " + e.getMessage(),e);
		}

		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE COLUMNS text_area[1-25] ON THE CONTENTLET TABLE");
		count = 1;
		SQL = new StringBuilder("UPDATE contentlet SET ");
		while(count<26){
			if(count>1){
				SQL.append(",");
			}
			if(DbConnectionFactory.isMsSql()){
				SQL.append("text_area" + count + " = replace(cast(text_area" + count + " as nvarchar(max)),?,?)");
			}else{
				SQL.append("text_area" + count + " = replace(text_area" + count + ",?,?)");
			}
			count++;
		}

		dc.setSQL(SQL.toString() + "WHERE contentlet.inode = (SELECT working_inode FROM contentlet_version_info cvi WHERE (cvi.working_inode = contentlet.inode OR cvi.live_inode =contentlet.inode)) ");
		count = 1;
		while(count<26){
			dc.addParam(textToSearchFor);
			dc.addParam(textToReplaceWith);
			count++;
		}
		try{
			dc.loadResult();
		} catch (DotDataException e) {
			hasErros = true;
			Logger.error(MaintenanceUtil.class,"Problem updating contentlet table : " + e.getMessage(),e);
		}

		if (!replaceInContentletJson(textToSearchFor, textToReplaceWith)) {
			hasErros = true;
		}
		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE COLUMNS code, pre_loop, and post_loop ON THE " + Inode.Type.CONTAINERS.getTableName() + " TABLE");
		if(DbConnectionFactory.isMsSql()){
			dc.setSQL("UPDATE " + Inode.Type.CONTAINERS.getTableName() + " SET code=replace(cast(code as nvarchar(max)),?,?),pre_loop=replace(cast(pre_loop as nvarchar(max)),?,?),post_loop=replace(cast(post_loop as nvarchar(max)),?,?) WHERE " + Inode.Type.CONTAINERS.getTableName() + ".inode = (SELECT working_inode FROM container_version_info cvi WHERE (cvi.working_inode = " + Inode.Type.CONTAINERS.getTableName() + ".inode OR cvi.live_inode =" + Inode.Type.CONTAINERS.getTableName() + ".inode)) ");
		}else{
			dc.setSQL("UPDATE " + Inode.Type.CONTAINERS.getTableName() + " SET code=replace(code,?,?),pre_loop=replace(pre_loop,?,?),post_loop=replace(post_loop,?,?) WHERE " + Inode.Type.CONTAINERS.getTableName() + ".inode = (SELECT working_inode FROM container_version_info cvi WHERE (cvi.working_inode = " + Inode.Type.CONTAINERS.getTableName() + ".inode OR cvi.live_inode = " + Inode.Type.CONTAINERS.getTableName() + ".inode)) ");
		}
		dc.addParam(textToSearchFor);
		dc.addParam(textToReplaceWith);
		dc.addParam(textToSearchFor);
		dc.addParam(textToReplaceWith);
		dc.addParam(textToSearchFor);
		dc.addParam(textToReplaceWith);
		try{
			dc.loadResult();
		} catch (DotDataException e) {
			hasErros = true;
			Logger.error(MaintenanceUtil.class,"Problem updating " + Inode.Type.CONTAINERS.getTableName() + " table : " + e.getMessage(),e);
		}
		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE body COLUMN ON THE template TABLE");
		if(DbConnectionFactory.isMsSql()){
			dc.setSQL("UPDATE template SET body=replace(cast(body as nvarchar(max)),?,?) WHERE template.inode = (SELECT working_inode FROM template_version_info tvi WHERE (tvi.working_inode = template.inode OR tvi.live_inode = template.inode)) ");
		}else{
			dc.setSQL("UPDATE template SET body=replace(body,?,?) WHERE template.inode = (SELECT working_inode FROM template_version_info tvi WHERE (tvi.working_inode = template.inode OR tvi.live_inode = template.inode)) ");
		}
		dc.addParam(textToSearchFor);
		dc.addParam(textToReplaceWith);
		try{
			dc.loadResult();
		} catch (DotDataException e) {
			hasErros = true;
			Logger.error(MaintenanceUtil.class,"Problem updating template table : " + e.getMessage(),e);
		}
		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE field_values COLUMN ON THE field TABLE");
		if(DbConnectionFactory.isMsSql()){
			dc.setSQL("UPDATE field SET field_values=replace(cast(field_values as nvarchar(max)),?,?)");
		}else{
			dc.setSQL("UPDATE field SET field_values=replace(field_values,?,?)");
		}
		dc.addParam(textToSearchFor);
		dc.addParam(textToReplaceWith);
		try{
			dc.loadResult();
		} catch (DotDataException e) {
			hasErros = true;
			Logger.error(MaintenanceUtil.class,"Problem updating field table : " + e.getMessage(),e);
		}
		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE url COLUMN ON THE links TABLE");
		if(DbConnectionFactory.isMsSql()){
			dc.setSQL("UPDATE links SET url=replace(cast(url as nvarchar(max)),?,?) WHERE links.inode = (SELECT working_inode FROM link_version_info lvi WHERE (lvi.working_inode = links.inode OR lvi.live_inode = links.inode)) ");
		}else{
			dc.setSQL("UPDATE links SET url=replace(url,?,?) WHERE links.inode = (SELECT working_inode FROM link_version_info lvi WHERE (lvi.working_inode = links.inode OR lvi.live_inode = links.inode)) ");
		}
		dc.addParam(textToSearchFor);
		dc.addParam(textToReplaceWith);
		try{
			dc.loadResult();
		} catch (DotDataException e) {
			hasErros = true;
			Logger.error(MaintenanceUtil.class,"Problem updating links table : " + e.getMessage(),e);
		}
		Logger.info(MaintenanceUtil.class, "Finished Updating DB");
		return hasErros;
	}

	/**
	 * Replaces text in the {@code contentlet_as_json} column of the working contentlet versions, then queues
	 * the changed contentlets for reindexing. Only string values of {@link #CONTENTLET_JSON_TEXT_TYPES} change, the
	 * same fields the text and text_area columns held before contentlets were stored as JSON. System fields of the
	 * built-in content types (site name and aliases, page URL and template, file name, persona key tag, vanity URL)
	 * are left alone, because saving them normally renames or re-points other records, and so are unique fields, whose
	 * value is also kept in the unique-values table.
	 * Story Block and JSON field values are documents: only their text, never their structure, is changed
	 * (see {@link #replaceInStoryBlock} and {@link #replaceInJsonValues}).
	 * The JSON update runs on PostgreSQL only. On another database, contentlets stored as JSON cannot be changed, and
	 * that is reported as an error rather than as a successful replace.
	 *
	 * @param textToSearchFor the text to find, never empty
	 * @param textToReplaceWith the text to put in its place, never {@code null}
	 * @return {@code true} if every contentlet stored as JSON could be processed
	 */
	private static boolean replaceInContentletJson(final String textToSearchFor, final String textToReplaceWith) {
		if (!DbConnectionFactory.isPostgres()) {
			return !hasWorkingContentletsStoredAsJson();
		}
		Logger.info(MaintenanceUtil.class, "ABOUT TO UPDATE TEXT VALUES OF contentlet_as_json ON THE CONTENTLET TABLE");
		final Set<String> changedIdentifiers = new HashSet<>();
		int skippedValues = 0;
		boolean succeeded = true;
		try {
			final Set<String> protectedFields = fieldKeys(new DotConnect().setSQL(FIND_SYSTEM_AND_UNIQUE_FIELDS_SQL)
					.addObject(true)
					.addParam(BaseContentType.KEY_VALUE.getType())
					.addParam(KeyValueContentType.KEY_VALUE_VALUE_FIELD_VAR)
					.addObject(true));
			// JSON fields store their value with the TextArea type, so only the field definition tells them apart.
			final Set<String> jsonFields = fieldKeys(new DotConnect().setSQL(FIND_JSON_FIELDS_SQL)
					.addParam(JSONField.class.getName())
					.addParam(LegacyFieldTypes.JSON_FIELD.legacyValue()));
			String lastInode = "";
			List<Map<String, Object>> page;
			do {
				page = new DotConnect().setSQL(FIND_CONTENTLETS_WITH_TEXT_IN_JSON_SQL)
						.addParam(textToSearchFor)
						.addParam(lastInode)
						.loadObjectResults();
				for (final Map<String, Object> row : page) {
					lastInode = (String) row.get("inode");
					final JsonNode fields = JSON_DOCUMENT_MAPPER.readTree((String) row.get("fields"));
					final Iterator<Map.Entry<String, JsonNode>> entries = fields.fields();
					while (entries.hasNext()) {
						final Map.Entry<String, JsonNode> entry = entries.next();
						final JsonNode value = entry.getValue().get("value");
						if (!CONTENTLET_JSON_TEXT_TYPES.contains(entry.getValue().path("type").asText())
								|| value == null || !value.isTextual() || !value.asText().contains(textToSearchFor)) {
							continue;
						}
						final String field = row.get("structure_inode") + "." + entry.getKey();
						if (protectedFields.contains(field)) {
							skippedValues++;
							continue;
						}
						final String replaced = replaceInFieldValue(jsonFields.contains(field),
								entry.getValue().path("type").asText(), value.asText(), textToSearchFor, textToReplaceWith);
						if (!replaced.equals(value.asText())) {
							final int updated = new DotConnect().executeUpdate(UPDATE_CONTENTLET_JSON_FIELD_SQL,
									entry.getKey(), replaced, lastInode, entry.getKey(), value.asText());
							if (updated > 0) {
								changedIdentifiers.add((String) row.get("identifier"));
							} else {
								// The value changed after it was read: leave it, and report it so the replace can be run again.
								Logger.warn(MaintenanceUtil.class, String.format("Field '%s' of contentlet version '%s' "
										+ "changed during search and replace and was left as it was", entry.getKey(), lastInode));
								succeeded = false;
							}
						}
					}
				}
			} while (page.size() == CONTENTLET_JSON_PAGE_SIZE);
		} catch (Exception e) {
			// Any failure still falls through to reindex what was already changed.
			Logger.error(MaintenanceUtil.class, "Problem updating contentlet_as_json on the contentlet table : " + e.getMessage(), e);
			succeeded = false;
		}
		final int skipped = skippedValues;
		Logger.info(MaintenanceUtil.class, () -> String.format("Replaced text in %d contentlets stored as JSON; "
				+ "left %d values of system or unique fields unchanged", changedIdentifiers.size(), skipped));
		// Contentlets changed before a failure are reindexed too.
		return queueForReindex(changedIdentifiers) && succeeded;
	}

	/**
	 * Replaces text in one field value of {@code contentlet_as_json}, keeping the structure of Story Block and JSON
	 * field documents. A Story Block value that is not JSON, such as HTML kept from before the field stored JSON, is
	 * plain text and is replaced as such.
	 *
	 * @param jsonField whether the field is a JSON field
	 * @param type the field type, as stored with the value
	 * @param value the stored value
	 * @param textToSearchFor the text to find
	 * @param textToReplaceWith the text to put in its place
	 * @return the new value, equal to {@code value} if nothing changed
	 */
	private static String replaceInFieldValue(final boolean jsonField, final String type, final String value,
			final String textToSearchFor, final String textToReplaceWith) {
		final boolean storyBlock = AbstractStoryBlockFieldType.TYPENAME.equals(type);
		if (!storyBlock && !jsonField) {
			return value.replace(textToSearchFor, textToReplaceWith);
		}
		final JsonNode document;
		try {
			document = JSON_DOCUMENT_MAPPER.readTree(value);
		} catch (JsonProcessingException e) {
			return value.replace(textToSearchFor, textToReplaceWith);
		}
		if (document == null || !document.isContainerNode()) {
			return value.replace(textToSearchFor, textToReplaceWith);
		}
		final boolean changed = storyBlock
				? replaceInStoryBlock(document, textToSearchFor, textToReplaceWith)
				: replaceInJsonValues(document, textToSearchFor, textToReplaceWith);
		if (!changed) {
			return value;
		}
		try {
			return JSON_DOCUMENT_MAPPER.writeValueAsString(document);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("A parsed JSON document could not be written back", e);
		}
	}

	/**
	 * Replaces text in a Story Block document: in the {@code text} of text nodes and in the
	 * {@link #STORY_BLOCK_TEXT_ATTRIBUTES} of nodes and marks (link targets, image sources, alt texts and titles).
	 * Node and mark types, other attributes, the copy of embedded content in {@code attrs.data} and object keys are
	 * never changed, so the document keeps its structure and its references. A text node left without text is removed.
	 *
	 * @param node a node of the document
	 * @param textToSearchFor the text to find
	 * @param textToReplaceWith the text to put in its place
	 * @return {@code true} if anything changed
	 */
	private static boolean replaceInStoryBlock(final JsonNode node, final String textToSearchFor,
			final String textToReplaceWith) {
		boolean changed = false;
		if (node.isArray()) {
			final ArrayNode children = (ArrayNode) node;
			for (int i = children.size() - 1; i >= 0; i--) {
				final JsonNode child = children.get(i);
				final boolean hadText = !child.path("text").asText().isEmpty();
				changed |= replaceInStoryBlock(child, textToSearchFor, textToReplaceWith);
				// The block editor cannot load a document with an empty text node: drop the ones the replace emptied.
				if (hadText && child.path("text").isTextual() && child.path("text").asText().isEmpty()) {
					children.remove(i);
				}
			}
		} else if (node.isObject()) {
			final ObjectNode object = (ObjectNode) node;
			final Iterator<Map.Entry<String, JsonNode>> properties = object.fields();
			while (properties.hasNext()) {
				final Map.Entry<String, JsonNode> property = properties.next();
				final JsonNode child = property.getValue();
				if ("text".equals(property.getKey()) && child.isTextual()) {
					final String replaced = child.asText().replace(textToSearchFor, textToReplaceWith);
					if (!replaced.equals(child.asText())) {
						property.setValue(TextNode.valueOf(replaced));
						changed = true;
					}
				} else if ("attrs".equals(property.getKey())) {
					changed |= child.isObject()
							&& replaceInStoryBlockAttributes((ObjectNode) child, textToSearchFor, textToReplaceWith);
				} else if (child.isContainerNode()) {
					changed |= replaceInStoryBlock(child, textToSearchFor, textToReplaceWith);
				}
			}
		}
		return changed;
	}

	/**
	 * Replaces text in the {@link #STORY_BLOCK_TEXT_ATTRIBUTES} of one Story Block node or mark.
	 *
	 * @param attributes the {@code attrs} object of the node or mark
	 * @param textToSearchFor the text to find
	 * @param textToReplaceWith the text to put in its place
	 * @return {@code true} if anything changed
	 */
	private static boolean replaceInStoryBlockAttributes(final ObjectNode attributes, final String textToSearchFor,
			final String textToReplaceWith) {
		boolean changed = false;
		for (final String name : STORY_BLOCK_TEXT_ATTRIBUTES) {
			final JsonNode attribute = attributes.get(name);
			if (attribute != null && attribute.isTextual()) {
				final String replaced = attribute.asText().replace(textToSearchFor, textToReplaceWith);
				if (!replaced.equals(attribute.asText())) {
					attributes.put(name, replaced);
					changed = true;
				}
			}
		}
		return changed;
	}

	/**
	 * Replaces text in every string value of a JSON document, at any depth. Object keys are never changed.
	 *
	 * @param node a node of the document
	 * @param textToSearchFor the text to find
	 * @param textToReplaceWith the text to put in its place
	 * @return {@code true} if anything changed
	 */
	private static boolean replaceInJsonValues(final JsonNode node, final String textToSearchFor,
			final String textToReplaceWith) {
		boolean changed = false;
		if (node.isObject()) {
			final Iterator<Map.Entry<String, JsonNode>> properties = node.fields();
			while (properties.hasNext()) {
				final Map.Entry<String, JsonNode> property = properties.next();
				if (property.getValue().isTextual()) {
					final String replaced = property.getValue().asText().replace(textToSearchFor, textToReplaceWith);
					if (!replaced.equals(property.getValue().asText())) {
						property.setValue(TextNode.valueOf(replaced));
						changed = true;
					}
				} else {
					changed |= replaceInJsonValues(property.getValue(), textToSearchFor, textToReplaceWith);
				}
			}
		} else if (node.isArray()) {
			final ArrayNode array = (ArrayNode) node;
			for (int i = 0; i < array.size(); i++) {
				if (array.get(i).isTextual()) {
					final String replaced = array.get(i).asText().replace(textToSearchFor, textToReplaceWith);
					if (!replaced.equals(array.get(i).asText())) {
						array.set(i, TextNode.valueOf(replaced));
						changed = true;
					}
				} else {
					changed |= replaceInJsonValues(array.get(i), textToSearchFor, textToReplaceWith);
				}
			}
		}
		return changed;
	}

	/**
	 * Runs a query on the {@code field} table and lists the fields it returns, as {@code contentTypeId.fieldVariable}.
	 *
	 * @param fieldQuery a field query of this class, with its parameters, selecting {@code structure_inode} and
	 *                   {@code velocity_var_name}
	 * @return the matching fields of every content type
	 * @throws DotDataException if the fields cannot be read
	 */
	private static Set<String> fieldKeys(final DotConnect fieldQuery) throws DotDataException {
		return fieldQuery.loadObjectResults().stream()
				.map(row -> row.get("structure_inode") + "." + row.get("velocity_var_name"))
				.collect(Collectors.toSet());
	}

	/**
	 * Queues the given contentlets for reindexing, logging a failure instead of throwing it.
	 *
	 * @param identifiers the identifiers of the changed contentlets
	 * @return {@code true} if they were queued or there was nothing to queue
	 */
	private static boolean queueForReindex(final Set<String> identifiers) {
		if (identifiers.isEmpty()) {
			return true;
		}
		try {
			APILocator.getReindexQueueAPI().addIdentifierReindex(identifiers);
			return true;
		} catch (DotDataException e) {
			Logger.error(MaintenanceUtil.class, "Problem queueing the changed contentlets for reindexing : " + e.getMessage(), e);
			return false;
		}
	}

	/**
	 * Tells whether any working contentlet version is stored in {@code contentlet_as_json}, and logs an error
	 * when one is, because only the PostgreSQL search and replace can change those values.
	 *
	 * @return {@code true} if such a contentlet exists or the check itself failed
	 */
	private static boolean hasWorkingContentletsStoredAsJson() {
		try {
			final int total = new DotConnect()
					.setSQL(COUNT_WORKING_CONTENTLETS_STORED_AS_JSON_SQL)
					.getInt("total");
			if (total > 0) {
				Logger.error(MaintenanceUtil.class, String.format("Search and replace cannot change the %d contentlet "
						+ "versions stored as JSON on this database; only PostgreSQL is supported", total));
			}
			return total > 0;
		} catch (Exception e) {
			Logger.error(MaintenanceUtil.class, "Problem checking for contentlets stored as JSON : " + e.getMessage(), e);
			return true;
		}
	}

	/**
	 * Delete from db all content with no identifier.  It will try to update identifiers from tree table first though
	 */
	private static int deleteAssetsWithNoIdentifier(String tableNameOfAsset){
		final String countSQL = "select count(*) as count from " + tableNameOfAsset + " t";
		final String selectNullIdentsSQL = "select inode from " + tableNameOfAsset + " where identifier IS NULL";

		DotConnect dc = new DotConnect();
		dc.setSQL(countSQL);
		List<HashMap<String, String>> result =null;
		int before = 0;
		try {
			result = dc.getResults();
			before = Integer.parseInt(result.get(0).get("count"));
			dc.setSQL(selectNullIdentsSQL);
			List<HashMap<String, String>> results = dc.getResults();
			List<String> inodesToClean = new ArrayList<>();
			boolean runDelete = false;
			for (HashMap<String, String> r : results) {
				inodesToClean.add(r.get("inode"));
				runDelete = true;
			}
			if(runDelete){
				deleteAssets(inodesToClean, tableNameOfAsset,500);
			}
			dc.setSQL(countSQL);
			result = dc.getResults();
		} catch (Exception e) {
			Logger.error(MaintenanceUtil.class, e.getMessage(), e);
		}
		int after = Integer.parseInt(result.get(0).get("count"));
		return before - after;
	}


	/**
	 *
	 * @param folder This is the folder where the assets are stored
	 * @param fileAssetsList This is the list of all the file assets
	 * @return
	 */
	private static List<String> findFileAssetsList(File folder, List<String> fileAssetsList){
		File[] files = folder.listFiles();
		if (0 < files.length) {
			List<Structure> structures = StructureFactory.getStructures();
			List<Field> binaryFields = new ArrayList<>();
			List<Field> fields;
			for (Structure structure: structures) {
				fields = FieldsCache.getFieldsByStructureInode(structure.getInode());

				for (Field field: fields) {
					if (field.getFieldType().equals(Field.FieldType.BINARY.toString()))
						binaryFields.add(field);
				}
			}

			boolean isBinaryField;
	        for(int j = 0; j < files.length; j++) {
	            fileAssetsList.add(files[j].getPath());
	            if(files[j].isDirectory()) {

	            	isBinaryField = false;
	            	for (Field field: binaryFields) {
	            		if (field.getVelocityVarName().equals(files[j].getName())) {
	            			isBinaryField = true;
	            			break;
	            		}
	            	}

	            	if (!isBinaryField)
	            		findFileAssetsList(files[j], fileAssetsList);
	            }
	        }
		}
        return fileAssetsList;
	}

	@WrapInTransaction
	public static void fixImagesTable() throws SQLException{
		DotConnect dc = new DotConnect();
		List<String> imageIds = new ArrayList<>();
		final String selectImageIdsSQL = "select i.imageid from image i";
		String deleteImageSQL = "delete from image where imageid like '' or imageid is null";
		dc.setSQL(selectImageIdsSQL);
		List<HashMap<String, String>> results =null;
		try {
			results = dc.getResults();
		} catch (DotDataException e) {
			Logger.error(MaintenanceUtil.class,e.getMessage(), e);
		}
		for(HashMap<String, String> r : results){
			imageIds.add(r.get("imageid").toString());
		}

		for(int i = 0; i < imageIds.size(); i++){
			if(!UtilMethods.isSet(imageIds.get(i))){
				dc.setSQL(deleteImageSQL);
				dc.getResult();
			}

		}
	}

	/**
	 * Locates the Content Type fields that are pointing to Content Types that
	 * no longer exist in the database and removes them.
	 * 
	 * @throws SQLException
	 *             An error occurred when executing the fix queries.
	 */
	public static void deleteOrphanContentTypeFields() throws SQLException {
	    String query = "DELETE FROM field WHERE NOT EXISTS (SELECT * FROM structure WHERE structure.inode = field.structure_inode)";
		DotConnect dc = new DotConnect();
		dc.executeStatement(query);
		query = String.format("DELETE FROM inode WHERE NOT EXISTS (SELECT * FROM field " + 
		        "WHERE field.inode = inode.inode) and inode.type = '%s' ",Inode.Type.FIELD.getTableName());
        dc.executeStatement(query);
	}

}

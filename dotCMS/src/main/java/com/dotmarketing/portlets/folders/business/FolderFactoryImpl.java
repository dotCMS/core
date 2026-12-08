package com.dotmarketing.portlets.folders.business;

import static com.dotmarketing.portlets.folders.business.FolderAPI.OLD_SYSTEM_FOLDER_ID;
import static com.dotmarketing.portlets.folders.business.FolderAPI.SYSTEM_FOLDER;
import static com.dotmarketing.portlets.folders.business.FolderAPI.SYSTEM_FOLDER_ASSET_NAME;
import static com.dotmarketing.portlets.folders.business.FolderAPI.SYSTEM_FOLDER_PARENT_PATH;
import static com.dotmarketing.portlets.folders.business.FolderFactorySql.GET_CONTENT_REPORT;
import static com.dotmarketing.portlets.folders.business.FolderFactorySql.GET_CONTENT_TYPE_COUNT;

import com.dotcms.browser.BrowserQuery;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.variant.VariantAPI;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.system.SimpleMapAppContext;
import com.dotcms.util.transform.DBTransformer;
import com.dotcms.util.transform.TransformerLocator;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.Inode;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotIdentifierStateException;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.business.IdentifierCache;
import com.dotmarketing.business.IdentifierFactory;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Treeable;
import com.dotmarketing.cache.FolderCache;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.commands.DatabaseCommand.QueryReplacements;
import com.dotmarketing.db.commands.UpsertCommand;
import com.dotmarketing.db.commands.UpsertCommandFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicyProvider;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.fileassets.business.IFileAsset;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPI;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.links.factories.LinkFactory;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.util.AssetsComparator;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.control.Try;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.apache.oro.text.regex.Pattern;
import org.apache.oro.text.regex.Perl5Compiler;
import org.apache.oro.text.regex.Perl5Matcher;

/**
 * This class extends the {@link FolderFactory} class. It provides access to Folder information stored in the database.
 * All CRUD operations related to Folders must be provided by this class.
 *
 * @author maria
 * @since Mar 22nd, 2012
 */
public class FolderFactoryImpl extends FolderFactory {

  private static final String[] UPSERT_EXTRA_COLUMNS = {"name", "title", "show_on_menu",
      "sort_order", "files_masks", "identifier", "default_file_type", "mod_date", "owner", "idate",
      "default_base_type"};
  private final FolderCache folderCache = CacheLocator.getFolderCache();

  /**
   * Every column upserted by {@link #upsertFolder(Folder)}. Any column added here must also be
   * copied by {@code FolderHandler}'s update branch, or push publishing will silently drop it when
   * the folder already exists on the receiver (see issue #37459). {@code FolderHandlerTest} guards
   * that contract against this list.
   */
  @VisibleForTesting
  public static String[] getUpsertExtraColumns() {
    return UPSERT_EXTRA_COLUMNS.clone();
  }

  @Override
  protected boolean exists(String folderIdOrInode) throws DotDataException {
    DotConnect dc = new DotConnect();
    dc.setSQL("select inode  from folder where identifier = ? or inode = ?");
    dc.addParam(folderIdOrInode);
    dc.addParam(folderIdOrInode);
    return !dc.loadResults().isEmpty();
  }

  @Override
  protected void delete(final Folder folder) throws DotDataException {

    final Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());
    new DotConnect()
        .setSQL("delete from folder where folder.inode = ? ")
        .addParam(folder.getInode()).loadResult();

    new DotConnect()
        .setSQL("delete from inode where inode = ? ")
        .addParam(folder.getInode()).loadResult();

    folderCache.removeFolder(folder, id);

		   /*Folder reference is not explicitly deleted from the identifier table because there is
		   a db trigger that executes the delete operation once the folder table is cleaned up.
		   Only cache is flushed.
		   Trigger name: folder_identifier_check_trigger
		   */
    CacheLocator.getIdentifierCache().removeFromCacheByIdentifier(id.getId());
  }


  @Override
  protected Folder find(final String folderIdOrInode) throws DotDataException {
    Optional<Folder> folder = Optional.ofNullable(folderCache.getFolder(folderIdOrInode));
    if (folder.isPresent()) {
      return folder.get();
    }

    DotConnect dc = new DotConnect()
        .setSQL("select * from folder where identifier = ? or inode = ?")
        .addParam(folderIdOrInode)
        .addParam(folderIdOrInode);

    folder = Try.of(() -> TransformerLocator.createFolderTransformer(dc.loadObjectResults()).asList().get(0))
        .onFailure(e -> Logger.debug(FolderFactoryImpl.class, e.getMessage(), e))
        .toJavaOptional();

    if (folder.isPresent()) {
      Identifier id = APILocator.getIdentifierAPI().find(folder.get().getIdentifier());
      folderCache.addFolder(folder.get(), id);
      return folder.get();
    }

    // if this is the old system folder id, return the new SYSTEM_FOLDER
    if (OLD_SYSTEM_FOLDER_ID.equals(folderIdOrInode)) {
      return find(SYSTEM_FOLDER);
    }

    return null;


  }

  /**
   * @param folder
   * @return
   * @throws DotStateException
   * @throws DotDataException
   */
  @SuppressWarnings("unchecked")
  @Override
  @Deprecated
  protected List<Folder> getSubFolders(Folder folder) throws DotStateException, DotDataException {

    return getSubFoldersTitleSort(folder);
  }

  @SuppressWarnings("unchecked")
  @Override
  protected List<Folder> getSubFoldersTitleSort(Folder folder) throws DotDataException {
    Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());

    return getSubFolders(null, id.getPath(), id.getHostId(), "lower(folder.title)");
  }

  @SuppressWarnings("unchecked")
  @Override
  protected List<Folder> getSubFoldersNameSort(Folder folder) throws DotDataException {
    Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());

    return getSubFolders(null, id.getPath(), id.getHostId(), "lower(folder.name)");
  }

  @SuppressWarnings("unchecked")
  @Override
  protected List<Folder> findSubFolders(final Folder folder, Boolean showOnMenu)
      throws DotStateException, DotDataException {
    Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());
    return getSubFolders(showOnMenu, id.getPath(), id.getHostId(), null);
  }

  @SuppressWarnings("unchecked")
  @Override
  protected List<Folder> findSubFolders(final Host host, Boolean showOnMenu) {

    return getSubFolders(showOnMenu, "/", host.getIdentifier(), null);
  }

  private List<Folder> getSubFolders(Boolean showOnMenu, String path, final String hostId, String order) {
    DotConnect dc = new DotConnect();
    String condition = "";
    StringBuilder orderBy = new StringBuilder(" order by ");
    StringBuilder query = new StringBuilder();

    if (UtilMethods.isSet(showOnMenu)) {
      condition = "show_on_menu = " + (showOnMenu ? DbConnectionFactory
          .getDBTrue() : DbConnectionFactory.getDBFalse());
    }

    if (!UtilMethods.isSet(order)) {
      orderBy.append("sort_order, name");
    } else {
      orderBy.append(order);
    }

    query.append("SELECT folder.* from folder folder, identifier identifier ").
        append("where folder.identifier = identifier.id and ").
        append("identifier.parent_path = ? and identifier.host_inode = ? ");

    query.append((!condition.isEmpty() ? " and " + condition : condition) + orderBy);

    dc.setSQL(query.toString());
    dc.addParam(path);
    dc.addParam(hostId);

    try {

      return TransformerLocator.createFolderTransformer(dc.loadObjectResults()).asList();

    } catch (DotDataException e) {
      Logger.error(this, e.getMessage(), e);
    }

    return Collections.emptyList();
  }

  @Override
  protected Folder findFolderByPath(String path, final Host site) throws DotDataException {

    final String originalPath = path;
    Folder folder;
    List<Folder> result;

    if (site == null || path == null) {
      return null;
    }
    // replace nasty double //
    path = path.replaceAll(StringPool.DOUBLE_SLASH, StringPool.SLASH);

    if (path.equals("/") || path.equals(SYSTEM_FOLDER_PARENT_PATH)) {
      folder = this.findSystemFolder();
    } else {
      folder = folderCache.getFolderByPathAndHost(path, site);
    }

    if (folder == null) {
      String parentPath;
      String assetName;
      String siteId;

      try {
        // trailing / is removed
        if (path.endsWith("/")) {
          path = path.substring(0, path.length() - 1);
        }
        // split path into parent and asset name
        int idx = path.lastIndexOf('/');
        parentPath = path.substring(0, idx + 1);
        assetName = path.substring(idx + 1);
        siteId = site.getIdentifier();

        DotConnect dc = new DotConnect();
        dc.setSQL("select folder.* from folder, identifier i where i.full_path_lc = ? "
            + " and folder.identifier = i.id and i.host_inode = ?");

        dc.addParam((parentPath + assetName).toLowerCase());

        dc.addParam(siteId);

        result = TransformerLocator.createFolderTransformer(dc.loadObjectResults()).asList();

        if (result != null && !result.isEmpty()) {
          folder = result.get(0);
        } else {
          folder = new Folder();
        }

        // if it is found add it to folder cache
        if (UtilMethods.isSet(folder) && UtilMethods.isSet(folder.getInode())) {
          final Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());
          folderCache.addFolder(folder, id);
        } else {
          String parentFolder = originalPath;

          //If the path ends with a / we assume that the last part of the path is the folder.
          //We just have to remove tha last / and substring from the last / remaining.
          //For example: /application/themes/ => themes
          if (parentFolder.endsWith("/")) {
            parentFolder = parentFolder.substring(0, parentFolder.length() - 1);
            parentPath = parentFolder.substring(0, parentFolder.lastIndexOf("/") + 1);

            if (parentFolder.contains("/")) {
              parentFolder = parentFolder.substring(parentFolder.lastIndexOf("/") + 1);
            }

            //If the path doesn't end in / we assume the last part is a page or something else.
            //We have to remove the last part plus the / and then remove the path from 0 to /
            //For example: /application/themes/example-page => themes
          } else {
            if (parentFolder.contains("/")) {
              parentFolder = parentFolder.substring(0, parentFolder.lastIndexOf("/"));
              parentPath = parentFolder.substring(0, parentFolder.lastIndexOf("/") + 1);
              parentFolder = parentFolder.substring(parentFolder.lastIndexOf("/") + 1);
            }
          }

          dc = new DotConnect();
          dc.setSQL("select folder.* from folder, identifier i"
              + " where i.full_path_lc = ?"
              + " and folder.identifier = i.id"
              + " and i.host_inode = ?");
          dc.addParam((parentPath + parentFolder).toLowerCase());
          dc.addParam(siteId);

          result = TransformerLocator.createFolderTransformer(dc.loadObjectResults())
              .asList();

          if (result != null && !result.isEmpty()) {
            folder = result.get(0);
          }

          // if it is found add it to folder cache
          if (UtilMethods.isSet(folder) && UtilMethods.isSet(folder.getInode())) {
            Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());
            folderCache.addFolder(folder, id);
          }
        }
      } catch (final Exception e) {
        final String errorMsg = String.format("An error occurred when finding path '%s' in Site '%s' [%s]: " +
            "%s", path, site.getHostname(), site.getIdentifier(), e.getMessage());
        throw new DotDataException(errorMsg, e);
      }
    }
    return folder;
  }


  protected List<Folder> getFoldersByParent(Folder folder, User user, boolean respectFrontendRoles)
      throws DotDataException {
    List<Folder> entries = new ArrayList<>();
    //the subfolders are sorted by name
    List<Folder> elements = getSubFoldersNameSort(folder);
    for (Folder childFolder : elements) {
      if (APILocator.getPermissionAPI()
          .doesUserHavePermission(childFolder, PermissionAPI.PERMISSION_READ, user, respectFrontendRoles)) {
        entries.add(childFolder);
      }
    }
    return entries;
  }

  @SuppressWarnings("unchecked")
  protected java.util.List getMenuItems(Folder folder) throws DotDataException {
    return getMenuItems(folder, 1);
  }

  @SuppressWarnings("unchecked")
  protected java.util.List getMenuItems(Host host) throws DotDataException, DotSecurityException {
    return getMenuItems(host, 1);
  }

  @SuppressWarnings("unchecked")
  protected java.util.List getMenuItems(Folder folder, int orderDirection) throws DotDataException {
    List<Folder> folders = new ArrayList<>();
    folders.add(folder);
    return getMenuItems(folders, orderDirection);
  }

  @SuppressWarnings("unchecked")
  protected java.util.List getMenuItems(Host host, int orderDirection) throws DotDataException, DotSecurityException {
    List<Folder> subFolders = APILocator.getFolderAPI()
        .findSubFolders(host, APILocator.getUserAPI().getSystemUser(), false);
    return getMenuItems(subFolders, orderDirection);
  }

  @SuppressWarnings("unchecked")
  private List getMenuItems(List<Folder> folders, int orderDirection) {

    List menuList = new ArrayList();

    for (Folder folder : folders) {
      final BrowserQuery browserQuery = BrowserQuery.builder()
          .withHostOrFolderId(folder.getIdentifier())
          .hostIdSystemFolder(folder.getHostId())
          .showOnlyMenuItems(true)
          .showFolders(!folder.getInode()
              .equals(FolderAPI.SYSTEM_FOLDER))
          .showFiles(true)
          .showLinks(true)
          .showPages(true)
          .build();
      final List contentList = Try.of(() -> APILocator.getBrowserAPI().getFolderContentList(browserQuery))
          .getOrElseThrow(DotRuntimeException::new);

      Comparator comparator = new AssetsComparator(orderDirection);
      java.util.Collections.sort(contentList, comparator);
      menuList.addAll(contentList);
    }

    return menuList;
  }


  @SuppressWarnings("unchecked")
  private Folder copy(Folder folder, Host destination, Hashtable copiedObjects)
      throws DotDataException, DotSecurityException, DotStateException, IOException {

    boolean rename = APILocator.getHostAPI().doesHostContainsFolder(destination, folder.getName());

    final Folder newFolder = new Folder();
    newFolder.copy(folder);
    newFolder.setName(folder.getName());
    while (rename) {
      newFolder.setName(newFolder.getName() + "_copy");
      rename = APILocator.getHostAPI().doesHostContainsFolder(destination, newFolder.getName());
    }

    newFolder.setHostId(destination.getIdentifier());

    final Identifier newFolderId = APILocator.getIdentifierAPI().createNew(newFolder, destination);

    newFolder.setIdentifier(newFolderId.getId());
    newFolder.setModDate(new Date());

    save(newFolder);

    saveCopiedFolder(folder, newFolder, copiedObjects);
    return newFolder;
  }

  @SuppressWarnings("unchecked")
  private Folder copy(Folder folder, Folder destination, Hashtable copiedObjects)
      throws DotDataException, DotStateException, DotSecurityException, IOException {

    boolean rename = folderContains(folder.getName(), destination);

    final Folder newFolder = new Folder();
    newFolder.copy(folder);
    newFolder.setName(folder.getName());
    while (rename) {
      newFolder.setName(newFolder.getName() + "_copy");
      rename = folderContains(newFolder.getName(), destination);
    }

    newFolder.setHostId(destination.getHostId());

    final Identifier newFolderId = APILocator.getIdentifierAPI().createNew(newFolder, destination);
    newFolder.setIdentifier(newFolderId.getId());
    newFolder.setModDate(new Date());

    save(newFolder);

    saveCopiedFolder(folder, newFolder, copiedObjects);
    return newFolder;
  }

  @SuppressWarnings("unchecked")
  private void saveCopiedFolder(Folder source, Folder newFolder, Hashtable copiedObjects)
      throws DotDataException, DotStateException, DotSecurityException, IOException {
    User systemUser = APILocator.getUserAPI().getSystemUser();

    if (copiedObjects == null) {
			copiedObjects = new Hashtable<String, Object>();
    }

    // Copying folder permissions
    APILocator.getPermissionAPI().copyPermissions(source, newFolder);

    // Copying children html pages
    Map<String, IHTMLPage[]> pagesCopied;
    if (copiedObjects.get("HTMLPages") == null) {
      pagesCopied = new HashMap<String, IHTMLPage[]>();
      copiedObjects.put("HTMLPages", pagesCopied);
    } else {
      pagesCopied = (Map<String, IHTMLPage[]>) copiedObjects.get("HTMLPages");
    }

    // Copying Files
    Map<String, IFileAsset[]> filesCopied;
    if (copiedObjects.get("Files") == null) {
      filesCopied = new HashMap<String, IFileAsset[]>();
      copiedObjects.put("Files", filesCopied);
    } else {
      filesCopied = (Map<String, IFileAsset[]>) copiedObjects.get("Files");
    }

    //Content Files
    List<FileAsset> faConts = APILocator.getFileAssetAPI()
        .findFileAssetsByFolder(source, APILocator.getUserAPI().getSystemUser(), false);
    for (FileAsset fa : faConts) {
      if (fa.isWorking() && !fa.isArchived() && !filesCopied.containsKey(fa.getIdentifier())) {
        Contentlet cont = APILocator.getContentletAPI()
            .find(fa.getInode(), APILocator.getUserAPI().getSystemUser(), false);
        cont.setIndexPolicy(IndexPolicyProvider.getInstance().forSingleContent());

        APILocator.getContentletAPI().copyContentlet(cont, newFolder, APILocator.getUserAPI().getSystemUser(), false);
        filesCopied.put(cont.getIdentifier(), new IFileAsset[]{fa, APILocator.getFileAssetAPI().fromContentlet(cont)});
      }
    }

    //Content Pages
    Set<IHTMLPage> pageAssetList = new HashSet<>();
    pageAssetList.addAll(
        APILocator.getHTMLPageAssetAPI().getWorkingHTMLPages(source, APILocator.getUserAPI().getSystemUser(), false));
    for (IHTMLPage page : pageAssetList) {
      if (!pagesCopied.containsKey(page.getIdentifier())) {
        Contentlet cont = APILocator.getContentletAPI()
            .find(page.getInode(), APILocator.getUserAPI().getSystemUser(), false);
        APILocator.getContentletAPI().copyContentlet(cont, newFolder, APILocator.getUserAPI().getSystemUser(), false);
        pagesCopied.put(cont.getIdentifier(),
            new IHTMLPage[]{page, APILocator.getHTMLPageAssetAPI().fromContentlet(cont)});
      }
    }

    // issues/1736
    APILocator.getContentletAPI().refreshContentUnderFolder(newFolder);

    // Copying links
    Map<String, Link[]> linksCopied;
    if (copiedObjects.get("Links") == null) {
      linksCopied = new HashMap<String, Link[]>();
      copiedObjects.put("Links", linksCopied);
    } else {
      linksCopied = (Map<String, Link[]>) copiedObjects.get("Links");
    }

    final List<Link> links = getChildrenClass(source, Link.class);
    for (Link link : links) {
      if (link.isWorking()) {
        Link newLink = LinkFactory.copyLink(link, newFolder);
        // Saving copied pages to update template - pages relationships
        // later
        linksCopied.put(link.getInode(), new Link[]{link, newLink});
      }
    }

    // Copying Inner Folders
    List<Folder> childrenFolder = APILocator.getFolderAPI().findSubFolders(source, systemUser, false);
    for (Folder childFolder : childrenFolder) {
      copy(childFolder, newFolder, copiedObjects);
    }

  }

  @Override
  protected Folder copy(Folder folder, Host destination)
      throws DotDataException, DotSecurityException, DotStateException, IOException {
    return copy(folder, destination, null);
  }

  @Override
  protected Folder copy(Folder folder, Folder destination)
      throws DotDataException, DotStateException, DotSecurityException, IOException {
    return copy(folder, destination, null);
  }

  @SuppressWarnings("unchecked")
  private boolean folderContains(String name, Folder destination)
      throws DotStateException, DotDataException, DotSecurityException {
    List<Folder> children = APILocator.getFolderAPI()
        .findSubFolders(destination, APILocator.getUserAPI().getSystemUser(), false);
    for (Folder folder : children) {
      if (folder.getName().equals(name)) {
				return true;
      }
    }
    return false;
  }

  private Optional<Folder> move(final Folder folder, final Object destination)
      throws DotDataException, DotStateException, DotSecurityException {

    final MutableBoolean successOperation = new MutableBoolean(true);
    final IdentifierAPI identifierAPI = APILocator.getIdentifierAPI();
    final ContentletAPI contentletAPI = APILocator.getContentletAPI();
    final Identifier folderId = identifierAPI.find(folder.getIdentifier());

    //Clean up the cache
    this.cleanUpTheFolderCache(folder, folderId);

    final User systemUser = APILocator.systemUser();
    boolean contains;
    String newParentPath;
    String newParentHostId;

    if (destination instanceof Folder) {

      contains = this.folderContains(folder.getName(), (Folder) destination);
      final Identifier destinationId = identifierAPI.find(((Folder) destination).getIdentifier());
      newParentPath = destinationId.getPath();
      newParentHostId = destinationId.getHostId();
      if (!contains) {
        CacheLocator.getNavToolCache().removeNavByPath(destinationId.getHostId(), destinationId.getPath());
      }

    } else {

      contains = APILocator.getHostAPI().doesHostContainsFolder((Host) destination, folder.getName());
      newParentPath = StringPool.FORWARD_SLASH;
      newParentHostId = ((Host) destination).getIdentifier();
      if (!contains) {
        CacheLocator.getNavToolCache().removeNav(newParentHostId, SYSTEM_FOLDER);
      }
    }

    if (contains) {

      return Optional.empty();
    }

    final List<Folder> subFolders = this.getSubFoldersTitleSort(folder);
    final List<Link> links = this.getChildrenClass(folder, Link.class);
    final List<Contentlet> contentlets = contentletAPI.
        findContentletsByFolder(folder, systemUser, false);

    final Folder newFolder = getNewFolderRecord(folder, systemUser,
        newParentPath, newParentHostId);

    this.moveLinks(newFolder, links);
    this.moveChildContentlets(newFolder, systemUser, contentlets);

    successOperation.setValue(this.moveChildFolders(newFolder, subFolders));

    //update permission and structure references
    updateOtherFolderReferences(newFolder.getInode(), folder.getInode());

    delete(folder);

    return successOperation.getValue() ? Optional.of(newFolder) : Optional.empty();
  }

  private void updateOtherFolderReferences(final String newFolderInode, final String oldFolderInode)
      throws DotDataException {
    final DotConnect dc = new DotConnect();
    dc.executeUpdate(
        "UPDATE structure SET folder = ? WHERE folder = ?", newFolderInode, oldFolderInode);
    APILocator.getContentTypeAPI(APILocator.systemUser())
        .search("folder='" + newFolderInode + "'", "mod_date", -1, 0)
        .forEach(CacheLocator.getContentTypeCache2()::remove);
    dc.executeUpdate(
        "UPDATE permission SET inode_id = ? WHERE inode_id = ?", newFolderInode, oldFolderInode);
    dc.executeUpdate(
        "UPDATE permission_reference SET asset_id = ? WHERE asset_id = ?", newFolderInode, oldFolderInode);
    APILocator.getPermissionAPI().removePermissionableFromCache(oldFolderInode);
    APILocator.getPermissionAPI().removePermissionableFromCache(newFolderInode);
  }

  /**
   * This method creates a new initialFolder based on another folder. This new folder will be in a new path/host
   *
   * @param initialFolder   Folder to based on
   * @param systemUser
   * @param newParentPath   New path where the folder will be in (if applies)
   * @param newParentHostId New host where the folder will be in (if applies)
   * @return New folder
   * @throws DotDataException
   * @throws DotSecurityException
   */
  private Folder getNewFolderRecord(final Folder initialFolder, final User systemUser,
      final String newParentPath, final String newParentHostId) throws DotDataException, DotSecurityException {

    final Host newHost = APILocator.getHostAPI().find(newParentHostId, systemUser, false);

    final Folder newParentFolder = findFolderByPath(newParentPath, newHost);

    final Folder newFolder = new Folder();
    newFolder.setName(initialFolder.getName());
    newFolder.setTitle(initialFolder.getTitle());
    newFolder.setShowOnMenu(initialFolder.isShowOnMenu());
    newFolder.setSortOrder(initialFolder.getSortOrder());
    newFolder.setFilesMasks(initialFolder.getFilesMasks());
    newFolder.setDefaultFileType(initialFolder.getDefaultFileType());
    newFolder.setDefaultBaseType(initialFolder.getDefaultBaseType());
    newFolder.setOwner(initialFolder.getOwner());
    newFolder.setIDate(initialFolder.getIDate());
    newFolder.setHostId(newParentHostId);

    final Identifier newIdentifier = !UtilMethods.isSet(newParentFolder) || newParentFolder.isSystemFolder() ?
        APILocator.getIdentifierAPI().createNew(newFolder, newHost) :
        APILocator.getIdentifierAPI().createNew(newFolder, newParentFolder);

    newFolder.setIdentifier(newIdentifier.getId());
    newFolder.setModDate(new Date());

    save(newFolder);
    return newFolder;
  }

  private boolean moveChildFolders(final Object folder, final List<Folder> subFolders)
      throws DotDataException, DotSecurityException {

    boolean moved = true;

    for (final Folder subFolder : subFolders) {

      moved &= move(subFolder, folder).isPresent();
    }

    return moved;
  }

  private void moveChildContentlets(final Folder folder,
      final User systemUser,
      final List<Contentlet> contentlets) throws DotDataException, DotSecurityException {

    for (final Contentlet contentlet : contentlets) {
      if (contentlet.isFileAsset()) {
        final FileAssetAPI fileAssetAPI = APILocator.getFileAssetAPI();
        fileAssetAPI.moveFile(contentlet, folder, systemUser, false);
      } else if (contentlet.isHTMLPage()) {
        HTMLPageAssetAPI pageAssetAPI = APILocator.getHTMLPageAssetAPI();
        pageAssetAPI.move(pageAssetAPI.fromContentlet(contentlet), folder, systemUser);
      } else {
        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        contentletAPI.move(contentlet, systemUser, folder.getHost(), folder, false);
      }
    }
  }

  private void moveLinks(final Folder folder, final List<Link> links) throws DotDataException, DotSecurityException {

    for (final Link link : links) {

      if (link.isWorking()) {

        LinkFactory.moveLink(link, folder);
      }
    }
  }

  private void cleanUpTheFolderCache(final Folder folder, final Identifier folderId) {

    if (folder.isShowOnMenu()) {

      CacheLocator.getNavToolCache().removeNav(folder.getHostId(), folder.getInode());
    }

    CacheLocator.getNavToolCache().removeNavByPath(folderId.getHostId(), folderId.getParentPath());
    this.folderCache.removeFolder(folder, folderId);
    CacheLocator.getIdentifierCache().removeFromCacheByIdentifier(folderId.getId());
  }


  @Override
  protected Optional<Folder> move(Folder folder, Folder destination) throws DotDataException, DotSecurityException {
    return move(folder, (Object) destination);
  }

  @Override
  protected Optional<Folder> move(final Folder folder, final Host destination) throws DotDataException, DotSecurityException {
    return move(folder, (Object) destination);
  }

  /**
   * Checks if folder1 is child of folder2
   *
   * @param childFolder
   * @param parentFolderParam
   * @return
   * @throws DotDataException
   * @throws DotIdentifierStateException
   * @throws DotSecurityException
   */
  protected boolean isChildFolder(final Folder childFolder, final Folder parentFolderParam)
      throws DotDataException, DotSecurityException {

    final Folder parentFolder = APILocator.getFolderAPI()
        .findParentFolder(childFolder, APILocator.getUserAPI().getSystemUser(), false);
    if (parentFolder == null || !InodeUtils.isSet(parentFolder.getInode())) {
			return false;
    } else {
			if (parentFolder.getInode().equalsIgnoreCase(parentFolderParam.getInode())) {
				return true;
			}
			return isChildFolder(parentFolder, parentFolderParam);
		}
  }

  @WrapInTransaction
  @Override
  protected boolean renameFolder(final Folder folder, final String newName, final User user,
      final boolean respectFrontEndPermissions) throws DotDataException, DotSecurityException {

    final Identifier ident = APILocator.getIdentifierAPI().loadFromDb(folder.getIdentifier());
    if (ident == null) {
      throw new DotDataException("Identifier not found in DB for folder inode='"
          + folder.getInode() + "' id='" + folder.getIdentifier() + "'");
    }
    final String parentPath = ident.getParentPath();
    final String hostId = ident.getHostId();
    // Use DB value (ident), not folder.getName(): caller may have already set the new name on the object.
    final String oldPath = parentPath + ident.getAssetName() + "/";
    final String newPath = parentPath + newName + (newName.endsWith("/") ? "" : "/");

    final Host host = APILocator.getHostAPI().find(folder.getHostId(), user, respectFrontEndPermissions);
    final Folder existing = findFolderByPath(newPath, host);
    if (UtilMethods.isSet(existing.getInode()) && !folder.getIdentifier().equals(existing.getIdentifier())) {
      return false;
    }

    // Snapshot sub-folder data before any path mutation so cache eviction can reference old paths.
    final List<Map<String, Object>> subFolderSnapshot = loadSubFolderSnapshot(oldPath, hostId);

    // Evict old-path cache entries before mutating the DB.
    clearIdentifierCacheForSubtree(oldPath, hostId);
    evictContentletCacheForSubtree(oldPath, hostId);
    // Evict the root folder's FolderCache and IdentifierCache entries before the UPDATE.
    // clearIdentifierCacheForSubtree covers children (parent_path LIKE oldPath%), not the root
    // itself (whose parent_path is the grandparent). Both must be cleared pre-mutation so no
    // window exists where the DB has the new asset_name but the cache still holds the old one.
    folderCache.removeFolder(folder, ident);
    CacheLocator.getIdentifierCache().removeFromCacheByIdentifier(folder.getIdentifier());

    // Update the folder identifier in place — identifier ID is preserved across renames.
    // full_path_lc is a generated column (parent_path || asset_name) updated automatically by the DB.
    new DotConnect().executeUpdate(
        "UPDATE identifier SET asset_name = ? WHERE id = ?",
        newName, folder.getIdentifier());

    folder.setName(newName);
    folder.setModDate(new Date());
    save(folder);

    // Bulk-update parent_path for all identifiers in the sub-tree, depth-first (ascending path
    // length) to satisfy the identifier_parent_path_trigger ordering requirement.
    updateChildPaths(oldPath, newPath, hostId, subFolderSnapshot);

    // Bump version_ts for contentlets and mod_date for sub-folders so push-publish detects them
    // as changed after the path move. Must run after updateChildPaths (queries on newPath).
    bumpVersionTsForSubtree(newPath, hostId);
    bumpModDateForSubFolders(subFolderSnapshot);

    clearIdentifierCacheForSubtree(newPath, hostId);
    evictSubFolderCache(subFolderSnapshot, hostId);

    CacheLocator.getNavToolCache().removeNav(folder.getHostId(), folder.getInode());
    CacheLocator.getNavToolCache().removeNavByPath(hostId, parentPath);
    for (final Map<String, Object> row : subFolderSnapshot) {
      CacheLocator.getNavToolCache().removeNav(hostId, (String) row.get("inode"));
    }

    return true;
  }

  /**
   * Returns inode, parent_path, and asset_name for every sub-folder under {@code oldPath}.
   * Must be called before the path mutation so old-path data is available for cache eviction.
   */
  private List<Map<String, Object>> loadSubFolderSnapshot(final String oldPath, final String hostId)
      throws DotDataException {

    final String likeParam = escapeLikeParam(oldPath) + "%";
    return new DotConnect()
        .setSQL("SELECT f.inode, i.parent_path, i.asset_name"
            + " FROM identifier i JOIN folder f ON f.identifier = i.id"
            + " WHERE i.parent_path LIKE ? ESCAPE '\\' AND i.asset_type = 'folder' AND i.host_inode = ?")
        .addParam(likeParam)
        .addParam(hostId)
        .loadResults();
  }

  /**
   * Bulk-updates {@code parent_path} for every identifier in the sub-tree, processing entries
   * depth-first (ascending path length) to satisfy the {@code identifier_parent_path_trigger}.
   */
  private void updateChildPaths(final String startOldPath, final String startNewPath,
      final String hostId, final List<Map<String, Object>> subFolderSnapshot)
      throws DotDataException {

    final List<String[]> levels = new ArrayList<>();
    levels.add(new String[]{startOldPath, startNewPath});

    for (final Map<String, Object> row : subFolderSnapshot) {
      final String oldFolderPath = (String) row.get("parent_path") + (String) row.get("asset_name") + "/";
      if (!oldFolderPath.startsWith(startOldPath)) {
        throw new DotDataException(
            "Rename aborted: sub-folder path '"
            + oldFolderPath.replaceAll("[\\r\\n]", " ")
            + "' does not start with expected prefix '"
            + startOldPath.replaceAll("[\\r\\n]", " ")
            + "'. This indicates corrupt parent_path data in the identifier table."
            + " The transaction will be rolled back.");
      }
      final String newFolderPath = startNewPath + oldFolderPath.substring(startOldPath.length());
      levels.add(new String[]{oldFolderPath, newFolderPath});
    }

    levels.sort(Comparator.comparingInt(pair -> pair[0].length()));

    for (final String[] pair : levels) {
      new DotConnect().executeUpdate(
          "UPDATE identifier SET parent_path = ? WHERE parent_path = ? AND host_inode = ?",
          pair[1], pair[0], hostId);
    }
  }

  /**
   * Evicts FolderCache entries for all sub-folders in the snapshot using pre-rename path data.
   */
  private void evictSubFolderCache(final List<Map<String, Object>> subFolderSnapshot,
      final String hostId) {

    for (final Map<String, Object> row : subFolderSnapshot) {
      final Folder stub = new Folder();
      stub.setInode((String) row.get("inode"));
      stub.setHostId(hostId);

      final Identifier oldIdent = new Identifier();
      oldIdent.setParentPath((String) row.get("parent_path"));
      oldIdent.setAssetName((String) row.get("asset_name"));
      // asset_type must be "folder" so Identifier.getPath() appends a trailing slash,
      // which FolderCacheImpl uses as the path-keyed cache key.
      oldIdent.setAssetType("folder");

      folderCache.removeFolder(stub, oldIdent);
    }
  }

  /**
   * Evicts identifier cache entries for all identifiers whose {@code parent_path} starts with
   * {@code rootPath}. Uses {@code removeFromCacheDirect} to avoid the recursive DB re-discovery
   * that standard eviction methods trigger for folder entries.
   */
  private void clearIdentifierCacheForSubtree(final String rootPath, final String hostId)
      throws DotDataException {

    final String likeParam = escapeLikeParam(rootPath) + "%";
    final List<Map<String, Object>> rows = new DotConnect()
        .setSQL("SELECT id, parent_path, asset_name FROM identifier"
            + " WHERE parent_path LIKE ? ESCAPE '\\' AND host_inode = ?")
        .addParam(likeParam)
        .addParam(hostId)
        .loadResults();

    final IdentifierCache identifierCache = CacheLocator.getIdentifierCache();
    for (final Map<String, Object> row : rows) {
      final String oldUri = (String) row.get("parent_path") + (String) row.get("asset_name");
      identifierCache.removeFromCacheDirect((String) row.get("id"), hostId, oldUri);
    }
  }

  /**
   * Bumps {@code version_ts} for every contentlet under {@code rootPath} so push-publish detects
   * them as changed after a folder rename. Must be called after {@link #updateChildPaths}.
   */
  private void bumpVersionTsForSubtree(final String rootPath, final String hostId)
      throws DotDataException {

    final String likeParam = escapeLikeParam(rootPath) + "%";

    final List<Map<String, Object>> affected = new DotConnect()
        .setSQL("SELECT i.id FROM identifier i"
            + " WHERE i.parent_path LIKE ? ESCAPE '\\'"
            + "   AND i.host_inode = ?"
            + "   AND i.asset_type != 'folder'")
        .addParam(likeParam)
        .addParam(hostId)
        .loadObjectResults();

    if (affected.isEmpty()) {
      return;
    }

    final List<String> ids = affected.stream()
        .map(r -> (String) r.get("id"))
        .collect(Collectors.toList());

    // Only the DEFAULT variant is read by push-publish, so restrict the UPDATE accordingly.
    // Reuse the ids already collected above to avoid a second identifier table scan.
    final String placeholders = ids.stream().map(id -> "?").collect(Collectors.joining(", "));
    final Object[] params = new Object[ids.size() + 2];
    params[0] = new Date();
    for (int i = 0; i < ids.size(); i++) {
      params[i + 1] = ids.get(i);
    }
    params[ids.size() + 1] = VariantAPI.DEFAULT_VARIANT.name();
    new DotConnect().executeUpdate(
        "UPDATE contentlet_version_info SET version_ts = ?"
            + " WHERE identifier IN (" + placeholders + ")"
            + "   AND variant_id = ?",
        params);
    final IdentifierCache identifierCache = CacheLocator.getIdentifierCache();
    final List<Language> languages = APILocator.getLanguageAPI().getLanguages();
    for (final String identifierId : ids) {
      for (final Language lang : languages) {
        identifierCache.removeContentletVersionInfoToCache(identifierId, lang.getId());
      }
    }

    Logger.debug(FolderFactoryImpl.class,
        () -> "Bumped version_ts for " + ids.size()
            + " contentlet(s) under path '" + rootPath.replaceAll("[\\r\\n]", " ") + "'");
  }

  /**
   * Bumps {@code mod_date} for every sub-folder in {@code subFolderSnapshot} so push-publish
   * detects them as changed after a parent rename. Uses inodes from the snapshot (primary key
   * on {@code folder}) to avoid an extra identifier table scan.
   */
  private void bumpModDateForSubFolders(final List<Map<String, Object>> subFolderSnapshot)
      throws DotDataException {

    if (subFolderSnapshot.isEmpty()) {
      return;
    }

    final List<String> inodes = subFolderSnapshot.stream()
        .map(row -> (String) row.get("inode"))
        .collect(Collectors.toList());

    final String placeholders = inodes.stream().map(i -> "?").collect(Collectors.joining(", "));
    final Object[] params = new Object[inodes.size() + 1];
    params[0] = new Date();
    for (int i = 0; i < inodes.size(); i++) {
      params[i + 1] = inodes.get(i);
    }

    new DotConnect().executeUpdate(
        "UPDATE folder SET mod_date = ? WHERE inode IN (" + placeholders + ")",
        params);

    Logger.debug(FolderFactoryImpl.class,
        () -> "Bumped mod_date for " + inodes.size() + " sub-folder(s)");
  }

  /**
   * Evicts contentlet cache entries for all contentlets under {@code rootPath}.
   * Must be called before {@link #updateChildPaths} so the query matches pre-rename paths.
   */
  private void evictContentletCacheForSubtree(final String rootPath, final String hostId)
      throws DotDataException {

    final String likeParam = escapeLikeParam(rootPath) + "%";
    final List<Map<String, Object>> rows = new DotConnect()
        .setSQL("SELECT c.inode FROM identifier i"
            + " JOIN contentlet c ON c.identifier = i.id"
            + " WHERE i.parent_path LIKE ? ESCAPE '\\'"
            + "   AND i.host_inode = ?"
            + "   AND i.asset_type != 'folder'")
        .addParam(likeParam)
        .addParam(hostId)
        .loadObjectResults();

    for (final Map<String, Object> row : rows) {
      CacheLocator.getContentletCache().remove((String) row.get("inode"));
    }

    Logger.debug(FolderFactoryImpl.class,
        () -> "Evicted " + rows.size() + " contentlet cache entries under path '" + rootPath + "'");
  }

  /**
   * Escapes {@code %} and {@code _} in a SQL LIKE pattern parameter so that folder names
   * containing those characters do not unintentionally widen the match.
   * Use in conjunction with {@code ESCAPE '\\'} in the LIKE clause.
   */
  private static String escapeLikeParam(final String value) {
    return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }

  protected boolean matchFilter(Folder folder, String fileName) {
    // return value
    Perl5Matcher p5m = new Perl5Matcher();
    Perl5Compiler p5c = new Perl5Compiler();
    boolean match = false;
    try {
      // Obtain the filters
      String filesMasks = folder.getFilesMasks();
      filesMasks = (filesMasks != null ? filesMasks.trim() : filesMasks);

      if (UtilMethods.isSet(filesMasks)) {
        String[] filesMasksArray = filesMasks.split(",");

        // Try to match the filters
        for (String s : filesMasksArray) {
          String regex = s;
          regex = regex.replace(".", "\\.");
          regex = regex.replace("*", ".*");
          regex = "^" + regex.trim() + "$";
          Pattern pattern = p5c.compile(regex, Perl5Compiler.CASE_INSENSITIVE_MASK);
          match = match || p5m.matches(fileName, pattern);
          if (match) {
            break;
          }
        }
      } else {
        match = true;
      }
    } catch (Exception ex) {
      Logger.debug(FolderFactoryImpl.class, ex.toString());
    }
    return match;
  }


  // http://jira.dotmarketing.net/browse/DOTCMS-3232
  protected Folder findSystemFolder() throws DotDataException {
    Folder folder = find(SYSTEM_FOLDER);
    if (folder != null && UtilMethods.isSet(folder.getInode())) {
      return folder;
    }
    folder = find(OLD_SYSTEM_FOLDER_ID);

    if (folder != null && UtilMethods.isSet(folder.getInode())) {
      return folder;
    }

    try (Connection connection = DbConnectionFactory.getConnection()) {
      DotConnect dc = new DotConnect();

      // if we are missing the system folder identifier, we create it
      if (dc.setSQL(
          "select count(id) as test from identifier where asset_type='folder' and host_inode='SYSTEM_HOST' "
              + "and ( id = 'SYSTEM_FOLDER' or lower(parent_path) = '/system folder') ").loadInt("test", connection)
          == 0) {

        dc.setSQL("INSERT INTO IDENTIFIER(ID,PARENT_PATH,ASSET_NAME,HOST_INODE,ASSET_TYPE) VALUES(?,?,?,?,?)");
        dc.addParam(SYSTEM_FOLDER);
        dc.addParam(SYSTEM_FOLDER_PARENT_PATH);
        dc.addParam(SYSTEM_FOLDER_ASSET_NAME);
        dc.addParam(Host.SYSTEM_HOST);
        dc.addParam(Folder.FOLDER_TYPE);
        dc.loadResult(connection);

      }

      // if we are missing the system folder folder, we create it
      if (dc.setSQL(
              "select count(inode) as test from folder where inode='SYSTEM_FOLDER' or identifier='SYSTEM_FOLDER' ")
          .loadInt("test", connection) == 0) {

        String INSERT_FOLDER = "INSERT INTO FOLDER (INODE, NAME, TITLE, SHOW_ON_MENU, SORT_ORDER, IDENTIFIER, OWNER, IDATE) VALUES (?,?,?,?,?,?,?,?)";
        dc.setSQL(INSERT_FOLDER);
        dc.addParam(SYSTEM_FOLDER);
        dc.addParam(SYSTEM_FOLDER_ASSET_NAME);
        dc.addParam(SYSTEM_FOLDER_ASSET_NAME);
        dc.addParam(false);
        dc.addParam(0);
        dc.addParam(SYSTEM_FOLDER);
        dc.addParam(APILocator.getUserAPI().getSystemUser().getUserId());
        dc.addParam(new Date());
        dc.loadResult(connection);

      }
      return find(SYSTEM_FOLDER);


    } catch (Exception e) {
      Logger.error(FolderFactoryImpl.class, "Error while trying to find or create the system folder", e);
      throw new DotDataException("Error while trying to find or create the system folder", e);
    }


  }

  @SuppressWarnings("unchecked")
  protected List<Folder> findFoldersByHost(Host host) {
    List<Folder> folderList = getSubFolders(null, "/", host.getIdentifier(), null);
    Collections.sort(folderList, (Folder folder1, Folder folder2) -> folder1.getName()
        .compareToIgnoreCase(folder2.getName()));
    return folderList;
  }

  private static final Set<String> ALLOWED_SORT_COLUMNS =
      Set.of("folder.name", "folder.mod_date");
  private static final String DEFAULT_SORT_COLUMN = "folder.name";
  private static final String DEFAULT_SORT_DIRECTION = "ASC";

  @Override
  protected List<Folder> searchFolders(final FolderSearchParams params) throws DotDataException {
    final var safeOrderBy = ALLOWED_SORT_COLUMNS.contains(params.orderBy()) ? params.orderBy() : DEFAULT_SORT_COLUMN;
    final var safeDirection = switch (params.orderDirection()) {
      case "DESC", "desc" -> "DESC";
      default -> DEFAULT_SORT_DIRECTION;
    };

    final var sql = new StringBuilder(
        "SELECT folder.* FROM folder, identifier "
        + "WHERE folder.identifier = identifier.id "
        + "AND identifier.host_inode = ? ");
    final var sqlParams = new ArrayList<String>();
    sqlParams.add(params.siteId());

    if (UtilMethods.isSet(params.name())) {
      sql.append("AND LOWER(folder.name) LIKE LOWER(?) ");
      sqlParams.add("%" + params.name().toLowerCase() + "%");
    }

    // Normalize: dotCMS stores parent_path and full_path_lc always with a trailing slash.
    // Ensuring the path ends with '/' means:
    //   - parent_path = '/foo/'   → direct children only (non-recursive)
    //   - full_path_lc LIKE '/foo/%' → descendants only, not the folder itself (recursive)
    final String normalizedPath = params.path().endsWith("/")
        ? params.path() : params.path() + "/";

    // Skip path condition only when searching the whole site (root + recursive)
    if (!("/".equals(normalizedPath) && params.recursive())) {
      if (params.recursive()) {
        sql.append("AND identifier.full_path_lc LIKE ? ");
        sqlParams.add(normalizedPath.toLowerCase() + "%");
      } else {
        sql.append("AND identifier.parent_path = ? ");
        sqlParams.add(normalizedPath);
      }
    }

    sql.append(String.format("ORDER BY %s %s", safeOrderBy, safeDirection));
    final var dc = new DotConnect().setSQL(sql.toString());
    sqlParams.forEach(dc::addParam);
    return TransformerLocator.createFolderTransformer(dc.loadObjectResults()).asList();
  }

  @Override
  protected List<Folder> findDirectChildFolders(final String hostInode,
      final Collection<String> parentPaths) throws DotDataException {

    if (parentPaths == null || parentPaths.isEmpty()) {
      return List.of();
    }

    final String placeholders = parentPaths.stream().map(p -> "?").collect(Collectors.joining(", "));
    final String sql = "SELECT folder.* FROM folder, identifier "
        + "WHERE folder.identifier = identifier.id "
        + "AND identifier.host_inode = ? "
        + "AND identifier.asset_type = 'folder' "
        + "AND identifier.parent_path IN (" + placeholders + ")";

    final DotConnect dc = new DotConnect().setSQL(sql).addParam(hostInode);
    parentPaths.forEach(dc::addParam);

    return TransformerLocator.createFolderTransformer(dc.loadObjectResults()).asList();
  }

  @SuppressWarnings("unchecked")
  protected List<Folder> findThemesByHost(Host host) {
    List<Folder> folderList = getSubFolders(null, "/application/themes/", host.getIdentifier(),
        null);
    Collections.sort(folderList, (Folder folder1, Folder folder2) -> folder1.getName()
        .compareToIgnoreCase(folder2.getName()));
    return folderList;
  }

  @Override
  @SuppressWarnings("unchecked")
  protected <T> List<T> getChildrenClass(Folder parent, Class<T> clazz) throws DotStateException, DotDataException {
    return (List<T>) getChildrenClass(parent, clazz, null, null, 0, 1000);
  }

  protected List<Treeable> getChildrenClass(Host host, Class clazz) throws DotStateException, DotDataException {
    Identifier identifier = APILocator.getIdentifierAPI().find(host.getIdentifier());
    return getChildrenClass(identifier, clazz, null, null, 0, 1000);
  }

  protected List<Treeable> getChildrenClass(Host host, Class clazz, ChildrenCondition cond)
      throws DotStateException, DotDataException {
    Identifier identifier = APILocator.getIdentifierAPI().find(host.getIdentifier());
    return getChildrenClass(identifier, clazz, cond, null, 0, 1000);
  }

  protected List<Treeable> getChildrenClass(Folder parent, Class clazz, ChildrenCondition cond)
      throws DotStateException, DotDataException {
    return getChildrenClass(parent, clazz, cond, null, 0, 1000);
  }

  protected List<Treeable> getChildrenClass(Folder parent, Class clazz, ChildrenCondition cond, String orderBy,
      int offset, int limit) throws DotStateException, DotDataException {
    Identifier identifier = APILocator.getIdentifierAPI().find(parent.getIdentifier());
    return getChildrenClass(identifier, clazz, cond, orderBy, offset, limit);
  }

  protected List<Treeable> getChildrenClass(Identifier identifier, Class clazz, ChildrenCondition cond, String orderBy,
      int offset, int limit) throws DotStateException, DotDataException {

    String tableName;
    String type;

    try {
      Object obj;
      obj = clazz.newInstance();

      if (obj instanceof Treeable) {
        type = ((Treeable) obj).getType();
        tableName = Inode.Type.valueOf(type.toUpperCase()).getTableName();
      } else {
        throw new DotStateException("Unable to getType for child asset");
      }
    } catch (InstantiationException e) {
      throw new DotStateException("Unable to getType for child asset");
    } catch (IllegalAccessException e) {
      throw new DotStateException("Unable to getType for child asset");
    }

    String versionTable = Inode.Type.valueOf(type.toUpperCase()).getVersionTableName();

    DotConnect dc = new DotConnect();
    String sql = "SELECT " + tableName + ".*" + " from " + tableName + " " + tableName + ",  inode " + tableName
        + "_1_, identifier " + tableName + "_2_ ";

    if (cond != null && versionTable != null && (cond.deleted != null || cond.working != null || cond.live != null)) {
      sql += ", " + versionTable;
    }

    sql += " where " + tableName + "_2_.parent_path = ? " + " and " + tableName
        + ".identifier = " + tableName + "_2_.id " + " and " + tableName + "_1_.inode = " + tableName + ".inode "
        + " and ";

    if (cond != null && cond.deleted != null) {
      if (versionTable != null) {
        sql += versionTable + ".deleted=" + ((cond.deleted) ? DbConnectionFactory.getDBTrue()
            : DbConnectionFactory.getDBFalse()) + " and ";
      } else {
        sql += " deleted=" + ((cond.deleted) ? DbConnectionFactory.getDBTrue() : DbConnectionFactory.getDBFalse())
            + " and ";
      }
    }

    if (cond != null && cond.working != null) {
      if (versionTable != null) {
        sql += versionTable + ".working_inode" + (cond.working ? "=" : "<>") + tableName + "_1_.inode and ";
      } else {
        sql += " working=" + ((cond.working) ? DbConnectionFactory.getDBTrue() : DbConnectionFactory.getDBFalse())
            + " and ";
      }
    }

    if (cond != null && cond.live != null) {
      if (versionTable != null) {
        sql += versionTable + ".live_inode" + (cond.live ? "=" : "<>") + tableName + "_1_.inode and ";
      } else {
        sql += " live=" + ((cond.live) ? DbConnectionFactory.getDBTrue() : DbConnectionFactory.getDBFalse()) + " and ";
      }
    }

    sql += tableName + "_1_.type = '" + tableName + "' " + " and " + tableName + "_2_.host_inode = ? ";

    if (cond != null && cond.showOnMenu != null) {
      sql += " and " + tableName + ".show_on_menu=" + (cond.showOnMenu ? DbConnectionFactory.getDBTrue()
          : DbConnectionFactory.getDBFalse());
    }

    if (orderBy != null) {
      sql = sql + " order by " + orderBy;
    }

    dc.setSQL(sql);
    dc.setStartRow(offset);
    dc.setMaxRows(limit);
    if (identifier.getHostId().equals(Host.SYSTEM_HOST)) {
      dc.addParam("/");
      dc.addParam(identifier.getId());
    } else {
      dc.addParam(identifier.getURI() + "/");
      dc.addParam(identifier.getHostId());
    }

    try {

      DBTransformer transformer = TransformerLocator.createDBTransformer(dc.loadObjectResults(), clazz);

      if (transformer != null) {
        return transformer.asList();
      }


    } catch (Exception e) {
      Logger.warn(this, e.getMessage(), e);
    }

    return Collections.emptyList();
  }

  @Override
  public void save(Folder folder) throws DotDataException {
    if (folder != null && OLD_SYSTEM_FOLDER_ID.equals(folder.getIdentifier())) {
      folder.setIdentifier(SYSTEM_FOLDER);
    }
    Identifier id = APILocator.getIdentifierAPI().find(folder.getIdentifier());
    if (UtilMethods.isSet(() -> id.getId())) {
      folderCache.removeFolder(folder, id);
    }
    upsertFolder(folder);
  }


  private void upsertFolder(final Folder folder) throws DotDataException {

    final UpsertCommand upsertContentletCommand = UpsertCommandFactory.getUpsertCommand();
    final SimpleMapAppContext replacements = new SimpleMapAppContext();

    replacements.setAttribute(QueryReplacements.TABLE, "folder");
    replacements.setAttribute(QueryReplacements.CONDITIONAL_COLUMN, "inode");
    replacements.setAttribute(QueryReplacements.CONDITIONAL_VALUE, folder.getInode());
    replacements.setAttribute(QueryReplacements.EXTRA_COLUMNS, UPSERT_EXTRA_COLUMNS);

    final List<Object> parameters = new ArrayList<>();
    parameters.add(folder.getInode());
    parameters.add(folder.getName());
    parameters.add(folder.getTitle());
    parameters.add(folder.isShowOnMenu());
    parameters.add(folder.getSortOrder());
    parameters.add(folder.getFilesMasks());
    parameters.add(folder.getIdentifier());
    parameters.add(folder.getDefaultFileType());
    parameters.add(new Timestamp(folder.getModDate().getTime()));
    parameters.add(folder.getOwner());

    if (!UtilMethods.isSet(folder.getIDate())) {
      parameters.add(new Timestamp(new Date().getTime()));
    } else {
      parameters.add(new Timestamp(folder.getIDate().getTime()));
    }

    parameters.add(folder.getDefaultBaseType());

    Logger.debug(this, () -> "Upserting Folder: " + folder.getPath());

    upsertContentletCommand.execute(new DotConnect(), replacements, parameters.toArray());

  }

  @Override
  public void updateUserReferences(final String userId, final String replacementUserId)
      throws DotDataException {
    final DotConnect dc = new DotConnect();

    final List<String> folderIDs = dc.setSQL("select identifier from folder where owner=?")
        .addParam(userId)
        .loadObjectResults()
        .stream()
        .map(r -> String.valueOf(r.get("identifier")))
        .collect(Collectors.toList());

    dc.setSQL("update folder set owner = ? where owner = ?");
    dc.addParam(replacementUserId);
    dc.addParam(userId);
    dc.loadResult();

    folderIDs.forEach(id -> folderCache.removeFolder(Try.of(() -> find(id)).get(),
        Try.of(() -> APILocator.getIdentifierAPI().find(id)).get()));
  }

  @Override
  public List<Map<String, Object>> getContentReport(final String folderPath,
      final String siteId,
      final String orderBy,
      final String orderDirection,
      final int limit, final int offset) throws DotDataException {
    final DotConnect dc = new DotConnect()
        .setSQL(String.format(GET_CONTENT_REPORT, IdentifierFactory.ASSET_SUBTYPE,
            orderDirection))
        .setMaxRows(limit)
        .setStartRow(offset)
        .addParam(Identifier.ASSET_TYPE_CONTENTLET)
        .addParam(folderPath + StringPool.PERCENT)
        .addParam(siteId);
    return dc.loadObjectResults();
  }

  @Override
  public int getContentTypeCount(final String folderPath, final String siteId) throws DotDataException {
    final DotConnect dc = new DotConnect()
        .setSQL(GET_CONTENT_TYPE_COUNT)
        .addParam(Identifier.ASSET_TYPE_CONTENTLET)
        .addParam(folderPath + StringPool.PERCENT)
        .addParam(siteId);
    return dc.getInt("count");
  }

}

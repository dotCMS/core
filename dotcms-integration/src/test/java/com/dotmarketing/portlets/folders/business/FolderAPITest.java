package com.dotmarketing.portlets.folders.business;

import com.dotcms.IntegrationTestBase;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TemplateLayoutDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.ContainerStructure;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.VersionableAPI;
import com.dotmarketing.cache.FolderCache;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.factories.PublishFactory;
import com.dotmarketing.factories.WebAssetFactory;
import com.dotmarketing.portlets.containers.business.ContainerAPI;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.folders.exception.InvalidFolderNameException;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPI;
import com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPIImpl;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.links.business.MenuLinkAPI;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.portlets.structure.factories.StructureFactory;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.templates.business.TemplateAPI;
import com.dotmarketing.portlets.templates.design.bean.ContainerUUID;
import com.dotmarketing.portlets.templates.design.bean.TemplateLayout;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import com.liferay.util.FileUtil;
import com.liferay.util.StringPool;
import com.tngtech.java.junit.dataprovider.DataProvider;
import com.tngtech.java.junit.dataprovider.DataProviderRunner;
import com.tngtech.java.junit.dataprovider.UseDataProvider;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.dotcms.rendering.velocity.directive.ParseContainer.getDotParserContainerUUID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * This Integration Test verifies that the {@link FolderAPIImpl} is working correctly.
 *
 * @author Nollymar Longa
 * @since Mov 28th, 2017
 */
@RunWith(DataProviderRunner.class)
public class FolderAPITest extends IntegrationTestBase {//24 contentlets

	private final static String LOGO_GIF_1 = "logo.gif";
	private final static String LOGO_GIF_2 = "logo2.gif";
	private static IdentifierAPI identifierAPI;
	private static UserAPI userAPI;
	private static HostAPI hostAPI;
	private static FolderAPI folderAPI;
	private static LanguageAPI languageAPI;
	private static ContentletAPI contentletAPI;
	private static VersionableAPI versionableAPI;
	private static ContainerAPI containerAPI;
	private static MenuLinkAPI menuLinkAPI;
	private static HTMLPageAssetAPI htmlPageAssetAPI;
	private static FileAssetAPI fileAssetAPI;
	private static TemplateAPI templateAPI;
	private static ContentTypeAPI contentTypeAPI;
	private static FolderCache fc;
	private static User user;
	private static Host host;
	private static long langId;

	@BeforeClass
	public static void prepare() throws Exception {

		//Setting web app environment
		IntegrationTestInitService.getInstance().init();
		identifierAPI    = APILocator.getIdentifierAPI();
		userAPI          = APILocator.getUserAPI();
		hostAPI          = APILocator.getHostAPI();
		folderAPI        = APILocator.getFolderAPI();
		languageAPI      = APILocator.getLanguageAPI();
		contentletAPI    = APILocator.getContentletAPI();
		htmlPageAssetAPI = APILocator.getHTMLPageAssetAPI();
		versionableAPI   = APILocator.getVersionableAPI();
		containerAPI     = APILocator.getContainerAPI();
		menuLinkAPI      = APILocator.getMenuLinkAPI();
		htmlPageAssetAPI = APILocator.getHTMLPageAssetAPI();
		fileAssetAPI     = APILocator.getFileAssetAPI();
		templateAPI      = APILocator.getTemplateAPI();

		user   = userAPI.getSystemUser();
		host = new SiteDataGen().nextPersisted();
		langId = languageAPI.getDefaultLanguage().getId();
		fc     = CacheLocator.getFolderCache();

		contentTypeAPI   = APILocator.getContentTypeAPI(user);

	}

	@Rule
	public TemporaryFolder testFolder = new TemporaryFolder();



	/**
	 * Verifies the rename behavior for a folder hierarchy.
	 * <p>
	 * Folder identifiers are stable across renames: the identifier ID is preserved and only
	 * {@code asset_name} / {@code parent_path} are updated in place. The renamed folder and all
	 * child sub-folders keep their original identifier UUIDs; only non-folder asset
	 * {@code parent_path} values are updated via bulk SQL.
	 */
	@Test
	public void renameFolder() throws Exception {
		final Folder ftest = folderAPI
				.createFolders("/folderTest"+System.currentTimeMillis(), host, user, false);
		final Folder ftest1 = folderAPI
				.createFolders(ftest.getPath()+"/ff1", host, user, false);
		final Folder ftest2 = folderAPI
				.createFolders(ftest.getPath()+"/ff1/ff2", host, user, false);
		final Folder ftest3 = folderAPI
				.createFolders(ftest.getPath()+"/ff1/ff2/ff3", host, user, false);

		// Capture identifiers BEFORE rename — with stable IDs, these should remain unchanged.
		final String oldFtestIdentifier = ftest.getIdentifier();
		final String oldFtest1Identifier = ftest1.getIdentifier();
		final String oldFtest2Identifier = ftest2.getIdentifier();
		final String oldFtest3Identifier = ftest3.getIdentifier();

		final String newFolderName = "folderTestXX" + System.currentTimeMillis();
		assertTrue(folderAPI.renameFolder(ftest, newFolderName, user, false));

		// Identifier ID is unchanged — stable-ID rename, not a create+delete cycle.
		assertEquals("Top-level folder must keep its original identifier UUID",
				oldFtestIdentifier, ftest.getIdentifier());

		// Identifier asset_name is updated to the new name.
		final Identifier renamedIdent = identifierAPI.loadFromDb(oldFtestIdentifier);
		assertNotNull("Identifier must still exist after rename", renamedIdent);
		assertEquals("asset_name must reflect the new folder name", newFolderName, renamedIdent.getAssetName());

		// Sub-folder identifiers are still present — they are updated in place, not replaced.
		assertNotNull("ff1 identifier must still exist", identifierAPI.loadFromDb(oldFtest1Identifier));
		assertNotNull("ff2 identifier must still exist", identifierAPI.loadFromDb(oldFtest2Identifier));
		assertNotNull("ff3 identifier must still exist", identifierAPI.loadFromDb(oldFtest3Identifier));

		// Sub-folders are findable by new paths and retain their original identifier UUIDs.
		final String newRootPath = StringPool.SLASH + newFolderName + StringPool.SLASH;
		final Folder newFolder  = folderAPI.findFolderByPath(newRootPath, host, user, false);
		final Folder newFolder1 = folderAPI.findFolderByPath(newRootPath + "ff1/", host, user, false);
		final Folder newFolder2 = folderAPI.findFolderByPath(newRootPath + "ff1/ff2/", host, user, false);
		final Folder newFolder3 = folderAPI.findFolderByPath(newRootPath + "ff1/ff2/ff3/", host, user, false);

		assertNotNull("Renamed root folder must be findable by new path", newFolder);
		assertNotNull("ff1 must be findable by new path", newFolder1);
		assertNotNull("ff2 must be findable by new path", newFolder2);
		assertNotNull("ff3 must be findable by new path", newFolder3);

		// Identifier UUIDs are preserved across the rename.
		assertEquals("Root folder UUID is stable", oldFtestIdentifier,  newFolder.getIdentifier());
		assertEquals("ff1 UUID is stable",  oldFtest1Identifier, newFolder1.getIdentifier());
		assertEquals("ff2 UUID is stable",  oldFtest2Identifier, newFolder2.getIdentifier());
		assertEquals("ff3 UUID is stable",  oldFtest3Identifier, newFolder3.getIdentifier());
	}

	/**
	 * <ul>
	 *     <li><b>Method to test:</b> {@link FolderAPI#renameFolder(Folder, String, User, boolean)}</li>
	 *     <li><b>Given Scenario:</b> Attempt to rename a folder to the name already used by an
	 *     existing sibling folder.</li>
	 *     <li><b>Expected Result:</b> {@code renameFolder} returns {@code false} without modifying
	 *     either folder.</li>
	 * </ul>
	 */
	@Test
	public void renameFolder_toExistingName_returnsFalse() throws DotDataException, DotSecurityException {
		final Host site = new SiteDataGen().nextPersisted();
		final Folder folderA = new FolderDataGen().name("folder-a-" + System.currentTimeMillis()).site(site).nextPersisted();
		final Folder folderB = new FolderDataGen().name("folder-b-" + System.currentTimeMillis()).site(site).nextPersisted();

		final boolean result = folderAPI.renameFolder(folderA, folderB.getName(), user, false);

		assertFalse("renameFolder must return false when the target name is already taken by a sibling",
				result);

		// Both folders must remain unchanged
		final Identifier identA = identifierAPI.loadFromDb(folderA.getIdentifier());
		assertEquals("folderA asset_name must be unchanged", folderA.getName(), identA.getAssetName());
		final Identifier identB = identifierAPI.loadFromDb(folderB.getIdentifier());
		assertEquals("folderB asset_name must be unchanged", folderB.getName(), identB.getAssetName());
	}

	/**
	 * <ul>
	 *     <li><b>Method to test:</b> {@link FolderAPI#renameFolder(Folder, String, User, boolean)}</li>
	 *     <li><b>Given Scenario:</b> A folder containing a file asset, an HTML page, and a
	 *     sub-folder (which itself contains a file asset) is renamed.</li>
	 *     <li><b>Expected Result:</b>
	 *     <ul>
	 *         <li>Rename returns {@code true}.</li>
	 *         <li>The renamed folder and all child sub-folders retain their original identifier
	 *         UUIDs (stable-ID rename: identity is preserved across renames).</li>
	 *         <li>Folder identifier {@code asset_name} is updated to the new name; sub-folder
	 *         identifier {@code parent_path} is updated to the new parent path.</li>
	 *         <li>Non-folder asset identifiers ({@code parent_path}) are updated in-place via bulk SQL.</li>
	 *         <li>Folder and sub-folder are findable by new paths with their original UUIDs.</li>
	 *         <li>Old path resolves to nothing (no identifier with old {@code asset_name}).</li>
	 *         <li>Sub-folder {@code mod_date} is bumped so push-publish includes it in the bundle.</li>
	 *     </ul>
	 *     </li>
	 * </ul>
	 */
	@Test
	public void renameFolder_updatesChildrenAndSubChildrenPaths() throws Exception {

		final Host site          = new SiteDataGen().nextPersisted();
		final Template template  = new TemplateDataGen().nextPersisted();
		final String originalName = "original-" + System.currentTimeMillis();
		final String newName      = "renamed-"  + System.currentTimeMillis();

		// /original/
		final Folder parentFolder = new FolderDataGen().name(originalName).site(site).nextPersisted();
		// /original/sub/  — do NOT call .site() after .parent(): FolderDataGen.site() clears the parent field.
		final Folder subFolder    = new FolderDataGen().name("sub").parent(parentFolder).nextPersisted();

		// File asset directly under /original/
		final Contentlet fileInParent = new FileAssetDataGen(parentFolder, "content-in-parent").nextPersisted();
		// HTML page directly under /original/
		final Contentlet pageInParent = new HTMLPageDataGen(site, template)
				.host(site).folder(parentFolder).languageId(langId).nextPersisted();
		// File asset under /original/sub/
		final Contentlet fileInSub = new FileAssetDataGen(subFolder, "content-in-sub").nextPersisted();

		// Capture identifiers BEFORE rename — with stable IDs, both must remain unchanged.
		final String parentIdentifierId = parentFolder.getIdentifier();
		final String subIdentifierId    = subFolder.getIdentifier();

		// Capture sub-folder mod_date before rename to verify it is bumped afterwards.
		final Date subModDateBefore = subFolder.getModDate();

		// Timestamp captured just before the rename to verify version_ts is bumped afterwards.
		final Timestamp beforeRename = new Timestamp(System.currentTimeMillis());

		final boolean renamed = folderAPI.renameFolder(parentFolder, newName, user, false);

		assertTrue("renameFolder must return true", renamed);

		// Identifier UUID is unchanged — stable-ID rename, no create+delete cycle.
		assertEquals("Renamed folder must keep its original identifier UUID",
				parentIdentifierId, parentFolder.getIdentifier());
		final Identifier parentIdent = identifierAPI.loadFromDb(parentIdentifierId);
		assertNotNull("Parent folder identifier must still exist after rename", parentIdent);
		assertEquals("Parent folder asset_name must reflect the new name",
				newName, parentIdent.getAssetName());

		// Sub-folder keeps its identifier UUID; its parent_path is updated.
		final Identifier subIdent = identifierAPI.loadFromDb(subIdentifierId);
		assertNotNull("Sub-folder identifier must still exist after rename", subIdent);
		assertEquals("Sub-folder UUID must be unchanged", subIdentifierId, subIdent.getId());
		assertEquals("Sub-folder parent_path must point to the new parent path",
				"/" + newName + "/", subIdent.getParentPath());

		// Sub-folder is findable by new path with its original identifier UUID.
		final Folder renamedSubFolder = folderAPI.findFolderByPath("/" + newName + "/sub/", site, user, false);
		assertNotNull("Sub-folder must be findable by new path", renamedSubFolder);
		assertEquals("Sub-folder UUID must be stable after rename", subIdentifierId, renamedSubFolder.getIdentifier());

		// Sub-folder mod_date is bumped so push-publish detects it as changed.
		final List<Map<String, Object>> subModRows = new DotConnect()
				.setSQL("SELECT mod_date FROM folder WHERE inode = ?")
				.addParam(subFolder.getInode())
				.loadObjectResults();
		assertFalse("Sub-folder row must exist", subModRows.isEmpty());
		final Date subModDateAfter = (Date) subModRows.get(0).get("mod_date");
		assertTrue("Sub-folder mod_date must be bumped after rename",
				subModDateAfter.after(subModDateBefore));

		// File asset in parent has its parent_path updated.
		final Identifier fileInParentIdent = identifierAPI.loadFromDb(fileInParent.getIdentifier());
		assertNotNull(fileInParentIdent);
		assertEquals("File asset in parent: parent_path must reflect the new folder name",
				"/" + newName + "/", fileInParentIdent.getParentPath());

		// HTML page in parent has its parent_path updated.
		final Identifier pageInParentIdent = identifierAPI.loadFromDb(pageInParent.getIdentifier());
		assertNotNull(pageInParentIdent);
		assertEquals("HTML page in parent: parent_path must reflect the new folder name",
				"/" + newName + "/", pageInParentIdent.getParentPath());

		// File asset in sub-folder has its parent_path updated to the nested new path.
		final Identifier fileInSubIdent = identifierAPI.loadFromDb(fileInSub.getIdentifier());
		assertNotNull(fileInSubIdent);
		assertEquals("File asset in sub-folder: parent_path must reflect the renamed sub-folder path",
				"/" + newName + "/sub/", fileInSubIdent.getParentPath());

		// version_ts must be bumped for all contentlets in the renamed subtree so push-publish
		// detects them as changed.
		for (final String identId : new String[]{
				fileInParent.getIdentifier(), pageInParent.getIdentifier(), fileInSub.getIdentifier()}) {
			final List<Map<String, Object>> vtsRows = new DotConnect()
					.setSQL("SELECT version_ts FROM contentlet_version_info WHERE identifier = ?")
					.addParam(identId)
					.loadObjectResults();
			assertFalse("contentlet_version_info row must exist for identifier " + identId, vtsRows.isEmpty());
			final Timestamp bumped = (Timestamp) vtsRows.get(0).get("version_ts");
			assertTrue("version_ts must be after rename start for identifier " + identId,
					bumped.after(beforeRename));
		}

		// Folder is findable by new path with its original identifier UUID.
		final Folder foundByNewPath = folderAPI.findFolderByPath("/" + newName + "/", site, user, false);
		assertNotNull("Renamed folder must be findable by new path", foundByNewPath);
		assertEquals("Folder found by new path must have the original identifier UUID",
				parentIdentifierId, foundByNewPath.getIdentifier());

		// Old path no longer resolves — verified via DB to avoid a stale cache hit.
		final List<Map<String, Object>> oldPathRows = new DotConnect()
				.setSQL("SELECT i.id FROM identifier i"
						+ " WHERE i.asset_type = 'folder'"
						+ " AND i.asset_name = ?"
						+ " AND i.parent_path = '/'"
						+ " AND i.host_inode = ?")
				.addParam(originalName)
				.addParam(site.getIdentifier())
				.loadResults();
		assertTrue("No identifier with the old folder name must exist in the DB after rename",
				oldPathRows.isEmpty());
	}

	/**
	 * <ul>
	 *     <li><b>Method to test:</b> {@link FolderAPI#renameFolder(Folder, String, User, boolean)}</li>
	 *     <li><b>Given Scenario:</b> Rename a folder whose name contains SQL LIKE wildcard
	 *     characters ({@code _} and {@code %}). A sibling folder exists whose name would be
	 *     matched by the unescaped LIKE pattern — e.g. {@code test_folder} without escaping
	 *     would match {@code testXfolder} because {@code _} means "any single character".</li>
	 *     <li><b>Expected Result:</b> The rename succeeds and the sibling folder's children
	 *     retain their original {@code parent_path}, proving the LIKE parameters are correctly
	 *     escaped and the subtree queries do not over-match.</li>
	 * </ul>
	 */
	@Test
	public void renameFolder_withLikeWildcardsInName_doesNotAffectSiblingFolders()
			throws DotDataException, DotSecurityException {

		final long ts = System.currentTimeMillis();
		final Host site = new SiteDataGen().nextPersisted();

		// Folder whose name contains _ and % — LIKE wildcards if unescaped
		final String wildcardName = "test_wild%" + ts;
		final Folder wildcardFolder = new FolderDataGen().name(wildcardName).site(site).nextPersisted();

		// Sibling whose name matches the unescaped pattern:
		// "test_wild%" with _ as wildcard matches "testXwild" + any suffix
		final String siblingName = "testXwild" + ts;
		final Folder sibling = new FolderDataGen().name(siblingName).site(site).nextPersisted();

		// Child of sibling — its parent_path must not be altered by renaming wildcardFolder
		final Folder siblingChild = new FolderDataGen().name("child").parent(sibling).nextPersisted();
		final String originalChildParentPath = "/" + siblingName + "/";

		// Rename the wildcard folder
		final String newName = "renamed_wild_" + ts;
		final boolean renamed = folderAPI.renameFolder(wildcardFolder, newName, user, false);
		assertTrue("renameFolder must return true for a folder with wildcard chars in its name",
				renamed);

		// Sibling child must retain its original parent_path — DB-direct check, no cache
		final Identifier siblingChildIdent =
				identifierAPI.loadFromDb(siblingChild.getIdentifier());
		assertNotNull("Sibling child identifier must still exist", siblingChildIdent);
		assertEquals(
				"Sibling child parent_path must be unchanged — LIKE escaping prevents over-matching",
				originalChildParentPath, siblingChildIdent.getParentPath());
	}

	/**
	 * Test move folders with subfolders
	 * @throws Exception
	 */
	@Test
	public void move_to_existing_destination() throws Exception {

		//create folders and assets
		final Folder baseFolder = folderAPI
				.createFolders("/folderMoveSourceTest"+System.currentTimeMillis(), host, user, false);
		String postfixName = String.valueOf(System.currentTimeMillis()).substring(0, 8);
		Folder folderTest1 = folderAPI
				.createFolders(baseFolder.getPath()+"/ff1"+postfixName, host, user, false);

		//adding page
		final String page0Name ="page0";
		final Template template = new TemplateDataGen().nextPersisted();

		Contentlet contentAsset1 = new Contentlet();
		contentAsset1.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset1.setHost(host.getIdentifier());
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page0Name);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page0Name);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page0Name);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset1.setLanguageId(langId);
		contentAsset1.setFolder(folderTest1.getInode());
		contentAsset1.setIndexPolicy(IndexPolicy.FORCE);
		contentAsset1 = contentletAPI.checkin(contentAsset1, user, false);
		contentletAPI.publish(contentAsset1, user, false);

		//adding page
		final String page1Name="page1";
		Contentlet contentAsset2=new Contentlet();
		contentAsset2.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset2.setHost(host.getIdentifier());
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page1Name);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page1Name);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page1Name);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset2.setLanguageId(langId);
		contentAsset2.setFolder(folderTest1.getInode());
		contentAsset2.setIndexPolicy(IndexPolicy.FORCE);
		contentAsset2 = contentletAPI.checkin(contentAsset2, user, false);
		contentletAPI.publish(contentAsset2, user, false);

		//adding page
		final String page2Str ="page2";
		Contentlet contentAsset4=new Contentlet();
		contentAsset4.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset4.setHost(host.getIdentifier());
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page2Str);
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page2Str);
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page2Str);
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset4.setLanguageId(langId);
		contentAsset4.setFolder(folderTest1.getInode());
		contentAsset4.setIndexPolicy(IndexPolicy.FORCE);
		contentAsset4 = contentletAPI.checkin(contentAsset4, user, false);
		contentletAPI.publish(contentAsset4, user, false);

		final Folder destinationftest = folderAPI
				.createFolders("/application", host, user, false);

		//moving folder and assets
		Thread.sleep(2000);
		folderAPI.move(folderTest1.getIdentifier(), destinationftest.getInode(), user, false);

		//validate that the folder and assets were moved
		final Folder  newftest1 = folderAPI
				.findFolderByPath(destinationftest.getPath()+folderTest1.getName(), host, user, false);
		Assert.assertTrue("Folder ("+folderTest1.getName()+") wasn't moved", newftest1 != null);

		final List<IHTMLPage> pages = htmlPageAssetAPI.getLiveHTMLPages(newftest1,user, false);
		Assert.assertEquals(3, pages.size());
		Assert.assertTrue(pages.stream().anyMatch(page -> page.getName().equals(page0Name)));
	}

	/**
	 * Method to test: {@link FolderAPI#move(Folder, Folder, User, boolean)}
	 * Given Scenario: A folder holding links, live pages, a file and page content, with two
	 * subfolders that hold their own links, pages and files, is moved into a new folder
	 * ExpectedResult: The folder and both subfolders are found under the destination, each with
	 * its links, live pages and files, and the page keeps its multi tree entry
	 * @throws Exception if the test setup or the move fails
	 */
	@Test
	public void move() throws Exception {

		//create folders and assets
		Folder ftest = folderAPI
				.createFolders("/folderMoveSourceTest"+System.currentTimeMillis(), host, user, false);
		Folder ftest1 = folderAPI
				.createFolders(ftest.getPath()+"/ff1", host, user, false);

		//adding page
		final String page0Str ="page0";
		Template template = new TemplateDataGen().nextPersisted();

		Contentlet contentAsset1=new Contentlet();
		contentAsset1.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset1.setHost(host.getIdentifier());
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page0Str);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page0Str);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page0Str);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset1.setLanguageId(langId);
		contentAsset1.setFolder(ftest1.getInode());
		contentAsset1 = contentletAPI.checkin(contentAsset1, user, false);
		contentletAPI.publish(contentAsset1, user, false);

		/*adding menu link*/
		final String linkStr="link";
		final Link link = new Link();
		link.setTitle(linkStr);
		link.setFriendlyName(linkStr);
		link.setParent(ftest1.getInode());
		link.setTarget("_blank");
		link.setModUser(user.getUserId());

		Contentlet pageContentlet = TestDataUtils.getPageContent(true, langId);
		IHTMLPage page = APILocator.getHTMLPageAssetAPI().fromContentlet(pageContentlet);

		Identifier internalLinkIdentifier = identifierAPI.find(page.getIdentifier());
		link.setLinkType(Link.LinkType.INTERNAL.toString());
		link.setInternalLinkIdentifier(internalLinkIdentifier.getId());
		link.setProtocal("http://");

		StringBuffer myURL = new StringBuffer();
		if(InodeUtils.isSet(internalLinkIdentifier.getHostId())) {
			myURL.append(host.getHostname());
		}
		myURL.append(internalLinkIdentifier.getURI());
		link.setUrl(myURL.toString());
		WebAssetFactory.createAsset(link, user.getUserId(), ftest1);
		versionableAPI.setLive(link);

		Folder ftest2 = folderAPI
				.createFolders(ftest.getPath()+"/ff1/ff2", host, user, false);

		//adding page
		final String page1Str="page1";
		Contentlet contentAsset2=new Contentlet();
		contentAsset2.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset2.setHost(host.getIdentifier());
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page1Str);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page1Str);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page1Str);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset2.setLanguageId(langId);
		contentAsset2.setFolder(ftest2.getInode());
		contentAsset2 = contentletAPI.checkin(contentAsset2, user, false);
		contentletAPI.publish(contentAsset2, user, false);

		/*Adding menu link*/
		final String linkStr2="link2";
		final Link link2 = new Link();
		link2.setTitle(linkStr2);
		link2.setFriendlyName(linkStr2);
		link2.setParent(ftest2.getInode());
		link2.setTarget("_blank");
		link2.setModUser(user.getUserId());

		pageContentlet = TestDataUtils.getPageContent(true, langId);
		page = APILocator.getHTMLPageAssetAPI().fromContentlet(pageContentlet);

		internalLinkIdentifier = identifierAPI.findFromInode(page.getIdentifier());
		link2.setLinkType(Link.LinkType.INTERNAL.toString());
		link2.setInternalLinkIdentifier(internalLinkIdentifier.getId());
		link2.setProtocal("http://");

		myURL = new StringBuffer();
		if(InodeUtils.isSet(internalLinkIdentifier.getHostId())) {
			myURL.append(host.getHostname());
		}
		myURL.append(internalLinkIdentifier.getURI());
		link2.setUrl(myURL.toString());
		WebAssetFactory.createAsset(link2, user.getUserId(), ftest2);
		versionableAPI.setLive(link2);

		/*Adding file asset to folder */
		final String fileTitle = "testMove.txt";
		final File destFile = testFolder.newFile(fileTitle);
		FileUtil.write(destFile, "helloworld");

		Contentlet contentAsset3=new Contentlet();
		Structure st = StructureFactory.getStructureByVelocityVarName("FileAsset");
		contentAsset3.setStructureInode(st.getInode());
		contentAsset3.setHost(host.getIdentifier());
		contentAsset3.setProperty(FileAssetAPI.FILE_NAME_FIELD, fileTitle);
		contentAsset3.setProperty(FileAssetAPI.BINARY_FIELD, destFile);
		contentAsset3.setLanguageId(langId);
		contentAsset3.setProperty(FileAssetAPI.TITLE_FIELD, fileTitle);
		contentAsset3.setFolder(ftest2.getInode());
		contentAsset3= contentletAPI.checkin(contentAsset3, user, false);
		contentletAPI.publish(contentAsset3, user, false);

		//adding folder
		Folder ftest3 = folderAPI
				.createFolders(ftest.getPath()+"/ff1/ff3", host, user, false);

		//adding page
		final String page2Str ="page2";
		Contentlet contentAsset4=new Contentlet();
		contentAsset4.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset4.setHost(host.getIdentifier());
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page2Str);
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page2Str);
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page2Str);
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset4.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset4.setLanguageId(langId);
		contentAsset4.setFolder(ftest3.getInode());
		contentAsset4 = contentletAPI.checkin(contentAsset4, user, false);
		contentletAPI.publish(contentAsset4, user, false);

		/*adding page content*/
		final String title="movetest2";
		Contentlet contentAsset5=new Contentlet();
		st = StructureFactory.getStructureByVelocityVarName("webPageContent");
		contentAsset5.setStructureInode(st.getInode());
		contentAsset5.setHost(host.getIdentifier());
		contentAsset5.setProperty("title", title);
		contentAsset5.setLanguageId(langId);
		contentAsset5.setProperty("body", title);
		contentAsset5.setFolder(ftest1.getInode());
		contentAsset5= contentletAPI.checkin(contentAsset5, user, false);
		contentletAPI.publish(contentAsset5, user, false);

		Container container = new ContainerDataGen()
				.nextPersisted();
		/*Relate content to page*/
		final MultiTree m = new MultiTree(contentAsset4.getIdentifier(), container.getIdentifier(), contentAsset2.getIdentifier());
		APILocator.getMultiTreeAPI().saveMultiTree(m);

		final Folder destinationftest = folderAPI
				.createFolders("/folderMoveDestinationTest"+System.currentTimeMillis(), host, user, false);

		//moving folder and assets
		Thread.sleep(2000);
		folderAPI.move(ftest1, destinationftest, user, false);

		//validate that the folder and assets were moved
		final Folder  newftest1 = folderAPI
				.findFolderByPath(destinationftest.getPath()+ftest1.getName(), host, user, false);
		Assert.assertTrue("Folder ("+ftest1.getName()+") wasn't moved", newftest1 != null);

		List<Link> links = menuLinkAPI.findFolderMenuLinks(newftest1);
		Assert.assertTrue(links.size()==1 && links.get(0).getTitle().equals(linkStr));

		List<IHTMLPage> pages = htmlPageAssetAPI
				.getLiveHTMLPages(newftest1,user, false);
		Assert.assertTrue(String.format("Expected one live page titled [%s] in the moved folder [%s], found %d: %s",
				page0Str, newftest1.getPath(), pages.size(),
				pages.stream().map(IHTMLPage::getTitle).collect(Collectors.toList())),
				pages.size() == 1 && pages.get(0).getTitle().equals(page0Str));

		final Folder  newftest2 = folderAPI
				.findFolderByPath(newftest1.getPath()+ftest2.getName(), host, user, false);
		Assert.assertNotNull(newftest2);

		pages = htmlPageAssetAPI.getLiveHTMLPages(newftest2, user, false);
		Assert.assertTrue(pages.size() == 1 && pages.get(0).getTitle().equals(page1Str));

		links = menuLinkAPI.findFolderMenuLinks(newftest2);
		Assert.assertTrue(links.size()==1 && links.get(0).getTitle().equals(linkStr2));

		final List<FileAsset> files = fileAssetAPI
				.findFileAssetsByFolder(newftest2, user, false);
		Assert.assertTrue(files.size()==1 && files.get(0).getTitle().equals(fileTitle));

		final Folder  newftest3 = folderAPI
				.findFolderByPath(newftest1.getPath()+ftest3.getName(), host, user, false);
		Assert.assertNotNull(newftest3);

		pages = htmlPageAssetAPI.getLiveHTMLPages(newftest3,user, false);
		Assert.assertTrue(String.format("Expected one live page titled [%s] in the moved folder [%s], found %d: %s",
				page2Str, newftest3.getPath(), pages.size(),
				pages.stream().map(IHTMLPage::getTitle).collect(Collectors.toList())),
				pages.size() == 1 && pages.get(0).getTitle().equals(page2Str));

		final List<MultiTree> mt= APILocator.getMultiTreeAPI().getMultiTrees(pages.get(0).getIdentifier());
		Assert.assertTrue(mt.size() ==1 && mt.get(0).getParent2().equals(container.getIdentifier()) && mt.get(0).getChild().equals(contentAsset2.getIdentifier()) );
	}

	/**
	 * Method to test: {@link FolderAPI#move(Folder, Folder, User, boolean)}
	 * Given Scenario: A user who can read a folder but not edit it moves it into a folder where
	 * they may add children
	 * ExpectedResult: DotSecurityException, and the folder stays where it was
	 */
	@Test
	public void move_toFolder_withoutEditOnSource_throwsDotSecurityException() throws Exception {
		final Host site = new SiteDataGen().nextPersisted();
		final Folder source = new FolderDataGen().site(site).nextPersisted();
		final Folder destination = new FolderDataGen().site(site).nextPersisted();
		final String sourcePath = source.getPath();
		final User limitedUser = new UserDataGen().nextPersisted();
		grantPermissions(source, limitedUser, PermissionAPI.PERMISSION_READ);
		grantPermissions(destination, limitedUser, PermissionAPI.PERMISSION_READ
				| PermissionAPI.PERMISSION_EDIT | PermissionAPI.PERMISSION_CAN_ADD_CHILDREN);

		try {
			folderAPI.move(source, destination, limitedUser, false);
			Assert.fail("Moving a folder without EDIT permission on it should throw DotSecurityException");
		} catch (DotSecurityException e) {
			// expected
		}

		assertTrue(folderExists(sourcePath, site));
		assertFalse(folderExists(destination.getPath() + source.getName() + "/", site));
	}

	/**
	 * Method to test: {@link FolderAPI#move(Folder, Folder, User, boolean)}
	 * Given Scenario: A user with READ and EDIT on a folder moves it into a folder where they may
	 * add children
	 * ExpectedResult: the folder is moved under the destination
	 */
	@Test
	public void move_toFolder_withEditOnSource_movesFolder() throws Exception {
		final Host site = new SiteDataGen().nextPersisted();
		final Folder source = new FolderDataGen().site(site).nextPersisted();
		final Folder destination = new FolderDataGen().site(site).nextPersisted();
		final String sourcePath = source.getPath();
		final User limitedUser = new UserDataGen().nextPersisted();
		grantPermissions(source, limitedUser,
				PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);
		grantPermissions(destination, limitedUser, PermissionAPI.PERMISSION_READ
				| PermissionAPI.PERMISSION_EDIT | PermissionAPI.PERMISSION_CAN_ADD_CHILDREN);

		assertTrue(folderAPI.move(source, destination, limitedUser, false));

		assertFalse(folderExists(sourcePath, site));
		assertTrue(folderExists(destination.getPath() + source.getName() + "/", site));
	}

	/**
	 * Method to test: {@link FolderAPI#move(Folder, Host, User, boolean)}
	 * Given Scenario: A user who can read a sub-folder but not edit it moves it to the root of a
	 * site where they may add children
	 * ExpectedResult: DotSecurityException, and the folder stays where it was
	 */
	@Test
	public void move_toSite_withoutEditOnSource_throwsDotSecurityException() throws Exception {
		final Host site = new SiteDataGen().nextPersisted();
		final Folder parent = new FolderDataGen().site(site).nextPersisted();
		final Folder source = new FolderDataGen().parent(parent).nextPersisted();
		final String sourcePath = source.getPath();
		final User limitedUser = new UserDataGen().nextPersisted();
		grantPermissions(source, limitedUser, PermissionAPI.PERMISSION_READ);
		grantPermissions(site, limitedUser, PermissionAPI.PERMISSION_READ
				| PermissionAPI.PERMISSION_EDIT | PermissionAPI.PERMISSION_CAN_ADD_CHILDREN);

		try {
			folderAPI.move(source, site, limitedUser, false);
			Assert.fail("Moving a folder without EDIT permission on it should throw DotSecurityException");
		} catch (DotSecurityException e) {
			// expected
		}

		assertTrue(folderExists(sourcePath, site));
		assertFalse(folderExists("/" + source.getName() + "/", site));
	}

	/**
	 * Method to test: {@link FolderAPI#move(Folder, Host, User, boolean)}
	 * Given Scenario: A user with READ and EDIT on a sub-folder moves it to the root of a site
	 * where they may add children
	 * ExpectedResult: the folder is moved to the site root
	 */
	@Test
	public void move_toSite_withEditOnSource_movesFolder() throws Exception {
		final Host site = new SiteDataGen().nextPersisted();
		final Folder parent = new FolderDataGen().site(site).nextPersisted();
		final Folder source = new FolderDataGen().parent(parent).nextPersisted();
		final String sourcePath = source.getPath();
		final User limitedUser = new UserDataGen().nextPersisted();
		grantPermissions(source, limitedUser,
				PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT);
		grantPermissions(site, limitedUser, PermissionAPI.PERMISSION_READ
				| PermissionAPI.PERMISSION_EDIT | PermissionAPI.PERMISSION_CAN_ADD_CHILDREN);

		assertTrue(folderAPI.move(source, site, limitedUser, false));

		assertFalse(folderExists(sourcePath, site));
		assertTrue(folderExists("/" + source.getName() + "/", site));
	}

	private static void grantPermissions(final Permissionable permissionable, final User grantee,
			final int permissions) throws DotDataException, DotSecurityException {
		final Permission permission = new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
				permissionable.getPermissionId(),
				APILocator.getRoleAPI().loadRoleByKey(grantee.getUserId()).getId(),
				permissions, true);
		APILocator.getPermissionAPI().save(permission, permissionable, user, false);
	}

	private static boolean folderExists(final String path, final Host site)
			throws DotDataException, DotSecurityException {
		final Folder folder = folderAPI.findFolderByPath(path, site, user, false);
		return folder != null && InodeUtils.isSet(folder.getInode());
	}

	/**
	 * Test move folders with subfolders
	 * @throws Exception
	 */
	@SuppressWarnings("resource")
	@Test
	public void copy() throws Exception {

		/*
		 * Test 1:
		 * copy a page in the same folder
		 */
		Folder ftest = folderAPI
				.createFolders("/folderCopySourceTest"+System.currentTimeMillis(), host, user, false);
		//adding page
		final String pageStr ="mypage";
		Template template = new TemplateDataGen().nextPersisted();

		Contentlet contentAsset1=new Contentlet();
		contentAsset1.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset1.setHost(host.getIdentifier());
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, pageStr);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, pageStr);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, pageStr);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset1.setLanguageId(langId);
		contentAsset1.setFolder(ftest.getInode());
		contentAsset1 = contentletAPI.checkin(contentAsset1, user, false);
		contentletAPI.publish(contentAsset1, user, false);

		//copy page in same folder
		Contentlet contentAsset1Copy = contentletAPI.copyContentlet(contentAsset1, ftest, user, false);

		IHTMLPage page = htmlPageAssetAPI
				.getPageByPath(ftest.getPath()+pageStr, host, languageAPI
						.getDefaultLanguage().getId(), false);
		Assert.assertTrue(page != null && page.getTitle().contains(pageStr));
		page = htmlPageAssetAPI
				.getPageByPath(ftest.getPath()+pageStr+"_COPY", host, langId, false);
		Assert.assertTrue(page != null && page.getTitle().contains(pageStr));

		/*
		 * Test 2
		 * Copy folder (located at the second level) with a page, menu link, image asset and empty folder
		 */
		Folder ftest1 = folderAPI
				.createFolders(ftest.getPath()+"/fcopy1", host, user, false);
		Folder ftest2 = folderAPI
				.createFolders(ftest1.getPath()+"/fcopy2", host, user, false);
		Folder ftest3 = folderAPI
				.createFolders(ftest1.getPath()+"/fcopy3", host, user, false);

		/*adding page with content*/
		final String page1Str="mypage1";
		Contentlet contentAsset2=new Contentlet();
		contentAsset2.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset2.setHost(host.getIdentifier());
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page1Str);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page1Str);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page1Str);
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset2.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset2.setFolder(ftest1.getInode());
		contentAsset2 = contentletAPI.checkin(contentAsset2, user, false);
		contentletAPI.publish(contentAsset2, user, false);

		/*Adding content*/
		final String title="test1";
		Contentlet contentAsset3=new Contentlet();
		Structure st = StructureFactory.getStructureByVelocityVarName("webPageContent");
		contentAsset3.setStructureInode(st.getInode());
		contentAsset3.setHost(host.getIdentifier());
		contentAsset3.setProperty("title", title);
		contentAsset3.setLanguageId(langId);
		contentAsset3.setProperty("body", title);
		contentAsset3.setFolder(ftest1.getInode());
		contentAsset3= contentletAPI.checkin(contentAsset3, user, false);
		contentletAPI.publish(contentAsset3, user, false);

		Container container = new ContainerDataGen().nextPersisted();
		/*Relate content to page*/
		MultiTree m = new MultiTree(contentAsset2.getIdentifier(), container.getIdentifier(), contentAsset3.getIdentifier());
		APILocator.getMultiTreeAPI().saveMultiTree(m);

		/*Adding file asset to folder fcopy1*/
		File destFile = testFolder.newFile(LOGO_GIF_1);
		FileUtil.write(destFile, "helloworld");

		Contentlet contentAsset4=new Contentlet();
		st = StructureFactory.getStructureByVelocityVarName("FileAsset");
		contentAsset4.setStructureInode(st.getInode());
		contentAsset4.setHost(host.getIdentifier());
		contentAsset4.setProperty(FileAssetAPI.FILE_NAME_FIELD, LOGO_GIF_1);
		contentAsset4.setProperty(FileAssetAPI.BINARY_FIELD, destFile);
		contentAsset4.setLanguageId(langId);
		contentAsset4.setProperty(FileAssetAPI.TITLE_FIELD, LOGO_GIF_1);
		contentAsset4.setFolder(ftest1.getInode());
		contentAsset4 = contentletAPI.checkin(contentAsset4, user, false);
		contentletAPI.publish(contentAsset4, user, false);

		/*Adding a link*/
		final String linkStr="link1";
		Link link = new Link();
		link.setTitle(linkStr);
		link.setFriendlyName(linkStr);
		link.setParent(ftest1.getInode());
		link.setTarget("_blank");
		link.setModUser(user.getUserId());

		Contentlet pageContentlet = TestDataUtils.getPageContent(true, langId);
		page = APILocator.getHTMLPageAssetAPI().fromContentlet(pageContentlet);

		Identifier internalLinkIdentifier = identifierAPI.findFromInode(page.getIdentifier());
		link.setLinkType(Link.LinkType.INTERNAL.toString());
		link.setInternalLinkIdentifier(internalLinkIdentifier.getId());
		link.setProtocal("http://");

		StringBuffer myURL = new StringBuffer();
		if(InodeUtils.isSet(internalLinkIdentifier.getHostId())) {
			myURL.append(host.getHostname());
		}
		myURL.append(internalLinkIdentifier.getURI());
		link.setUrl(myURL.toString());
		WebAssetFactory.createAsset(link, user.getUserId(), ftest1);
		versionableAPI.setLive(link);

		/*Adding page and file asset to folder fcopy2*/
		destFile = testFolder.newFile(LOGO_GIF_2);
		FileUtil.write(destFile, "helloworld");

		Contentlet contentAsset5=new Contentlet();
		st = StructureFactory.getStructureByVelocityVarName("FileAsset");
		contentAsset5.setStructureInode(st.getInode());
		contentAsset5.setHost(host.getIdentifier());
		contentAsset5.setProperty(FileAssetAPI.FILE_NAME_FIELD, LOGO_GIF_2);
		contentAsset5.setProperty(FileAssetAPI.BINARY_FIELD, destFile);
		contentAsset5.setLanguageId(langId);
		contentAsset5.setProperty(FileAssetAPI.TITLE_FIELD, LOGO_GIF_2);
		contentAsset5.setFolder(ftest2.getInode());
		contentAsset5= contentletAPI.checkin(contentAsset5, user, false);
		contentletAPI.publish(contentAsset5 , user, false);

		final String pageStr2="page2";
		Contentlet contentAsset6=new Contentlet();
		contentAsset6.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset6.setHost(host.getIdentifier());
		contentAsset6.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, pageStr2);
		contentAsset6.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, pageStr2);
		contentAsset6.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, pageStr2);
		contentAsset6.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset6.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset6.setLanguageId(langId);
		contentAsset6.setFolder(ftest2.getInode());
		contentAsset6 = contentletAPI.checkin(contentAsset6, user, false);
		contentletAPI.publish(contentAsset6, user, false);

		/*Adding page and menu link to folder fcopy3*/
		String linkStr2="link2";
		Link link2 = new Link();
		link2.setTitle(linkStr2);
		link2.setFriendlyName(linkStr2);
		link2.setParent(ftest3.getInode());
		link2.setTarget("_blank");
		link2.setModUser(user.getUserId());

		pageContentlet = TestDataUtils.getPageContent(true, langId);
		page = APILocator.getHTMLPageAssetAPI().fromContentlet(pageContentlet);

		internalLinkIdentifier = identifierAPI.findFromInode(page.getIdentifier());
		link2.setLinkType(Link.LinkType.INTERNAL.toString());
		link2.setInternalLinkIdentifier(internalLinkIdentifier.getId());
		link2.setProtocal("http://");

		myURL = new StringBuffer();
		if(InodeUtils.isSet(internalLinkIdentifier.getHostId())) {
			myURL.append(host.getHostname());
		}
		myURL.append(internalLinkIdentifier.getURI());
		link2.setUrl(myURL.toString());
		WebAssetFactory.createAsset(link2, user.getUserId(), ftest3);
		versionableAPI.setLive(link2);

		final String pageStr3="page3";
		Contentlet contentAsset7=new Contentlet();
		contentAsset7.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset7.setHost(host.getIdentifier());
		contentAsset7.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, pageStr3);
		contentAsset7.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, pageStr3);
		contentAsset7.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, pageStr3);
		contentAsset7.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset7.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset7.setLanguageId(langId);
		contentAsset7.setFolder(ftest3.getInode());
		contentAsset7 = contentletAPI.checkin(contentAsset7, user, false);
		contentletAPI.publish(contentAsset7, user, false);

		final String title3="test3";
		Contentlet contentAsset8=new Contentlet();
		st = StructureFactory.getStructureByVelocityVarName("webPageContent");
		contentAsset8.setStructureInode(st.getInode());
		contentAsset8.setHost(host.getIdentifier());
		contentAsset8.setProperty("title", title3);
		contentAsset8.setLanguageId(langId);
		contentAsset8.setProperty("body", title3);
		contentAsset8.setFolder(ftest1.getInode());
		contentAsset8 = contentletAPI.checkin(contentAsset8, user, false);
		contentletAPI.publish(contentAsset8, user, false);

		/*Relate content to page*/
		final MultiTree m2 = new MultiTree(contentAsset7.getIdentifier(), container.getIdentifier(), contentAsset8.getIdentifier());
		APILocator.getMultiTreeAPI().saveMultiTree(m2);

		/*Copy folder*/
		Thread.sleep(2000);
		final Folder fcopydest = folderAPI
				.createFolders("/folderCopyDestinationTest"+System.currentTimeMillis(), host, user, false);
		folderAPI.copy(ftest1, fcopydest, user, false);

		/*validate that the folderfcopy1 exist*/
		Folder  newftest1 = folderAPI
				.findFolderByPath(fcopydest.getPath()+ftest1.getName(), host, user, false);
		Assert.assertTrue("Folder ("+ftest1.getName()+") wasn't moved", newftest1 != null);

		/*validate that folder page, page content, file asset, link and sub folders were copied*/
		page = htmlPageAssetAPI
				.getPageByPath(newftest1.getPath()+page1Str, host, langId, false);
		Assert.assertTrue(page != null && page.getTitle().contains(pageStr));

		List<MultiTree> mt= APILocator.getMultiTreeAPI().getMultiTrees(page.getIdentifier());
		Assert.assertTrue(mt.size() ==1 && mt.get(0).getParent2().equals(container.getIdentifier()) && mt.get(0).getChild().equals(contentAsset3.getIdentifier()) );
		Thread.sleep(3000);
		List<FileAsset> files = fileAssetAPI
				.findFileAssetsByFolder(newftest1, user, false);
		Assert.assertTrue(files.size()==1 && files.get(0).getTitle().equals(LOGO_GIF_1));

		List<Link> links = menuLinkAPI.findFolderMenuLinks(newftest1);
		Assert.assertTrue(links.size()==1 && links.get(0).getTitle().equals(linkStr));

		Folder  newftest2 = folderAPI
				.findFolderByPath(newftest1.getPath()+ftest2.getName(), host, user, false);
		Assert.assertTrue("Folder ("+ftest2.getName()+") wasn't moved", newftest2 != null);

		/*validate page and file asset in folder fcopy2*/
		files = fileAssetAPI.findFileAssetsByFolder(newftest2, user, false);
		Assert.assertTrue(files.size()==1 && files.get(0).getTitle().equals(LOGO_GIF_2));

		page = htmlPageAssetAPI
				.getPageByPath(newftest2.getPath()+pageStr2, host, langId, false);
		Assert.assertTrue(page != null && page.getTitle().contains(pageStr2));

		Folder  newftest3 = folderAPI
				.findFolderByPath(newftest1.getPath()+ftest3.getName(), host, user, false);
		Assert.assertTrue("Folder ("+ftest3.getName()+") wasn't moved", newftest3 != null);

		/*validate page and menu link in folder fcopy3*/
		links = menuLinkAPI.findFolderMenuLinks(newftest3);
		Assert.assertTrue(links.size()==1 && links.get(0).getTitle().equals(linkStr2));

		page = htmlPageAssetAPI
				.getPageByPath(newftest3.getPath()+pageStr3, host, langId, false);
		Assert.assertTrue(page != null && page.getTitle().contains(pageStr3));

		mt= APILocator.getMultiTreeAPI().getMultiTrees(page.getIdentifier());
		Assert.assertTrue(mt.size() ==1 && mt.get(0).getParent2().equals(container.getIdentifier()) && mt.get(0).getChild().equals(contentAsset8.getIdentifier()) );

	}

	/**
	 * Test delete folders with multilingua pages
	 * @throws Exception
	 */
	@Test
	public void delete() throws Exception {
		final long langIdES = TestDataUtils.getSpanishLanguage().getId();

		final String folderPath = "/folderDeleteSourceTest"+System.currentTimeMillis();
		final Folder ftest = folderAPI.createFolders(folderPath, host, user, false);

		final String folderIdentifier = ftest.getIdentifier();

		//adding page
		String pageStr ="mypage";
		Template template = new TemplateDataGen().nextPersisted();

		/*create page content multilingual */
		Contentlet contentAsset1=new Contentlet();
		contentAsset1.setStructureInode(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset1.setHost(host.getIdentifier());
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, pageStr);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, pageStr);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, pageStr);
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset1.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset1.setLanguageId(langId);
		contentAsset1.setFolder(ftest.getInode());
		contentAsset1 = contentletAPI.checkin(contentAsset1, user, false);
		contentletAPI.publish(contentAsset1, user, false);

		contentAsset1.setLanguageId(langIdES);
		contentAsset1.setInode(null);
		contentAsset1.setIndexPolicy(IndexPolicy.FORCE);
		contentAsset1 = contentletAPI.checkin(contentAsset1, user, false);
		contentletAPI.publish(contentAsset1, user, false);

		folderAPI.delete(ftest, user, false);

		/*validate that the folder and pages were deleted*/
		final Folder  folder = folderAPI.findFolderByPath(folderPath, host, user, false);
		Assert.assertTrue(folder.getInode() == null);

		IHTMLPage page = htmlPageAssetAPI
				.getPageByPath(folderPath+"/"+pageStr, host, langId, false);
		Assert.assertTrue(page == null);

		page = htmlPageAssetAPI
				.getPageByPath(folderPath+"/"+pageStr, host, langIdES, false);
		Assert.assertTrue(page == null);

		final Identifier dbFolderIdentifier = identifierAPI.find(folderIdentifier);
		Assert.assertTrue(dbFolderIdentifier == null || !UtilMethods.isSet(dbFolderIdentifier.getId()));
	}

	@Test
	public void deleteFolderWithContentTypeInIt() throws DotDataException, DotSecurityException {
		final String folderPath = "/folder_with_content"+System.currentTimeMillis();
		ContentType contentType = null;
		Folder folder = null;
		try {
			folder = folderAPI.createFolders(folderPath, host, user, false);

			contentType = ContentTypeBuilder
					.builder(BaseContentType.getContentTypeClass(BaseContentType.CONTENT.ordinal()))
					.description("Content Type For Folder").folder(folder.getInode())
					.host(folder.getHostId()).name("ContentTypeForFolder")
					.owner(APILocator.systemUser().toString()).build();
			contentType = contentTypeAPI.save(contentType);

			folderAPI.delete(folder, user, false);

			folder = folderAPI.findFolderByPath(folderPath, host, user, false);
			Assert.assertTrue(folder.getInode() == null);

			contentType = contentTypeAPI.find(contentType.inode());
			Assert.assertTrue(contentType != null);
			Assert.assertTrue(contentType.host().equals(host.getIdentifier()));
			Assert.assertTrue(contentType.folder().equals(FolderAPI.SYSTEM_FOLDER));
		}finally{
			if (contentType != null){
				contentTypeAPI.delete(contentType);
			}

			if (folder != null && folder.getInode() != null){
				folderAPI.delete(folder, user, false);
			}
		}
	}

	/**
	 * Creates a folder with the following content:
	 * - A page with diff live and working versions
	 * - A file asset with diff live and working versions
	 * - A page with only live version
	 * - A page with only working version
	 * - Spanish Version of a page
	 * - Spanish Version of a file asset
	 *
	 * Copies the folder to a new destination.
	 * Should copy all the content successfully.
	 * @throws DotDataException
	 * @throws DotSecurityException
	 * @throws IOException
	 */
	@Test
	public void test_copyFolder_contentWithLiveAndWorkingVersionsAndMultilingual() throws DotDataException, DotSecurityException, IOException {
		final Host host = new SiteDataGen().nextPersisted();
		final Folder folder = new FolderDataGen().site(host).nextPersisted();
		final ContentType contentTypeToPage = new ContentTypeDataGen().host(host).nextPersisted();
		final Container container = new ContainerDataGen().withContentType(contentTypeToPage, "")
				.nextPersisted();

		final TemplateLayout templateLayout = new TemplateLayoutDataGen().withContainer(container)
				.next();
		final Template template = new TemplateDataGen().drawedBody(templateLayout).nextPersisted();

		final Contentlet htmlPageAsset = new HTMLPageDataGen(host, template).host(host).folder(folder)
				.languageId(langId).nextPersisted();
		ContentletDataGen.publish(htmlPageAsset);

		final Contentlet htmlPageAssetNewVersion = APILocator.getContentletAPI().checkout(htmlPageAsset.getInode(),user,false);
		htmlPageAssetNewVersion.setSortOrder(3);
		APILocator.getContentletAPI().checkin(htmlPageAssetNewVersion, user, false);

		final Contentlet htmlPageAssetSpanish = APILocator.getContentletAPI().checkout(htmlPageAsset.getInode(),user,false);
		htmlPageAssetSpanish.setLanguageId(TestDataUtils.getSpanishLanguage().getId());
		APILocator.getContentletAPI().checkin(htmlPageAssetSpanish, user, false);

		final Contentlet fileAsset = new FileAssetDataGen(folder, "this is content").nextPersisted();
		ContentletDataGen.publish(fileAsset);

		final Contentlet fileAssetNewVersion = APILocator.getContentletAPI().checkout(fileAsset.getInode(),user,false);
		fileAsset.setSortOrder(3);
		APILocator.getContentletAPI().checkin(fileAssetNewVersion, user, false);

		final Contentlet fileAssetSpanish = APILocator.getContentletAPI().checkout(fileAsset.getInode(),user,false);
		fileAssetSpanish.setLanguageId(TestDataUtils.getSpanishLanguage().getId());
		APILocator.getContentletAPI().checkin(fileAssetSpanish, user, false);

		final Contentlet htmlPageAssetLive = new HTMLPageDataGen(host, template).host(host).folder(folder)
				.languageId(langId).nextPersisted();
		ContentletDataGen.publish(htmlPageAssetLive);

		final Contentlet htmlPageAssetWorking = new HTMLPageDataGen(host, template).host(host).folder(folder)
				.languageId(langId).nextPersisted();

		final Folder destinationFolder = folderAPI
				.createFolders("/folderCopyDestinationTest" + System.currentTimeMillis(), host,
						user, false);

		//Copy folder
		folderAPI.copy(folderAPI.find(htmlPageAsset.getFolder(), user, false), destinationFolder,
				user, false);

		Assert.assertEquals(6,folderAPI.getWorkingContent(folder,user,false).size());
	}

	/**
	 * <b>Method to test:</b> {@link FolderAPI#copy(Folder, Folder, User, boolean)}<br></br>
	 * <b>Given Scenario:</b> Copying a folder that contains pieces of content with relation_type (multi_tree table)
	 * different from {@link ContainerUUID#UUID_LEGACY_VALUE}<br></br>
	 * <b>ExpectedResult:</b> the folder should be copied with its pieces of content without duplication.
	 *
	 * @throws DotDataException
	 * @throws DotSecurityException
	 * @throws IOException
	 */
	@Test
	public void testCopyFolderDoesNotDuplicateContent()
			throws DotDataException, DotSecurityException, IOException {
		final Host host = new SiteDataGen().nextPersisted();
		final Folder folder = new FolderDataGen().site(host).nextPersisted();
		final ContentType contentTypeToPage = new ContentTypeDataGen().host(host).nextPersisted();
		final Container container = new ContainerDataGen().withContentType(contentTypeToPage, "")
				.nextPersisted();

		final TemplateLayout templateLayout = new TemplateLayoutDataGen().withContainer(container)
				.next();
		final Template template = new TemplateDataGen().drawedBody(templateLayout).nextPersisted();

		final Contentlet htmlPageAsset = new HTMLPageDataGen(host, template).host(host).folder(folder)
				.languageId(langId).nextPersisted();

		final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user);
		final ContentType contentGenericType = contentTypeAPI.find("webPageContent");
		final Contentlet contentlet = new ContentletDataGen(contentGenericType)
				.languageId(langId)
				.host(host)
				.setProperty("title", "genericContent")
				.setProperty("author", "systemUser")
				.setProperty("body", "{\"type\":\"doc\",\"attrs\":{\"charCount\":20,\"wordCount\":3,\"readingTime\":1},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"Generic Content Body\"}]}]}").nextPersisted();

		/*Relate content to page*/
		final MultiTree multiTree =  new MultiTree(htmlPageAsset.getIdentifier(),
				container.getIdentifier(),
				contentlet.getIdentifier(), getDotParserContainerUUID(UUIDGenerator.generateUuid()), 0);

		APILocator.getMultiTreeAPI()
				.overridesMultitreesByPersonalization(htmlPageAsset.getIdentifier(),
						MultiTree.DOT_PERSONALIZATION_DEFAULT, CollectionsUtils.list(multiTree));

		final Folder destinationFolder = folderAPI
				.createFolders("/folderCopyDestinationTest" + System.currentTimeMillis(), host,
						user, false);

		//Copy folder
		folderAPI.copy(folderAPI.find(htmlPageAsset.getFolder(), user, false), destinationFolder,
				user, false);

		//Compare results. There shouldn't be duplicates
		final IHTMLPage copiedPage = htmlPageAssetAPI
				.getPageByPath(destinationFolder.getPath() + folder.getName()
						+ "/" + ((HTMLPageAsset) htmlPageAsset).getPageUrl(), host, langId, false);
		assertNotNull(copiedPage);

		final List<MultiTree> multiTrees = APILocator.getMultiTreeAPI()
				.getMultiTrees(copiedPage.getIdentifier());
		assertEquals(1, multiTrees.size());
		assertEquals(container.getIdentifier(), multiTrees.get(0).getContainer());
		assertEquals(contentlet.getIdentifier(), multiTrees.get(0).getContentlet());

	}

	@Test
	public void testFindSubFolders() throws DotDataException, DotSecurityException {
		String folderPath1, folderPath2;
		Folder folder1 , folder2;

		folder1     = null;
		folder2     = null;
		folderPath1 = "/folder1"+System.currentTimeMillis();
		folderPath2 = folderPath1 + "/folder2";

		try{
			folder1 = folderAPI.createFolders(folderPath1, host, user, false);
			folder2 = folderAPI.createFolders(folderPath2, host, user, false);

			folder2.setOwner("folder2's owner");

			folderAPI.save(folder2, user, false);
			final List<Folder> folders = folderAPI.findSubFolders(folder1, false);

			Assert.assertNotNull(folders);
			Assert.assertTrue(folders.size() == 1);

			Folder result = folders.get(0);
			Assert.assertEquals(folder2.getInode(), result.getInode());
			Assert.assertTrue(
					result.getOwner() != null && result.getOwner().equals(folder2.getOwner()));
		}finally{
			if (folder2 != null){
				folderAPI.delete(folder2, user, false);
			}

			if (folder1 != null){
				folderAPI.delete(folder1, user, false);
			}
		}
	}

	@Test
	public void testFindSubFoldersByHost() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final String folderPath = "/folder"+System.currentTimeMillis();

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);

		final List<Folder> folders = folderAPI.findSubFolders(newHost, false);

		Assert.assertNotNull(folders);
		Assert.assertFalse(folders.isEmpty());
	}

	/**
	 * Method to test: findSubFoldersByParent
	 * Given Scenario: Create a host and folder under it, get the folders living directly under the host.
	 * ExpectedResult: the folder created.
	 *
	 */
	@Test
	public void testFindSubFoldersByParent_parentIsHost() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final String folderPath = "/folder"+System.currentTimeMillis();

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);

		final List<Folder> folders = folderAPI.findSubFoldersByParent(newHost, user,false);

		Assert.assertNotNull(folders);
		Assert.assertFalse(folders.isEmpty());
		Assert.assertEquals(folder.getPath(),folders.get(0).getPath());
	}

	/**
	 * Method to test: findSubFoldersByParent
	 * Given Scenario: Create a host, folder and a subfolder under it, get the folders living directly under the folder.
	 * ExpectedResult: the subfolder created.
	 *
	 */
	@Test
	public void testFindSubFoldersByParent_parentIsFolder() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final String folder1Path = "/folder"+System.currentTimeMillis();
		final String folder2Path = "/subfolder"+System.currentTimeMillis();

		final Folder folder = folderAPI.createFolders(folder1Path, newHost, user, false);
		folder.setOwner("folder's owner");
		final Folder subfolder = folderAPI.createFolders(folder1Path+folder2Path, newHost, user, false);
		subfolder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);

		final List<Folder> folders = folderAPI.findSubFoldersByParent(folder, user,false);

		Assert.assertNotNull(folders);
		Assert.assertFalse(folders.isEmpty());
		Assert.assertTrue(folder2Path.contains(folders.get(0).getTitle()));
	}

	@Test
	public void testFindFoldersByHost() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final String folderPath = "/folder"+System.currentTimeMillis();

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);

		final List<Folder> folders = folderAPI.findFoldersByHost(newHost, user, false);

		Assert.assertNotNull(folders);
		Assert.assertFalse(folders.isEmpty());
	}

	@Test
	public void testFindThemes() throws DotDataException, DotSecurityException {

		//Create a test theme folder
		final String themeFolderPath = "/application/themes/testTheme" + System.currentTimeMillis();
		folderAPI.createFolders(themeFolderPath, host, user, false);

		final List<Folder> folders = folderAPI.findThemes(host, user, false);

		Assert.assertNotNull(folders);
		Assert.assertFalse(folders.isEmpty());
	}

	@Test
	public void testFindSubFoldersTitleSort() throws DotDataException, DotSecurityException {
		String folderPath1, folderPath2, folderPath3;
		Folder folder1 , folder2, folder3;

		folder1     = null;
		folder2     = null;
		folder3     = null;
		folderPath1 = "/folder1"+System.currentTimeMillis();
		folderPath2 = folderPath1 + "/folder2";
		folderPath3 = folderPath1 + "/folder3";

		try{
			folder1 = folderAPI.createFolders(folderPath1, host, user, false);
			folder2 = folderAPI.createFolders(folderPath2, host, user, false);
			folder3 = folderAPI.createFolders(folderPath3, host, user, false);

			List<Folder> folders = folderAPI.findSubFoldersTitleSort(folder1, user, false);

			Assert.assertNotNull(folders);
			Assert.assertTrue(folders.size() == 2);
			Assert.assertEquals(folder2.getInode(), folders.get(0).getInode());
		}finally{
			if (folder3 != null){
				folderAPI.delete(folder3, user, false);
			}

			if (folder2 != null){
				folderAPI.delete(folder2, user, false);
			}

			if (folder1 != null){
				folderAPI.delete(folder1, user, false);
			}
		}
	}

	@Test
	public void testGetLinks() throws Exception {

		String containerName, linkStr, page0Str, userId;

		Host host = hostAPI.findDefaultHost(user, false);
		long id = System.currentTimeMillis();
		linkStr = "link" + id;
		userId = user.getUserId();

		final ContentType widgetContentType = TestDataUtils.getWidgetLikeContentType();

		//Create new folder
		Folder ftest = folderAPI.createFolders("/folderTest" + id, host, user, false);
		ftest.setOwner(userId);
		folderAPI.save(ftest, user, false);

		/**
		 * Create new container
		 */
		Container container = new Container();
		containerName = "container" + id;

		container.setFriendlyName(containerName);
		container.setTitle(containerName);
		container.setOwner(userId);
		container.setMaxContentlets(5);
		container.setPreLoop("preloop code");
		container.setPostLoop("postloop code");

		List<ContainerStructure> csList = new ArrayList<>();
		ContainerStructure cs = new ContainerStructure();
		cs.setStructureId(widgetContentType.inode());
		cs.setCode("<div><h3>content $!{title}</h3><p>$!{body}</p></div>");
		csList.add(cs);
		container = containerAPI.save(container, csList, host, user, false);
		PublishFactory.publishAsset(container, user, false, false);

		/**
		 * Create new template
		 */
		String templateBody = "<html><body> #parseContainer('" + container.getIdentifier()
				+ "') </body></html>";
		String templateTitle = "template" + id;

		//Create template
		Template template = new Template();
		template.setTitle(templateTitle);
		template.setBody(templateBody);
		template.setOwner(user.getUserId());
		template.setDrawedBody(templateBody);
		template = templateAPI.saveTemplate(template, host, user, false);
		PublishFactory.publishAsset(template, user, false, false);

		//Create new page
		page0Str = "page" + id;
		Contentlet contentAsset = new Contentlet();
		contentAsset
				.setContentTypeId(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		contentAsset.setHost(host.getIdentifier());
		contentAsset.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, page0Str);
		contentAsset.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, page0Str);
		contentAsset.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, page0Str);
		contentAsset.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		contentAsset.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		contentAsset.setLanguageId(languageAPI.getDefaultLanguage().getId());
		contentAsset.setFolder(ftest.getInode());
		contentAsset = contentletAPI.checkin(contentAsset, user, false);
		contentletAPI.publish(contentAsset, user, false);

		Identifier internalLinkIdentifier = identifierAPI
				.findFromInode(contentAsset.getIdentifier());

		StringBuffer myURL = new StringBuffer();
		if (InodeUtils.isSet(internalLinkIdentifier.getHostId())) {
			myURL.append(host.getHostname());
		}
		myURL.append(internalLinkIdentifier.getURI());

		Link link = new Link();
		link.setTitle(linkStr);
		link.setFriendlyName(linkStr);
		link.setParent(ftest.getInode());
		link.setTarget("_blank");
		link.setOwner(userId);
		link.setModUser(userId);
		link.setLinkType(Link.LinkType.INTERNAL.toString());
		link.setInternalLinkIdentifier(internalLinkIdentifier.getId());
		link.setProtocal("http://");
		link.setUrl(myURL.toString());
		WebAssetFactory.createAsset(link, userId, ftest);

		List<Link> links = folderAPI.getLinks(ftest, user, false);

		Assert.assertNotNull(links);
		Assert.assertFalse(links.isEmpty());
		Assert.assertEquals(link.getIdentifier(), links.get(0).getIdentifier());
		Assert.assertEquals(link.getInode(), links.get(0).getInode());
	}

	@DataProvider
	public static Object[] reservedFolderNames() {
		return FolderAPIImpl.reservedFolderNames.toArray();
	}

	@Test(expected = InvalidFolderNameException.class)
	@UseDataProvider("reservedFolderNames")
	public void testSave_BlacklistedName_ShouldFail(final String reservedName)
			throws DotDataException, DotSecurityException {
		Identifier newIdentifier=null;
		try {
			final Folder invalidFolder = new FolderDataGen().name(reservedName).next();
			newIdentifier = identifierAPI.createNew(invalidFolder, host);
			invalidFolder.setIdentifier(newIdentifier.getId());
			folderAPI.save(invalidFolder, APILocator.systemUser(), false);
		} finally {
			if (newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	@UseDataProvider("reservedFolderNames")
	public void testCopyToFolder_BlacklistedName_ShouldSucceed(final String reservedName)
			throws DotDataException, DotSecurityException, IOException {

		Identifier newIdentifier = null;

		try {
			final Folder invalidFolder = new FolderDataGen().name(reservedName).next();
			newIdentifier = identifierAPI.createNew(invalidFolder, host);
			invalidFolder.setIdentifier(newIdentifier.getId());

			final Folder newFolder = new FolderDataGen().nextPersisted();

			folderAPI.copy(invalidFolder, newFolder, APILocator.systemUser(), false);
		} finally {
			if (newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	@Test(expected = InvalidFolderNameException.class)
	@UseDataProvider("reservedFolderNames")
	public void testCopyToHost_BlacklistedName_ShouldFail(final String reservedName)
			throws DotDataException, DotSecurityException, IOException {
		Identifier newIdentifier=null;
		try {
			final Folder invalidFolder = new FolderDataGen().name(reservedName).next();
			newIdentifier = identifierAPI.createNew(invalidFolder, host);
			invalidFolder.setIdentifier(newIdentifier.getId());
			final Host newHost = new SiteDataGen().nextPersisted();
			folderAPI.copy(invalidFolder, newHost, APILocator.systemUser(), false);
		} finally {
			if (newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	@Test(expected = InvalidFolderNameException.class)
	@UseDataProvider("reservedFolderNames")
	public void testRename_BlacklistedName_ShouldFail(final String reservedName)
			throws DotDataException, DotSecurityException {

		Identifier newIdentifier = null;

		try {
			final Folder folder = new FolderDataGen()
					.name("testFolderRename" + System.currentTimeMillis()).next();
			newIdentifier = identifierAPI.createNew(folder, host);
			folder.setIdentifier(newIdentifier.getId());
			folderAPI.save(folder, APILocator.systemUser(), false);

			folderAPI.renameFolder(folder, reservedName, user, false);
		} finally {
			if(newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	@Test(expected = InvalidFolderNameException.class)
	@UseDataProvider("reservedFolderNames")
	public void testCreateFolders_AtRootLevel_BlacklistedName_ShouldFail(final String reservedName)
			throws DotDataException, DotSecurityException {
		final String foldersString = "/" + reservedName;
		folderAPI.createFolders(foldersString,host,user,false);
	}

	@Test(expected = InvalidFolderNameException.class)
	@UseDataProvider("reservedFolderNames")
	public void testSave_BlacklistedName_NotAtRootLevel_ShouldSucceed(final String reservedName)
			throws DotDataException, DotSecurityException {
		Identifier newIdentifier = null;

		try {
			final Folder parentFolder = new FolderDataGen().next();
			final Folder invalidFolder = new FolderDataGen().parent(parentFolder)
					.name(reservedName).next();
			newIdentifier = identifierAPI.createNew(invalidFolder, host);
			invalidFolder.setIdentifier(newIdentifier.getId());
			folderAPI.save(invalidFolder, APILocator.systemUser(), false);
		} finally {
			if (newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	@Test(expected = InvalidFolderNameException.class)
	@UseDataProvider("reservedFolderNames")
	public void testRename_BlacklistedName_NotAtRootLevel_ShouldSucceed(final String reservedName)
			throws DotDataException, DotSecurityException {
		Identifier newIdentifier = null;

		try {
			final Folder parentFolder = new FolderDataGen().next();
			final Folder folder = new FolderDataGen().parent(parentFolder)
					.name("testFolderRename" + System.currentTimeMillis()).next();
			newIdentifier = identifierAPI.createNew(folder, host);
			folder.setIdentifier(newIdentifier.getId());
			folderAPI.save(folder, APILocator.systemUser(), false);

			folderAPI.renameFolder(folder,reservedName,user,false);
		} finally {
			if (newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	@UseDataProvider("reservedFolderNames")
	public void testCreateFolders_NotAtRootLevel_BlacklistedName_ShouldSucceed(final String reservedName)
			throws DotDataException, DotSecurityException {
		Folder folder = null;
		try {
			final String foldersString = "/testFolders/" + reservedName;
			folder = folderAPI.createFolders(foldersString, host, user, false);
		} finally {
			if(folder!=null) {
				APILocator.getFolderAPI().delete(folder, APILocator.systemUser(), false);
			}
		}
	}

	/**
	 * Method to test: findFolderByPath in the FolderAPI
	 * Given Scenario: Create a folder and get the folder using the path and the admin user.
	 * ExpectedResult: The folder created.
	 *
	 */
	@Test
	public void test_findFolderByPath_Admin_success() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final String folderPath = "/folder"+System.currentTimeMillis();

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);

		fc.removeFolder(folder, identifierAPI.find(folder.getIdentifier()));
		final Folder folderByPath = folderAPI.findFolderByPath(folderPath, newHost, user,false);

		Assert.assertNotNull(folderByPath);
		Assert.assertEquals(folder.getInode(), folderByPath.getInode());
		Assert.assertEquals(folder.getOwner(), folderByPath.getOwner());
	}

	/**
	 * Method to test: findFolderByPath in the FolderAPI
	 * Given Scenario: call the findFolderByPath but the host is null
	 * ExpectedResult: null
	 *
	 */
	@Test
	public void test_findFolderByPath_Admin_HostisNull_returnNullFolder() throws DotDataException, DotSecurityException {

		final Folder folderByPath = folderAPI.findFolderByPath("/", (String) null, user,false);

		assertNull(folderByPath);
	}

	/**
	 * Method to test: findFolderByPath in the FolderAPI
	 * Given Scenario: call the findFolderByPath but the path is null
	 * ExpectedResult: null
	 *
	 */
	@Test
	public void test_findFolderByPath_Admin_PathisNull_returnNullFolder() throws DotDataException, DotSecurityException {

		final Folder folderByPath = folderAPI.findFolderByPath(null, host, user,false);

		assertNull(folderByPath);
	}

	/**
	 * Method to test: findFolderByPath in the FolderAPI
	 * Given Scenario: Create a folder using the admin user, now using a limited user try to get
	 * the created folder by path, but the user does not have permissions over the host
	 * ExpectedResult: DotSecurityException.class, since the user does not have permissions over the host
	 *
	 */
	@Test (expected = DotSecurityException.class)
	public void test_findFolderByPath_UserNoPermissionsOverHost_returnDotSecurityException() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final long currentTime = System.currentTimeMillis();
		final String folderPath = "/folder"+currentTime;

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);
		fc.removeFolder(folder, identifierAPI.find(folder.getIdentifier()));

		final User limitedUser = new UserDataGen().nextPersisted();

		folderAPI.findFolderByPath(folderPath, newHost, limitedUser,false);
	}

	/**
	 * Method to test: findFolderByPath in the FolderAPI
	 * Given Scenario: Create a folder using the admin user, now using a limited user try to get
	 * the created folder by path, but the user does not have permissions over the folder
	 * ExpectedResult: DotSecurityException.class, since the user does not have permissions over the folder
	 *
	 */
	@Test (expected = DotSecurityException.class)
	public void test_findFolderByPath_UserNoPermissionsOverFolder_returnDotSecurityException() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final long currentTime = System.currentTimeMillis();
		final String folderPath = "/folder"+currentTime;

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);
		fc.removeFolder(folder, identifierAPI.find(folder.getIdentifier()));

		final User limitedUser = new UserDataGen().nextPersisted();

		//Give Permissions Over the Host
		final Permission permissions = new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
				newHost.getPermissionId(),
				APILocator.getRoleAPI().loadRoleByKey(limitedUser.getUserId()).getId(),
				PermissionAPI.PERMISSION_READ, true);
		APILocator.getPermissionAPI().save(permissions, newHost, user, false);

		folderAPI.findFolderByPath(folderPath, newHost, limitedUser,false);
	}

	/**
	 * Method to test: findFolderByPath in the FolderAPI
	 * Given Scenario: Create a folder using the admin user, now using a limited user try to get
	 * the created folder by path, user has permissions over the folder and the host
	 * ExpectedResult: the requested folder
	 *
	 */
	@Test
	public void test_findFolderByPath_UserWithPermissionsOverFolderAndHost_success() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final long currentTime = System.currentTimeMillis();
		final String folderPath = "/folder"+currentTime;

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		folder.setOwner("folder's owner");

		folderAPI.save(folder, user, false);
		fc.removeFolder(folder, identifierAPI.find(folder.getIdentifier()));

		final User limitedUser = new UserDataGen().nextPersisted();

		//Give Permissions Over the Host
		Permission permissions = new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
				newHost.getPermissionId(),
				APILocator.getRoleAPI().loadRoleByKey(limitedUser.getUserId()).getId(),
				PermissionAPI.PERMISSION_READ, true);
		APILocator.getPermissionAPI().save(permissions, newHost, user, false);
		//Give Permissions Over the Folder
		permissions = new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE,
				folder.getPermissionId(),
				APILocator.getRoleAPI().loadRoleByKey(limitedUser.getUserId()).getId(),
				PermissionAPI.PERMISSION_READ, true);
		APILocator.getPermissionAPI().save(permissions, folder, user, false);

		final Folder folderByPath = folderAPI.findFolderByPath(folderPath, newHost, limitedUser,false);

		Assert.assertNotNull(folderByPath);
		Assert.assertEquals(folder.getInode(), folderByPath.getInode());
		Assert.assertEquals(folder.getOwner(), folderByPath.getOwner());
	}

	
	
    /**
     * this method tests that when you create a folder with a default file type and then create folders
     * underneith it, that the children folders inherit the parent's default file type. This is
     * especially used when creating folders via webdav
     * 
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void test_folders_inherit_the_filetypes_of_their_parents() throws DotDataException, DotSecurityException {
        final Host newHost = new SiteDataGen().nextPersisted();
        final long currentTime = System.currentTimeMillis();

        final ContentType fileAssetType = contentTypeAPI.find(FileAssetAPI.DEFAULT_FILE_ASSET_STRUCTURE_VELOCITY_VAR_NAME);
        ContentType newFileAssetType = ContentTypeBuilder
                        .builder(fileAssetType)
                        .id(null)
                        .variable("fileAsset"  + currentTime)
                        .name("fileAsset"  + currentTime)
                        .build();
        
        newFileAssetType =  contentTypeAPI.save(newFileAssetType);
        

        
        assertEquals(newFileAssetType.variable(),"fileAsset"  + currentTime);
        assert(newFileAssetType.id()!=null);
        
        final Folder parentFolder = new FolderDataGen().defaultFileType(newFileAssetType.id()).site(newHost).nextPersisted();
        assertEquals(parentFolder.getDefaultFileType(), newFileAssetType.id());
        
        
        final String folderPath = parentFolder.getPath() + "folder1/folder2/folder3";

        folderAPI.createFolders(folderPath, newHost, user, false);

        // /path/folder1
        Folder folder1 = folderAPI.findFolderByPath(parentFolder.getPath() + "/folder1", newHost, user, false);
        assert(folder1!=null);
        assertEquals(folder1.getDefaultFileType(), newFileAssetType.id());
        
        // /path/folder2
        Folder folder2 = folderAPI.findFolderByPath(parentFolder.getPath() + "/folder1/folder2", newHost, user, false);
        assert(folder2!=null);
        assertEquals(folder2.getDefaultFileType(), newFileAssetType.id());
        
        // /path/folder3
        Folder folder3 = folderAPI.findFolderByPath(parentFolder.getPath() + "/folder1/folder2/folder3", newHost, user, false);
        assert(folder3!=null);
        assertEquals(folder3.getDefaultFileType(), newFileAssetType.id());        
    }

	/**
	 * Method to test: {@link FolderAPI#exists(String)}
	 * Given Scenario: Given an existing folder, invoking {@link FolderAPI#exists(String)} using
	 * folder's inode or folder's identifier should return true
	 * ExpectedResult: {@link FolderAPI#exists(String)} must return true
	 *
	 */
	@Test
	public void testExists() throws DotDataException, DotSecurityException {
		final Host newHost = new SiteDataGen().nextPersisted();
		final long currentTime = System.currentTimeMillis();
		final String folderPath = "/folder" + currentTime;

		final Folder folder = folderAPI.createFolders(folderPath, newHost, user, false);
		assertTrue(folderAPI.exists(folder.getInode()));
		assertTrue(folderAPI.exists(folder.getIdentifier()));
	}

	/**
	 * <ul>
	 *     <li>Method to test: {@link FolderAPI#save(Folder, User, boolean)}</li>
	 *     <li>Given Scenario: When creating a new Folder, if the required {@code title} property is missing, then use
	 *     the {@code name (URL)} property for it.</li>
	 *     <li>ExpectedResult: Whether the {@code title} is missing or not, the save method must not fail to create the
	 *     folder.</li>
	 * </ul>
	 */
	@Test
	public void createFolderWithoutAndWithoutTitle() throws DotDataException, DotSecurityException {
		// Initialization
		Folder testFolderOne = null;
		Folder testFolderTwo = null;

		try {
			final Host defautSite = hostAPI.findDefaultHost(user, false);

			// Test data generation
			testFolderOne = new FolderDataGen().title("").name("my-test-folder-" + System.currentTimeMillis()).site(defautSite).nextPersisted();
			testFolderTwo = new FolderDataGen().title("My Test Folder").name("my-test-folder-" + System.currentTimeMillis() + 100L).site(defautSite).nextPersisted();

			// Assertions
			assertNotNull("Failed to create a Folder without title. Default mechanism failed!", testFolderOne);
			assertNotNull("Failed to create a Folder with title!", testFolderTwo);
		} finally {
			// Cleanup
			if (null != testFolderOne) {
				folderAPI.delete(testFolderOne, user, false);
			}
			if (null != testFolderTwo) {
				folderAPI.delete(testFolderTwo, user, false);
			}
		}
	}


	/**
	 * <ul>
	 *     <li>Method to test:
	 *     {@link FolderAPI#getContentReport(Folder, String, String, int, int, User)}</li>
	 *     <li>Given Scenario: Create a test Folder, add an HTML Page to it, and generate a
	 *     content report for it.</li>
	 *     <li>ExpectedResult: The report must contain only one Content Type -- Page -- and the
	 *     number of entries must be 1.</li>
	 * </ul>
	 */
	@Test
	public void getContentReportForFolder() throws DotDataException, DotSecurityException {
		// ╔══════════════════╗
		// ║  Initialization  ║
		// ╚══════════════════╝
		Folder testFolder = null;
		Template template = null;
		try {
			final Host defaultSite = hostAPI.findDefaultHost(user, false);
			final ContentType htmlPageType =
					contentTypeAPI.find(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);

			// ╔════════════════════════╗
			// ║  Generating Test data  ║
			// ╚════════════════════════╝
			final String testFolderName = "my-test-folder-" + System.currentTimeMillis();
			final String testPageName = "my-test-report-page";

			template = new TemplateDataGen().nextPersisted();
			testFolder =
					new FolderDataGen().title(testFolderName).name(testFolderName).site(defaultSite).nextPersisted();
			this.createTestHtmlPage(testPageName, testPageName, template, testFolder);
			final List<Map<String, Object>> report = folderAPI.getContentReport(testFolder,
					"(upper) name", "ASC", 10, 0, user);

			// ╔══════════════╗
			// ║  Assertions  ║
			// ╚══════════════╝
			assertNotNull("The 'report' object cannot be null", report);
			assertEquals("There must be only one Content Report for the test Folder", 1,
					report.size());
			final Map<String, Object> reportEntry = report.get(0);
			assertTrue("There must be a 'contentTypeName' key in the Content Report",
					reportEntry.containsKey("contentTypeName"));
			assertTrue("There must be an 'entries' key in the Content Report",
					reportEntry.containsKey("entries"));
			assertEquals("The Content Report must contain the type 'Page'", htmlPageType.name(),
					reportEntry.get("contentTypeName").toString());

			assertEquals("The Content Report must return a total of 1 content for this Content Type",
					1, Integer.parseInt(reportEntry.get("entries").toString()));
		} finally {
			// ╔═══════════╗
			// ║  Cleanup  ║
			// ╚═══════════╝
			if (null != testFolder) {
				folderAPI.delete(testFolder, user, false);
			}
			if (null != template) {
				templateAPI.unpublishTemplate(template, user, false);
				templateAPI.archive(template, user, false);
				templateAPI.deleteTemplate(template, user, false);
			}
		}
	}

	/**
	 * <ul>
	 *     <li>Method to test:
	 *     {@link FolderAPI#getContentTypeCount(Folder, User, boolean)}</li>
	 *     <li>Given Scenario: Create a test Folder, add an HTML Page to it, and get the total
	 *     count of Content Types that live under a Folder.</li>
	 *     <li>ExpectedResult: The report must contain only one Content Type -- Page -- and the
	 *     number of entries must be 1.</li>
	 * </ul>
	 */
	@Test
	public void getContentTypeCountForFolder() throws DotDataException, DotSecurityException {
		// ╔══════════════════╗
		// ║  Initialization  ║
		// ╚══════════════════╝
		Folder testFolder = null;
		Template template = null;
		try {
			// ╔════════════════════════╗
			// ║  Generating Test data  ║
			// ╚════════════════════════╝
			final String testFolderName = "my-test-folder-" + System.currentTimeMillis();
			final String testPageName = "my-test-count-page";
			final Host defaultSite = hostAPI.findDefaultHost(user, false);
			template = new TemplateDataGen().nextPersisted();
			testFolder =
					new FolderDataGen().title(testFolderName).name(testFolderName).site(defaultSite).nextPersisted();
			this.createTestHtmlPage(testPageName, testPageName, template, testFolder);
			final int count = folderAPI.getContentTypeCount(testFolder, user, false);

			// ╔══════════════╗
			// ║  Assertions  ║
			// ╚══════════════╝
			assertTrue("There must be no -1 count. That means something failed", count >= 0);
            assertEquals("The count must be 1, as we added a single tst HTML Page to the folder", 1, count);
		} finally {
			// ╔═══════════╗
			// ║  Cleanup  ║
			// ╚═══════════╝
			if (null != testFolder) {
				folderAPI.delete(testFolder, user, false);
			}
			if (null != template) {
				templateAPI.unpublishTemplate(template, user, false);
				templateAPI.archive(template, user, false);
				templateAPI.deleteTemplate(template, user, false);
			}
		}
	}

	/**
	 * Creates a simple HTML Page in the Default site.
	 *
	 * @param pageName The name and title of the HTML Page.
	 * @param pageUrl  The URL of the HTML Page.
	 * @param template The Template to be used by the HTML Page.
	 * @param folder   The Folder where the HTML Page will be created.
	 *
	 * @return The created HTML Page.
	 *
	 * @throws DotDataException     If an error occurs while creating the HTML Page.
	 * @throws DotSecurityException If an error occurs while creating the HTML Page.
	 */
	private Contentlet createTestHtmlPage(final String pageName, final String pageUrl,
										  final Template template, final Folder folder) throws DotDataException, DotSecurityException {
		final Host defaultSite = hostAPI.findDefaultHost(user, false);
		Contentlet htmlPage = new Contentlet();
		htmlPage.setContentTypeId(HTMLPageAssetAPIImpl.DEFAULT_HTMLPAGE_ASSET_STRUCTURE_INODE);
		htmlPage.setHost(defaultSite.getIdentifier());
		htmlPage.setProperty(HTMLPageAssetAPIImpl.FRIENDLY_NAME_FIELD, pageName);
		htmlPage.setProperty(HTMLPageAssetAPIImpl.URL_FIELD, pageUrl);
		htmlPage.setProperty(HTMLPageAssetAPIImpl.TITLE_FIELD, pageName);
		htmlPage.setProperty(HTMLPageAssetAPIImpl.CACHE_TTL_FIELD, "0");
		htmlPage.setProperty(HTMLPageAssetAPIImpl.TEMPLATE_FIELD, template.getIdentifier());
		htmlPage.setLanguageId(langId);
		htmlPage.setFolder(folder.getInode());
		htmlPage.setIndexPolicy(IndexPolicy.FORCE);
		htmlPage = contentletAPI.checkin(htmlPage, user, false);
		contentletAPI.publish(htmlPage, user, false);
		return htmlPage;
	}

	/**
	 * Method to test
	 * {@link FolderAPI#save(Folder, String, User, boolean)}
	 * Given scenario: Create a folder, then change its name for the same name but in uppercase
	 * Expected result: The folder name should be saved in uppercase without any exception
	 */
	@Test
	public void testSave_Same_Name_UpperCase()
			throws DotDataException, DotSecurityException {
		Identifier newIdentifier=null;
		try {
			final Folder existingFolder = new FolderDataGen().name("test").next();
			newIdentifier = identifierAPI.createNew(existingFolder, host);
			existingFolder.setIdentifier(newIdentifier.getId());
			folderAPI.save(existingFolder, APILocator.systemUser(), false);
			existingFolder.setName("TEST");
			folderAPI.save(existingFolder, APILocator.systemUser(), false);
			final Folder checkFolder = folderAPI.findFolderByPath(StringPool.SLASH + existingFolder.getName(), host, user, false);
			assertEquals("TEST", checkFolder.getName());
		} finally {
			if (newIdentifier!=null)
				identifierAPI.delete(newIdentifier);
		}
	}

	/**
	 * Method to test: {@link FolderAPI#createFolders(String, Host, User, boolean, java.util.function.Consumer)}
	 * Given: a path whose first folder already exists and whose two deeper folders do not.
	 * Expected: the two missing folders are created and reported, parent first, and the existing
	 * folder is reused without being reported.
	 */
	@Test
	public void createFolders_reportsOnlyTheFoldersItCreates() throws Exception {
		final String base = "/createReport" + System.currentTimeMillis();
		final Folder existing = folderAPI.createFolders(base, host, user, false);
		try {
			final List<Folder> created = new ArrayList<>();

			final Folder leaf = folderAPI.createFolders(base + "/a/b", host, user, false, created::add);

			assertEquals(2, created.size());
			assertEquals(base + "/a/", created.get(0).getPath());
			assertEquals(base + "/a/b/", created.get(1).getPath());
			assertEquals(leaf.getInode(), created.get(1).getInode());
			assertFalse(created.stream().anyMatch(folder -> folder.getInode().equals(existing.getInode())));
		} finally {
			folderAPI.delete(existing, user, false);
		}
	}

}

/*
*
* Copyright (c) 2025 dotCMS LLC
* Use of this software is governed by the Business Source License included
* in the LICENSE file found at in the root directory of software.
* SPDX-License-Identifier: BUSL-1.1
*
*/

package com.dotcms.enterprise.publishing.remote.handler;

import static com.dotcms.content.elasticsearch.business.ESContentletAPIImpl.UNIQUE_PER_SITE_FIELD_VARIABLE_NAME;
import static com.dotcms.contenttype.model.type.PageContentType.PAGE_FRIENDLY_NAME_FIELD_VAR;
import static com.dotcms.publishing.FilterDescriptor.RELATIONSHIPS_KEY;
import static com.liferay.util.StringPool.BLANK;

import com.dotcms.business.WrapInTransaction;
import com.dotcms.content.elasticsearch.util.ESUtils;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.contenttype.model.field.BinaryField;
import com.dotcms.contenttype.model.field.CategoryField;
import com.dotcms.contenttype.model.field.TagField;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.transform.field.LegacyFieldTransformer;
import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.enterprise.publishing.remote.bundler.ContentBundler;
import com.dotcms.enterprise.publishing.remote.bundler.HostBundler;
import com.dotcms.enterprise.publishing.remote.handler.HandlerUtil.HandlerType;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publisher.pusher.wrapper.ContentWrapper;
import com.dotcms.publisher.receiver.handler.IHandler;
import com.dotcms.publishing.DotPublishingException;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.rendering.velocity.services.PageLoader;
import com.google.common.base.Strings;
import com.dotcms.storage.FileMetadataAPI;
import com.dotcms.storage.model.BasicMetadataFields;
import com.dotcms.storage.model.ContentletMetadata;
import com.dotcms.storage.model.Metadata;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.PathContainmentUtil;
import com.dotcms.util.xstream.XStreamHandler;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.beans.Tree;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.RelationshipAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.VersionableAPI;
import com.dotmarketing.cache.FieldsCache;
import com.dotmarketing.cache.MultiTreeCache;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexQueueFactory.Priority;
import com.dotmarketing.db.FlushCacheRunnable;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.factories.MultiTreeAPI;
import com.dotmarketing.factories.TreeFactory;
import com.dotmarketing.portlets.categories.business.CategoryAPI;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.business.DotContentletStateException;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.fileassets.business.FileAssetValidationException;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPI;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.tag.business.TagAPI;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.tag.model.TagInode;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI.SystemAction;
import com.dotmarketing.portlets.workflows.model.WorkflowTask;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PushPublishLogger;
import com.dotmarketing.util.PushPublishLogger.PushPublishAction;
import com.dotmarketing.util.PushPublishLogger.PushPublishHandler;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys.Relationship.RELATIONSHIP_CARDINALITY;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;
import com.liferay.util.FileUtil;
import com.thoughtworks.xstream.XStream;
import io.vavr.Lazy;
import io.vavr.Tuple3;
import io.vavr.control.Try;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.tuple.Pair;

/**
 * This handler deals with Contentlet-related information inside a bundle and
 * saves it in the destination server. This class will read only the
 * {@link Contentlet} data files.
 * <p>
 * As different types of objects are Contentlets, such as Sites, Files, Content
 * Pages, etc., this handler must be particularly careful with the information
 * it processes.
 * 
 * @author Jorge Urdaneta
 * @version 1.0
 * @since Mar 7, 2013
 *
 */
public class ContentHandler implements IHandler {

    private final ContentletAPI  contentletAPI  = APILocator.getContentletAPI();
	private final IdentifierAPI  identifierAPI  = APILocator.getIdentifierAPI();
	private final FolderAPI      folderAPI 	    = APILocator.getFolderAPI();
	private final CategoryAPI    categoryAPI    = APILocator.getCategoryAPI();
	private final PermissionAPI  permissionAPI  = APILocator.getPermissionAPI();
	private final HostAPI 		 hostAPI        = APILocator.getHostAPI();
	private final UserAPI 		 userAPI 	    = APILocator.getUserAPI();
	private final TagAPI 		 tagAPI 	    = APILocator.getTagAPI();
	private final VersionableAPI versionableAPI = APILocator.getVersionableAPI();
	private final FileMetadataAPI fileMetadataAPI = APILocator.getFileMetadataAPI();
	private final Lazy<MultiTreeAPI> multiTreeAPI = Lazy.of(APILocator::getMultiTreeAPI);
	private final Lazy<BundleAPI> bundleAPI = Lazy.of(APILocator::getBundleAPI);

    // tuple3(identifier, lang, shouldReindex)
    private final HashSet<Tuple3<String, Long, Boolean>> contentToRefresh = new HashSet<>();
	private final ExistingContentMapping existingContentMap = new ExistingContentMapping();
	// Relationships of the content pushed with the relationships filter set to false, applied
	// once the whole bundle is saved so the result doesn't depend on processing order
	private final List<Tree> pushedTrees = new ArrayList<>();
	// Pushed content whose relationships are replaced with the ones in the bundle, mapped to the
	// relation types in which its Content Type is the parent (left) and the child (right)
	private final Map<String, Pair<Set<String>, Set<String>>> pushedContent = new LinkedHashMap<>();

	private static final boolean RESPECT_FRONTEND_ROLES = true;
	/**
	 * Receiver-side property. When {@code true}, content pushed with a filter that sets
	 * {@code relationships: false} gets its relationships replaced with the sender's, to related
	 * content that exists in the receiver. It's off by default because it removes relationships
	 * created only in the receiver, which matters to clients that edit content in both.
	 */
	public static final String SYNC_RELATIONSHIPS_PROPERTY = "PUSH_PUBLISHING_SYNC_RELATIONSHIPS";

	private final PublisherConfig config;

	/**
	 * Default class constructor. Initializes the handler with the configuration
	 * of the Publisher selected to bundle the data.
	 * 
	 * @param config
	 *            - The {@link PublisherConfig} object that has the main
	 *            configuration values for the bundle that is being published.
	 */
	public ContentHandler(final PublisherConfig config) {
		this.config = config;
	}

	@Override
	public String getName() {
		return this.getClass().getName();
	}

	@Override
	public void handle(final File bundleFolder) throws Exception {
	    if(LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level) {
			throw new RuntimeException("need an enterprise pro license to run this");
		}
		try {
			handle(bundleFolder, false);
		} catch (final Exception e) {
			clearWorkflowFired(this.config.getId());
			throw e;
		}
	}

	/**
	 * Reads the information of the contentlets contained in the bundle and
	 * saves them in the destination server.
	 * 
	 * @param bundleFolder
	 *            - The location of the bundle in the file system.
	 * @param isHost
	 *            - If <code>true</code> this handler will read and process the
	 *            information belonging to a Site. Otherwise, <code>false</code>
	 *            .
	 * @throws Exception
	 *             An error occurred when saving the new content.
	 */
	public void handle(final File bundleFolder, final Boolean isHost) throws Exception {

        List<File> contents = isHost ? FileUtil.listFilesRecursively(bundleFolder, new HostBundler().getFileFilter()) :
				FileUtil.listFilesRecursively(bundleFolder, new ContentBundler().getFileFilter());
		Collections.sort(contents);
		contents = contents.stream().filter(File::isFile).collect(Collectors.toList());
		handleContents(contents, bundleFolder, isHost);
		this.applyPushedRelationships();
		HandlerUtil.setExistingContent(config.getId(), existingContentMap);

		String identToRemove = null;
		Contentlet contentlet = null;
		try{
            // tuple3(identifier, lang, shouldReindex)
            for (final Tuple3<String, Long, Boolean> cvinfo : contentToRefresh) {

                APILocator.getVersionableAPI()
                        .removeContentletVersionInfoFromCache(cvinfo._1, cvinfo._2);
                contentlet = contentletAPI.findContentletByIdentifier(cvinfo._1, false, cvinfo._2,
                        APILocator.getUserAPI().getSystemUser(), true);
				invalidateRelationshipsCache(contentlet);

                if (cvinfo._3) {
                    // reindex background value, after new content but before any full reindexing
                    APILocator.getReindexQueueAPI().addIdentifierReindex(cvinfo._1, Priority.STRUCTURE.dbValue());
                } else {

                    Logger.debug(this,
                            "Skipping reindex on related child content {title:" + (contentlet != null
                                    ? contentlet.getTitle() : "ukn content")
                                    + "},{id:"
                                    + cvinfo._1 + "}");
                }
            }


        }catch (Exception e) {
			HandlerUtil.cleanupExistingContentByBundleId(config.getId());
			throw new DotPublishingException("Unable to update Cache or Reindex Content: identToRemove=[" +
					identToRemove + "], contentId=[" + (null != contentlet ? contentlet.getIdentifier() : "null id") +
					"], contentInode=[" + (null != contentlet ? contentlet.getInode() : "null inode") + "], lang=[" +
                    (null != contentlet ? contentlet.getLanguageId() : "null lang") + "]:" + e.getMessage(), e);
		}
	}

	private boolean ignoreContent(Contentlet contentlet){

		// if a host does not exist on target, skip content
		Host localHost = Try.of(()->APILocator.getHostAPI().find(contentlet.getHost(), APILocator.systemUser(), false)).getOrNull();
		return UtilMethods.isEmpty(localHost::getIdentifier);

	}

	/**
	 * Whether this ingest lets the content API fire the content type's default workflow action when
	 * the receiver publishes, unpublishes, archives or unarchives content. Read once per bundle from
	 * {@link FeatureFlagName#FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER}; off by
	 * default.
	 */
	private boolean useDefaultWorkflow = false;

	/**
	 * A content API call that changes the state of a received content.
	 */
	@FunctionalInterface
	private interface StateChange {
		void apply(Contentlet content) throws DotDataException, DotSecurityException;
	}

	/**
	 * Runs a state change (publish, unpublish, archive or unarchive) on a received content. When the
	 * receiver-side workflow flag is on and the content type has a default action for the system
	 * action that is available from the content's current step, the change runs on the receiver's
	 * own current version of the content (the same language and variant) with
	 * {@link Contentlet#DISABLE_WORKFLOW} lifted on a copy of it, so the content API fires that
	 * action and the workflow step follows the new state. The receiver's version is used because
	 * the bundle's copy carries the sender's state (live, archived), which would decide whether the
	 * action is offered. When there is no such action a warning is logged and the change runs
	 * exactly as it does with the flag off. The received content keeps its
	 * {@link Contentlet#DISABLE_WORKFLOW} marker, so saving it still runs without workflow. An unpublish
	 * of content the receiver does not hold live changes nothing, so it neither fires an action nor
	 * warns.
	 *
	 * @param content      the received content, which carries {@link Contentlet#DISABLE_WORKFLOW}
	 * @param systemAction the system action whose default workflow action should fire
	 * @param change       the content API call to make
	 * @throws DotDataException     an error occurred when interacting with the database
	 * @throws DotSecurityException the user is not allowed to make the change
	 */
	private void withDefaultWorkflow(final Contentlet content, final SystemAction systemAction,
			final StateChange change) throws DotDataException, DotSecurityException {
		if (!this.useDefaultWorkflow) {
			change.apply(content);
			return;
		}
		// the content read from the bundle does not always carry the marker (the second pass reads it
		// fresh), and without it the content API would fire the default action by itself on the direct
		// calls below, for example an Unpublish on an item that is not live
		content.setProperty(Contentlet.DISABLE_WORKFLOW, true);
		final Contentlet target = this.receiverVersionOf(content);
		if (SystemAction.UNPUBLISH == systemAction && !this.isLiveOnReceiver(target)) {
			change.apply(content);
			return;
		}
		if (!this.hasApplicableDefaultAction(target, systemAction)) {
			Logger.warn(this, () -> "No default workflow action applies to " + systemAction
					+ " for content " + content.getIdentifier() + " on language "
					+ content.getLanguageId() + " (none is mapped, it is not available from the"
					+ " content's current step, or it cannot be fired); changing its state directly");
			change.apply(content);
			return;
		}
		// a copy, because the lookup may return a cached instance that other threads share and the
		// workflow marks it with the action and its progress; the received content keeps its marker
		final Contentlet workflowTarget = new Contentlet(target);
		workflowTarget.setVariantId(target.getVariantId());
		workflowTarget.getMap().remove(Contentlet.DISABLE_WORKFLOW);
		// the receiver's copy lacks the marker that keeps the ingest from validating (for example an
		// expiry date already in the past), which the received content carries
		if (null != content.getMap().get(Contentlet.DONT_VALIDATE_ME)) {
			workflowTarget.setProperty(Contentlet.DONT_VALIDATE_ME, true);
		}
		final String taskBefore = this.taskStampOf(target);
		change.apply(workflowTarget);
		// the content API only fires the action when it carries the matching actionlet; firing
		// saves the workflow task and its history, and only then must the bundled
		// task not overwrite it, even when the action leads back to the same step
		if (!Objects.equals(taskBefore, this.taskStampOf(target))) {
			this.markWorkflowFired(content);
		}
	}

	private String taskStampOf(final Contentlet content) {
		try {
			final WorkflowTask task = APILocator.getWorkflowAPI().findTaskByContentlet(content);
			if (null == task) {
				return null;
			}
			// firing an action adds a history entry, so the count moves even when the step and the
			// modification date (to the millisecond) do not
			return task.getStatus() + "@" + task.getModDate().getTime() + "#"
					+ APILocator.getWorkflowAPI().findWorkflowHistory(task).size();
		} catch (final DotDataException e) {
			Logger.debug(this, () -> "Could not read the workflow task of " + content.getIdentifier()
					+ ": " + e.getMessage());
			return null;
		}
	}

	/**
	 * Receiver items whose workflow step was moved by a default action, per bundle, as
	 * {@code identifier_language}. {@link ContentWorkflowHandler} reads it, after this handler has
	 * run, to know when the bundled task's step must not overwrite the receiver's.
	 */
	private static final Map<String, Set<String>> WORKFLOW_FIRED = new java.util.concurrent.ConcurrentHashMap<>();

	private void markWorkflowFired(final Contentlet content) {
		WORKFLOW_FIRED.computeIfAbsent(this.config.getId(),
				k -> java.util.concurrent.ConcurrentHashMap.newKeySet())
				.add(content.getIdentifier() + "_" + content.getLanguageId());
	}

	/**
	 * Tells whether the receiver's step of the content must be kept in the given bundle: a default
	 * action moved it, or the receiver already held the bundle's live version so nothing changed.
	 *
	 * @param bundleId   the id of the bundle being received
	 * @param identifier the receiver's content identifier
	 * @param languageId the content's language
	 * @return {@code true} if the receiver's workflow step must not be overwritten for it
	 */
	static boolean wasWorkflowFired(final String bundleId, final String identifier, final long languageId) {
		final Set<String> fired = WORKFLOW_FIRED.get(bundleId);
		return null != fired && fired.contains(identifier + "_" + languageId);
	}

	/**
	 * Forgets what was recorded for a bundle once its workflow tasks have been imported.
	 *
	 * @param bundleId the id of the bundle being received
	 */
	public static void clearWorkflowFired(final String bundleId) {
		WORKFLOW_FIRED.remove(bundleId);
	}

	/**
	 * A default action that saves content (the System Workflow's does) leaves the receiver pointing
	 * at a version of its own. When that version holds the same field values as the bundled one, the
	 * bundle's working and live inodes are put back, so the receiver mirrors the sender's again and
	 * the next delivery compares like with like. When an actionlet changed the content (for example
	 * generated tags or descriptions) the receiver keeps the version the workflow saved, since
	 * pointing back at the bundled one would drop those changes; that item is then not recognized as
	 * already delivered, and the action runs again on a redelivery.
	 *
	 * @param info    the version info in the bundle
	 * @param content the receiver's content that was just published
	 * @return {@code true} if the receiver keeps the version the workflow saved, so later files of
	 *         the same item must not point it back at the bundled one
	 * @throws DotDataException     an error occurred when interacting with the database
	 * @throws DotSecurityException the system user cannot read a version
	 */
	private boolean restoreBundledInodes(final ContentletVersionInfo info, final Contentlet content)
			throws DotDataException, DotSecurityException {
		final Optional<ContentletVersionInfo> received = this.versionableAPI.getContentletVersionInfo(
				content.getIdentifier(), content.getLanguageId(), content.getVariantId());
		if (received.isEmpty() || !InodeUtils.isSet(received.get().getLiveInode())
				|| received.get().getLiveInode().equals(info.getLiveInode())) {
			return false;
		}
		final User user = APILocator.systemUser();
		final Contentlet saved = this.contentletAPI.find(received.get().getLiveInode(), user, false);
		final Contentlet bundled = this.contentletAPI.find(info.getLiveInode(), user, false);
		// a version that cannot be read is not known to be the same, so the workflow's version stays
		if (null != saved && null != bundled && this.hasSameFieldValues(saved, bundled)) {
			this.versionableAPI.saveContentletVersionInfo(info);
			return false;
		}
		Logger.debug(this, () -> "The workflow changed the content " + content.getIdentifier()
				+ ", so the receiver keeps the version it saved");
		this.restoreBundledWorkingInode(info);
		return true;
	}

	/**
	 * Tells whether two versions hold the same value in every field of their content type. Binary
	 * fields are compared by file name, size and bytes, because each version keeps its own copy;
	 * tag fields by the names of the tags linked to each version; and category fields by the
	 * categories each version is filed under. Any other field, including hidden fields and layout
	 * fields (which hold no value), is compared by its value. Relationships are kept in another table
	 * and are not compared.
	 *
	 * @param a one version
	 * @param b the other version
	 * @return {@code true} if no compared field differs
	 * @throws DotDataException     an error occurred when reading the tags or categories
	 * @throws DotSecurityException the system user cannot read the categories
	 */
	boolean hasSameFieldValues(final Contentlet a, final Contentlet b)
			throws DotDataException, DotSecurityException {
		for (final com.dotcms.contenttype.model.field.Field field : a.getContentType().fields()) {
			final String var = field.variable();
			final boolean same;
			if (field instanceof BinaryField) {
				same = this.hasSameBinary(a, b, var);
			} else if (field instanceof TagField) {
				same = this.tagNamesOf(a, var).equals(this.tagNamesOf(b, var));
			} else if (field instanceof CategoryField) {
				same = this.categoryIdsOf(a).equals(this.categoryIdsOf(b));
			} else if (field instanceof com.dotcms.contenttype.model.field.RelationshipField) {
				continue;
			} else {
				final Object valueA = a.getMap().get(var);
				final Object valueB = b.getMap().get(var);
				same = null == valueA || null == valueB ? valueA == valueB
						: String.valueOf(valueA).equals(String.valueOf(valueB));
			}
			if (!same) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Points the receiver's working version at the bundle's when the bundle has a draft apart from
	 * its live version, leaving the live version as it is.
	 *
	 * @param info the version info in the bundle
	 * @throws DotDataException an error occurred when interacting with the database
	 */
	private void restoreBundledWorkingInode(final ContentletVersionInfo info) throws DotDataException {
		if (!InodeUtils.isSet(info.getWorkingInode()) || info.getWorkingInode().equals(info.getLiveInode())) {
			return;
		}
		final Optional<ContentletVersionInfo> received = this.versionableAPI.getContentletVersionInfo(
				info.getIdentifier(), info.getLang(), info.getVariant());
		if (received.isPresent() && !info.getWorkingInode().equals(received.get().getWorkingInode())) {
			received.get().setWorkingInode(info.getWorkingInode());
			this.versionableAPI.saveContentletVersionInfo(received.get());
		}
	}

	private boolean hasSameBinary(final Contentlet a, final Contentlet b, final String var) {
		final Try<File> readA = Try.of(() -> a.getBinary(var));
		final Try<File> readB = Try.of(() -> b.getBinary(var));
		if (readA.isFailure() || readB.isFailure()) {
			// an unreadable binary is not known to be the same, so the workflow's version is kept
			return false;
		}
		final File fileA = readA.get();
		final File fileB = readB.get();
		if (null == fileA || null == fileB) {
			return fileA == fileB;
		}
		if (!fileA.getName().equals(fileB.getName()) || fileA.length() != fileB.length()) {
			return false;
		}
		try {
			return org.apache.commons.io.FileUtils.contentEquals(fileA, fileB);
		} catch (final IOException e) {
			Logger.debug(this, () -> "Could not compare the binaries of " + a.getIdentifier() + ": " + e.getMessage());
			return false;
		}
	}

	private Set<String> categoryIdsOf(final Contentlet content) throws DotDataException, DotSecurityException {
		return APILocator.getCategoryAPI().getParents(content, APILocator.systemUser(), false).stream()
				.map(Category::getInode).collect(Collectors.toSet());
	}

	private Set<String> tagNamesOf(final Contentlet content, final String var) throws DotDataException {
		return this.tagAPI.getTagsByInodeAndFieldVarName(content.getInode(), var).stream()
				.map(Tag::getTagName).collect(Collectors.toSet());
	}

	/**
	 * Tells whether the bundle brings a live version the receiver does not hold as live yet.
	 *
	 * @param info       the version info in the bundle
	 * @param identifier the receiver's content identifier
	 * @param languageId the receiver's language of the content
	 * @param variantId  the content's variant
	 * @return {@code true} if the receiver has to publish the item
	 * @throws DotDataException an error occurred when interacting with the database
	 */
	private boolean isPublishDue(final ContentletVersionInfo info, final String identifier,
			final long languageId, final String variantId) throws DotDataException {
		if (!InodeUtils.isSet(info.getLiveInode())) {
			return false;
		}
		final Optional<ContentletVersionInfo> received = this.versionableAPI.getContentletVersionInfo(
				identifier, languageId, variantId);
		return received.isEmpty() || !InodeUtils.isSet(received.get().getLiveInode())
				|| !received.get().getLiveInode().equals(info.getLiveInode());
	}

	private String versionKeyOf(final String identifier, final long languageId, final String variantId) {
		return identifier + "_" + languageId + "_" + variantId;
	}

	/**
	 * Tells whether the receiver already points at the very versions the bundle delivers: its
	 * working and live inodes are the bundle's, and it holds the item live. The receiver restores the
	 * bundle's inodes after every delivery, so this holds when the same state is delivered again,
	 * and not for a newer draft or a draft that gets published later.
	 *
	 * @param info       the version info in the bundle
	 * @param identifier the receiver's content identifier
	 * @param languageId the receiver's language of the content
	 * @param variantId  the content's variant
	 * @return {@code true} if delivering this state again changes nothing on the receiver
	 */
	private boolean isRedelivery(final ContentletVersionInfo info, final String identifier,
			final long languageId, final String variantId) {
		if (!InodeUtils.isSet(info.getLiveInode()) || !InodeUtils.isSet(info.getWorkingInode())) {
			return false;
		}
		return this.versionableAPI.getContentletVersionInfo(identifier, languageId, variantId)
				.map(v -> info.getLiveInode().equals(v.getLiveInode())
						&& info.getWorkingInode().equals(v.getWorkingInode()))
				.orElse(false);
	}

	/**
	 * Tells whether the receiver holds a live version of the content (same language and variant),
	 * read from its version info rather than from the content's own state flags, which a received
	 * copy takes from the sender.
	 *
	 * @param content the receiver's version of the content
	 * @return {@code true} if a live version exists for the content's identifier and language
	 */
	private boolean isLiveOnReceiver(final Contentlet content) {
		return this.versionableAPI.getContentletVersionInfo(content.getIdentifier(),
				content.getLanguageId(), content.getVariantId()).map(info -> UtilMethods.isSet(info.getLiveInode()))
				.orElse(false);
	}

	/**
	 * Tells whether the content type of {@code content} has a default workflow action for the system
	 * action that is available to the system user from the content's current step.
	 *
	 * @param content      the receiver's version of the content
	 * @param systemAction the system action to look the default action up for
	 * @return {@code true} if the content API would fire a default action for it
	 */
	private boolean hasApplicableDefaultAction(final Contentlet content, final SystemAction systemAction) {
		try {
			return APILocator.getWorkflowAPI().findActionMappedBySystemActionContentlet(content,
					systemAction, APILocator.systemUser()).isPresent();
		} catch (final DotDataException | DotSecurityException e) {
			Logger.warn(this, "Could not look up the default workflow action for " + systemAction
					+ " on content " + content.getIdentifier() + ": " + e.getMessage());
			return false;
		}
	}

	/**
	 * Returns the working version of a received content (same language and variant) as the receiver
	 * currently holds it, or the received content itself when the receiver has none yet.
	 *
	 * @param content the received content
	 * @return the receiver's working version, or {@code content}
	 */
	private Contentlet receiverVersionOf(final Contentlet content) {
		try {
			final Contentlet current = this.contentletAPI.findContentletByIdentifier(
					content.getIdentifier(), false, content.getLanguageId(),
					content.getVariantId(), APILocator.systemUser(), false);
			return null != current && UtilMethods.isSet(current.getInode()) ? current : content;
		} catch (final DotDataException | DotSecurityException | DotStateException e) {
			Logger.debug(this, e, () -> "The receiver has no version of content "
					+ content.getIdentifier() + " yet; using the received one");
			return content;
		}
	}

	/**
	 * Reads the information of the contentlets contained in the bundle and
	 * saves them in the destination server.
	 * 
	 * @param contentsIn
	 *            The list of data files containing the contentlet information.
	 * @param folderOut
	 *            - The location of the bundle in the file system.
	 * @param isHost
	 *            - If <code>true</code> this handler will read and process the
	 *            information belonging to a Site. Otherwise, <code>false</code>
	 * @throws DotPublishingException
	 *             An error occurred when saving the new content.
	 * @throws DotDataException
	 *             An error occurred when interacting with the database.
	 */
	private void handleContents(final Collection<File> contentsIn, final File folderOut, final Boolean isHost) throws DotPublishingException, DotDataException{
	    if(LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level) {
			throw new RuntimeException("need an enterprise pro license to run this");
		}
	    final User systemUser = userAPI.getSystemUser();
	    this.useDefaultWorkflow = Config.getBooleanProperty(
	            FeatureFlagName.FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER, false);
        File workingOn=null;
        Contentlet content;
		ContentWrapper wrapper = null;
		final Collection<File> contents = contentsIn.stream().filter(File::isFile).collect(Collectors.toList());
		final Collection<String> alreadyDeleted = new HashSet<>();

    	try{
	        final XStream xstream = XStreamHandler.newXStreamInstance();
			final Set<Pair<String,Long>> pushedIdsToIgnore = new HashSet<>();
			// items whose working and live inodes the receiver already pointed at before the first pass
			// saved the bundled content (saving moves the working pointer), flag on only
			final Set<String> redeliveries = new HashSet<>();
			// items whose live version the receiver does not hold yet, decided before any file is saved
			final Set<String> publishesDue = new HashSet<>();
			final Set<String> decidedBeforeSaving = new HashSet<>();
			// items whose receiver version the default workflow changed, and which later files must not undo
			final Set<String> workflowVersionsKept = new HashSet<>();
            for (final File contentFile : contents) {
                workingOn=contentFile;

                try(final InputStream input = Files.newInputStream(contentFile.toPath())){
                    wrapper = (ContentWrapper) xstream.fromXML(input);
                }
                //This is to check if the contentType exists in the receiver, to improve logs
				//If the ContentType does not exist, this method will throw a NotFoundInDBException
				APILocator.getContentTypeAPI(systemUser).find(wrapper.getContent().getContentTypeId());

				if (Host.SYSTEM_HOST.equalsIgnoreCase(wrapper.getContent().getIdentifier())) {
					return;
				}
				requireIdFormat(wrapper.getContent());

				content = new Contentlet(wrapper.getContent());

				addRelatedContentsToInfoToRemove(content, wrapper.getInfo());

				if (content.getContentType().baseType().equals(BaseContentType.HTMLPAGE)) {
					checkContentPageConflicts(content);
				}
                content.setProperty(Contentlet.DONT_VALIDATE_ME, true);
                content.setProperty(Contentlet.DISABLE_WORKFLOW, true);
                if ( content.getModDate() != null ) {
                    //We want to respect the modification date for the content we received.
                    content.setProperty( "_use_mod_date", content.getModDate() );
                }
                content.setProperty(Contentlet.WORKFLOW_ASSIGN_KEY, null);
                content.setProperty(Contentlet.WORKFLOW_ACTION_KEY, null);
                content.setProperty(Contentlet.WORKFLOW_COMMENTS_KEY, null);

                //TODO: Remove this condition for future releases.
                // It has been done to keep backward compatibility -> Issue: https://github.com/dotCMS/core/issues/17239
                if (content.getMap().containsKey(PAGE_FRIENDLY_NAME_FIELD_VAR.toLowerCase())) {
                    //Saving the value with the proper key
                    content.setProperty(PAGE_FRIENDLY_NAME_FIELD_VAR,
                            content.get(PAGE_FRIENDLY_NAME_FIELD_VAR.toLowerCase()));
                    content.getMap().remove(PAGE_FRIENDLY_NAME_FIELD_VAR.toLowerCase());
                }

				// if a Site does not exist on target, skip content
				if(ignoreContent(content)){
                    Logger.warn(this.getClass(), "Ignoring contentlet: " + content.getIdentifier() + " | " + Try.of(
                            content::getTitle).getOrElse("unknown")  + " . Unable to find referenced Site: " + content.getHost());
					continue;
				}

				content.setVariantId(wrapper.getContent().getVariantId());

                // get the local language and assign it to the version info, and content, since the id's might be different
                final Language remoteLang = wrapper.getLanguage();
				final Pair<Long,Long> remoteLocalLanguages = this.existingContentMap.getRemoteLocalLanguages(wrapper);
				if(UtilMethods.isSet(remoteLang) && remoteLang.getId() > 0) {
					// This should take care of solving any existing conflicts. Previously solved by the Language Handler.
					final Language mappedRemoteLanguage = config.getMappedRemoteLanguage(remoteLang.getId());
					if (UtilMethods.isSet(mappedRemoteLanguage) && mappedRemoteLanguage.getId() > 0) {
						// We trust this mapped value is always accurate. LanguageHandler took the time to map it for us.
						content.setLanguageId(mappedRemoteLanguage.getId());
					} else {
						//fall-back
						final Language localLang = APILocator.getLanguageAPI().getLanguage(remoteLang.getLanguageCode(), remoteLang.getCountryCode());
						if(localLang != null && localLang.getId() > 0){
						   content.setLanguageId(localLang.getId());
						}
					}
				}

				content.setIdentifier(this.findLocalIdentifier(content));




                try{
					final boolean isPushedContentArchived = wrapper.getInfo().isDeleted();
					final String contentId = content.getIdentifier();
					final String contentInode = content.getInode();
					final long languageId = content.getLanguageId();
					if(wrapper.getOperation().equals(PushPublisherConfig.Operation.PUBLISH) && !isPushedContentArchived) {
						final String itemKey = this.versionKeyOf(contentId, languageId, content.getVariantId());
						// only the first file of an item is judged: saving it moves the receiver's pointers
						if (this.useDefaultWorkflow && decidedBeforeSaving.add(itemKey)) {
							if (this.isRedelivery(wrapper.getInfo(), contentId, languageId, content.getVariantId())) {
								redeliveries.add(itemKey);
							} else if (this.isPublishDue(wrapper.getInfo(), contentId, languageId, content.getVariantId())) {
								publishesDue.add(itemKey);
							}
						}
						// This operation (PUBLISH) publishes/un-publishes a Content that is NOT archived. The un-publishing
						// is taken care of at the end of this handleContents() method
						saveContent(content, folderOut, systemUser, wrapper, isHost,remoteLocalLanguages);
						Logger.debug(this, () -> "Content saved: " + contentId
								+ " , inode: " + contentInode + " , language: " + languageId);
					} else if (wrapper.getOperation().equals(PushPublisherConfig.Operation.PUBLISH) && isPushedContentArchived) {
						// This operation (PUBLISH) flags the pushed Content as Archived, WITHOUT deleting it
						boolean localContentAlreadyExists = APILocator.getContentletAPI().isContentlet(content.getInode());
						if (!localContentAlreadyExists) {
							// If the content doesn't exist in the local instance yet, we need to save it first
							saveContent(content, folderOut, systemUser, wrapper, isHost, remoteLocalLanguages);
							Logger.debug(this, () -> "Content saved before archive: " + contentId
									+ " , inode: " + contentInode + " , language: " + languageId);
						}
						archiveOrDeleteContent(content, systemUser, isHost, remoteLocalLanguages, true);
						Logger.debug(this, () -> "Content archived: " + contentId
								+ " , inode: " + contentInode + " , language: " + languageId);
						// Store the IDs that will be archived in the receiver
						final Pair<String,Long> idAndLanguageKey = Pair.of(content.getIdentifier(),
								remoteLocalLanguages.getRight());
						pushedIdsToIgnore.add(idAndLanguageKey);
					} else {
						// Finally, this operation (UNPUBLISH) deletes a Content altogether

						if (!alreadyDeleted.contains(contentId)) {
							archiveOrDeleteContent(content, systemUser, isHost, remoteLocalLanguages, false);
						}

						alreadyDeleted.add(contentId);
						Logger.debug(this, () -> "Content deleted: " + contentId
								+ " , inode: " + contentInode + " , language: " + languageId);
					}
				} catch (final FileAssetValidationException e1){
                    Logger.error(ContentHandler.class, "Content id ["+content.getIdentifier()+"] could not be processed because of missing binary file. Error: "+ ExceptionUtil.getErrorMessage(e1), e1);
				}
            }
			workingOn = null;
			for (final File contentFile : contents) {
				if (contentFile.isDirectory()) {
				    continue;
                }
				workingOn = contentFile;
				try (final InputStream input = Files.newInputStream(contentFile.toPath())){
					wrapper = (ContentWrapper)xstream.fromXML(input);
				}
				content = null;

                if(wrapper.getOperation().equals(PushPublisherConfig.Operation.PUBLISH)) {
	                ContentletVersionInfo info = wrapper.getInfo();
	                content = wrapper.getContent();
	                boolean updateExisting = Boolean.FALSE;

					// get the local language and assign it to the version info, and the content, since the id's might be different
					final Language remoteLang = wrapper.getLanguage();
					final Pair<Long,Long> remoteLocalLanguages = this.existingContentMap.getRemoteLocalLanguages(wrapper);


					// if a host does not exist on target, skip content
					if(ignoreContent(content)){
						Contentlet finalContent = content;
						Logger.warn(this.getClass(), "Ignoring contentlet: " + content.getIdentifier() + " | " + Try.of(
                                finalContent::getTitle).getOrElse("unknown")  + " . Unable to find referenced Site: " + content.getHost());
						continue;
					}


					if(UtilMethods.isSet(remoteLang) && remoteLang.getId() > 0) {
						// This should take care of solving any existing conflicts. Previously solved by the Language Handler.
						final Language mappedRemoteLanguage = config.getMappedRemoteLanguage(remoteLang.getId());
						if (UtilMethods.isSet(mappedRemoteLanguage) && mappedRemoteLanguage.getId() > 0) {
							// We trust this mapped value is always accurate. LanguageHandler took the time to map it for us.
							content.setLanguageId(mappedRemoteLanguage.getId());
							info.setLang(mappedRemoteLanguage.getId());
						} else {
						    //fall-back
							final Language localLang = APILocator.getLanguageAPI().getLanguage(remoteLang.getLanguageCode(), remoteLang.getCountryCode());
							if(localLang != null && localLang.getId() > 0){
								content.setLanguageId(localLang.getId());
								info.setLang(localLang.getId());
							}
						}
					}

					final Pair<String,Long> idAndLanguageKey = Pair.of(content.getIdentifier(),
							remoteLocalLanguages.getRight());
					final String contentId = content.getIdentifier();
					final String contentInode = content.getInode();
					final long languageId = content.getLanguageId();
					final String workingOnFile = workingOn.toString();
					if (pushedIdsToIgnore.contains(idAndLanguageKey)) {
						// The specified Content has been pushed as Archived to the receiver. So, DO NOT execute
						// any more code, just continue
						Logger.debug(this, () -> "Content skipped because it's archived, id: " + contentId
								+ " , inode: " + contentInode+ " , language: " + languageId);
						continue;
					}

					final Pair<String, Long> contentIdAndLang = Pair.of(
							content.getIdentifier(), remoteLocalLanguages.getLeft());
					if (this.existingContentMap.hasExistingContent(contentIdAndLang)) {
                        // Updating an existing content with different Identifier. Therefore, get
                        // the info and content from the local server (receiver), not the bundle (sender)
                        updateExisting = Boolean.TRUE;
						final String existingIdentifier = this.existingContentMap.getExistingContentIdentifier(contentIdAndLang);
						Logger.debug(this,() -> "Contentlet in file " + workingOnFile
								+ " with id " + contentId + ", language " + remoteLocalLanguages.getLeft()
								+ " has been mapped to existing content id " + existingIdentifier
								+ ", language " + remoteLocalLanguages.getRight());
                        boolean isLive = info.getWorkingInode().equals(info.getLiveInode());

                        Optional<ContentletVersionInfo> infoOptional = this.versionableAPI
								.getContentletVersionInfo(existingIdentifier,
										remoteLocalLanguages.getRight());

						if(infoOptional.isEmpty()) {
							throw new DotDataException("Can't find Local ContentletVersionInfo. Identifier: "
									+ existingIdentifier + ". Lang: " + remoteLocalLanguages.getRight());
						}

						info = infoOptional.get();
                        // isLive param is set based on the contentlet status in sender in order to
                        // update the local copy. HOWEVER, if local contentlet is unpublished,
                        // always set isLive as false as the contentlet wouldn't be live
                        if (!UtilMethods.isSet(infoOptional.get().getLiveInode())) {
                            isLive = Boolean.FALSE;
                        }
                        content = this.contentletAPI.findContentletByIdentifier(existingIdentifier, isLive, remoteLocalLanguages.getRight(),
                                        systemUser, !RESPECT_FRONTEND_ROLES);
                    }

                    if ( info.isLocked() && info.getLockedBy() != null ) {
                        if ( !info.getLockedBy().equals( systemUser.getUserId() ) ) {//Verify in order to avoid unnecessary queries
                            try {
                                //Verify if the user who locked the content exist
                                final User tempUser = APILocator.getUserAPI().loadUserById( info.getLockedBy() );
                                info.setLockedBy( tempUser.getUserId() );
                            } catch (final Exception e) {
                                info.setLockedBy( systemUser.getUserId() );
                            }
                        }
                    }

                    contentToRefresh.add(new Tuple3(info.getIdentifier(), info.getLang(), true));
					addRelatedContentsToInfoToRemove(content, wrapper.getInfo());

                    // saving a contentletVersionInfo might do an implicit publish. Need to know in order to clean up properly
                    boolean implicitPublish;
                    if (updateExisting) {
                        // Updating an existing content. Just read the local content version info to
                        // publish or not publish the content
                        implicitPublish = wrapper.getInfo().getWorkingInode().equals(wrapper.getInfo().getLiveInode());
                    } else {
                        // with the flag on the received variant is the one compared; off keeps the previous lookup
                        final Optional<ContentletVersionInfo> local = this.useDefaultWorkflow
                                ? APILocator.getVersionableAPI().getContentletVersionInfo(info.getIdentifier(), info.getLang(), info.getVariant())
                                : APILocator.getVersionableAPI().getContentletVersionInfo(info.getIdentifier(), info.getLang());
                        implicitPublish = local.isPresent() && InodeUtils.isSet(local.get().getIdentifier()) &&
                                ((!InodeUtils.isSet(local.get().getLiveInode()) && InodeUtils.isSet(info.getLiveInode())) ||
                                        (InodeUtils.isSet(local.get().getLiveInode()) && InodeUtils.isSet(info.getLiveInode())
                                                && !local.get().getLiveInode().equals(info.getLiveInode())));
                        // the receiver already points at this very version, working and live (it restores the
                        // bundle's inodes after every delivery), so nothing is published and no action fires:
                        // the step it holds stays, as after the first delivery
                        if (this.useDefaultWorkflow && redeliveries.contains(this.versionKeyOf(
                                content.getIdentifier(), info.getLang(), info.getVariant()))) {
                            implicitPublish = false;
                            this.markWorkflowFired(content);
                        }
                        // the draft file of an item may be saved before its live file, which leaves the receiver
                        // pointing at the bundle's live inode: the live file still has to publish it
                        if (this.useDefaultWorkflow && content.getInode().equals(info.getLiveInode())
                                && publishesDue.remove(this.versionKeyOf(
                                content.getIdentifier(), info.getLang(), info.getVariant()))) {
                            implicitPublish = true;
                        }
                        // a file that came earlier already ran the workflow and the receiver kept its version
                        if (this.useDefaultWorkflow && workflowVersionsKept.contains(this.versionKeyOf(
                                content.getIdentifier(), info.getLang(), info.getVariant()))) {
                            implicitPublish = false;
                        }
                    }

                    /*
                    When the current content is sent only as a working version of the contentlet we don't
                    want to force a Publish, we need to force only live versions.
                     */
                    if ( implicitPublish &&
                            (InodeUtils.isSet(info.getLiveInode()) && InodeUtils.isSet(info.getWorkingInode())) &&
                            (!info.getLiveInode().equals(info.getWorkingInode())) && //The Live version is a different Contentlet than the Working version
                            content.getInode().equals(info.getWorkingInode()) ) {
                        implicitPublish = false;
                    }
                    
                    // I need to know if the current contentlet has a live version that is different by current working (the inodes).
                    // In that case I can't unpublish only because it is in working status but I must check if the current
                    // working match with the current live.
                    final boolean workingWithALiveVersion = !info.getWorkingInode().equals(info.getLiveInode()) && info.getLiveInode()!=null;
                    final boolean onlyWorking = info.getLiveInode()==null;
					final boolean isLiveContentlet = content.isLive();
					final String workingInode = info.getWorkingInode();
					final String liveInode = info.getLiveInode();
                    Logger.debug(this, () -> "*********************** identifier: " + contentId);
                    Logger.debug(this, () -> "*********************** working inode: " + workingInode);
                    Logger.debug(this, () -> "*********************** live inode: " + liveInode);
                    Logger.debug(this, () -> "*********************** Is a working with a live version? " + workingWithALiveVersion);
                    if(info.getLiveInode() == null) {
                        Logger.debug(this, ()-> "*********************** live inode is null");
                    } else {
						if(Logger.isDebugEnabled(getClass())){
                          //This might generate a DotStateException if we're copying a brand-new instance that doesn't have a version on the receiver
						  Logger.debug(this,
								  () -> "*********************** content " + contentId
										+ " is live? " + isLiveContentlet);
						}
					}
                    if (updateExisting && null == wrapper.getInfo().getLiveInode()) {
                        // The content from the sender is unpublished. Therefore, content in the
                        // receiver must be unpublished as well
                        Logger.debug(this, () -> "*********************** identifier ready to unpublish: " + contentId);
                        try {
                            withDefaultWorkflow(content, SystemAction.UNPUBLISH, c -> contentletAPI.unpublish(c, systemUser, false));
                            // Setting live Inode to null equals unpublishing the content
                            info.setLiveInode(null);
                        } catch (final DotStateException e) {
                            Logger.debug(this, e,
									() -> "Content cannot unpublish while remote publishing which is probably because it didn't exist. Moving On");
                        }
                    } else if((!UtilMethods.isSet(info.getLiveInode()) && !workingWithALiveVersion) || (!UtilMethods.isSet(info.getLiveInode()) && onlyWorking)){

                        Logger.debug(this, () -> "*********************** identifier ready to unpublish: " + contentId);
                        try{
                            withDefaultWorkflow(content, SystemAction.UNPUBLISH, c -> contentletAPI.unpublish(c, systemUser, false));
                        } catch (final DotStateException dpe) {
                            Logger.debug(this, "Content cannot unpublish while remote publishing which is probably because it didn't exist. Moving On", dpe);
                        }
                    }

					final ContentletVersionInfo versionInfoToSave = info;
					Logger.debug(this, () -> "*********************** Saving content info: " + versionInfoToSave
							+ ", language: " + versionInfoToSave.getLang());

					String localIdentifier = findLocalIdentifier(content);


					info.setIdentifier(localIdentifier);
                    if (this.useDefaultWorkflow && workflowVersionsKept.contains(this.versionKeyOf(
                            content.getIdentifier(), info.getLang(), info.getVariant()))) {
                        // the receiver keeps the live version its workflow saved; only a distinct
                        // working draft of the bundle is taken from this file
                        this.restoreBundledWorkingInode(info);
                    } else {
                        APILocator.getVersionableAPI().saveContentletVersionInfo(info);
                    }

	                if(isHost) {
                    	final String hostIdentifier = content.getIdentifier();
                    	final Host host = hostAPI.find(hostIdentifier, systemUser, false);
                    	if (!UtilMethods.isSet(host)) {
                    	    Logger.warn(this.getClass(), "Host with identifier '" + hostIdentifier +
                    	            "' was not found on the receiving server. This may be a related " +
                    	            "contentlet bundled with a .host.xml extension. Skipping host update.");
                    	} else {
						    host.setProperty(Contentlet.DONT_VALIDATE_ME, true);
						    host.setProperty(Contentlet.DISABLE_WORKFLOW, true);
                    	    if (host.isDefault()) {
                    		    APILocator.getHostAPI().updateDefaultHost(host, systemUser, false);
                    	    }
                    	    APILocator.getHostAPI().updateCache(host);
                    	}
                    }

	                // pushing live content requires some cleanup we have on contentletAPI.publish
	                if(implicitPublish) {
	                    // with the flag on the received variant is the one to publish; off keeps the previous lookup
	                    // a newer draft is the working version, but the bundle's live version is the one to publish:
	                    // the receiver works on the live version while the default action runs
	                    final String bundledWorking = info.getWorkingInode();
	                    final boolean draftApartFromLive = this.useDefaultWorkflow && !updateExisting
	                            && InodeUtils.isSet(info.getLiveInode()) && !info.getLiveInode().equals(bundledWorking);
	                    if (draftApartFromLive) {
	                        info.setWorkingInode(info.getLiveInode());
	                        APILocator.getVersionableAPI().saveContentletVersionInfo(info);
	                        info.setWorkingInode(bundledWorking);
	                    }
	                    content = this.useDefaultWorkflow
	                            ? contentletAPI.findContentletByIdentifier(content.getIdentifier(), false, content.getLanguageId(), content.getVariantId(), systemUser, false)
	                            : contentletAPI.findContentletByIdentifier(content.getIdentifier(), false, content.getLanguageId(), systemUser, false);
						content.setProperty(Contentlet.DISABLE_WORKFLOW, true);
	                    withDefaultWorkflow(content, SystemAction.PUBLISH, c -> contentletAPI.publish(c, systemUser, false));
						if (this.useDefaultWorkflow && !updateExisting
								&& this.restoreBundledInodes(info, content)) {
							workflowVersionsKept.add(this.versionKeyOf(
									content.getIdentifier(), info.getLang(), info.getVariant()));
						}
						if (draftApartFromLive) {
							this.restoreBundledWorkingInode(info);
						}
						Logger.debug(this, () -> "Content published: " + contentId
								+ ", inode: " + contentInode + ", language: " + languageId);
	                }
                } //end PUBLISH
            } //end for contentWrapper
		} catch (final NotFoundInDbException e){
			final String errorMsg = String.format("Error processing content in '%s' with ID '%s'. ContentType '%s' does not exist.",
					workingOn,
					(UtilMethods.isSet(wrapper) && UtilMethods.isSet(wrapper.getContent()) ? wrapper.getContent().getIdentifier() : "(empty)"),
					(UtilMethods.isSet(wrapper) && UtilMethods.isSet(wrapper.getContent()) ? wrapper.getContent().getContentTypeId() : "(empty)"));
			Logger.warnAndDebug(this.getClass(), errorMsg, e);
			throw new DotPublishingException(errorMsg, e);
    	} catch (final Exception e){
			final String errorMsg = String.format("An error occurred when processing Contentlet in '%s' with ID '%s': '%s'",
					workingOn,
					(UtilMethods.isSet(wrapper) && UtilMethods.isSet(wrapper.getContent()) ? wrapper.getContent().getIdentifier() : "(empty)"),
					ExceptionUtil.getErrorMessage(e));
			Logger.error(this.getClass(), errorMsg, e);
			throw new DotPublishingException(errorMsg, e);
		}
    }

	/**
	 * Checks whether the pushed Contentlet doesn't exist in the receiver yet, i.e., no Identifier
	 * record has been created for it.
	 *
	 * @param content The {@link Contentlet} coming from the bundle.
	 *
	 * @return If the Contentlet's Identifier doesn't exist in the receiver, returns {@code true}.
	 */
	private boolean isNewInReceiver(final Contentlet content) {
		return !UtilMethods.isSet(Try.of(() -> this.identifierAPI.find(content.getIdentifier()).getId()).getOrNull());
	}

	/**
	 * Makes sure the inode and identifier of a content item read from a bundle are usable. The
	 * inode names the folders the item's binaries are read from and written to, so it must have the
	 * form of an id dotCMS generates ({@link InodeUtils#hasIdFormat(String)}). The identifier is only
	 * used to find and create records, and check-in keeps an identifier the author chose, so any
	 * value that is a plain name ({@link PathContainmentUtil#isPlainSegment(String)}: set, not
	 * {@code .} or {@code ..}, and without slashes) is accepted.
	 *
	 * @param content The {@link Contentlet} as read from the bundle.
	 *
	 * @throws DotPublishingException If the inode or the identifier is not valid.
	 */
	private static void requireIdFormat(final Contentlet content) throws DotPublishingException {
		if (!InodeUtils.hasIdFormat(content.getInode())
				|| !PathContainmentUtil.isPlainSegment(content.getIdentifier())) {
			throw new DotPublishingException("The bundle has a content item whose inode or identifier is not a valid id");
		}
	}

	/**
	 * Returns the file a bundle carries for a binary field of a content item, which the sender puts
	 * in {@code assets/<i0>/<i1>/<inode>/<field>/}. Only a regular file whose real location is
	 * inside the bundle's {@code assets} folder, which must itself be inside the bundle folder, is
	 * returned: a link on any folder of that path that leads out of the bundle means no file.
	 *
	 * @param bundleFolder The folder the bundle was extracted to.
	 * @param inode        The item's inode, already checked by {@link #requireIdFormat(Contentlet)}.
	 * @param fieldVar     The variable name of the binary field.
	 *
	 * @return The file, or {@code null} if the bundle carries none for this field.
	 */
	private static File bundledBinary(final File bundleFolder, final String inode, final String fieldVar) {
		final File assetsFolder = new File(bundleFolder, "assets");
		final File binaryFolder = new File(assetsFolder, inode.charAt(0) + File.separator + inode.charAt(1)
				+ File.separator + inode + File.separator + fieldVar);
		final File[] files = binaryFolder.listFiles(
				file -> Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS));
		// The files come from an uploaded archive, so the check resolves the real location of the
		// file (following any link in the folders above it) rather than judging the path alone. The
		// assets folder is checked against the bundle folder too, since it may itself be a link
		if (files == null || files.length == 0 || !PathContainmentUtil.isContainedIn(bundleFolder, assetsFolder)
				|| !PathContainmentUtil.isContainedIn(assetsFolder, files[0])) {
			return null;
		}
		return files[0];
	}

	/**
	 * Returns the Identifier the pushed Contentlet has in the receiver. If its Identifier already
	 * exists there, it's used as is. Otherwise, HTML Pages and File Assets are matched by Site and
	 * URI, so that an existing asset created with a different Identifier is updated instead of
	 * duplicated.
	 *
	 * @param content The {@link Contentlet} coming from the bundle.
	 *
	 * @return The Identifier of the matching Contentlet in the receiver, or the bundle's own
	 * Identifier if there is no match.
	 *
	 * @throws DotDataException An error occurred when looking up the Identifier by Site and URI.
	 */
	private String findLocalIdentifier(final Contentlet content) throws DotDataException {

		if (!this.isNewInReceiver(content)) {
			return content.getIdentifier();
		}


		if(content.isHTMLPage() || content.isFileAsset()){
			Host host = Try.of(()->APILocator.getHostAPI().find(content.getHost(), APILocator.systemUser(), false)).getOrNull();

			String uri = Try.of(()->content.isHTMLPage() ? APILocator.getHTMLPageAssetAPI().fromContentlet(content).getURI() : APILocator.getFileAssetAPI().fromContentlet(content).getURI()).getOrNull();

			if(!UtilMethods.isSet(uri) || !UtilMethods.isSet(host) || !UtilMethods.isSet(host.getIdentifier())){
				return content.getIdentifier();
			}

			Identifier identifier = identifierAPI.find(host,uri);
			if(UtilMethods.isSet(identifier) && UtilMethods.isSet(identifier.getId())){
				return identifier.getId();
			}

		}
		return content.getIdentifier();

	}




	
	private void addRelatedContentsToInfoToRemove(Contentlet content, ContentletVersionInfo info) {
		try {
			final RelationshipAPI relationshipAPI = APILocator.getRelationshipAPI();
			final ContentType contentType = content.getContentType();
			final List<Relationship> relationships = relationshipAPI.byContentType(contentType);
            final boolean onlyParents = Config.getBooleanProperty("PUSH_PUBLISHING_REINDEX_RELATIONSHIP_PARENTS_ONLY",
                    false);
			if (!relationships.isEmpty()) {

                for (final Relationship relationship : relationships) {
					final List<Contentlet> relatedContents = new ArrayList<>();

					if (relationshipAPI.sameParentAndChild(relationship)) {
						relatedContents.addAll(APILocator.getRelationshipAPI()
								.dbRelatedContent(relationship, content, true));

						relatedContents.addAll(APILocator.getRelationshipAPI()
								.dbRelatedContent(relationship, content, false));
					} else {
						if (relationship.getParentStructureInode().equals(contentType.inode())){
							relatedContents.addAll(APILocator.getRelationshipAPI()
									.dbRelatedContent(relationship, content, true));
						} else {
							relatedContents.addAll(APILocator.getRelationshipAPI()
									.dbRelatedContent(relationship, content, false));
						}
					}

					for (final Contentlet relatedContent : relatedContents) {
                        boolean shouldReindex = onlyParents
                                ? relationship.getChildStructureInode().equals(content.getContentTypeId())
                                : true;   // always reindex if config is not set


                        contentToRefresh.add(
                                new Tuple3<>(relatedContent.getIdentifier(), info.getLang(), shouldReindex));


					}
				}
			}
		} catch (DotDataException e) {
			Logger.error(ContentHandler.class,
					String.format("Error trying to push content with ID '%s' / version info '%s': %s",
							content.getIdentifier(),
							info,
							ExceptionUtil.getErrorMessage(e))
			);
			Logger.debug(ContentHandler.class, e, () -> ExceptionUtil.getErrorMessage(e));
		}
	}

	/**
	 * Takes the information of the content page coming from the sender and
	 * verifies that the pushed page:
	 * <ol>
	 * <li>Does not match the URL of an existing page with a different
	 * identifier.</li>
	 * <li>Does not match the URL of an existing folder.</li>
	 * <li>Does not match the URL of an existing file asset.</li>
	 * </ol>
	 * <p>
	 * If the page already exists, it <b>MUST</b> have the same identifier in
	 * both the sender and receiver servers for the push to work correctly.
	 * </p>
	 *
	 * @param contentPage
	 *            - The content page data as a {@link Contentlet} object.
	 * @throws DotDataException
	 *             An error occurred when accessing the database.
	 * @throws DotSecurityException
	 *             The user does not have the required permissions to access
	 *             some database information.
	 */
	private void checkContentPageConflicts(Contentlet contentPage) throws DotDataException, DotSecurityException {

		User systemUser = userAPI.getSystemUser();
		String parentFolderId = contentPage.getFolder();
		String pageUrl = contentPage.getMap().get(HTMLPageAssetAPI.URL_FIELD)
				.toString();
		Folder parentFolder = folderAPI.find( parentFolderId, systemUser, false );

		if (parentFolder != null && InodeUtils.isSet(parentFolder.getInode())) {
			Host h = hostAPI.find(parentFolder.getHostId(), systemUser, true);
			String parentFolderPath = parentFolder.getPath();
			if (UtilMethods.isSet(parentFolderPath)) {
				if (!parentFolderPath.startsWith("/")) {
					parentFolderPath = "/" + parentFolderPath;
				}
				if (!parentFolderPath.endsWith("/")) {
					parentFolderPath = parentFolderPath + "/";
				}
				String fullPageUrl = parentFolderPath + pageUrl;
				if (!pageUrl.endsWith(".html")) {
					// Check for folders with same path
					List<Identifier> folders = identifierAPI.findByURIPattern(
							"folder", fullPageUrl, true, h);
					if (!folders.isEmpty()) {
						throw new DotDataException(
								"Conflict between HTML page and Folder. Page with identifier : '"
										+ contentPage.getIdentifier() + "' "
										+ "has the same path as the folder '"
										+ fullPageUrl + "' in the receiver.");
					}
				}
				Identifier i = identifierAPI.find(h, fullPageUrl);
				if (i != null && InodeUtils.isSet(i.getId())) {

                    Contentlet contentInReceiver = null;
                    try {
                        // Check for file assets with same path
                        contentInReceiver = contentletAPI.findContentletByIdentifier( i.getId(), true, contentPage.getLanguageId(), systemUser, false );
                    } catch ( DotContentletStateException e ) {//Just for the record, I don't like to do validations using exceptions....
                        //Do nothing, is safe to continue, we found the identifier but not a record for the given language
                        Logger.debug( this, e.getMessage() );
                    }

                    if ( contentInReceiver != null && contentInReceiver.getStructure().getStructureType() == Structure.STRUCTURE_TYPE_FILEASSET ) {
                        throw new DotDataException(
								"Conflict between HTML page and File Asset. Page with identifier : '"
										+ contentPage.getIdentifier() + "' "
										+ "has the same path as the file '"
										+ fullPageUrl + "' in the receiver.");
					} else if (!contentPage.getIdentifier().equals(i.getId())) {
						// There's already a page with different identifier
						throw new DotDataException(
								"Conflict between HTML pages. Page with identifier : '"
										+ contentPage.getIdentifier()
										+ "' "
										+ "has different Inodes at sender and receiver. Please run the Integrity Checker at sender.");
					}
				}
			}
		}
	}

	/**
	 * Adds the {@link Contentlet} object coming from the pushed bundle. It's
	 * worth noting that different actions are performed on the content based on
	 * its type: Contentlet, Content Page, Host, etc.
	 * 
	 * @param content
	 *            - The content being saved.
	 * @param folderOut
	 *            - The location of the bundle in the file system.
	 * @param userToUse
	 *            - The {@link User} performing this action.
	 * @param wrapper
	 *            - The data {@link ContentWrapper} containing the most relevant
	 *            information of the asset being saved.
	 * @param isHost - Whether the content being published is of type Host or not
	 * @throws Exception
	 *             An error occurred when processing the content.
	 */
	private void saveContent(Contentlet content, final File folderOut, final User userToUse, final ContentWrapper wrapper, final boolean isHost, final Pair<Long,Long> remoteLocalLanguages)
            throws Exception
    {
	    if(LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level) {
	        throw new RuntimeException("need an enterprise pro license to run this");
	    }
        final List<Field> fields = FieldsCache.getFieldsByStructureInode(content.getContentTypeId());
        final String inode = content.getInode();
        final String identifier = content.getIdentifier();
        boolean updateExisting = Boolean.FALSE;
        content = findUniqueContentMatch(content, fields, remoteLocalLanguages);
        if (!identifier.equals(content.getIdentifier())) {
            updateExisting = Boolean.TRUE;
        }
	    
	    //Copy asset files to bundle folder keeping original folders structure
        for (final Field ff : fields) {
            if(ff.getFieldType().equals(Field.FieldType.BINARY.toString())) {
                // The value read from the content XML is never used: only a file the bundle carries
                // can become the binary. Without one, the item keeps the binary the receiver already
                // stores for it, if any: for an item matched by a unique field it was put back by
                // findUniqueContentMatch, and otherwise the check-in finds it by inode.
                final String fieldVar = ff.getVelocityVarName();
                final File bundled = bundledBinary(folderOut, inode, fieldVar);
                content.setBinary(fieldVar,
                        bundled != null || !updateExisting ? bundled : content.getBinary(fieldVar));
			} else if ( ff.getFieldType().equals(Field.FieldType.TAG.toString()) ) {
				// We don't want to rely on this value since it is not supposed to exist. So set it empty always
				content.setStringProperty(ff.getVelocityVarName(), "");
			}
		}

		//Search for the correct modUser to use
		final String modUserId = identifyModUser(content);

		// Verify if this content is the default host in the target server
		if (isHost) {
			holdDefaultHostConfiguration(content, userToUse);
		}

      // Must be checked before the check-in below creates the Identifier in the receiver
      final boolean isNewInReceiver = !updateExisting && this.isNewInReceiver(content);

      // Wiping out the thumbnails and resized versions (if a fileAsset)
      APILocator.getFileAssetAPI().cleanThumbnailsFromContentlet(content);

      //Verify if this contentlet is a HTMLPage
      if (BaseContentType.HTMLPAGE.equals(content.getContentType().baseType())) {
        //Adding to the page a listener in order to invalidate the page after being save
        final IHTMLPage hp = HandlerUtil.fromContentlet(content, false);
        HibernateUtil.addCommitListener(new FlushCacheRunnable() {
          public void run() {
            new PageLoader().invalidate(hp);
          }
        });
      }

        //Saving the content
        if (content.isArchived()){
            withDefaultWorkflow(content, SystemAction.UNARCHIVE, c -> this.contentletAPI.unarchive(c, userToUse, !RESPECT_FRONTEND_ROLES));
        }
        content = this.contentletAPI.checkin(content, userToUse, !RESPECT_FRONTEND_ROLES);

		final String filterKey = this.getFilterKeyFromBundle();
		// credential-check: reviewed - writes the push-publishing filter name
		Logger.debug(this, () -> "Filter Key: " + filterKey);
		final FilterDescriptor filterDescriptor = APILocator.getPublisherAPI().getFilterDescriptorByKey(filterKey);
		boolean isRelationshipsFilter = filterDescriptor.getFilters().containsKey(RELATIONSHIPS_KEY) ? Boolean.class.cast(filterDescriptor.getFilters()
				.get(FilterDescriptor.RELATIONSHIPS_KEY)) : true;
		Logger.debug(this, () -> "Relationships Filter: " + isRelationshipsFilter);
        if (isRelationshipsFilter) {
			// Depending on the selected Push Publishing Filter, we need to remove the "old" trees
			// in order to add the new ones, if the relationships filter is set to false, we shouldn't remove the trees
			this.cleanTrees(content);
			this.regenerateTree(wrapper, remoteLocalLanguages.getLeft());
		} else if (Config.getBooleanProperty(SYNC_RELATIONSHIPS_PROPERTY, false)) {
			// With the relationships filter set to false and the sync property on, the pushed
			// content's relationships are replaced with the ones in the bundle, to content that
			// exists in the receiver. The related content isn't pushed
			this.collectPushedTrees(wrapper, identifier, content, true);
		} else if (isNewInReceiver) {
			// Otherwise, existing content keeps the relationships it has in the receiver (#30998),
			// and new content is only related to content that exists there
			this.collectPushedTrees(wrapper, identifier, content, false);
		}
        // Categories. The check-in above copies the categories the content already has in the
        // receiver, and the trees are only cleaned with the relationships filter on (#30998), so
        // they're always removed here for the content to get exactly the ones in the bundle,
        // including none (#38429). Categories are linked by inode, so relationships aren't touched
        this.categoryAPI.removeParents(content, this.userAPI.getSystemUser(), !RESPECT_FRONTEND_ROLES);
        if (UtilMethods.isSet(wrapper.getCategories())) {
            handleContentCategories(content, wrapper.getCategories());
        }
        CacheLocator.getCategoryCache().removeParents(content);

        //Verify if this contentlet is an HTMLPage
        if (BaseContentType.HTMLPAGE.equals(content.getContentType().baseType())) {
            //Applying the multi-tree changes to the html page
            if (updateExisting) {
                // Updating an existing content. So, use local Identifier instead of the one in the
                // bundle.
                final String existingIdentifier = content.getIdentifier();
                wrapper.getMultiTree().forEach(multiTree -> {
                    multiTree.put("parent1", existingIdentifier);
                });
            }
			HandlerUtil.setMultiTree(content.getIdentifier(), content.getInode(),
					content.getLanguageId(), wrapper.getMultiTree(), modUserId);
		}
		// Check if associated rules should be overwritten
		if (Config.getBooleanProperty("PUSH_PUBLISHING_RULES_OVERWRITE", true)) {
			if ((content.isHost() || content.isHTMLPage())) {
				// Delete all associated Rules
    			APILocator.getRulesAPI().deleteRulesByParent(content, userToUse, !RESPECT_FRONTEND_ROLES);
        	}
        }
		Map<String, List<Tag>> tagsFromSender = wrapper.getContentTags();

		relateTagsToContent(content, tagsFromSender);

        persistMetadata(content, wrapper.getBinariesMetadata());

		HandlerUtil.setModUser(content.getInode(), modUserId, HandlerType.CONTENTLET);
		CacheLocator.getContentletCache().remove(content.getInode());

		final String contentId = content.getIdentifier();
		HibernateUtil.addCommitListener( new FlushCacheRunnable() {
			public void run () {
				try {
					invalidateMultiTreeCache(contentId);
				} catch (final DotDataException e) {
					Logger.debug(this, () -> String.format("Failed to flush cache for Contentlet '%s': %s", contentId,
							ExceptionUtil.getErrorMessage(e)));
				}
			}
		} );
		APILocator.getContentletAPI().find(content.getInode(), userToUse, !RESPECT_FRONTEND_ROLES);
		APILocator.getContentletIndexAPI().addContentToIndex(content, false);

		PushPublishLogger.log(getClass(),
				isHost ? PushPublishHandler.HOST : PushPublishHandler.CONTENT,
				PushPublishAction.PUBLISH, content.getIdentifier(), content.getInode(), content.getName(), config.getId());
    }

	/**
	 * Retrieves the Push Publishing Filter that was selected to generate the current Bundle.
	 *
	 * @return The Push Publishing Filter key. But, if the bundle doesn't exist, returns an empty
	 * String.
	 *
	 * @throws DotDataException An error occurred when interacting with the data source.
	 */
	private String getFilterKeyFromBundle() throws DotDataException {
		final Bundle bundle =
				this.bundleAPI.get().getBundleById(com.dotmarketing.util.FileUtil.removeExtension(this.config.getId()));
		return null != bundle ? bundle.getFilterKey() : BLANK;
	}

	/**
	 * Invalidates the respective MultiTree cache entry when the pushed Contentlet is the child of an existing record
	 * but wasn't pushed back when such a record was created.
	 * <p>There are situations in which an HTML Page is shallow-pushed, i.e., none of its child contents are pushed
	 * along. If a User opens up that page in the receiving instance, this can result in the MultiTree cache storing an
	 * entry with an empty list of child contents. So, the next time any of such contents are pushed, they will not show
	 * up in the HTML Page, requiring the MultiTree cache to be flushed. This method checks this situation, and flushes
	 * the respective cache entry when appropriate.</p>
	 *
	 * @param contentletId The ID of the {@link Contentlet} that is being pushed.
	 *
	 * @throws DotDataException An error occurred when interacting with the data source.
	 */
	private void invalidateMultiTreeCache(final String contentletId) throws DotDataException {
		if (UtilMethods.isNotSet(contentletId)) {
			return;
		}
		final List<MultiTree> multiTreesByChild = this.multiTreeAPI.get().getMultiTreesByChild(contentletId);
		if (UtilMethods.isSet(multiTreesByChild)) {
			final MultiTreeCache multiTreeCache = CacheLocator.getMultiTreeCache();
			multiTreesByChild.forEach(multiTree -> multiTreeCache.removePageMultiTrees(multiTree.getHtmlPage()));
		}
	}

    /**
     * @param content
     * @throws DotDataException
     */
    private void invalidateRelationshipsCache(final Contentlet content) throws DotDataException {
    	if(content==null) return;
        final RelationshipAPI relationshipAPI = APILocator.getRelationshipAPI();
        final ContentType contentType = content.getContentType();
        final List<Relationship> relationships = relationshipAPI.byContentType(contentType);
        relationships.forEach(relationship -> {
            this.contentletAPI.invalidateRelatedContentCache(content, relationship,
                    relationshipAPI.isParent(relationship,
                            contentType));
        });

    }

    /**
	 * If this content is the default host in the receiver, hold it as the default host, since a
	 * dotCMS instance shouldn't end without a default host
	 *
	 * @param content The {@link Contentlet} object coming from the bundle (sender environment).
	 * @param userToUse The {@link User} performing this action.
	 * @throws Exception An error occurred when processing the content.
	 */
	private void holdDefaultHostConfiguration(final Contentlet content, final User userToUse)
			throws Exception {

		final Identifier targetExistingIdentifier = this.identifierAPI.find(content);
		if (null != targetExistingIdentifier && UtilMethods
				.isSet(targetExistingIdentifier.getId())) {
			final String hostIdentifier = content.getIdentifier();
			final Host targetHost = hostAPI.find(hostIdentifier, userToUse, false);
			if (targetHost != null && UtilMethods.isSet(targetHost.getIdentifier())) {
				if (targetHost.isDefault()) {
					final Host sourceHost = new Host(content);
					sourceHost.setDefault(true);
					Logger.debug(this, () ->
							"Keep host as default in the target env: " + targetHost.getHostname());
				}
			}
		}

	}

	/**
	 * After removing the old references to the contentlet specified in the {@code tree} table, the
	 * new updated entries will be provided in the {@link ContentWrapper} object, which contain
	 * the most recent changes.
	 *
	 * @param wrapper The wrapped Contentlet coming from the bundle.
	 */
	@WrapInTransaction
	private void regenerateTree(ContentWrapper wrapper, final long languageId) {
		for (final Map<String, Object> tRow : wrapper.getTree()) {
			final Tree tree = new Tree();
			tree.setChild((String) tRow.get("child"));
			tree.setParent((String) tRow.get("parent"));
			Pair<String, Long> contentIdAndKey = Pair.of((String) tRow.get("parent"), languageId);
			if (this.existingContentMap.hasExistingContent(contentIdAndKey)) {
				// Updating an existing content. So, use local Identifier instead of the one in the
				// bundle.
				tree.setParent(this.existingContentMap.getExistingContentIdentifier(contentIdAndKey));
			}
			tree.setRelationType((String) tRow.get("relation_type"));
			tree.setTreeOrder(Integer.parseInt(tRow.get("tree_order").toString()));
			final Tree temp = TreeFactory.getTree(tree);
			try {
				// Keep the control for safety
				if (null != temp && UtilMethods.isSet(temp.getParent())) {
					TreeFactory.deleteTree(temp);
					HibernateUtil.flush();
					HibernateUtil.evict(temp);
				}
			} catch (final Exception e) {
				Logger.error(this, "Error deleting tree for contentlet '" + wrapper.getContent().getIdentifier() + "'." +
						" Parent: " + temp.getParent(), e);
			}
			TreeFactory.saveTree(tree);
		}
	}

	/**
	 * Keeps the bundle's tree rows of the pushed content, as parent or as child, so that they can
	 * be applied once the whole bundle is saved.
	 *
	 * @param wrapper          The wrapped Contentlet coming from the bundle.
	 * @param bundleIdentifier The Identifier of the Contentlet in the sender.
	 * @param content          The Contentlet saved in the receiver.
	 * @param sync             If the relationships the pushed content has in the receiver must be
	 *                         replaced with the ones in the bundle. Otherwise, they're only added.
	 *
	 * @throws DotDataException An error occurred when reading the relationships of the Content Type.
	 */
	private void collectPushedTrees(final ContentWrapper wrapper, final String bundleIdentifier,
			final Contentlet content, final boolean sync) throws DotDataException {
		final String identifier = content.getIdentifier();
		if (sync && !this.pushedContent.containsKey(identifier)) {
			final ContentType contentType = content.getContentType();
			final List<Relationship> relationships = APILocator.getRelationshipAPI().byContentType(contentType);
			this.pushedContent.put(identifier, Pair.of(
					relationships.stream().filter(relationship -> contentType.id()
									.equals(relationship.getParentStructureInode()))
							.map(Relationship::getRelationTypeValue).collect(Collectors.toSet()),
					relationships.stream().filter(relationship -> contentType.id()
									.equals(relationship.getChildStructureInode()))
							.map(Relationship::getRelationTypeValue).collect(Collectors.toSet())));
		}
		for (final Map<String, Object> tRow : wrapper.getTree()) {
			final boolean isParent = bundleIdentifier.equals(tRow.get("parent"));
			final boolean isChild = bundleIdentifier.equals(tRow.get("child"));
			if (!isParent && !isChild) {
				continue;
			}
			final Tree tree = new Tree();
			tree.setParent(isParent ? identifier : (String) tRow.get("parent"));
			tree.setChild(isChild ? identifier : (String) tRow.get("child"));
			tree.setRelationType((String) tRow.get("relation_type"));
			tree.setTreeOrder(Integer.parseInt(tRow.get("tree_order").toString()));
			this.pushedTrees.add(tree);
		}
	}

	/**
	 * Applies the relationships of the pushed content, matched by Identifier. First, if the filter
	 * syncs relationships, the pushed content's relationships, as parent and as child, are removed,
	 * so that they match the sender. Then, the bundle's rows are added as long as both sides exist in the receiver. Relationships
	 * to content that doesn't exist there are skipped, leaving them blank. So are relationships
	 * that would give the related content more related items than the relationship allows, keeping
	 * the ones it has in the receiver. Only the {@code tree} table changes: the related content
	 * isn't pushed or updated otherwise.
	 *
	 * @throws DotDataException An error occurred when saving the relationships.
	 */
	@WrapInTransaction
	private void applyPushedRelationships() throws DotDataException {
		final Set<String> toRefresh = new HashSet<>();
		for (final Map.Entry<String, Pair<Set<String>, Set<String>>> pushed : this.pushedContent.entrySet()) {
			for (final String relationType : pushed.getValue().getLeft()) {
				this.removeRelationships(CHILDREN_SQL, DELETE_CHILDREN_SQL, pushed.getKey(), relationType, toRefresh);
			}
			for (final String relationType : pushed.getValue().getRight()) {
				this.removeRelationships(PARENTS_SQL, DELETE_PARENTS_SQL, pushed.getKey(), relationType, toRefresh);
			}
			toRefresh.add(pushed.getKey());
		}
		for (final Tree tree : this.pushedTrees) {
			final List<String> sides = List.of(tree.getParent(), tree.getChild());
			if (!sides.stream().allMatch(id -> UtilMethods.isSet(
					Try.of(() -> this.identifierAPI.find(id).getId()).getOrNull()))) {
				Logger.debug(this, () -> "Skipping relationship '" + tree.getRelationType() + "' between '" +
						tree.getParent() + "' and '" + tree.getChild() + "': one of them doesn't exist in the receiver");
				continue;
			}
			final Tree existing = TreeFactory.getTree(tree);
			if (null != existing && UtilMethods.isSet(existing.getParent())) {
				// The same row comes once per language, and from both sides when both are pushed
				continue;
			}
			if (this.exceedsCardinality(tree)) {
				Logger.info(this, "Skipping relationship '" + tree.getRelationType() + "' between '" +
						tree.getParent() + "' and '" + tree.getChild() + "': it allows only one related " +
						"item, and the receiver already has one");
				continue;
			}
			TreeFactory.saveTree(tree);
			toRefresh.addAll(sides);
		}
		for (final String id : toRefresh) {
			final Contentlet related = Try.of(() -> this.contentletAPI.findContentletByIdentifierAnyLanguage(id))
					.getOrNull();
			this.invalidateRelationshipsCache(related);
			APILocator.getReindexQueueAPI().addIdentifierReindex(id, Priority.STRUCTURE.dbValue());
		}
		this.pushedTrees.clear();
		this.pushedContent.clear();
	}

	private static final String CHILDREN_SQL =
			"select child as related from tree where parent = ? and relation_type = ?";
	private static final String DELETE_CHILDREN_SQL =
			"delete from tree where parent = ? and relation_type = ?";
	private static final String PARENTS_SQL =
			"select parent as related from tree where child = ? and relation_type = ?";
	private static final String DELETE_PARENTS_SQL =
			"delete from tree where child = ? and relation_type = ?";

	/**
	 * Removes the relationships of the specified content through the given relation type, using
	 * one of the {@code *_SQL} query pairs, and keeps the related content to refresh.
	 */
	private void removeRelationships(final String selectSql, final String deleteSql, final String identifier,
			final String relationType, final Set<String> toRefresh) throws DotDataException {
		new DotConnect().setSQL(selectSql).addParam(identifier).addParam(relationType)
				.loadObjectResults().forEach(row -> toRefresh.add(row.get("related").toString()));
		new DotConnect().setSQL(deleteSql).addParam(identifier).addParam(relationType).loadResult();
	}

	/**
	 * Checks whether saving the specified {@code tree} row would give its parent or its child more
	 * related items than the relationship allows: one child per parent and one parent per child for
	 * {@code ONE_TO_ONE}, one parent per child for {@code ONE_TO_MANY}, and, for
	 * {@code MANY_TO_ONE}, one related item per content of the type that holds the field the
	 * relationship was created from.
	 * <p>
	 * A {@code MANY_TO_ONE} relationship can be stored with the field on either side. A field created
	 * as many-to-one is stored with the related ("one") type as the parent and the field's type as
	 * the child, so the child can have one parent only. A field on the parent whose cardinality is
	 * changed to many-to-one keeps its sides, so the parent can have one child only
	 * (<a href="https://github.com/dotCMS/core/issues/38538">#38538</a>).
	 *
	 * @param tree The {@code tree} row to check.
	 *
	 * @return If the parent or the child already has its only allowed related item in the receiver,
	 * returns {@code true}.
	 *
	 * @throws DotDataException An error occurred when reading the {@code tree} table.
	 */
	private boolean exceedsCardinality(final Tree tree) throws DotDataException {
		final Relationship relationship = APILocator.getRelationshipAPI().byTypeValue(tree.getRelationType());
		if (null == relationship) {
			return false;
		}
		final RELATIONSHIP_CARDINALITY cardinality = RELATIONSHIP_CARDINALITY.fromOrdinal(relationship.getCardinality());
		final boolean manyToOneFromParent = cardinality == RELATIONSHIP_CARDINALITY.MANY_TO_ONE
				&& isOriginatingFieldOnParent(relationship);
		final boolean oneChildPerParent = cardinality == RELATIONSHIP_CARDINALITY.ONE_TO_ONE || manyToOneFromParent;
		final boolean oneParentPerChild = cardinality == RELATIONSHIP_CARDINALITY.ONE_TO_ONE
				|| cardinality == RELATIONSHIP_CARDINALITY.ONE_TO_MANY
				|| (cardinality == RELATIONSHIP_CARDINALITY.MANY_TO_ONE && !manyToOneFromParent);
		return (oneChildPerParent && this.hasOtherRelated(OTHER_CHILDREN_SQL, tree.getParent(), tree.getChild(),
						tree.getRelationType()))
				|| (oneParentPerChild && this.hasOtherRelated(OTHER_PARENTS_SQL, tree.getChild(), tree.getParent(),
						tree.getRelationType()));
	}

	/**
	 * Checks whether the field the relationship was created from, named in its
	 * {@code <Content Type>.<field>} relation type, is on the parent type. When the parent and child
	 * types differ, the Content Type in the relation type tells the side. A type related to itself
	 * is told apart by the relation names: a field on the parent is stored as the child relation
	 * name, and a field on the child as the parent relation name. A relationship that wasn't created
	 * from a field, or whose side can't be told, is treated as having it on the child, which is how
	 * dotCMS stores a relationship created as many-to-one.
	 *
	 * @param relationship The relationship to check.
	 *
	 * @return If the originating field is on the parent type, returns {@code true}.
	 *
	 * @throws DotDataException The parent Content Type couldn't be read. The bundle fails instead
	 *                          of applying the relationship with the wrong side limited.
	 */
	private static boolean isOriginatingFieldOnParent(final Relationship relationship) throws DotDataException {
		final String relationType = relationship.getRelationTypeValue();
		final int separator = null == relationType ? -1 : relationType.indexOf('.');
		if (separator < 0) {
			return false;
		}
		final String typeVariable = relationType.substring(0, separator);
		final String fieldVariable = relationType.substring(separator + 1);
		if (!relationship.getParentStructureInode().equals(relationship.getChildStructureInode())) {
			final String parentVariable;
			try {
				parentVariable = APILocator.getContentTypeAPI(APILocator.systemUser())
						.find(relationship.getParentStructureInode()).variable();
			} catch (final DotSecurityException e) {
				throw new DotDataException(e);
			}
			return typeVariable.equalsIgnoreCase(parentVariable);
		}
		// For a type related to itself, deleting the originating field clears its relation name
		// but keeps the relationship, so a cleared child relation name next to a different parent
		// one still means the originating field was on the parent
		return !fieldVariable.equals(relationship.getParentRelationName())
				&& (fieldVariable.equals(relationship.getChildRelationName())
						|| null == relationship.getChildRelationName());
	}

	private static final String OTHER_CHILDREN_SQL =
			"select count(*) as total from tree where parent = ? and child <> ? and relation_type = ?";
	private static final String OTHER_PARENTS_SQL =
			"select count(*) as total from tree where child = ? and parent <> ? and relation_type = ?";

	/**
	 * Checks whether the content is related to anything other than the specified content through
	 * the given relationship, using one of the {@code OTHER_*_SQL} queries.
	 */
	private boolean hasOtherRelated(final String sql, final String identifier, final String otherIdentifier,
			final String relationType) throws DotDataException {
		return new DotConnect().setSQL(sql)
				.addParam(identifier)
				.addParam(otherIdentifier)
				.addParam(relationType)
				.getInt("total") > 0;
	}

    /**
     * Based on the content coming from the sender environment, finds the correspondent content in the receiver
     * environment based on a unique field instead of using the Identifier equality approach. This will allow content
     * creators to update or delete a given piece of content based on the value of a unique field, instead of using the
     * Identifier value. A matched content keeps the binaries the receiver stores for it: the binary values in the
     * bundle's content XML are not copied.
     *
     * @param content              The {@link Contentlet} object coming from the bundle (sender environment).
     * @param fields               The list of fields in the content, based on its Content Type.
     * @param remoteLocalLanguages Internal map that stores the association between language IDs from the sending and
     *                             the receiving dotCMS instance.
     *
     * @return If the "correspondent" content is found such a content will be returned. Otherwise, the original content
     * in the bundle will be returned. Index matches that can no longer be resolved from the database -- i.e., stale
     * documents left behind by an index/database desynchronization -- are logged and skipped, so that they cannot
     * block this bundle and every retry of it indefinitely.
     *
     * @throws DotDataException     An error occurred when retrieving the data.
     * @throws DotSecurityException A user permission error has occurred.
     */
    @VisibleForTesting
    Contentlet findUniqueContentMatch(final Contentlet content, final List<Field> fields, final Pair<Long,Long> remoteLocalLanguages)
			throws DotDataException, DotSecurityException {
		final Identifier contentIdentifier = this.identifierAPI.find(content);
		if (null != contentIdentifier && !UtilMethods.isSet(contentIdentifier.getId())) {
			// If the Identifier doesn't exist, needs to figure out if contentlet has a unique field
			// Could be that the contentlet has more than one unique field, we need to evaluate all
			//If at least one unique field is the same, the local contentlet must be updated
			final List<Field> uniqueFields = fields.stream().filter(Field::isUnique).collect(
					CollectionsUtils.toImmutableList());
			if (!uniqueFields.isEmpty()) {
				// If it does, maybe the contentlet is referencing another one with different
				// Identifier but same value for the unique field
				final User systemUser = this.userAPI.getSystemUser();
				final StringBuilder luceneQuery = new StringBuilder();
				luceneQuery.append("+structureInode:").append(content.getContentTypeId());
				luceneQuery.append(" +languageId:").append(remoteLocalLanguages.getRight());
				luceneQuery.append(" +(");
				for (final Field uniqueField : uniqueFields) {
					if (getUniquePerSiteConfig(uniqueField)){
						luceneQuery.append(" +conHost:" + content.getHost());
					}
					final String fieldValue = content.get(uniqueField.getVelocityVarName()).toString();
					luceneQuery.append(content.getContentType().variable()).append(".")
							.append(uniqueField.getVelocityVarName()).append(ESUtils.SHA_256)
							.append(":")
							.append(ESUtils.sha256(content.getContentType().variable()
											+ "." + uniqueField.getVelocityVarName(), fieldValue,
									content.getLanguageId()))
							.append(" ");
				}
				luceneQuery.append(")");
				// Only the working version of a contentlet is relevant for this check. Restricting the
				// query here keeps stale documents left behind by an ES/DB desynchronization -- old live
				// versions of destroyed content, for instance -- from ever being matched.
				luceneQuery.append(" +working:true");
				final int limit = 0;
				final int offset = -1;
				final String sortBy = "score";
				final List<ContentletSearch> contentlets = this.contentletAPI
						.searchIndex(luceneQuery.toString(), limit, offset, sortBy,
								systemUser, !RESPECT_FRONTEND_ROLES);

				if (null != contentlets && !contentlets.isEmpty()) {
					// A contentlet with different Identifier but same unique value has been found. Update the local
                    // one WITHOUT CHANGING the local Identifier and Inode
					final Optional<Contentlet> matchingContentOpt =
							this.resolveUniqueContentMatch(contentlets, uniqueFields, luceneQuery.toString());

                    if (matchingContentOpt.isEmpty()) {
                        // Every match is a ghost: present in the index, but gone from the database. Failing here
                        // would block this bundle -- and every retry of it -- forever, so the conflict is ignored
                        // and the content is imported as new. Every stale entry was already logged as a warning.
                        return content;
                    }
                    final Contentlet matchingContent = matchingContentOpt.get();
                    existingContentMap.addExistingContent(
							Pair.of(content.getIdentifier(), remoteLocalLanguages.getLeft()),
							Pair.of(matchingContent.getIdentifier(), remoteLocalLanguages.getRight()));
					final String identifier = matchingContent.getIdentifier();
					// The binary values in the bundle's content XML are not used, so the receiver's
					// binaries are read before the copy and put back after it. They're read now
					// because the new inode below hides them from Contentlet#getBinary
					final Map<String, File> receiverBinaries = new HashMap<>();
					for (final Field field : fields) {
						if (Field.FieldType.BINARY.toString().equals(field.getFieldType())) {
							final String fieldVar = field.getVelocityVarName();
							receiverBinaries.put(fieldVar, Try.of(() -> matchingContent.getBinary(fieldVar))
									.getOrElseThrow(e -> new DotDataException(e.getMessage(), e)));
						}
					}
					this.contentletAPI.copyProperties(matchingContent, content.getMap());
					for (final Map.Entry<String, File> receiverBinary : receiverBinaries.entrySet()) {
						Try.run(() -> matchingContent.setBinary(receiverBinary.getKey(), receiverBinary.getValue()))
								.getOrElseThrow(e -> new DotDataException(e.getMessage(), e));
					}
					matchingContent.setIdentifier(identifier);
					matchingContent.setInode(UUIDUtil.uuid());
					matchingContent.setProperty(Contentlet.DONT_VALIDATE_ME, true);
					matchingContent.setProperty(Contentlet.DISABLE_WORKFLOW, true);
					return matchingContent;
				}
			}
		}
		return content;
	}

    /**
     * Takes the results matched by the unique-value Lucene query and returns the first one that can actually be
     * loaded from the database. Any result that cannot be resolved is a "ghost": a document that lives in the
     * index but whose contentlet is no longer in the {@code contentlet} table, usually the leftover of an
     * ES/database desynchronization. Ghosts are logged as warnings and skipped instead of aborting the bundle.
     *
     * @param matches      The {@link ContentletSearch} results matched by the Lucene query.
     * @param uniqueFields The list of unique {@link Field} objects in the contentlet that is being pushed.
     * @param luceneQuery  The Lucene query used to find the contentlet that matches the unique value.
     *
     * @return The first matching {@link Contentlet} that exists in the database, or an empty {@link Optional} if
     * every match is a ghost.
     *
     * @throws DotDataException     An error occurred when retrieving the data.
     * @throws DotSecurityException A user permission error has occurred.
     */
    private Optional<Contentlet> resolveUniqueContentMatch(final List<ContentletSearch> matches,
			final List<Field> uniqueFields, final String luceneQuery)
			throws DotDataException, DotSecurityException {
		final User systemUser = this.userAPI.getSystemUser();
		for (final ContentletSearch match : matches) {
			final Contentlet matchingContent =
					this.contentletAPI.find(match.getInode(), systemUser, !RESPECT_FRONTEND_ROLES);
			if (null != matchingContent && UtilMethods.isSet(matchingContent.getIdentifier())) {
				return Optional.of(matchingContent);
			}
			Logger.warn(this, getUniqueMatchWarnMsg(uniqueFields, luceneQuery, match));
		}
		return Optional.empty();
	}

    /**
     * Utility method to generate the appropriate warning message when {@link #findUniqueContentMatch(Contentlet, List,
     * Pair)} matches a document in the index whose contentlet cannot be resolved via API.
     *
     * @param uniqueFields   The list of unique {@link Field} objects in the contentlet that is being pushed.
     * @param luceneQuery    The Lucene query used to find the contentlet that matches the unique value.
     * @param matchedContent The {@link ContentletSearch} result matched by the Lucene query.
     *
     * @return The warning message to display in the log.
     */
    private String getUniqueMatchWarnMsg(final List<Field> uniqueFields, final String luceneQuery, final
	ContentletSearch matchedContent) {
		final StringBuilder fieldsInfo = new StringBuilder();
		for (final Field field : uniqueFields) {
			fieldsInfo.append(field.getVelocityVarName()).append(" [").append(field.getInode()).append("], ");
		}
        return String.format("Stale index document detected during the unique-field check: Lucene query [ %s ] matched" +
                " content with ID '%s' / inode '%s', but it was not found via API. Skipping it and treating it as no" +
                " conflict. This points to an index/database desynchronization on this server, and a reindex of the" +
                " affected content is recommended. Unique fields: %s", luceneQuery, matchedContent.getIdentifier(),
                matchedContent.getInode(), fieldsInfo);
    }

	/**
	 * Associates a list of tags coming from the bundle to the specified local content.
	 *
	 * @param content - The {@link Contentlet} that will have the updated tags from the bundle.
	 * @param tagsFromSender - The list of {@link Tag} objects coming from the sender,
	 * @throws DotDataException Tags could not be read or saved to the data source.
	 */
	@VisibleForTesting
	void relateTagsToContent(Contentlet content, Map<String, List<Tag>> tagsFromSender) throws DotDataException {
		if(tagsFromSender==null || tagsFromSender.isEmpty()) {
			return;
		}

		for (Map.Entry<String, List<Tag>> fieldTags : tagsFromSender.entrySet()) {
			String fieldVarName = fieldTags.getKey();

			for (Tag remoteTag : fieldTags.getValue()) {
				Tag localTag = tagAPI.getTagByNameAndHost(remoteTag.getTagName(), remoteTag.getHostId());

				String localUserId = Try.of(()->APILocator.getUserAPI().loadUserById(remoteTag.getUserId()).getUserId()).getOrElse(APILocator.systemUser().getUserId());

				Host tagSite = Try.of(()->APILocator.getHostAPI().find(remoteTag.getHostId(), APILocator.systemUser(), false)).getOrNull();
				Host contentSite = Try.of(()->APILocator.getHostAPI().find(content.getIdentifier(), APILocator.systemUser(), false)).getOrNull();

				final String localSiteId = UtilMethods.isSet(()->tagSite.getTagStorage())
						? tagSite.getTagStorage()
						: UtilMethods.isSet(()->contentSite.getTagStorage())
								? contentSite.getTagStorage()
								: Host.SYSTEM_HOST;



				// if there is NO local tag, save the one coming from remote, otherwise use local
				if (localTag == null || Strings.isNullOrEmpty(localTag.getTagId())) {
					localTag = tagAPI.saveTag(remoteTag.getTagName(), localUserId, localSiteId);
				}

				TagInode localTagInode = tagAPI.getTagInode(localTag.getTagId(), content.getInode(), fieldVarName);

				// avoid relating tags twice
				if(UtilMethods.isEmpty(()->localTagInode.getTagId())) {
					tagAPI.addContentletTagInode(localTag, content.getInode(), fieldVarName);
				}
			}
		}
	}

    /**
     * Links the pushed content to each category in the bundle, in the bundle's order. Categories
     * are matched by their key path, and are never created here: one that doesn't exist in the
     * receiver is skipped with a warning, since the content is still saved without it. They only
     * reach the receiver when pushed themselves, either as dependencies or with a category sync.
     *
     * @param content    The pushed content, already checked in on the receiver.
     * @param categories The category-qualified-names included in the bundle.
     * @throws DotSecurityException The category lookup was not allowed.
     * @throws DotDataException     An error occurred when reading categories or saving the links.
     */
	@WrapInTransaction
	private void handleContentCategories(final Contentlet content, final List<String> categories)
			throws DotSecurityException, DotDataException {
		final String inode = content.getInode();
		for(int i = 0; i < categories.size(); i++) {
			Category category = findCategory(categories.get(i));

			if (category == null) {
				Logger.warn(this, String.format("Category '%s' of the pushed content with Identifier '%s' "
						+ "doesn't exist in the receiver, so the content was saved without it. Push the "
						+ "categories, or use a filter that includes dependencies, and push the content again",
						categories.get(i).replace(ContentBundler.CATEGORY_SEPARATOR, " > "),
						content.getIdentifier()));
			} else {
		        Tree tree = new Tree();
		        tree.setChild(inode);
		        tree.setParent(category.getInode());
		        tree.setRelationType("child");
		        tree.setTreeOrder(i);

		        Tree temp = TreeFactory.getTree(tree);
		        try {
		        	//Keep the control for safety
		            if(temp != null && UtilMethods.isSet(temp.getParent())) {
		            	TreeFactory.deleteTree(temp);
			            HibernateUtil.flush();
			        	HibernateUtil.evict(temp);
		            }
		        } catch (Exception e) {
					Logger.error(this, "Error deleting Tree for inode '" + inode + "'. Parent: " + temp.getParent(), e);
				}

		        TreeFactory.saveTree(tree);
			}
		}
	}

    /**
     * Returns the Category object corresponding to a category-qualified-name by traversing its implicit hierarchy
     *
     * @param categoryQualifiedName corresponding to the category object
     * @throws DotSecurityException
     * @throws DotDataException
     */
	private Category findCategory(String categoryQualifiedName) throws DotSecurityException, DotDataException {
		final String[] categoryQualifiedNameParts = categoryQualifiedName.split(ContentBundler.CATEGORY_SEPARATOR);
		
		Category cat = categoryAPI.findByKey(categoryQualifiedNameParts[0], userAPI.getSystemUser(), true);

		for(int i = 1; cat != null && i < categoryQualifiedNameParts.length; i++) {
			List<Category> children = categoryAPI.findChildren(userAPI.getSystemUser(), cat.getInode(), true, null);

			final int iFinal = i;
			cat = children.stream().filter(
				c -> categoryQualifiedNameParts[iFinal].equals(c.getKey())
			).findFirst().orElse(null);
		}

		return cat;
	}

	/**
	 * Deletes the {@link Contentlet} object specified in the pushed bundle.
	 * 
	 * @param content
	 *            - The content being deleted.
	 * @param user
	 *            - The {@link User} performing this action.
	 * @param isHost - Whether the content to unpublish is of type Host or not
	 * @param isPushedContentArchived If the Content being pushed is flagged as {@code archived}, set to {@code true} so
	 *                                that it is archived in the receiving environment WITHOUT being deleted. If a full
	 *                                delete is required, set to {@code false}.
	 * @throws Exception
	 *             An error occurred when deleting the specified asset.
	 */
	private void archiveOrDeleteContent(Contentlet content, final User user, final boolean isHost,
										final Pair<Long, Long> remoteLocalLanguages, final boolean isPushedContentArchived)
            throws Exception
    {
	    if(LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level) {
	        throw new RuntimeException("need an enterprise pro license to run this");
	    }
	    if(content.getContentTypeId().equals(APILocator.getHostAPI().findSystemHost().getStructureInode())){
	    	final Host site = APILocator.getHostAPI().find(content.getIdentifier(), APILocator.getUserAPI().getSystemUser(), !RESPECT_FRONTEND_ROLES);
	    	if(null != site && UtilMethods.isSet(site.getInode())){
	    		APILocator.getHostAPI().archive(site,user,!RESPECT_FRONTEND_ROLES);
	    		if (!isPushedContentArchived) {
	    			APILocator.getHostAPI().delete(site, user, !RESPECT_FRONTEND_ROLES);
	    		}
	    	}
	    }else{
			// if the content is not live, then we don't need to unpublish it
			Optional<ContentletVersionInfo> existingInfoOptional = Optional.empty();
            final List<Contentlet> contents = findContents(content.getIdentifier(), user);

            if (UtilMethods.isSet(contents)) {
				final Optional<Contentlet> contentletOptional = contents.stream()
						.filter(c -> c.getLanguageId() == remoteLocalLanguages.getRight()).findFirst();

				if (contentletOptional.isPresent()) {
					final Contentlet existingContent = contentletOptional.get();
					existingInfoOptional = this.versionableAPI.getContentletVersionInfo(
							existingContent.getIdentifier(), remoteLocalLanguages.getRight());
				}
			} else {
                final List<Field> fields = FieldsCache.getFieldsByStructureInode(content.getContentTypeId());
                content = findUniqueContentMatch(content, fields,remoteLocalLanguages);
				final Pair<String, Long> contentIdAndLang = Pair.of(
						content.getIdentifier(), remoteLocalLanguages.getLeft());
				if (this.existingContentMap.hasExistingContent(contentIdAndLang)) {
					final String existingIdentifier = this.existingContentMap
							.getExistingContentIdentifier(contentIdAndLang);
					existingInfoOptional = this.versionableAPI.getContentletVersionInfo(
							existingIdentifier, remoteLocalLanguages.getRight());
				}
            }

			boolean isExistingContentLive = false;
			if (existingInfoOptional.isPresent()) {
				ContentletVersionInfo existingVersionInfo = existingInfoOptional.get();
				isExistingContentLive = UtilMethods.isSet(existingVersionInfo.getLiveInode());
			}

			if (isExistingContentLive) {
				try {
					if (isPushedContentArchived) {
						withDefaultWorkflow(content, SystemAction.UNPUBLISH, c -> contentletAPI.unpublish(c, user, !RESPECT_FRONTEND_ROLES));
					} else {
						// a destroy removal has no workflow step to keep in sync
						contentletAPI.unpublish(content, user, !RESPECT_FRONTEND_ROLES);
					}
				} catch (DotStateException dse) {
					final String contentId = content.getIdentifier();
					final String contentInode = content.getInode();
					if (isPushedContentArchived) {
						Logger.debug(getClass(), () -> String.format(
								"No live version, not able to archive, contentlet: id -> %s, inode-> %s",
								contentId, contentInode));
					} else {
						Logger.debug(getClass(), () -> String.format("No live version, not able to unpublish, contentlet: id -> %s, inode-> %s",
								contentId, contentInode));
					}
				}
			}

			if (isPushedContentArchived) {
				withDefaultWorkflow(content, SystemAction.ARCHIVE, c -> this.contentletAPI.archive(c, user, !RESPECT_FRONTEND_ROLES));
			} else {
				this.contentletAPI.destroy(content, user, !RESPECT_FRONTEND_ROLES);
			}

			PushPublishLogger.log(getClass(),
					isHost ? PushPublishHandler.HOST : PushPublishHandler.CONTENT,
					PushPublishAction.UNPUBLISH, content.getIdentifier(), content.getInode(), content.getName(), config.getId());
	    }
	    if (content.isHost() || content.isHTMLPage()) {
	    	// Delete all associated Rules
			APILocator.getRulesAPI().deleteRulesByParent(content, user, !RESPECT_FRONTEND_ROLES);
		}
    }

    /**
     * Returns the list of {@link Contentlet} objects that match the specified Identifier. A lucene
     * search will be performed on "live" contents. If not found, "working" contents will be
     * retrieved. Otherwise, an empty list will be returned.
     * 
     * @param identifier - The content's Identifier.
     * @param user - The user performing this action.
     * @return The list of {@link Contentlet} objects.
     * @throws DotDataException An error occurred when retrieving data from the index.
     * @throws DotSecurityException The specified user does not have the required permissions to
     *         perform this action.
     */
    private List<Contentlet> findContents(final String identifier, final User user)
                    throws DotDataException, DotSecurityException {
        final int limit = 0;
        final int offset = -1;
        final String sortBy = null;
        String luceneQuery = "+identifier:" + identifier + " +live:true";
        List<Contentlet> contents = contentletAPI.search(luceneQuery, limit, offset, sortBy, user, !RESPECT_FRONTEND_ROLES);

        if (contents.isEmpty()) {
            luceneQuery = "+identifier:" + identifier + " +working:true";
            contents = contentletAPI.search(luceneQuery, limit, offset, sortBy, user, !RESPECT_FRONTEND_ROLES);
        }
        return contents;
    }

    /**
     * Delete the Trees related to this given contentlet, this is in order to add the new published Trees (Relationships and categories)
     *
     * @param contentlet whose tree will be deleted
     */
	@WrapInTransaction
	private void cleanTrees ( Contentlet contentlet ) {
		if(LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level)
			throw new RuntimeException("need an enterprise pro license to run this");
		try{
			TreeFactory.deleteTreesByChildId(contentlet.getInode());
			TreeFactory.deleteTreesByChildId(contentlet.getIdentifier());
			TreeFactory.deleteTreesByParentById(contentlet.getInode());
			TreeFactory.deleteTreesByParentById(contentlet.getIdentifier());
			HibernateUtil.flush();
		}catch (Exception e) {
			Logger.error(this, "Cleaning trees for Contentlet '" + contentlet.getIdentifier() + "' has failed: " +
					ExceptionUtil.getErrorMessage(e), e);
		}
	}

	/**
	 * If the <strong>HEADLESS_USER_CONTENT_DELIVERY</strong> is set to <strong>TRUE</strong> we
	 * need to use the System User if the modUser does not exist or does not have publish
	 * permissions on the current contentlet, running jobs for publish and expire content
	 * (Publish/Expired attributes on the Content Type) uses the modUser as the user to execute
	 * those processes.
	 *
	 * @param content Contentlet to analyze
	 */
	private String identifyModUser(Contentlet content) throws DotDataException {

		String modUserId = content.getModUser();

		//Based on the HEADLESS_USER_CONTENT_DELIVERY lets find out the correct modUser to use
		if (Config.getBooleanProperty("HEADLESS_USER_CONTENT_DELIVERY", Boolean.TRUE)) {

			try {
				//First load the modUser
				User modUser = APILocator.getUserAPI().loadUserById(modUserId);
				//Verify if the modUser has publish permissions on this content
				if (!permissionAPI
						.doesUserHavePermission(content, PermissionAPI.PERMISSION_PUBLISH, modUser,
								false)) {
					//If no permissions lets use the System User
					modUserId = APILocator.getUserAPI().getSystemUser().getUserId();
				}
			} catch (final Exception e) {
				Logger.debug(this,
						"Unable to use received user from sender. Using 'system' User instead. "
							+ "UserId [" + modUserId + "]. Error message: " + ExceptionUtil.getErrorMessage(e));
				//On errors also lets use the System User and allow the process to continue
				modUserId = APILocator.getUserAPI().getSystemUser().getUserId();
			}
		}

		return modUserId;
	}

	/**
	 * Replaces the saved version's binary metadata with the metadata the bundle carries.
	 * {@code setMetadata} first removes everything stored for the version, so a binary field the
	 * bundle has no metadata for, which the sender only leaves out when it has no file for that
	 * field, would lose the metadata stored for it, custom attributes included. Those fields keep
	 * what is stored when it holds metadata generated from the binary, full metadata included.
	 * When it holds only custom attributes, as right after check-in, their metadata is generated
	 * from the binary and merged with those attributes, and kept as stored when the binary
	 * cannot be read, so generation skips the field. Generation happens before the replacement
	 * because the file system storage does not overwrite a metadata file that already exists.
	 *
	 * @param contentlet       the {@link Contentlet} version just checked in
	 * @param binariesMetadata the bundle's metadata by binary field; nothing changes when it is null
	 * @throws DotDataException if the metadata cannot be generated, read or written
	 */
    @VisibleForTesting
    void persistMetadata(final Contentlet contentlet, final Map<String, Metadata> binariesMetadata)
			throws DotDataException {
        if (null == binariesMetadata) {
            return;
        }
        final Set<String> fieldsWithoutBundleMetadata = contentlet.getContentType()
                .fields(BinaryField.class).stream()
                .map(com.dotcms.contenttype.model.field.Field::variable)
                .filter(fieldVar -> !binariesMetadata.containsKey(fieldVar)
                        && null != contentlet.get(fieldVar))
                .collect(Collectors.toSet());
        final Map<String, Metadata> metadata = new HashMap<>(binariesMetadata);
        final Map<String, Metadata> storedToGenerate = new HashMap<>();
        for (final String fieldVar : fieldsWithoutBundleMetadata) {
            final Metadata stored = fileMetadataAPI.getFullMetadataNoCache(contentlet, fieldVar);
            if (hasGeneratedMetadata(stored)) {
                metadata.put(fieldVar, stored);
            } else {
                // a HashMap, because there may be nothing stored for the field
                storedToGenerate.put(fieldVar, stored);
            }
        }
        if (!storedToGenerate.isEmpty()) {
            final ContentletMetadata current;
            try {
                current = fileMetadataAPI.generateContentletMetadata(contentlet);
            } catch (final IOException e) {
                throw new DotDataException(e);
            }
            for (final Map.Entry<String, Metadata> entry : storedToGenerate.entrySet()) {
                final String fieldVar = entry.getKey();
                final Metadata generated = null != current.getFullMetadataMap().get(fieldVar)
                        ? current.getFullMetadataMap().get(fieldVar)
                        : current.getBasicMetadataMap().get(fieldVar);
                // generation skips a field whose binary cannot be read: keep what is stored
                final Metadata kept = null != generated ? generated : entry.getValue();
                if (null != kept) {
                    metadata.put(fieldVar, kept);
                }
            }
        }
        fileMetadataAPI.setMetadata(contentlet, metadata);
    }

    /**
     * Whether stored metadata holds anything generated from the binary, as opposed to nothing
     * at all or only the custom attributes (and the editable-as-text flag that comes with them)
     * that check-in copies to a new version.
     *
     * @param stored the metadata read from storage, or null if none is stored
     * @return true if it has at least one key that is neither a custom attribute nor that flag
     */
    private static boolean hasGeneratedMetadata(final Metadata stored) {
        return null != stored && stored.getMap().keySet().stream()
                .anyMatch(key -> !key.startsWith(Metadata.CUSTOM_PROP_PREFIX)
                        && !BasicMetadataFields.EDITABLE_AS_TEXT.key().equals(key));
    }

	private boolean getUniquePerSiteConfig(final Field field) {
		return getUniquePerSiteConfig(LegacyFieldTransformer.from(field));
	}

	private boolean getUniquePerSiteConfig(final com.dotcms.contenttype.model.field.Field field) {
		return field.fieldVariableValue(UNIQUE_PER_SITE_FIELD_VARIABLE_NAME)
				.map(value -> Boolean.valueOf(value)).orElse(false);
	}

}

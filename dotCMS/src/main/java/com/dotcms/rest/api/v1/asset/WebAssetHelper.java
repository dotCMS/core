package com.dotcms.rest.api.v1.asset;

import static com.dotmarketing.util.UtilMethods.isNotSet;

import com.dotcms.browser.BrowserAPI;
import com.dotcms.browser.BrowserQuery;
import com.dotcms.browser.BrowserQuery.Builder;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.rest.api.v1.asset.view.AssetVersionsView;
import com.dotcms.rest.api.v1.asset.view.AssetView;
import com.dotcms.rest.api.v1.asset.view.FolderView;
import com.dotcms.rest.api.v1.asset.view.WebAssetView;
import com.dotcms.rest.api.v1.temp.DotTempFile;
import com.dotcms.rest.api.v1.temp.TempFileAPI;
import com.dotcms.rest.exception.BadRequestException;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotcms.util.PathContainmentUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Treeable;
import com.dotmarketing.common.db.DotConnect;
import com.dotcms.rest.exception.ConflictException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.business.DotContentletValidationException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.workflows.business.WorkflowSQL;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableList;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.control.Try;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.BooleanUtils;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;

/**
 * In typical dotCMS resource fashion this class is responsible for undertaking the heavy lifting
 * Our Resource classes are responsible for handling the request and response. And call out to helpers
 */
public class WebAssetHelper {

    public static final String PATH_SEPARATOR = StringPool.FORWARD_SLASH;

    public static final String SORT_BY = "modDate";

    LanguageAPI languageAPI;

    FileAssetAPI fileAssetAPI;

    ContentletAPI contentletAPI;

    BrowserAPI browserAPI;

    TempFileAPI tempFileAPI;

    ContentTypeAPI contentTypeAPI;

    FolderAPI folderAPI;

    PermissionAPI permissionAPI;

    /**
     * Constructor
     * @param params
     */
    WebAssetHelper(final WebAssetHelperParams params){
        this.languageAPI = params.languageAPI();
        this.fileAssetAPI = params.fileAssetAPI();
        this.contentletAPI = params.contentletAPI();
        this.browserAPI = params.browserAPI();
        this.tempFileAPI = params.tempFileAPI();
        this.contentTypeAPI = params.contentTypeAPI();
        this.folderAPI = params.folderAPI();
        this.permissionAPI = params.permissionAPI();
    }

    /**
     * Default constructor
     */
    WebAssetHelper() {
        this(WebAssetHelperParams.builder()
            .browserAPI(APILocator.getBrowserAPI())
            .contentletAPI(APILocator.getContentletAPI())
            .fileAssetAPI(APILocator.getFileAssetAPI())
            .languageAPI(APILocator.getLanguageAPI())
            .tempFileAPI(APILocator.getTempFileAPI())
            .contentTypeAPI(APILocator.getContentTypeAPI(APILocator.systemUser()))
            .folderAPI(APILocator.getFolderAPI())
            .permissionAPI(APILocator.getPermissionAPI())
            .build()
        );
    }

    /**
     * Entry point here it is determined if the path is a folder or an asset.
     * If it is a folder it will return a FolderView, if it is an asset it will return an AssetView
     * @param path the path to the asset
     * @param user current user
     * @return the asset view
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    public WebAssetView getAssetInfo(final String path, final User user)
            throws DotDataException, DotSecurityException {
        final ResolvedAssetAndPath assetAndPath = AssetPathResolver.newInstance()
                .resolve(path, user);
        return getAssetInfo(assetAndPath,false, user);
    }

    /**
     * Entry point here it is determined if the path is a folder or an asset.
     * If it is a folder it will return a FolderView, if it is an asset it will return an AssetView
     * @param assetAndPath resolved asset and path
     * @param user current user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    WebAssetView getAssetInfo(final ResolvedAssetAndPath assetAndPath, final boolean showArchived, final User user)
            throws DotDataException, DotSecurityException {

        final Host host = assetAndPath.resolvedHost();
        final Folder folder = assetAndPath.resolvedFolder();
        final String assetName = assetAndPath.asset();

        final List<Contentlet> assets;

        final Builder builder = BrowserQuery.builder();
        builder.showDotAssets(false)
                .withUser(user)
                .showFiles(true)
                .showFolders(true)
                .showArchived(showArchived)
                .showLinks(false)
                .showDotAssets(false)
                .showImages(true)
                .showContent(true)
                .sortBy(SORT_BY)
                .sortByDesc(true)
        ;

        //We're not really looking at system but / is mapped as system folder, therefore,
        //whenever system folder pops up we need to find the folders straight under host
        if (folder.isSystemFolder()) {
            builder.withHostOrFolderId(host.getIdentifier());
        } else {
            builder.withHostOrFolderId(folder.getInode());
        }

        if (null != assetName) {
            Logger.debug(this, () -> String.format("Asset name: [%s]" , assetName));
            //We're requesting an asset specifically, therefore, we need to find it and  build the response
            builder.withFileName(assetName);

            final List<Contentlet> folderContent = sortByIdentifier(
                    collectAllVersions(builder)
            );
            assets = folderContent.stream().filter(Objects::nonNull).map(
                    Contentlet.class::cast).collect(Collectors.toList());
            if (assets.isEmpty()) {
                throw new NotFoundInDbException(String.format(" Asset [%s] not found", assetName));
            }
            final Contentlet asset = assets.get(0);
            return AssetVersionsView.builder()
                    .identifier(asset.getIdentifier())
                    .archived(asset.isArchived())
                    .versions(toAssets(assets))
                    .build();
        } else {
            Logger.debug(this, () -> String.format("Retrieving a folder by name: [%s] " , folder.getName()));
            final List<Treeable> folderContent = browserAPI.getFolderContentList(builder.build(), false);
            //We're requesting a folder and all of its contents
            final List<Folder> subFolders = folderContent.stream().filter(Folder.class::isInstance)
                    .map(f -> (Folder) f).collect(Collectors.toList());
            //Once we get the folder contents, we need to include all other versions per identifier
            final Set<String> identifiers = folderContent.stream().filter(Contentlet.class::isInstance)
                    .map(f -> (Contentlet) f).map(Contentlet::getIdentifier)
                    .collect(Collectors.toSet());
           // Once we have all the identifiers corresponding to the assets under the folder we need to fetch all of their versions
           assets = sortByIdentifier(
                   contentletAPI.findLiveOrWorkingVersions(identifiers, user, false)
           );

           AssetVersionsView versionsView = null;
           if(!assets.isEmpty()){
               //We're looking at a non-empty folder
               final Contentlet asset = assets.get(0);
               versionsView =
                       AssetVersionsView.builder()
                               .identifier(asset.getIdentifier())
                               .archived(asset.isArchived())
                               .versions(toAssets(assets)).build();
           }

            return FolderView.builder()
                    .sortOrder(folder.getSortOrder())
                    .filesMasks(folder.getFilesMasks())
                    .defaultFileType(folder.getDefaultFileType())
                    .defaultBaseType(folder.getDefaultBaseType())
                    .host(folder.getHost().getHostname())
                    .path(folder.getPath())
                    .name(folder.getName())
                    .modDate(folder.getModDate().toInstant())
                    .identifier(folder.getIdentifier())
                    .inode(folder.getInode())
                    .subFolders(toAssetFolders(subFolders))
                    .assets(versionsView)
                    .build();
        }
    }

    /**
     * Exclude contentlets that are not live or working and sort them by identifier
     * This to improve presentation of the assets in our API
     * @param contentlets
     * @return
     */
    List<Contentlet> sortByIdentifier(Collection<Contentlet> contentlets) {
        return contentlets.stream()
                .sorted(Comparator.comparing(Contentlet::getIdentifier))
                .collect(Collectors.toList());
    }

    /**
     * We need to combine the live and working contents of a folder in one single list
     * That since the BrowserAPI is designed to return one or the other at a time
     * This needs to be wrapped in a set cuz when there's only one version of the asset, both live and working point to the same inode
     * Meaning the same asset would get returned twice
     * @param builder
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    final List<Contentlet> collectAllVersions(final Builder builder)
            throws DotDataException, DotSecurityException {
        final Optional<Treeable> first = browserAPI.getFolderContentList(
                builder.showWorking(true).build()).stream().findFirst();

        if(first.isPresent()){
           final String identifier = first.get().getIdentifier();
          return
                  contentletAPI.findLiveOrWorkingVersions(Set.of(identifier), APILocator.systemUser(),
                          false);
        }
        return List.of();
    }

    /**
     * This Predicate is used to deal with a very rare situation on which a file might not have binary metadata associated
     * for example hidden files. In the rare event of a hidden file being uploaded to the system, we need to make sure they don't break the API response
     */
    Predicate<Contentlet> nonNullMetadata = c -> {
        try {
            return null != c.getBinaryMetadata(FileAssetAPI.BINARY_FIELD);
        } catch (DotDataException e) {
            return false;
        }
    };

    /**
     * Converts a list of folders to a list of {@link FolderView}
     * @param assets folders to convert
     * @return list of {@link FolderView}
     */
    Iterable<AssetView> toAssets(final Collection<? extends Treeable> assets) {

        return assets.stream().filter(Contentlet.class::isInstance).map(Contentlet.class::cast)
                .filter(Contentlet::isFileAsset)
                .filter(nonNullMetadata)
                .map(contentlet -> fileAssetAPI.fromContentlet(contentlet)).map(this::toAsset)
                .collect(Collectors.toList());
    }

    /**
     * Converts a file asset to a {@link AssetView}
     * @param fileAsset file asset to convert
     * @return {@link AssetView}
     */
    AssetView toAsset(final FileAsset fileAsset) {
        final Language language = languageAPI.getLanguage(fileAsset.getLanguageId());
        final boolean live = Try.of(fileAsset::isLive)
                .getOrElse(() -> {
                    Logger.warn(this, String.format("Unable to determine if asset: [%s] is live",
                            fileAsset.getIdentifier()));
                    return false;
                });

        final boolean working = Try.of(fileAsset::isWorking)
                .getOrElse(() -> {
                    Logger.warn(this, String.format("Unable to determine if asset: [%s] is in working state ",
                            fileAsset.getIdentifier()));
                    return false;
                });

        final Map<String, Serializable> metadata = new HashMap<>();
        metadata.put("name", fileAsset.getUnderlyingFileName());
        metadata.put("title", fileAsset.getFileTitle());
        metadata.put("path", fileAsset.getPath());
        metadata.put("sha256", fileAsset.getSha256());
        metadata.put("contentType", fileAsset.getMimeType());
        metadata.put("size", fileAsset.getFileSize());
        metadata.put("isImage", fileAsset.isImage());
        metadata.put("width", fileAsset.getWidth());
        metadata.put("height", fileAsset.getHeight());
        metadata.put(SORT_BY, fileAsset.getModDate().toInstant());

        return AssetView.builder()
                .sortOrder(fileAsset.getSortOrder())
                .name(fileAsset.getFileName())
                .modDate(fileAsset.getModDate().toInstant())
                .identifier(fileAsset.getIdentifier())
                .inode(fileAsset.getInode())
                .live(live)
                .working(working)
                .lang(language.toString())
                .metadata(metadata)
                .build();
    }

    /**
     * Converts a list of folders to a list of {@link FolderView}
     * @param subFolders The folders to convert
     * @return list of {@link FolderView}
     */
    Iterable<FolderView> toAssetFolders(final List<Folder> subFolders) {
        return subFolders.stream().map(this::toAssetsFolder).collect(Collectors.toList());
    }

    /**
     * Converts a folder to a {@link FolderView}
     * @param folder The folder to convert
     * @return {@link FolderView}
     */
    FolderView toAssetsFolder(final Folder folder) {
        return FolderView.builder()
                .path(folder.getPath())
                .name(folder.getName())
                .title(folder.getTitle())
                .host(folder.getHost().getHostname())
                .filesMasks(folder.getFilesMasks())
                .defaultFileType(folder.getDefaultFileType())
                .defaultBaseType(folder.getDefaultBaseType())
                .showOnMenu(folder.isShowOnMenu())
                .modDate(folder.getModDate().toInstant())
                .identifier(folder.getIdentifier())
                .inode(folder.getInode())
                .sortOrder(folder.getSortOrder())
                .build();
    }

    /**
     * Retrieve the binary from the given request params
     * @param form
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @CloseDBIfOpened
    public FileAsset getAsset(final AssetsRequestForm form, final User user)
            throws DotDataException, DotSecurityException {

        final String path = form.assetPath();
        final ResolvedAssetAndPath assetAndPath = AssetPathResolver.newInstance()
                .resolve(path, user);
        final Host host = assetAndPath.resolvedHost();
        final Folder folder = assetAndPath.resolvedFolder();
        final String assetName = assetAndPath.asset();

        if (null == assetName) {
            throw new IllegalArgumentException("Unspecified Asset name.");
        }

        final boolean live = form.live();
        final Optional<Language> language = parseLang(form.language(),false);
        if (language.isEmpty()) {
            throw new IllegalArgumentException(
                    String.format("Language [%s] not found.", form.language()));
        }

        final Builder builder = BrowserQuery.builder();
        builder.showDotAssets(false)
                .withUser(user)
                .showFiles(true)
                .showFolders(true)
                .showArchived(false)
                .showWorking(!live)
                .showLinks(false)
                .showDotAssets(false)
                .showImages(true)
                .showContent(true)
                .withLanguageId(language.get().getId())
                .sortBy(SORT_BY)
                .sortByDesc(true)
        ;

        //We're requesting an asset specifically therefore we need to find it and  build the response
        if (folder.isSystemFolder()) {
            builder.withHostOrFolderId(host.getIdentifier());
        } else {
            builder.withHostOrFolderId(folder.getInode());
        }
        builder.withFileName(assetName);
        final List<Treeable> folderContent = browserAPI.getFolderContentList(builder.build());
        final List<Contentlet> assets = folderContent.stream().filter(Contentlet.class::isInstance).map(
                Contentlet.class::cast).collect(Collectors.toList());
        if (assets.isEmpty()) {
            final String status = BooleanUtils.toString(form.live(), "live", "working", "unspecified");
            throw new NotFoundInDbException(
                    " Asset [" + assetName + "] not found for lang ["+form.language()+"] and live status ["+ status +"]"
            );
        }
        final Contentlet asset = assets.get(0);
        return fileAssetAPI.fromContentlet(asset);
    }


    /**
     * Saves or updates an asset given the asset path lang and version that will be used to locate it
     * @param request the request
     * @param form the form data
     * @param user current user
     * @return the asset view
     * @throws DotDataException any data related exception
     * @throws DotSecurityException any security violation exception
     * @throws IOException any IO exception
     */
    @WrapInTransaction
    public WebAssetView saveUpdateAsset(final HttpServletRequest request, final FileUploadData form,
            final User user) throws DotDataException, DotSecurityException, IOException {

        final FormDataContentDisposition contentDisposition = form.getContentDisposition();
        final String fileName = contentDisposition.getFileName();
        final InputStream fileInputStream = form.getFileInputStream();
        final FileUploadDetail detail = form.getDetail();
        final String assetPath = detail.getAssetPath();
        final boolean live = detail.isLive();
        final Optional<Language> lang = parseLang(detail.getLanguage(), true);

        if (lang.isEmpty()) {
            throw new IllegalArgumentException("Unable to determine language for asset.");
        }

        final ResolvedAssetAndPath assetAndPath = AssetPathResolver.newInstance()
                .resolve(assetPath, user, true);

        final Host host = assetAndPath.resolvedHost();
        final Folder folder = assetAndPath.resolvedFolder();
        final String assetName = null != assetAndPath.asset() ? assetAndPath.asset() : fileName;
        if (null != fileInputStream && !PathContainmentUtil.isPlainSegment(assetName)) {
            throw new IllegalArgumentException("The asset name must be a plain file name: " + assetName);
        }

        if (null == fileInputStream) {
            //if no FileInputStream  is present we return the folder info
            //because we support creating folders by just specifying the path
            //At least we have to have read permissions to the folder
            //if we fail to verify read permissions we need to throw an exception therefore the exception will roll back the folder creation
            checkFolderReadPermissions(user, folder);
            return toAssetsFolder(folder);
        }

        final DotTempFile tempFile = tempFileAPI.createTempFile(assetName, request,
                fileInputStream);
        try {
            final WebAssetView assetView = Try.of(() -> getAssetInfo(assetAndPath, true, user)).getOrNull();
            Contentlet savedAsset = null;

            if (assetView instanceof AssetVersionsView) {

                final AssetVersionsView versionsView = (AssetVersionsView) assetView;
                //so we have an asset version. We need to update it or create a new version of it probably in a different language

                final List<AssetView> versions = versionsView.versions();
                // We trust that the asset we're getting here is working and or live which is the inode we need to do the checkout
                final AssetView asset = versions.get(0);

                checkFolderPublishPermissions(user, folder);
                final String archivedCheck = handleArchivedVersions(user, asset, lang.get());
                List<WorkflowStep> cachedStepsBeforeSave = null;
                try {
                    //now checkout and create a new version of the asset in the given language
                    final Contentlet checkout = contentletAPI.checkout(asset.inode(), user, false);
                    updateFileAsset(tempFile.file, assetName, host, folder, lang.get(), checkout);
                    // the cached steps the save's available-action check is about to read; a
                    // cache peek only, which never queries the database or fills the cache
                    cachedStepsBeforeSave = CacheLocator.getWorkFlowCache().getSteps(checkout);
                    savedAsset = checkinOrPublish(checkout, user, live);
                } catch (final DotDataException | DotSecurityException | RuntimeException e) {
                    logUpdateFailure(asset, lang.get(), archivedCheck, cachedStepsBeforeSave, e);
                    throw e;
                }

            } else {
                checkFolderPublishPermissions(user, folder);
                //asset does not exist. So create new one
                final Contentlet contentlet = makeFileAsset(tempFile.file, assetName, host, folder, user, lang.get());
                savedAsset = checkinOrPublish(contentlet, user, live);
            }
            final FileAsset fileAsset = fileAssetAPI.fromContentlet(savedAsset);
            return toAsset(fileAsset);
        } finally {
            disposeTempFile(tempFile);
        }
    }

    /**
     * Checks if the user has read permissions for the given folder
     * @param user the user performing the action
     * @param folder the folder to check
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    private void checkFolderReadPermissions(User user, Folder folder) throws DotDataException, DotSecurityException {
        if(!permissionAPI.doesUserHavePermission(folder, PermissionAPI.PERMISSION_READ, user, false)){
            throw new DotSecurityException(String.format("User [%s] does not have permission to read folder [%s]",
                    user.getUserId(), folder.getInode()));
        }
    }

    /**
     * Checks if the user has write permissions for the given folder
     * @param user the user performing the action
     * @param folder the folder to check
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    private void checkFolderPublishPermissions(User user, Folder folder) throws DotDataException, DotSecurityException {
        if(!permissionAPI.doesUserHavePermission(folder, PermissionAPI.PERMISSION_PUBLISH, user, false)){
            throw new DotSecurityException(String.format("User [%s] does not have permission to write to folder [%s]",
                    user.getUserId(), folder.getInode()));
        }
    }

    /**
     * If we want to be successful publishing content that has been archived we need to get rid of any archived version
     * @param user the user performing the action
     * @param asset the asset to check
     * @param language the language to check
     * @return what the check saw for each version in the language, for example
     *         {@code [inode=..., archived=true]}, so a failed save can report it
     * @throws DotSecurityException any security violation exception
     * @throws DotDataException any data-related exception
     */
    private String handleArchivedVersions(User user, AssetView asset, Language language)
            throws DotSecurityException, DotDataException {
        //Always verify if any prior version remains archived for the give language, if so get rid of the problem
        return contentletAPI.findAllVersions( new Identifier(asset.identifier()), user, false)
                .stream().filter(contentlet -> language.getId() == contentlet.getLanguageId())
                .map(contentlet -> handleArchivedContent(contentlet, user))
                .collect(Collectors.toList()).toString();
    }

    /**
     * Unarchives the given version if it is archived.
     * @param contentlet the contentlet to handle
     * @param user the user performing the action
     * @return the version's inode and the value {@link Contentlet#isArchived()} returned for it
     */
    private String handleArchivedContent(final Contentlet contentlet, final User user) {
        String archived = "not read";
        try {
            final boolean isArchived = contentlet.isArchived();
            archived = String.valueOf(isArchived);
            if (isArchived) {
                contentletAPI.unarchive(contentlet, user, false);
            }
        } catch (DotSecurityException | DotDataException e) {
            Logger.warn(WebAssetHelper.class, String.format(
                    "An error occurred handling archived piece of content with id [%s]. ",
                    contentlet.getIdentifier()), e);
        }
        return "inode=" + contentlet.getInode() + " archived=" + archived;
    }

    /**
     * Logs why saving a new version of an existing asset failed: what the archived check saw before
     * the save, and the workflow step the save ran against. The step comes from two places that can
     * disagree: the database, which the action validation reads through the task, and the workflow
     * steps cache, which decides whether an action is offered. The message gives the cached steps
     * just before the save and after the failure, and the step in the database after the failure.
     * <p>
     * Every read here is free of side effects: the cache is only peeked at, never filled, and the
     * database step is read with a plain query. On a successful save nothing is read except the one
     * cache peek before it. The database read runs before rollback, inside the transaction of the
     * failed save; after an SQL error that transaction is aborted and the message reports the
     * exception instead.
     * <p>
     * A failure caused by the state of the content is logged as a warning, since that is the case
     * this message diagnoses. That is a {@link DotRuntimeException} that is not a validation
     * error (a checkin wraps a workflow action not offered in the current step into one, as it
     * does a checkin of archived content), and an {@link IllegalArgumentException}, which is how
     * the same action-step mismatch reaches this method when the save is a publish, as publish
     * rethrows it unwrapped. Other failures, such as permission or validation errors, are
     * expected and logged at debug level only, and the database read is skipped unless debug
     * logging is on.
     *
     * @param asset                 the existing asset being updated
     * @param language              the language of the new version
     * @param archivedCheck         what {@link #handleArchivedVersions(User, AssetView, Language)} saw
     * @param cachedStepsBeforeSave the steps cached for the content just before the save, or null
     *                              when none were cached or the save was not reached
     * @param failure               the exception the save threw
     */
    private void logUpdateFailure(final AssetView asset, final Language language,
            final String archivedCheck, final List<WorkflowStep> cachedStepsBeforeSave,
            final Exception failure) {

        final Supplier<String> message = () -> {
            final Contentlet key = new Contentlet();
            key.setIdentifier(asset.identifier());
            key.setLanguageId(language.getId());
            final String databaseSteps = Try.of(() -> new DotConnect()
                            .setSQL(WorkflowSQL.SELECT_STEP_BY_CONTENTLET)
                            .addParam(asset.identifier()).addParam(language.getId())
                            .loadObjectResults().stream().map(row -> row.get("name"))
                            .collect(Collectors.toList()).toString())
                    .getOrElseGet(Throwable::toString);
            return String.format(
                    "Saving a new version of the existing asset [%s] in language [%d] failed with [%s]. "
                            + "Archived check before the save, per version: %s. Workflow steps cached "
                            + "before the save: %s; cached after the failure: %s. Workflow step in the "
                            + "database before rollback: %s",
                    asset.identifier(), language.getId(), failure, archivedCheck,
                    stepNames(cachedStepsBeforeSave),
                    stepNames(CacheLocator.getWorkFlowCache().getSteps(key)), databaseSteps);
        };
        if (failure instanceof IllegalArgumentException
                || (failure instanceof DotRuntimeException
                && !(failure instanceof DotContentletValidationException))) {
            Logger.warn(WebAssetHelper.class, message.get());
        } else {
            Logger.debug(WebAssetHelper.class, message);
        }
    }

    /**
     * Returns the names of the given workflow steps, for a log message.
     *
     * @param steps the steps, or null when nothing was cached
     * @return the step names, or {@code not cached} for null
     */
    private static String stepNames(final List<WorkflowStep> steps) {
        return null == steps ? "not cached"
                : steps.stream().map(WorkflowStep::getName).collect(Collectors.toList()).toString();
    }

    /**
     * Deletes an asset given the asset path that will be used to locate it
     * @param tempFile the temp file
     * @throws DotDataException any data related exception
     * @throws DotSecurityException any security violation exception
     * @throws IOException any IO exception
     */
    void disposeTempFile(final DotTempFile tempFile){
        final File file = tempFile.file;
        try {
            Path parentFolder = file.getParentFile().toPath();
            Files.delete(parentFolder);
        } catch (IOException e) {
           Logger.debug(this, e.getMessage(), e);
        }
    }

    /**
     * checkin or publish the given contentlet
     * @param checkout the contentlet to check in or publish
     * @param user the user performing the action
     * @param live if true the contentlet will be published
     * @return the contentlet
     * @throws DotDataException any data related exception
     * @throws DotSecurityException any security violation exception
     */
    Contentlet checkinOrPublish(final Contentlet checkout, User user, final boolean live)
            throws DotDataException, DotSecurityException {

        var contentletToProcess = checkout;
        var checkedIn = false;

        if (isNotSet(checkout.getInode())) {
            contentletToProcess = contentletAPI.checkin(contentletToProcess, user, false);
            checkedIn = true;
        }

        if (live) {
            //Live means publish, so we need to publish the contentlet
            contentletAPI.publish(contentletToProcess, user, false);
        } else {

            if (checkout.isLive()) {
                //if the desired state is working, we need to unpublish the contentlet
                contentletAPI.unpublish(contentletToProcess, user, false);
            } else if (!checkedIn) {
                return contentletAPI.checkin(contentletToProcess, user, false);
            }
        }

        return contentletToProcess;
    }

    /**
     * Creates a new file asset with the given file, folder and language
     * So it can be saved within dotCMS
     * @param file the file to save
     * @param folder the folder to save the file
     * @param lang the language to save the file
     * @return the contentlet
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    Contentlet makeFileAsset(final File file, final Host host, final Folder folder, final User user, final Language lang)
            throws DotDataException, DotSecurityException {
        return makeFileAsset(file, file.getName(), host, folder, user, lang);
    }

    /**
     * Creates a new file asset from the given file, stored under the given name rather than the
     * file's own name, which for an uploaded temp file is an internal detail.
     * @param file the binary to save
     * @param assetName the name the asset is stored under
     * @param host the site of the asset
     * @param folder the folder of the asset
     * @param user the user performing the action
     * @param lang the language of the asset
     * @return the contentlet, not yet checked in
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    Contentlet makeFileAsset(final File file, final String assetName, final Host host, final Folder folder,
            final User user, final Language lang) throws DotDataException, DotSecurityException {
        final Contentlet contentlet = new Contentlet();
        contentlet.setContentTypeId(contentTypeAPI.find("FileAsset").id());
        return updateFileAsset(file, assetName, host, folder, lang, contentlet);
    }


    /**
     * Updates a file asset with the given file, folder and language
     * @param file the file to update
     * @param folder the folder to update the file
     * @param lang the language to update the file
     * @param contentlet the contentlet to update
     * @return the contentlet
     */
    Contentlet updateFileAsset(final File file, final Host host, final Folder folder, final Language lang, final Contentlet contentlet){
        return updateFileAsset(file, file.getName(), host, folder, lang, contentlet);
    }

    /**
     * Updates a file asset with the given file, stored under the given name rather than the
     * file's own name.
     * @param file the binary to save
     * @param assetName the name the asset is stored under
     * @param host the site of the asset
     * @param folder the folder of the asset
     * @param lang the language of the asset
     * @param contentlet the contentlet to update
     * @return the contentlet
     */
    Contentlet updateFileAsset(final File file, final String assetName, final Host host, final Folder folder,
            final Language lang, final Contentlet contentlet){
        contentlet.setProperty(FileAssetAPI.TITLE_FIELD, assetName);
        contentlet.setProperty(FileAssetAPI.FILE_NAME_FIELD, assetName);
        contentlet.setProperty(FileAssetAPI.BINARY_FIELD, file);
        if(!folder.isSystemFolder()){
            contentlet.setFolder(folder.getInode());
        } else {
            contentlet.setHost(host.getIdentifier());
        }
        contentlet.setLanguageId(lang.getId());
        return contentlet;
    }

    /**
     * archive an asset
     * @param assetPath the asset path
     * @param user current user
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    public void archiveAsset(final String assetPath, final User user)
            throws DotDataException, DotSecurityException {
        final WebAssetView assetInfo = getAssetInfo(assetPath, user);
        if(assetInfo instanceof AssetVersionsView){
            final AssetVersionsView fileAssetView = (AssetVersionsView) assetInfo;
             final String identifier = fileAssetView.versions().get(0).identifier();
             final Contentlet fileAsset = contentletAPI.findContentletByIdentifierAnyLanguage(identifier) ;
            if(!fileAsset.isArchived()){
                contentletAPI.archive(fileAsset, user, false);
            }
        } else {
            throw new IllegalArgumentException(String.format("The path [%s] can not be resolved as an asset", assetPath));
        }
    }

    /**
     * Delete an asset
     * @param assetPath the asset path
     * @param user current user
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    @WrapInTransaction
    public void deleteAsset(final String assetPath, final User user)
            throws DotDataException, DotSecurityException {
        final WebAssetView assetInfo = getAssetInfo(assetPath, user);
        if(assetInfo instanceof AssetVersionsView){
            final AssetVersionsView fileAssetView = (AssetVersionsView) assetInfo;
            final String identifier = fileAssetView.versions().get(0).identifier();
            final Contentlet fileAsset = contentletAPI.findContentletByIdentifierAnyLanguage(identifier) ;
            if(!fileAsset.isArchived()){
                contentletAPI.archive(fileAsset, user, false);
            }
            contentletAPI.destroy(fileAsset, user, false);
        } else {
            throw new IllegalArgumentException(String.format("The path [%s] can not be resolved as an asset", assetPath));
        }
    }

    /**
     * Deletes a folder
     * @param path the folder path
     * @param user current user
     * @throws DotDataException any data-related exception
     * @throws DotSecurityException any security violation exception
     */
    @WrapInTransaction
    public void deleteFolder(final String path, final User user)
            throws DotDataException, DotSecurityException {
        final WebAssetView assetInfo = getAssetInfo(path, user);
        if(assetInfo instanceof FolderView){
            final FolderView folderView = (FolderView) assetInfo;
            final Folder folder = folderAPI.find(folderView.inode(), user, false);
            folderAPI.delete(folder, user, false);
        } else {
            throw new IllegalArgumentException(String.format("The path [%s] can not be resolved as a folder", path));
        }
    }

    /**
     *
     * @param path
     * @param data
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @WrapInTransaction
    public FolderView saveNewFolder(final String path, final AbstractFolderDetail data,
            final User user)
            throws DotDataException, DotSecurityException {
        if(UUIDUtil.isUUID(path)){
            throw new BadRequestException("The path [" + path + "] is a UUID");
        }
        final String normalized = normalize(path);
        final ResolvedAssetAndPath assetAndPath = AssetPathResolver.newInstance()
                .resolve(normalized, user, true);
        if(!assetAndPath.newFolder()){
            throw new ConflictException(String.format("The path [%s] already exists. ", normalized));
        }
        final Host host = assetAndPath.resolvedHost();
        final Folder resolvedFolder = assetAndPath.resolvedFolder();
        final Folder withDetail = applyDetail(resolvedFolder, host, data);
        folderAPI.save(withDetail, user, true);
        return toAssetsFolder(withDetail);
    }

    /**
     * Performs a folder update, the difference revolves around
     * @param pathOrInode
     * @param data
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @WrapInTransaction
    public FolderView updateFolder(final String pathOrInode, final AbstractUpdateFolderDetail data,
            final User user)
            throws DotDataException, DotSecurityException {
        if(UUIDUtil.isUUID(pathOrInode)){
            final Folder folder = folderAPI.find(pathOrInode, user, false);
            final Folder withDetail = applyDetail(folder, folder.getHost(), data, user);
            return toAssetsFolder(withDetail);
        }
        final String path = normalize(pathOrInode);
        final ResolvedAssetAndPath assetAndPath = AssetPathResolver.newInstance()
                .resolve(path, user, false);
        final Host host = assetAndPath.resolvedHost();
        final Folder resolvedFolder = assetAndPath.resolvedFolder();
        if(resolvedFolder == null || !UUIDUtil.isUUID(resolvedFolder.getInode())){
            // We can only update folders that have already been created by the user
            throw new IllegalArgumentException(String.format("The path [%s] can not be resolved as a folder", path));
        }
        final Folder withDetail = applyDetail(resolvedFolder, host, data, user);
        folderAPI.save(withDetail, user, true);
        return toAssetsFolder(withDetail);
    }

    /**
     * Normalizes a path string by:
     * 1. Removing whitespace characters (spaces, tabs, newlines).
     * 2. Replacing multiple slashes (/) with a single slash.
     * 3. Ensuring the path starts with "//".
     * 4. Ensuring the path ends with "/".
     *
     * @param pathOrInode input string to normalize
     * @return normalized path string
     */
    static String normalize(String pathOrInode) {
        // 1. Remove whitespace (spaces, tabs, newlines)
        String cleaned = pathOrInode.replaceAll("\\.+$", "").replaceAll("\\s+", "");

        // 2. Replace multiple slashes with a single one
        cleaned = cleaned.replaceAll("/{2,}", "/");

        // 3. Ensure it starts with //
        if (!cleaned.startsWith("//")) {
            cleaned = "//" + cleaned.replaceAll("^/+", "");
        }

        // 4. Ensure it ends with /
        if (!cleaned.endsWith("/")) {
            cleaned = cleaned + "/";
        }

        return cleaned;
    }

    private Folder applyDetail(final Folder folder, final Host host,
            final AbstractFolderDetail meta)
            throws DotDataException, DotSecurityException {
        if (null != meta) {

            final String title = meta.title();
            if (UtilMethods.isSet(title)) {
                folder.setTitle(title);
            }

            final Boolean showOnMenu = meta.showOnMenu();
            if (null != showOnMenu) {
                folder.setShowOnMenu(showOnMenu);
            }

            if (UtilMethods.isSet(meta.defaultAssetType())) {
                final ContentType contentType = contentTypeAPI.find(meta.defaultAssetType());
                if (null == contentType || contentType.baseType() != BaseContentType.FILEASSET) {
                    throw new IllegalArgumentException(
                            "The specified AssetType [" + meta.defaultAssetType()
                                    + "] must be a valid content type of BaseType FILE-ASSET."
                    );
                }
                folder.setDefaultFileType(contentType.id());
            }

            // Content Drive upload-mode preference (orthogonal to defaultAssetType/defaultFileType).
            // A present value is validated against the DOTASSET/FILEASSET base types and stored as the
            // canonical uppercase enum name. A null/absent value clears the preference ("ask each
            // time"); Jackson can't distinguish an omitted field from an explicit null here, and the
            // client always sends this field, so treat both as "clear."
            final String defaultBaseType = meta.defaultBaseType();
            if (UtilMethods.isSet(defaultBaseType)) {
                final BaseContentType baseType = BaseContentType.getBaseContentType(defaultBaseType);
                if (baseType != BaseContentType.DOTASSET && baseType != BaseContentType.FILEASSET) {
                    throw new IllegalArgumentException(
                            "The specified defaultBaseType [" + defaultBaseType
                                    + "] must be one of DOTASSET or FILEASSET."
                    );
                }
                folder.setDefaultBaseType(baseType.name());
            } else {
                folder.setDefaultBaseType(null);
            }

            if (UtilMethods.isSet(meta.fileMasks())) {
                folder.setFilesMasks(String.join(",", Objects.requireNonNull(meta.fileMasks())));
            }

            final Integer sortOrder = meta.sortOrder();
            folder.setSortOrder(Objects.requireNonNullElse(sortOrder,  folder.getSortOrder()));
        }
        folder.setHostId(host.getIdentifier());
        return folder;
    }

    /**
     *
     * @param folder
     * @param host
     * @param meta
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    private Folder applyDetail(final Folder folder, final Host host,
            final AbstractUpdateFolderDetail meta, final User user)
            throws DotDataException, DotSecurityException {
        if (null != meta) {
            final String name = meta.name();
            if (UtilMethods.isSet(name)) {
                final String currentPath = folder.getPath();
                // /application/container/
                //If the field name is used to rename the folder to something else that already exists
                final String folderName = name.toLowerCase().trim().replaceAll("^/+", "").replaceAll("/+$", "");

                // Build the new path by replacing the last component of the current path
                final String newPath = buildNewFolderPath(currentPath, folderName);

                final Folder byPath = folderAPI.findFolderByPath(newPath, host, user, false);
                if (null != byPath && UtilMethods.isSet(byPath.getInode())) {
                    throw new ConflictException(String.format("The name [%s] on [%s] already exists. ", folderName, host.getHostname()));
                }
                folder.setName(folderName);
                folder.setPath(newPath);
            }
        }
        applyDetail(folder, host, meta);
        //The returning folder must be set with the new path if changed
        return folder;
    }

    /**
     * Parses the language param and returns the respective Language object
     * @param language the language param
     * @param defaultLangFallback if true, it will return the default language if the language param is not found
     * @return
     */
    public Optional<Language> parseLang(final String language, final boolean defaultLangFallback) {
        Language resolvedLang = Try.of(() -> {
                    //Typically locales are separated by a dash, but our Language API uses an underscore in the toString method,
                    //So here I'm preparing for both cases
                    final Optional<String> splitBy = splitBy(language);
                    if (splitBy.isEmpty()) {
                        return languageAPI.getLanguage(language,null);
                    }
                    final String[] split = language.split(splitBy.get(), 2);
                    return languageAPI.getLanguage(split[0], split[1]);
                }
        ).getOrNull();
        if (defaultLangFallback  && (null == resolvedLang || resolvedLang.getId() == 0)) {
            resolvedLang = languageAPI.getDefaultLanguage();
            Logger.warn(this,
                    String.format("Unable to get language from param [%s]. Defaulting to [%s].",
                            language, resolvedLang));
        }
        return Optional.ofNullable(resolvedLang);
    }

    /**
     * Splits the language by either a dash or underscore
     * @param language the language to split
     * @return the split character
     */
    Optional<String> splitBy(final String language){
        if(language.contains("-")){
          return Optional.of("-");
        }
        if(language.contains("_")){
            return Optional.of("_");
        }
        return Optional.empty();
    }


    /**
     * Builds a new folder path by replacing the last component of the current path with the new folder name.
     * Examples:
     * - currentPath="/images/gallery/", folderName="lol" -> "/images/lol/"
     * - currentPath="/", folderName="lol" -> "/lol/"
     * - currentPath="/images/", folderName="lol" -> "/lol/"
     * @param currentPath the current folder path
     * @param folderName the new folder name (already cleaned)
     * @return the new folder path
     */
    private String buildNewFolderPath(final String currentPath, final String folderName) {
        if (!UtilMethods.isSet(currentPath)) {
            return PATH_SEPARATOR + folderName + PATH_SEPARATOR;
        }

        // Handle root folder case
        if (PATH_SEPARATOR.equals(currentPath)) {
            return PATH_SEPARATOR + folderName + PATH_SEPARATOR;
        }

        // Remove trailing slash for processing
        String pathToProcess = currentPath.endsWith(PATH_SEPARATOR)
            ? currentPath.substring(0, currentPath.length() - 1)
            : currentPath;

        // Find the last separator to replace the last component
        int lastSeparatorIndex = pathToProcess.lastIndexOf(PATH_SEPARATOR);

        if (lastSeparatorIndex == -1) {
            // No separator found, treat as root level
            return PATH_SEPARATOR + folderName + PATH_SEPARATOR;
        }

        if (lastSeparatorIndex == 0) {
            // Only root separator found (e.g., "/images")
            return PATH_SEPARATOR + folderName + PATH_SEPARATOR;
        }

        // Replace the last component
        String parentPath = pathToProcess.substring(0, lastSeparatorIndex);
        return parentPath + PATH_SEPARATOR + folderName + PATH_SEPARATOR;
    }

    /**
     * Creates a new instance of {@link WebAssetHelper}
     * @return {@link WebAssetHelper}
     */
    public static WebAssetHelper newInstance(){
        return new WebAssetHelper();
    }

}

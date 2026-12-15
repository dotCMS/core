package com.dotmarketing.portlets.contentlet.transform.strategy;

import com.dotcms.api.APIProvider;
import com.dotcms.content.elasticsearch.constants.ESMappingConstants;
import com.dotcms.contenttype.model.field.BinaryField;
import com.dotcms.contenttype.model.field.CategoryField;
import com.dotcms.contenttype.model.field.ConstantField;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.HostFolderField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.storage.model.Metadata;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.image.focalpoint.FocalPointAPI;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.model.User;
import io.vavr.control.Try;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.dotmarketing.portlets.contentlet.model.Contentlet.*;
import static com.dotmarketing.portlets.contentlet.transform.strategy.LanguageViewStrategy.mapLanguage;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.BINARIES;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.CATEGORIES_INFO;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.CATEGORIES_NAME;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.COMMON_PROPS;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.CONSTANTS;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.FILTER_BINARIES;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.LANGUAGE_PROPS;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.TAGS;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.USE_ALIAS;
import static com.dotmarketing.portlets.contentlet.transform.strategy.TransformOptions.VERSION_INFO;
import static com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPI.URL_FIELD;

/**
 * If any Options marked as property is found this class gets instantiated since props are most likely to be resolved here
 */
public class DefaultTransformStrategy extends AbstractTransformStrategy<Contentlet> {

    private static final String FILE_ASSET = FileAssetAPI.BINARY_FIELD;
    public static final String SHORTY_ID = "shortyId";

    /**
     * Main constructor
     * @param toolBox
     */
    public DefaultTransformStrategy(final APIProvider toolBox) {
        super(toolBox);
    }

    /**
     * Regular transformation handler
     * @param contentlet
     * @param map
     * @param options
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Override
    public Map<String, Object> transform(final Contentlet contentlet, final Map<String, Object> map,
            final Set<TransformOptions> options, final User user)
            throws DotDataException, DotSecurityException {
        addCommonProperties(contentlet, map, options);
        addLanguage(contentlet, map, options);
        addVersionProperties(contentlet, map, options);
        addConstants(contentlet, map, options);
        addBinaries(contentlet, map, options);
        addCategories(contentlet, map, options, user);
        addTags(contentlet, map, options, user);
        return map;
    }

    /**
     * Handle common properties found on all contentlets
     * @param contentlet
     * @param map
     * @param options
     * @throws DotSecurityException
     * @throws DotDataException
     */
    private void addCommonProperties(final Contentlet contentlet, final Map<String, Object> map, final Set<TransformOptions> options)
            throws DotSecurityException, DotDataException {
        if(!options.contains(COMMON_PROPS)){
            return;
        }
        final ContentType type = contentlet.getContentType();

        map.put(IDENTIFIER_KEY, contentlet.getIdentifier());
        map.put(SHORTY_ID, APILocator.getShortyAPI().shortify(contentlet.getIdentifier()));
        map.put(INODE_KEY, contentlet.getInode());
        map.put(TITTLE_KEY, contentlet.getTitle());
        map.put(CONTENT_TYPE_KEY, type != null ? type.variable() : NOT_APPLICABLE);
        map.put(BASE_TYPE_KEY, type != null ? type.baseType().name() : NOT_APPLICABLE);
        map.put(LANGUAGEID_KEY, contentlet.getLanguageId());

        final Optional<Field> titleImage = contentlet.getTitleImage();
        final boolean hasTitleImage = titleImage.isPresent();
        map.put(HAS_TITLE_IMAGE_KEY, hasTitleImage);
        if(hasTitleImage) {
           map.put(TITLE_IMAGE_KEY, titleImage.get().variable());
        } else {
           map.put(TITLE_IMAGE_KEY, TITLE_IMAGE_NOT_FOUND);
        }

        final Host site = toolBox.hostAPI.find(contentlet.getHost(), APILocator.systemUser(), true);
        //`hostName` is a derived convenience property: the name of the Site this Contentlet lives
        //on. The Host Content Type declares a real field with that same variable ("Site Key"), and
        //a custom type may too, so writing the derived value would destroy the stored one - every
        //Site lives on the System Host, so every Site would report "System Host". Same reasoning as
        //the URL_FIELD guard below. HOST_KEY needs no guard: "host" is a reserved field variable.
        if (declaresField(type, HOST_NAME)) {
            //The stored field wins, but the key still has to be there: this map has always carried
            //a non-null hostName, so a declared-but-unset field falls back to the sentinel rather
            //than dropping the key and handing callers a null.
            map.putIfAbsent(HOST_NAME, NOT_APPLICABLE);
        } else {
            map.put(HOST_NAME, site != null ? site.getHostname() : NOT_APPLICABLE);
        }
        map.put(HOST_KEY, site != null ? site.getIdentifier() : NOT_APPLICABLE);

        final String urlMap = toolBox.contentletAPI
                .getUrlMapForContentlet(contentlet, toolBox.userAPI.getSystemUser(), true);
        map.put(URL_MAP_FOR_CONTENT_KEY, urlMap);
        map.put(ESMappingConstants.URL_MAP, urlMap);

        //We only calculate the fields if it is not already set
        //However WebAssets (Pages, FileAssets) are forced to calculate it.
        //To prevent any miscalculated urls.
        if (!map.containsKey(URL_FIELD)) {
            final String url = toolBox.contentHelper.getUrl(contentlet);
            if (null != url) {
                map.put(URL_FIELD, url);
            }
        }

        //Expose disabled_wysiwyg to manage text areas and wysiwyg modes.
        map.put(DISABLED_WYSIWYG_KEY, contentlet.getDisabledWysiwyg());

        this.addAuditProperties(contentlet, map);
    }

    /**
     * Tells whether a Content Type declares a field value whose variable is the given name.
     * Host/Folder selectors are excluded: their site assignment is stored separately, so they
     * have no field value that could collide with a derived property.
     * <p>
     * The Contentlet map is a single flat namespace holding both stored field values and derived
     * properties computed at read time, so the two can collide. {@link com.dotcms.contenttype.business.FieldFactoryImpl#RESERVED_FIELD_VARS}
     * keeps most derived keys safe by refusing them as field variables, but {@code hostName} is not
     * on that list — and the Host Content Type declares one, the required Text field labelled "Site
     * Key". When a Content Type owns the variable, its stored value must win.
     * <p>
     * Deliberately iterates {@link ContentType#fields()} rather than calling
     * {@link ContentType#fieldMap()}: the latter collects into a Guava {@code ImmutableMap}, which
     * throws on a field whose variable is {@code null} — legal in the database.
     *
     * @param type          The {@link ContentType} to inspect. A {@code null} type declares nothing.
     * @param fieldVariable The field variable to look for.
     *
     * @return {@code true} if a non-Host/Folder field declares that variable.
     */
    public static boolean declaresField(final ContentType type, final String fieldVariable) {
        return null != type && type.fields().stream()
                .anyMatch(field -> null != field && !(field instanceof HostFolderField)
                        && fieldVariable.equals(field.variable()));
    }

    /**
     * Adds all the required audit attributes to the Contentlet's data map.
     *
     * @param contentlet           The Contentlet to add the audit properties to.
     * @param contentletProperties The map of properties to add the audit properties to.
     *
     * @throws DotDataException     An error occurred when retrieving data from the database.
     * @throws DotSecurityException A User permission error has occurred.
     */
    private void addAuditProperties(final Contentlet contentlet,
                                    final Map<String, Object> contentletProperties) throws DotDataException, DotSecurityException {
        final User modUser = Try.of(() -> toolBox.userAPI.loadUserById(contentlet.getModUser())).getOrNull();
        final User owner = Try.of(() -> toolBox.userAPI.loadUserById(contentlet.getOwner())).getOrNull();
        if (contentletProperties.containsKey(MOD_USER_KEY)) {
            contentletProperties.put(MOD_USER_NAME_KEY, null != modUser ? modUser.getFullName() : NOT_APPLICABLE);
        }
        if (contentletProperties.containsKey(OWNER_KEY)) {
            contentletProperties.put(OWNER_USER_NAME_KEY, null != owner ? owner.getFullName() : NOT_APPLICABLE);
        }
        final Identifier identifier = toolBox.identifierAPI.find(contentlet.getIdentifier());
        if (null != identifier && UtilMethods.isSet(identifier.getId()) && !IdentifierAPI.IDENT404.equals(identifier.getAssetType())) {
            contentletProperties.put(CREATION_DATE_KEY, identifier.getCreateDate());
        }
        if (contentlet.isLive()) {
            final Optional<ContentletVersionInfo> versionInfoOpt =
                    this.toolBox.versionableAPI.getContentletVersionInfo(contentlet.getIdentifier(), contentlet.getLanguageId(), contentlet.getVariantId());
            versionInfoOpt.ifPresent(contentletVersionInfo -> contentletProperties.put(PUBLISH_DATE_KEY, contentletVersionInfo.getPublishDate()));
            contentletProperties.put(PUBLISH_USER_KEY, null != modUser ? modUser.getUserId() : NOT_APPLICABLE);
            contentletProperties.put(PUBLISH_USER_NAME_KEY, null != modUser ? modUser.getFullName() : NOT_APPLICABLE);
        }
    }

    /**
     * if TransformOptions.USE_LANGUAGE_AS_MAP is set this will load all the language related properties as a single map entry
     * @param contentlet
     * @param map
     * @param options
     */
    private void addLanguage(final Contentlet contentlet, final Map<String, Object> map,
            final Set<TransformOptions> options) {
        final Language language = toolBox.languageAPI.getLanguage(contentlet.getLanguageId());
        if (!options.contains(LANGUAGE_PROPS)) {
             return;
        }
        map.putAll(mapLanguage(language, false));
    }

    /**
     * Constant fields are added down here
     * @param contentlet
     * @param map
     * @param options
     */
    private void addConstants(final Contentlet contentlet, final Map<String, Object> map, final Set<TransformOptions> options){
          if(!options.contains(CONSTANTS)){
             return;
          }
            contentlet.getContentType().fields(ConstantField.class)
                    .stream()
                    .filter(Objects::nonNull)
                    .forEach(f-> map.put(f.variable(), f.values()));
    }


    /**
     * This method includes binaries in the resulting view if so is indicated
     * After the execution of this method if the BINARIES flag is turned on
     * all the binary fields will be replaced and transformed by a /dA/.. path.
     */
    private void addBinaries(final Contentlet contentlet, final Map<String, Object> map,
            final Set<TransformOptions> options) {

        final List<Field> binaries = contentlet.getContentType().fields(BinaryField.class);

        if (binaries.isEmpty()) {
            return;
        }

        //If we dont want any binaries making it into the final map
        if (options.contains(FILTER_BINARIES)) {
            binaries.forEach(field -> 
                map.remove(field.variable())
            );
            Logger.debug(DefaultTransformStrategy.class,
                    () -> "Transformer was instructed to exclude binaries.");
            return;
        }

        
        if (!options.contains(BINARIES)) {
            return;
        }
        
        // if we want to include binaries as they are (java.io.File) this is the flag you should turn on.
        for (final Field field : binaries) {

            try {
                final String velocityVarName = field.variable();
                if (contentlet.isFileAsset() && FILE_ASSET.equals(velocityVarName)) {
                    final Optional<Identifier> identifier =
                                    Optional.of(Try.of(() -> toolBox.identifierAPI.find(contentlet.getIdentifier())).getOrNull());
                    String name = identifier.isPresent()
                        ? identifier.get().getAssetName()
                        : contentlet.getBinaryMetadata(FILE_ASSET).getName();

                    putBinaryLinks(FILE_ASSET, name, contentlet, map);

                    // Surface the binary metadata (including the focal point from custom
                    // metadata) for the FileAsset's binary field, mirroring the dotAsset path
                    // below. Without this the image editor cannot re-seed the focal marker when
                    // reopening a File/Image field that references a legacy FileAsset.
                    final Metadata fileAssetMetadata = contentlet.getBinaryMetadata(FILE_ASSET);
                    if (null != fileAssetMetadata) {
                        final Map<String, Serializable> metaMap = new HashMap<>(
                                fileAssetMetadata.getMap());
                        metaMap.remove("path");
                        final String focalPoint = Try.of(() -> fileAssetMetadata.getCustomMeta()
                                .getOrDefault(FocalPointAPI.FOCAL_POINT, "0.0").toString())
                                .getOrElse("0.0");
                        metaMap.put(FocalPointAPI.FOCAL_POINT, focalPoint);
                        map.put(FILE_ASSET + "MetaData", metaMap);
                    }
                    continue;
                }


                
                // Extra precaution in case we are attempting to process a contentlet that has already been
                // transformed.

                final Metadata metadata = contentlet.getBinaryMetadata(velocityVarName);
                if (null != metadata) {
                    Map<String, Serializable> metaMap = new HashMap<>(metadata.getMap());
                    metaMap.remove("path");
                    // Focal point lives in the binary's custom metadata under a prefixed key, so it
                    // is not exposed under the clean "focalPoint" key by metadata.getMap(). Surface
                    // it explicitly so the image editor can re-seed its marker when reopened.
                    final String focalPoint = Try.of(() ->
                            metadata.getCustomMeta().getOrDefault(FocalPointAPI.FOCAL_POINT, "0.0").toString()
                    ).onFailure(e -> Logger.debug(this,
                            () -> "Unable to read focal point for field '" + velocityVarName + "': "
                                    + e.getMessage()))
                            .getOrElse("0.0");
                    metaMap.put(FocalPointAPI.FOCAL_POINT, focalPoint);
                    map.put(velocityVarName + "MetaData", metaMap);
                    putBinaryLinks(velocityVarName, metadata.getName(), contentlet, map);
                }
            } catch (final Exception e) {
                Logger.warn(this,
                                String.format("An error occurred when retrieving the Binary file from field"
                                                + " '%s' in Contentlet with ID '%s': %s", field.variable(),
                                                contentlet.getIdentifier(), e.getMessage()), e);
            }


        }
    }

    /**
     * put the version and fields specifics for the binary fields
     * @param velocityVarName
     * @param assetName
     * @param contentlet
     * @param map
     */
    private void putBinaryLinks(final String velocityVarName, final String assetName, final Contentlet contentlet, final Map<String, Object> map){
         //The binary-field per se. Must be replaced by file-name. We dont want to disclose any file specifics.
         final String dAPath = "/dA/%s/%s/%s";
         map.put(velocityVarName + "Version",
                 String.format(dAPath, contentlet.getInode(),
                         velocityVarName, assetName));
         map.put(velocityVarName,
                 String.format(dAPath, contentlet.getIdentifier(),
                         velocityVarName, assetName));
         map.put(velocityVarName + "ContentAsset",
                 contentlet.getIdentifier() + "/" + velocityVarName);
    }

    /**
     * return categories as a list of key/values where the key is the categoryKey and the value is
     * the categoryName
     */
    private void addCategories(final Contentlet contentlet, final Map<String, Object> map,
            final Set<TransformOptions> options, final User user) {
        final boolean allCategoriesInfo = options.contains(CATEGORIES_INFO);
        final boolean includeCategoryName = options.contains(CATEGORIES_NAME);
        if (includeCategoryName || allCategoriesInfo) {
            try {
                final List<Category> categories = toolBox.categoryAPI.getParents(contentlet, user, true);
                final List<CategoryField> categoryFields = contentlet.getContentType()
                        .fields(CategoryField.class).stream().filter(Objects::nonNull)
                        .map(CategoryField.class::cast).collect(Collectors.toList());

                for (final CategoryField categoryField : categoryFields) {
                    final Category parentCategory = toolBox.categoryAPI
                            .find(categoryField.values(), user, true);
                    final List<Category> childCategories = new ArrayList<>();
                    if (parentCategory != null) {
                        for (final Category category : categories) {
                            if (toolBox.categoryAPI
                                    .isParent(category, parentCategory, user, true)) {
                                childCategories.add(category);
                            }
                        }
                    }

                    if (!childCategories.isEmpty()) {
                        final List categoriesValue;
                        if (allCategoriesInfo) {
                            categoriesValue = childCategories.stream()
                                    .map(Category::getMap)
                                    .collect(Collectors.toList());
                        } else {
                            categoriesValue = childCategories.stream().map(category -> ImmutableMap
                                    .of(category.getKey(), category.getCategoryName()))
                                    .collect(Collectors.toList());
                        }
                        map.put(categoryField.variable(), categoriesValue);
                    }
                }

            } catch (final DotDataException | DotSecurityException e) {
                Logger.warn(DefaultTransformStrategy.class, String.format("An error occurred when adding Categories " +
                        "to Contentlet with ID '%s': %s", contentlet.getIdentifier(), e.getMessage()));
            }
        }
    }

    /**
     * add tags to the given contentlet
     */
    private void addTags(final Contentlet contentlet, final Map<String, Object> map,
            final Set<TransformOptions> options, final User user) {
        final boolean includeTags = options.contains(TAGS);
        if (includeTags) {
            try {
                contentlet.setTags();
            } catch (final DotDataException e) {
                Logger.warn(DefaultTransformStrategy.class, String.format("An error occurred when adding Tags to " +
                        "Contentlet with ID '%s': %s", contentlet.getIdentifier(), e.getMessage()));
            }
        }
    }


    /**
     * Use this method to add any additional property
     * @param contentlet Same contentlet with any additional property added
     */
    /**
     * Resolves the display name for {@code contentlet}'s modifying user, reusing the value
     * {@link #addAuditProperties} already put under {@link Contentlet#MOD_USER_NAME_KEY} when
     * both it and {@link #addVersionProperties} run for the same row (issue #37186, User Story
     * 2). Once the warm-up in {@code BrowserAPIImpl} makes the id cache-warm, a second
     * {@code loadUserById} call for the same id is only a cache hit, not a DB round trip — this
     * still avoids the redundant call-count/CPU overhead, and matters independently for any
     * other caller of this strategy that doesn't warm up first.
     */
    private String resolveModUserName(final Contentlet contentlet, final Map<String, Object> map) {
        if (map.containsKey(MOD_USER_NAME_KEY)) {
            return (String) map.get(MOD_USER_NAME_KEY);
        }
        final User modUser = Try.of(() -> toolBox.userAPI.loadUserById(contentlet.getModUser())).getOrNull();
        return null != modUser ? modUser.getFullName() : NOT_APPLICABLE;
    }

    private void addVersionProperties(final Contentlet contentlet, final Map<String, Object> map, final Set<TransformOptions> options)
            throws DotSecurityException, DotDataException {
        if(!options.contains(VERSION_INFO)){
            return;
        }
        map.put(MOD_USER_NAME_KEY, resolveModUserName(contentlet, map));
        map.put(WORKING_KEY, contentlet.isWorking());
        map.put(LIVE_KEY, contentlet.isLive());
        map.put(ARCHIVED_KEY, contentlet.isArchived());
        map.put(LOCKED_KEY, contentlet.isLocked());
        if(options.contains(USE_ALIAS)) {
            map.put("isLocked", contentlet.isLocked());
        }
        map.put("hasLiveVersion", toolBox.versionableAPI.hasLiveVersion(contentlet));
        final Optional<String> lockedByOpt = Try.of(()->toolBox.versionableAPI.getLockedBy(contentlet)).getOrElse(Optional.empty());
        if (lockedByOpt.isPresent()) {
            // issue #37186 (FR-004a): an orphaned locked-by id must degrade this one field, not
            // fail the whole transform — same fallback pattern as modUser above and
            // addAuditProperties, instead of an uncaught NoSuchUserException. The map still
            // always carries a "lockedBy" entry when locked==true (FR-003 identical listing
            // content) — a resolution failure falls back to the unresolved id with "N/A" names
            // instead of omitting the key entirely.
            final User user = Try.of(() -> toolBox.userAPI.loadUserById(lockedByOpt.get())).getOrNull();
            if (null != user) {
                map.put("lockedBy", Map.of("userId", user.getUserId(),
                        "firstName", user.getFirstName(), "lastName", user.getLastName()));
            } else {
                map.put("lockedBy", Map.of("userId", lockedByOpt.get(),
                        "firstName", NOT_APPLICABLE, "lastName", ""));
            }
        }

        final Optional<ContentletVersionInfo> versionInfo =
                APILocator.getVersionableAPI().getContentletVersionInfo(
                    contentlet.getIdentifier(), contentlet.getLanguageId(), contentlet.getVariantId());

        // If the contentlet is live, get the publish date from the version info
        // unless the contentlet has a publish date property already set
        final Object contentPublishDate = contentlet.get("publishDate");
        final Object versionPublishDate = versionInfo.map(ContentletVersionInfo::getPublishDate)
                .orElse(null);
        if (null != contentPublishDate) {
            map.put("publishDate", contentPublishDate);
        } else if (contentlet.isLive()) {
            map.put("publishDate", versionPublishDate != null ? versionPublishDate :
                    Try.of(contentlet::getModDate).getOrNull());
        }
    }

}

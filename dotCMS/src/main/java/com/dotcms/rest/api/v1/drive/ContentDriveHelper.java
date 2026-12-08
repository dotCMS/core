package com.dotcms.rest.api.v1.drive;

import com.dotcms.browser.BrowserAPI;
import com.dotcms.browser.BrowserAPIImpl.PaginatedContents;
import com.dotcms.browser.BrowserQuery;
import com.dotcms.browser.BrowserQuery.Builder;
import com.dotcms.browser.ContentStatus;
import com.dotcms.browser.ESQueryTooComplexException;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.browser.SystemHostMode;
import com.dotcms.browser.FieldSearchCriteria;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.rest.api.v1.asset.AssetPathResolver;
import com.dotcms.rest.api.v1.asset.ResolvedAssetAndPath;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.form.business.FormAPI;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import io.vavr.control.Try;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Content Drive Helper
 * <p>Helper class responsible for handling the business logic for ContentDriveResource.</p>
 * <p>Provides drive-like functionality for browsing and searching content with advanced filtering capabilities.</p>
 */
public class ContentDriveHelper {

    /**
     * The 400 message for search text or filter values the index cannot build a query from. The
     * listing and the Content Drive export give the same one.
     */
    public static final String TOO_COMPLEX_MESSAGE = "The search text or filter values are too "
            + "complex to search for; simplify or shorten them and try again.";

    private final BrowserAPI browserAPI;
    private final ContentDriveFieldFilterResolver fieldFilterResolver =
            new ContentDriveFieldFilterResolver();

    /**
     * Constructor with injected API dependencies
     * @param browserAPI browser API for content browsing operations
     */
    @VisibleForTesting
    ContentDriveHelper(final BrowserAPI browserAPI) {
        this.browserAPI = browserAPI;
    }

    /**
     * Default constructor with API locator dependencies
     */
    ContentDriveHelper() {
        this(APILocator.getBrowserAPI());
    }

    /**
     * Drive search functionality for content browsing with advanced filtering. This endpoint is
     * intended to be used to feed content-drive functionality. It behaves similarly to the
     * {@link com.dotcms.rest.api.v1.browser.BrowserResource} but with enhanced capabilities:
     * <ul>
     *     <li>Can take a site/folder path expressed in the form of
     *     {@code //site/folder/subfolder/}.</li>
     *     <li>Supports multiple languages and content-types for more flexible filtering.</li>
     *     <li>Uses Elasticsearch for text filtering while maintaining database reliability.</li>
     * </ul>
     *
     * @param requestForm The {@link DriveRequestForm} as the JSON body request with search
     *                    parameters
     * @param user        Current logged in {@link User}.
     *
     * @return a Map with all requested content and metadata
     *
     * @throws BadRequestException  when the request is invalid, including search text or filter
     *                              values too long or too complex for the index to search
     * @throws DotDataException     any data-related exception, including an index failure
     * @throws DotSecurityException any security violation exception
     */
    public PaginatedContents driveSearch(final DriveRequestForm requestForm, final User user)
            throws DotDataException, DotSecurityException {

        final Builder builder = toBrowserQueryBuilder(requestForm, user);

        // Build once and log the query itself: flags such as showLinks and showFolders can be
        // overridden by the workflow and userSearchable branches of toBrowserQueryBuilder, so
        // logging the request would misreport what actually ran. BrowserQuery.toString() carries the
        // effective flags, all three cursors and the filters.
        //
        // ⚠ EVERY builder mutation MUST go ABOVE this line. build() snapshots the builder, so a
        // `builder.withX(...)` placed after it is silently discarded — the request succeeds and the
        // filter simply does nothing. That is exactly how the status filter shipped broken once:
        // the block was anchored on the Logger.debug below, and a refactor that hoisted build()
        // above the log moved it to the wrong side without any compile or test failure.
        final BrowserQuery browserQuery = builder.build();

        Logger.debug(this, () -> String.format("Content drive search - User: %s, Path: %s, %s",
                user.getUserId(), requestForm.assetPath(), browserQuery));

        checkSearchable(browserQuery);
        try {
            return browserAPI.getPaginatedContents(browserQuery);
        } catch (final DotDataException | DotRuntimeException e) {
            if (ExceptionUtil.causedBy(e, ESQueryTooComplexException.class)) {
                throw new BadRequestException(e, TOO_COMPLEX_MESSAGE);
            }
            throw e;
        }
    }

    /**
     * Turns a Drive listing request into the {@link BrowserQuery} builder that serves it: the site
     * or folder, the browse scope, languages, content and base types, text and field filters,
     * workflow and status. The listing and the Content Drive export both start from it, so an
     * export matches exactly what the listing shows.
     * <p>
     * The builder is returned unbuilt so a caller can adjust it. Every adjustment must be made
     * before {@code build()}, which snapshots the builder: a mutation after it is silently lost.
     * Call {@link #checkSearchable(BrowserQuery)} on the built query before running it.
     *
     * @param requestForm the Drive listing request
     * @param user        the {@link User} the listing runs as
     * @return the builder, with every part of the request applied
     * @throws BadRequestException  when the request is invalid
     * @throws DotDataException     when the site, folder or content types cannot be resolved
     * @throws DotSecurityException when the user cannot read the site or folder
     */
    public Builder toBrowserQueryBuilder(final DriveRequestForm requestForm, final User user)
            throws DotDataException, DotSecurityException {

        final List<Long> langIds = requestForm.language().stream()
                .map(LanguageUtil::getLanguageId)
                .collect(Collectors.toList());

        List<BaseContentType> baseContentTypes = BaseContentType.allBaseTypes();
        if (UtilMethods.isSet(requestForm.mimeTypes())) {
            baseContentTypes = List.of(BaseContentType.FILEASSET, BaseContentType.DOTASSET);
        } else if (null != requestForm.baseTypes()) {
            baseContentTypes = requestForm.baseTypes().stream()
                    .map(s -> BaseContentType.getBaseContentType(s.toUpperCase()))
                    .collect(Collectors.toList());
        }

        final ContentTypeAPI myContentTypeAPI = APILocator.getContentTypeAPI(user);
        List<ContentType> contentTypes = List.of();
        if (null != requestForm.contentTypes()) {
            contentTypes = requestForm.contentTypes().stream()
                    .map(inodeOrVar -> Try.of(() -> myContentTypeAPI.find(inodeOrVar)).getOrNull())
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
        }
        //These are types we always need to remove from our query
        final Set<ContentType> excludedContentTypes = getExcludedContentTypes();
        //Combine the list of base types using the ones directly provided plus the ones extracted from concrete the content-types passed
        final Set<BaseContentType> types = new HashSet<>(baseContentTypes);
        types.addAll(contentTypes.stream().map(ContentType::baseType).collect(Collectors.toList()));

        final AssetPathResolver resolver = AssetPathResolver.newInstance();
        final String assetPath = requestForm.assetPath();

        final ResolvedAssetAndPath assetAndPath = resolver.resolve(assetPath, user, false);
        final Host host = assetAndPath.resolvedHost();
        final Folder folder = assetAndPath.resolvedFolder();

        final Builder builder = BrowserQuery.builder();
        final boolean live = requestForm.live();
        final boolean showArchived = requestForm.archived();
        final boolean showFiles = isShowFile(types);
        final boolean showDotAssets = isShowDotAsset(types);
        final boolean showFolders = requestForm.showFolders();
        // A Link carries no file MIME type, and the paginated path does not run the mimeType
        // filter, so links would otherwise leak through a mimeType-narrowed search unfiltered.
        final boolean showLinks = requestForm.showLinks()
                && !UtilMethods.isSet(requestForm.mimeTypes());
        if (null != requestForm.mimeTypes()){
            builder.showMimeTypes(requestForm.mimeTypes());
        }
        final String sortBy = sortBy(requestForm.sortBy());
        final boolean sortDesc = sortDesc(requestForm.sortBy());
        builder.withUser(user)
            .respectFrontEndRoles(false)
            .contentCursor(requestForm.contentCursor())
            .folderCursor(requestForm.folderCursor())
            .linkCursor(requestForm.linkCursor())
            //These are not always present
            .withContentTypes(
                contentTypes.stream().map(ContentType::id).collect(Collectors.toSet())
            )
            //However, these are
            .excludedContentTypes(
                excludedContentTypes.stream().map(ContentType::id).collect(Collectors.toSet())
            )
            .withBaseTypes(List.copyOf(types))
            .showDotAssets(showDotAssets)
            .showFiles(showFiles)
            .showImages(showFiles)
            .showArchived(showArchived)
            .showWorking(!live)
            .showFolders(showFolders)
            .showLinks(showLinks)
            .showContent(!baseContentTypes.isEmpty())
            .withLanguageIds(langIds)
            .offset(requestForm.offset())
            .maxResults(requestForm.maxResults())
            .sortBy(sortBy)
            .sortByDesc(sortDesc);

        // Determine if we're requesting from a specific folder or host root
        final boolean atSiteRoot = folder.isSystemFolder();
        if (atSiteRoot) {
            builder.withHostOrFolderId(host.getIdentifier())
                 /// Whether the folder path is applied is what separates "the whole site" from
                 /// "what sits at its root"; the system folder's path is already "/".
                .skipFolder(skipsFolderConstraint(requestForm.browseScope(), atSiteRoot));
        } else {
            // The site clause stays on: the query takes the site from the folder itself, and a
            // folder is matched by its path, which every copy of a site shares. Dropping the
            // clause listed the same folder's content from every such site (issue #38280).
            builder.withHostOrFolderId(folder.getInode());
        }
        builder.systemHostMode(systemHostModeFor(
                requestForm.browseScope(), requestForm.includeSystemHost(), atSiteRoot));

        // Enable Elasticsearch filtering for text search when filter is provided
        if (null != requestForm.filters() && UtilMethods.isSet(requestForm.filters().text())) {
             builder.useElasticsearchFiltering(true) // Rely on ES for enhanced text filtering
                 .filterFolderNames(requestForm.filters().filterFolders())
                 .searchScope(requestForm.filters().searchScope())
                 .withFilter(requestForm.filters().text());
        } else if (null != requestForm.filters()
                && SearchScope.ALL_FIELDS != requestForm.filters().searchScope()) {
            // The search scope says which fields the TEXT is read against, so it is meaningless
            // without text. Rejecting it makes the nonsense visible at the contract boundary
            // instead of leaving it as a rule someone has to remember.
            throw new BadRequestException(
                    "'filters.searchScope' qualifies 'filters.text' and cannot be used without it.");
        }


        // Per-field value filters (Content Drive). Field types are resolved against a single
        // content type; index-routed criteria also flip on ES filtering, while DB-routed criteria
        // (Tag) are resolved in the DB path.
        if (UtilMethods.isSet(requestForm.userSearchable())) {
            if (contentTypes.size() != 1) {
                throw new BadRequestException(
                        "Exactly one content type is required when using 'userSearchable' field filters.");
            }
            final List<FieldSearchCriteria> fieldCriteria =
                    fieldFilterResolver.parse(requestForm.userSearchable(), contentTypes.get(0));
            // Field filters are resolved against a single content type; links have no fields, so
            // they could never satisfy one — drop them as folders already are elsewhere.
            builder.withFieldCriteria(fieldCriteria).showLinks(false);
            final boolean hasIndexCriteria = fieldCriteria.stream()
                    .anyMatch(criteria ->
                            criteria.getBucket() == FieldSearchCriteria.RoutingBucket.INDEX);
            if (hasIndexCriteria) {
                builder.useElasticsearchFiltering(true);
            }
        }

        // Workflow filter — split entries into scheme-only (match by content-type assignment,
        // so never-actioned content still appears) and step-pinned (match the current task).
        if (UtilMethods.isSet(requestForm.workflow())) {
            final Set<String> workflowSchemeIds = requestForm.workflow().stream()
                    .filter(entry -> !UtilMethods.isSet(entry.step()))
                    .map(WorkflowFilterForm::scheme)
                    .filter(UtilMethods::isSet)
                    .collect(Collectors.toSet());
            final Set<String> workflowStepIds = requestForm.workflow().stream()
                    .filter(entry -> UtilMethods.isSet(entry.step()))
                    .map(WorkflowFilterForm::step)
                    .collect(Collectors.toSet());

            if (!workflowSchemeIds.isEmpty() || !workflowStepIds.isEmpty()) {
                builder.withWorkflowSchemeIds(workflowSchemeIds)
                        .withWorkflowStepIds(workflowStepIds)
                        // Folders and links carry no workflow state — drop them when filtering
                        // by workflow.
                        .showFolders(false)
                        .showLinks(false);
            }
        }

        // Status filter — the selected states are OR'd together server-side (see
        // BrowserAPIImpl#appendContentStatusQuery). Empty means no status filtering at all, which
        // is the path every pre-existing caller takes.
        //
        // Deliberately does NOT touch showFolders. Folders carry no status, so the Content Drive UI
        // stops asking for them when a status is selected — but that is the caller's decision to
        // make, not ours. Overriding an explicit showFolders:true here would be a silent side
        // effect: the response would stop matching the request, and folderCursor/hasMoreFolders
        // would report on a folder query the caller never got.
        final Set<ContentStatus> contentStatuses = parseStatuses(requestForm.status());
        if (!contentStatuses.isEmpty()) {
            builder.withContentStatuses(contentStatuses);
        }
        return builder;
    }

    /**
     * Rejects a built query the index cannot serve. Search input the index cannot serve is bad
     * input, not a server failure (issue #37488): a term or values too long to leave room for the
     * per-sub-query inode restriction.
     *
     * @param browserQuery the query built from {@link #toBrowserQueryBuilder(DriveRequestForm, User)}
     * @throws BadRequestException when the search text or filter values are too long
     */
    public void checkSearchable(final BrowserQuery browserQuery) {
        if (!browserAPI.esQueryLeavesRoomForInodes(browserQuery)) {
            throw new BadRequestException(
                    "The search text or filter values are too long; shorten them and try again.");
        }
    }

    /**
     * Whether the folder constraint is dropped, so the listing spans every depth of the site
     * instead of the level it names.
     * <p>
     * <b>A request that names a folder is never recursive, whatever else it says.</b> That is the
     * first line of this method and the reason it is written as a decision rather than inlined:
     * the Asset Picker addresses folders by path and never names a scope, so making the
     * all-site-content scope mean "always skip the folder" would silently turn every one of its
     * folder requests into a listing of every descendant.
     * <p>
     * At the site root the folder to constrain by is the system folder, whose path is already
     * {@code /}. So dropping the constraint gives the whole site, and keeping it gives what sits
     * at the root — which is the entire difference between the two scopes.
     *
     * @param browseScope the requested scope, or null for today's behavior
     * @param atSiteRoot  whether the resolved folder is the site's root
     */
    static boolean skipsFolderConstraint(final BrowseScope browseScope, final boolean atSiteRoot) {
        if (!atSiteRoot) {
            return false;
        }
        return null == browseScope || BrowseScope.ALL == browseScope;
    }

    /**
     * Which host clause the listing emits.
     * <p>
     * The chip decides only where it has something to decide. The site-root scope excludes System
     * Host and the System Host scope returns nothing else, so in both the scope already answers
     * the question the chip asks, and a stale chip value carried on the request cannot override
     * it. That is also why the chip is offered in one scope and disabled in the rest.
     * <p>
     * Inside a folder System Host is always excluded: a folder belongs to one site, and its listing
     * is that site's content only. The folder is matched by its path, so letting System Host in
     * would list any System Host content that happens to sit at the same path (issue #38280).
     *
     * @param browseScope       the requested scope, or null for today's behavior
     * @param includeSystemHost what the "Show System Host" chip sent
     * @param atSiteRoot        whether the request is at the site root rather than in a folder
     * @return which host clause the listing emits
     */
    static SystemHostMode systemHostModeFor(final BrowseScope browseScope,
            final boolean includeSystemHost, final boolean atSiteRoot) {
        if (!atSiteRoot) {
            return SystemHostMode.EXCLUDE;
        }
        if (BrowseScope.SYSTEM_HOST == browseScope) {
            return SystemHostMode.ONLY;
        }
        if (BrowseScope.ROOT == browseScope) {
            return SystemHostMode.EXCLUDE;
        }
        return includeSystemHost ? SystemHostMode.INCLUDE : SystemHostMode.EXCLUDE;
    }

    /**
     * if base types include FILEASSET then we pass the respective parameter as true
     * @param baseTypes base types
     * @return true if FILE_ASSET is present in the list
     */
    static boolean isShowFile(final Set<BaseContentType> baseTypes) {
       return baseTypes.contains(BaseContentType.FILEASSET);
    }

    /**
     * if base types include DOTASSET then we pass the respective parameter as true
     * @param baseTypes
     * @return true if DOT_ASSET is present in the list
     */
    static boolean isShowDotAsset(final Set<BaseContentType> baseTypes) {
       return baseTypes.contains(BaseContentType.DOTASSET);
    }

    /**
     * Processes a field string with an optional ":asc" or ":desc" suffix and returns the field name
     * without the sorting directive. If no valid suffix is present, the original string is returned.
     * If the input is null or empty, a default sort field is returned.
     *
     * @param fieldWithOrder a string representing a field name with an optional ":asc" or ":desc"
     *                       suffix indicating sorting order. Can be null or empty.
     * @return the field name without the sorting suffix, or the default sort field if the input
     *         is null or empty.
     */
    static String sortBy(final String fieldWithOrder) {
        if (fieldWithOrder == null || fieldWithOrder.trim().isEmpty()) {
            return AbstractDriveRequestForm.SORT_BY;
        }

        final String trimmed = fieldWithOrder.trim();
        final int lastColonIndex = trimmed.lastIndexOf(':');

        if (lastColonIndex == -1) {
            // No colon found, return as-is
            return trimmed;
        }

        final String suffix = trimmed.substring(lastColonIndex + 1).toLowerCase();

        if ("desc".equals(suffix) || "asc".equals(suffix)) {
            // Remove the :desc or :asc suffix
            return trimmed.substring(0, lastColonIndex);
        }

        // Colon found but not followed by desc/asc, return as-is
        return trimmed;
    }

    /**
     * Determines whether the provided sort key specifies descending order.
     * The function checks if the input string ends with "desc" (case-insensitive)
     * after trimming leading and trailing whitespace.
     *
     * @param sortBy the input sort key as a string. Typically, includes the field name
     *               followed by an optional ":asc" or ":desc" suffix.
     * @return true if the sort key specifies descending order ("desc"), false otherwise.
     */
    static boolean sortDesc(final String sortBy) {
        return sortBy.trim().toLowerCase().endsWith("desc");
    }

    /**
     * We never take into account Host nor Forms Content-types
     * @return
     */
    static Set<ContentType> getExcludedContentTypes() {
        try {
            final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
            final ContentType host = contentTypeAPI.find(Host.HOST_VELOCITY_VAR_NAME);
            final ContentType forms = contentTypeAPI.find(FormAPI.FORM_WIDGET_STRUCTURE_NAME_VELOCITY_VAR_NAME);
            return Set.of(host, forms);
        } catch (DotDataException | DotSecurityException e) {
            Logger.warn(ContentDriveHelper.class, "Unable to retrieve excluded content types: " + e.getMessage(), e);
            return Set.of(); // Return empty set as fallback
        }
    }

    /**
     * Parses the raw {@code status} values of a drive-search request into {@link ContentStatus}.
     * <p>
     * Declared on the form as strings rather than the enum so this rejection stays an explicit
     * {@link BadRequestException} — the deterministic 400 the contract asks for — rather than a
     * Jackson deserialization failure whose status mapping is not under our control. Mirrors how
     * {@code userSearchable} rejects unknown keys.
     * <p>
     * Matching is case-insensitive and duplicates collapse (the result is a Set), so a repeated
     * value cannot widen the generated OR group. An unrecognized or blank value is rejected rather
     * than skipped: silently dropping it would return a <b>wider</b> result set than the caller
     * asked for, which is worse than failing.
     *
     * @param statuses raw status values from the request; may be empty, never null
     * @return the parsed statuses; empty means no status filtering
     * @throws BadRequestException if any value does not name a {@link ContentStatus}
     */
    static Set<ContentStatus> parseStatuses(final List<String> statuses) {
        if (!UtilMethods.isSet(statuses)) {
            return Set.of();
        }

        final Set<ContentStatus> parsed = new LinkedHashSet<>();
        for (final String status : statuses) {
            if (!UtilMethods.isSet(status)) {
                throw invalidStatus(status);
            }
            try {
                // Locale.ROOT, not the JVM default: under a Turkish locale
                // "unpublished".toUpperCase() yields "UNPUBLİSHED" (dotted capital I), which fails
                // valueOf and turns a perfectly valid lowercase value into a 400.
                parsed.add(ContentStatus.valueOf(status.trim().toUpperCase(Locale.ROOT)));
            } catch (final IllegalArgumentException e) {
                throw invalidStatus(status);
            }
        }

        return parsed;
    }

    /**
     * Builds the 400 for an unusable status value, naming both the offending value and every
     * accepted one.
     * <p>
     * The offending value is passed as a format <b>argument</b>, never concatenated into the format
     * string: {@code HttpStatusCodeException} runs {@link String#format} over the message it is
     * given, so a pre-formatted string carrying user input would blow up on a stray {@code %} — a
     * request for {@code "50%"} would raise UnknownFormatConversionException and surface as a 500
     * instead of the 400 this method exists to produce.
     */
    private static BadRequestException invalidStatus(final String status) {
        return new BadRequestException("Invalid status '%s'. Accepted values are: %s.",
                String.valueOf(status),
                Arrays.stream(ContentStatus.values()).map(Enum::name)
                        .collect(Collectors.joining(", ")));
    }

    /**
     * Creates a new instance of ContentDriveHelper
     * @return ContentDriveHelper instance
     */
    public static ContentDriveHelper newInstance() {
        return new ContentDriveHelper();
    }
}
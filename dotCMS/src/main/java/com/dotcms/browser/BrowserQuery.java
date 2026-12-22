package com.dotcms.browser;

import com.dotcms.api.tree.Parentable;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotcms.rest.api.v1.drive.SearchScope;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.Theme;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.google.common.collect.ImmutableSet;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.Tuple;
import io.vavr.Tuple2;
import io.vavr.control.Try;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;

/**
 * This class abstracts all the different querying and filtering criteria used to return results to the
 * {@code Site Browser} portlet in dotCMS. This operation can get increasingly complex as more filtering parameters are
 * used to return information, so a Query Builder approach is a lot simpler and more scalable.
 *
 * @author Jonathan Sanchez
 * @since Apr 28th, 2020
 */
@JsonDeserialize(builder = BrowserQuery.Builder.class)
public class BrowserQuery {
    private static final int MAX_FETCH_PER_REQUEST = Config.getIntProperty("BROWSER_MAX_FETCH_PER_REQUEST", 300);
    final boolean respectFrontEndRoles;
    final int contentCursor;
    final int folderCursor;
    final int linkCursor;
    final User user;
    final String  filter;
    final String fileName;
    final String sortBy;
    final int offset;
    final int maxResults;
    final boolean showWorking;
    final boolean showArchived;
    final boolean showFolders;
    final boolean sortByDesc;
    final boolean showLinks;
    final boolean showMenuItemsOnly;
    final boolean showContent;
    final boolean showShorties;
    final boolean showDefaultLangItems;
    final boolean useElasticsearchFiltering;
    final boolean filterFolderNames;
    final SearchScope searchScope;
    final Set<Long> languageIds;
    final String luceneQuery;
    final Set<BaseContentType> baseTypes;
    final Set<String> contentTypeIds;
    final Set<String> excludedContentTypeIds;
    final Host site;
    final SystemHostMode systemHostMode;
    final boolean skipFolder;
    final boolean ignoreSiteForFolders;
    final Folder folder;
    final Parentable directParent;
    final Role[] roles;
    final List<String> extensions;
    final List<String> mimeTypes;
    /** Workflow scheme ids to match by content-type assignment (scheme-only filter entries). */
    final Set<String> workflowSchemeIds;
    /** Workflow step ids to match by the contentlet's current task (step-pinned filter entries). */
    final Set<String> workflowStepIds;
    /** Per-field value filters (Content Drive only); empty for the legacy Site Browser path. */
    final List<FieldSearchCriteria> fieldCriteria;
    /** Content states to filter by, OR'd together; empty means no status filtering. */
    final Set<ContentStatus> contentStatuses;

    /**
     * Returns the primary language ID for backward compatibility.
     * This returns the first language ID from the set, or 0 if no languages are set.
     */
    public long getLanguageId() {
        return languageIds.isEmpty() ? 0 : languageIds.iterator().next();
    }

    /**
     * Returns all language IDs as a Set.
     */
    public Set<Long> getLanguageIds() {
        return languageIds;
    }

    /**
     * Returns all content types as a Set.
     */
    public Set<String> getContentTypeIds() {
        return contentTypeIds;
    }

    /**
     * Returns the per-field value filters (Content Drive only). Never null.
     */
    public List<FieldSearchCriteria> getFieldCriteria() {
        return fieldCriteria;
    }

    /**
     * Returns the content states to filter by, OR'd together. Never null; empty means no status
     * filtering, in which case no status clause is emitted at all.
     */
    public Set<ContentStatus> getContentStatuses() {
        return contentStatuses;
    }

    @Override
    public String toString() {
        return "BrowserQuery {user:" + user + ", respectFronEndRoles:" + respectFrontEndRoles +
                ", contentCursor=" + contentCursor + ", folderCursor=" + folderCursor +
                ", linkCursor=" + linkCursor +
                " ,site:" + site + ", folder:" + folder + ", filter:"
                + filter + ", sortBy:" + sortBy + ", systemHostMode:" + systemHostMode
                + ", skipFolder:" + skipFolder + ", ignoreSiteForFolders:" + ignoreSiteForFolders
                + ", offset:" + offset + ", maxResults:" + maxResults + ", showWorking:"
                + showWorking + ", showArchived:"
                + showArchived + ", showFolders:" + showFolders + ", showDefaultLangItems:"
                + showDefaultLangItems + ", sortByDesc:" + sortByDesc + ", showLinks:"
                + showLinks + ", showContent:" + showContent + ", showShorties:" + showShorties
                + ", luceneQuery:" + luceneQuery
                + ", languageIds:" + StringUtils.join(languageIds)
                + ", mimeTypes:" + StringUtils.join(mimeTypes)
                + ", baseTypes:" + StringUtils.join(baseTypes)
                + ", contentTypes:" + StringUtils.join(contentTypeIds)
                + ", fieldCriteria:" + StringUtils.join(fieldCriteria)
                + ", contentStatuses:" + contentStatuses
                + "}";
    }

    private BrowserQuery(final Builder builder) {
        this.respectFrontEndRoles = builder.respectFrontEndRoles;
        this.contentCursor = builder.contentCursor;
        this.folderCursor = builder.folderCursor;
        this.linkCursor = builder.linkCursor;
        this.user = builder.user == null ? APILocator.systemUser() : builder.user;
        final Tuple2<Host, Folder> siteAndFolder = getParents(builder.hostFolderId,this.user, builder.hostIdSystemFolder);
        this.filter = builder.filter;
        this.useElasticsearchFiltering = builder.useElasticsearchFiltering;
        this.searchScope = builder.searchScope;
        this.skipFolder = builder.skipFolder;
        this.ignoreSiteForFolders = builder.ignoreSiteForFolders;
        this.filterFolderNames = builder.filterFolderNames;
        this.fileName = builder.fileName;
        this.luceneQuery = builder.luceneQuery.toString();
        this.sortBy = UtilMethods.isEmpty(builder.sortBy) ? "moddate" : builder.sortBy;
        this.offset = builder.offset;
        this.maxResults = Math.min(builder.maxResults, MAX_FETCH_PER_REQUEST);
        // ARCHIVED and UNPUBLISHED rows have no live version by definition, so the working inode
        // must be the one joined (see selectQuery) or the join can never match and the filter
        // silently returns nothing. LOCKED does not need this — a locked item may well be live.
        //
        // Note the join is chosen for the WHOLE query, not per disjunct. So a mixed request such as
        // {live: true, status: [LOCKED, ARCHIVED]} resolves the LOCKED disjunct against
        // working_inode as well, and a live locked item with pending edits comes back carrying its
        // working version's fields rather than the live ones the caller asked for. Unreachable from
        // the Content Drive UI (the form's live() defaults to false); it only affects direct API
        // callers who combine live:true with ARCHIVED or UNPUBLISHED.
        this.showWorking = builder.showWorking || builder.showArchived
                || builder.contentStatuses.contains(ContentStatus.ARCHIVED)
                || builder.contentStatuses.contains(ContentStatus.UNPUBLISHED);
        this.showArchived = builder.showArchived;
        this.showFolders = builder.showFolders;
        this.showContent = builder.showContent;
        this.showShorties = builder.showShorties;
        this.mimeTypes     = builder.mimeTypes;
        this.extensions    = builder.extensions;
        this.sortByDesc = UtilMethods.isEmpty(builder.sortBy) || builder.sortByDesc;
        this.showLinks = builder.showLinks;
        this.showDefaultLangItems = builder.showDefaultLangItems;

        this.baseTypes = builder.baseTypes.isEmpty()
                ? ImmutableSet.of(BaseContentType.ANY)
                : ImmutableSet.copyOf(builder.baseTypes);
        this.languageIds = Set.copyOf(builder.languageIds);
        this.contentTypeIds = Set.copyOf(builder.contentTypes);
        this.excludedContentTypeIds = Set.copyOf(builder.excludedContentTypes);
        this.workflowSchemeIds = Set.copyOf(builder.workflowSchemeIds);
        this.workflowStepIds = Set.copyOf(builder.workflowStepIds);
        this.fieldCriteria = List.copyOf(builder.fieldCriteria);
        this.contentStatuses = Set.copyOf(builder.contentStatuses);
        this.showMenuItemsOnly = builder.showMenuItemsOnly;
        this.site = siteAndFolder._1;
        this.folder = siteAndFolder._2;
        //Despite the site and folder passed, this decides whether SYSTEM_HOST content joins the
        //results, is kept out of them, or is the only thing in them.
        this.systemHostMode = builder.systemHostMode;
        this.directParent = this.folder.isSystemFolder() ? site : folder;
        this.roles= Try.of(()->APILocator.getRoleAPI().loadRolesForUser(user.getUserId()).toArray(new Role[0])).getOrElse(new Role[0]);
    }

    /**
     * Returns the appropriate Site and Folder based on the input from the User or system configuration. It's worth
     * noting that if the value of {@code parentId} points to the System Folder, then the value for
     * {@code hostIdSystemFolder} must be set as well.
     *
     * @param parentId           The ID of the Folder or Site that has been selected or specified.
     * @param user               The {@link User} executing this action.
     * @param hostIdSystemFolder The ID of a specific Site, if required.
     *
     * @return A Tuple2 containing the Site and its Folder.
     */
    @CloseDBIfOpened
    private Tuple2<Host, Folder> getParents(final String parentId, final User user, final String hostIdSystemFolder) {
        boolean respectFrontEndPermissions = PageMode.get().respectAnonPerms;
        Folder folderObj;
        boolean isSite = false;
        final Identifier identifier = Try.of(() -> APILocator.getIdentifierAPI().findFromInode(parentId)).getOrNull();
        if (null != identifier && UtilMethods.isSet(identifier.getId()) && !parentId.equalsIgnoreCase(
                Theme.SYSTEM_THEME) && Host.HOST_VELOCITY_VAR_NAME.equals(identifier.getAssetSubType())) {
            // The ID belongs to a Site
            folderObj = APILocator.getFolderAPI().findSystemFolder();
            isSite = true;
        } else {
            // The ID belongs to a Folder
            folderObj = parentId.equalsIgnoreCase(Theme.SYSTEM_THEME)
                                ? APILocator.getFolderAPI().findSystemFolder()
                                : Try.of(() -> APILocator.getFolderAPI().find(parentId, user, respectFrontEndPermissions)).getOrElse(new Folder());
        }
        String calculatedSiteId = null;
        // Determine the appropriate Site ID based on provided data
        if (isSite) {
            calculatedSiteId = UtilMethods.isSet(hostIdSystemFolder) ? hostIdSystemFolder : parentId;
        } else {
            if (null != folderObj) {
                calculatedSiteId = Folder.SYSTEM_FOLDER.equals(folderObj.getInode()) && UtilMethods.isSet(hostIdSystemFolder) ? hostIdSystemFolder :
                                           folderObj.getHostId();
            }
        }
        final String siteId = calculatedSiteId;
        final Host siteObj = Try.of(() -> APILocator.getHostAPI().find(siteId, user, respectFrontEndPermissions)).getOrNull();
        if (null == folderObj || UtilMethods.isEmpty(folderObj.getIdentifier()) || null == siteObj || UtilMethods.isEmpty(siteObj.getIdentifier())) {
            final String errorMsg = String.format("Parent ID '%s' [ %s ] does not match any existing Folder or Site.",
                    parentId, siteId);
            // Logged at warn rather than error because this is typically a transient
            // race after a folder copy/move/delete: the client refreshes with a now-stale
            // parent ID before the corresponding system event reaches it. The thrown
            // DotRuntimeException still surfaces to the caller so the UI can recover.
            Logger.warn(this, errorMsg + ". Maybe the Site/Folder was modified or deleted in the background. If " +
                                       "System Folder is specified, then set a value for hostIdSystemFolder as well.");
            throw new DotRuntimeException(errorMsg);
        }
        return Tuple.of(siteObj, folderObj);
    }

    /**
     *
     * Creates builder to build {@link BrowserQuery}.
     *
     * @return created builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a builder to build {@link BrowserQuery} and initialize it with the given object.
     *
     * @param browserQuery to initialize the builder with
     * @return created builder
     */
    public static Builder from(BrowserQuery browserQuery) {
        return new Builder(browserQuery);
    }

    /**
     * Builder to build {@link BrowserQuery}.
     */
    public static final class Builder {
        //setting respectFrontEndRoles to true by default to maintain backward compatibility.
        private boolean respectFrontEndRoles = true;
        private int contentCursor = 0;
        private int folderCursor = 0;
        private int linkCursor = 0;
        private User user;
        private boolean useElasticsearchFiltering = false;
        private boolean filterFolderNames = false;
        // Defaults to ALL_FIELDS so the callers that never set it — the assets REST API, the legacy
        // admin browser, the Velocity viewtool and the File Asset API — keep producing exactly the
        // results they produced before this field existed.
        private SearchScope searchScope = SearchScope.ALL_FIELDS;
        private String filter = null;
        private String fileName = null;
        private String sortBy = "moddate";
        private int offset = 0;
        private int maxResults = MAX_FETCH_PER_REQUEST;
        private boolean showMenuItemsOnly = false;
        private boolean showWorking = true;
        private boolean showArchived = false;
        private boolean showContent = true;
        private boolean showShorties = false;
        private boolean showFolders = false;
        private boolean sortByDesc = false;
        private boolean showLinks = false;
        private boolean showDefaultLangItems = false;
        private Set<Long> languageIds = new LinkedHashSet<>();
        private Set<String> contentTypes = new LinkedHashSet<>();
        private Set<String> excludedContentTypes = new LinkedHashSet<>();
        private final StringBuilder luceneQuery = new StringBuilder();
        private final Set<BaseContentType> baseTypes = new HashSet<>();
        private String hostFolderId = FolderAPI.SYSTEM_FOLDER;
        private SystemHostMode systemHostMode = SystemHostMode.EXCLUDE;
        private boolean skipFolder = false;
        private boolean ignoreSiteForFolders = false;
        private String hostIdSystemFolder = null;
        /**
         * MIME types, the partial and wildcard forms the file browser sends, and the parameter
         * forms that appear in stored metadata such as {@code text/plain; charset=iso-8859-1}.
         *
         * <p>Covers the RFC 6838 token characters plus {@code ;}, {@code =} and space for
         * parameters. Deliberately excludes {@code "} and {@code \}, which are the only
         * characters that could terminate or escape the quoted regex literal the value is placed
         * inside, and the grouping characters {@code ( ) [ ] { } | ?}, which would allow a caller
         * to build a pattern with catastrophic backtracking.</p>
         */
        private static final Pattern MIME_TYPE_PATTERN =
                Pattern.compile("[A-Za-z0-9 !#$&^_.+*/;=~-]{1,255}");

        /**
         * The value is placed directly after {@code .*} inside the regex literal, so a quantifier
         * with nothing to quantify is a syntax error that PostgreSQL raises when the query runs.
         * Matching one here turns a 500 from the database into a 400 from the endpoint.
         *
         * <p>Catches a leading {@code *} or {@code +}, which would attach to the template's own
         * {@code .*}, and any two adjacent quantifiers, which are invalid wherever they appear.
         * Those are the only two shapes reachable: the grouping characters that could introduce
         * other quantifier forms are already excluded by {@link #MIME_TYPE_PATTERN}.</p>
         */
        private static final Pattern ORPHANED_QUANTIFIER = Pattern.compile("^[*+]|[*+]{2}");

        private List<String> mimeTypes = new ArrayList<>();
        private List<String> extensions = new ArrayList<>();
        private Set<String> workflowSchemeIds = new LinkedHashSet<>();
        private Set<String> workflowStepIds = new LinkedHashSet<>();
        private List<FieldSearchCriteria> fieldCriteria = new ArrayList<>();
        private Set<ContentStatus> contentStatuses = new LinkedHashSet<>();
        private Builder() {
        }

        private Builder(BrowserQuery browserQuery) {
            this.contentCursor = browserQuery.contentCursor;
            this.folderCursor = browserQuery.folderCursor;
            this.linkCursor = browserQuery.linkCursor;
            this.user = browserQuery.user;
            this.hostFolderId = browserQuery.folder.isSystemFolder()
                    ? browserQuery.site.getIdentifier()
                    : browserQuery.folder.getInode();
            this.useElasticsearchFiltering = browserQuery.useElasticsearchFiltering;
            this.searchScope = browserQuery.searchScope;
            // `forceSystemHost` on the other side of this merge; the boolean field is gone, and
            // the deprecated setter that replaced it translates into this same enum.
            this.systemHostMode = browserQuery.systemHostMode;
            this.skipFolder = browserQuery.skipFolder;
            this.ignoreSiteForFolders = browserQuery.ignoreSiteForFolders;
            this.filter = browserQuery.filter;
            this.fileName = browserQuery.fileName;
            if (browserQuery.luceneQuery != null) {
                this.luceneQuery.append(browserQuery.luceneQuery);
            }
            this.sortBy = browserQuery.sortBy;
            this.offset = browserQuery.offset;
            this.maxResults = browserQuery.maxResults;
            this.showWorking = browserQuery.showWorking;
            this.showArchived = browserQuery.showArchived;
            this.showFolders = browserQuery.showFolders;
            this.sortByDesc = browserQuery.sortByDesc;
            this.showLinks = browserQuery.showLinks;
            this.languageIds = new LinkedHashSet<>(browserQuery.languageIds);
            this.contentTypes = new LinkedHashSet<>(browserQuery.contentTypeIds);
            this.excludedContentTypes = new LinkedHashSet<>(browserQuery.excludedContentTypeIds);
            this.workflowSchemeIds = new LinkedHashSet<>(browserQuery.workflowSchemeIds);
            this.workflowStepIds = new LinkedHashSet<>(browserQuery.workflowStepIds);
            this.fieldCriteria = new ArrayList<>(browserQuery.fieldCriteria);
            this.contentStatuses = new LinkedHashSet<>(browserQuery.contentStatuses);
            this.showMenuItemsOnly = browserQuery.showMenuItemsOnly;
            this.mimeTypes = browserQuery.mimeTypes;
            this.extensions = browserQuery.extensions;
            this.showContent = browserQuery.showContent;
            this.showShorties = browserQuery.showShorties;
            this.showDefaultLangItems = browserQuery.showDefaultLangItems;
        }

        public Builder respectFrontEndRoles(boolean respectFrontEndRoles) {
            this.respectFrontEndRoles = respectFrontEndRoles;
            return this;
        }

        /**
         * Cursors are designed to be echoed back verbatim from a previous response, so a client
         * replaying a corrupted value is plausible. All three are clamped at zero: the folder and
         * link slices index a list directly, so a negative cursor would reach
         * {@code List.subList} and surface as a 500 rather than an empty page.
         *
         * @param contentCursor DB row to resume the content scan from; negatives are treated as 0
         * @return this builder
         */
        public Builder contentCursor(int contentCursor) {
            this.contentCursor = Math.max(0, contentCursor);
            return this;
        }

        /**
         * @param folderCursor index into the folder list to start from; negatives are treated as 0
         * @return this builder
         * @see #contentCursor(int)
         */
        public Builder folderCursor(int folderCursor) {
            this.folderCursor = Math.max(0, folderCursor);
            return this;
        }

        /**
         * @param linkCursor index into the link list to start from; negatives are treated as 0
         * @return this builder
         * @see #contentCursor(int)
         */
        public Builder linkCursor(int linkCursor) {
            this.linkCursor = Math.max(0, linkCursor);
            return this;
        }

        public Builder withUser(@Nonnull User user) {
            this.user = user;
            return this;
        }

        public Builder withHostOrFolderId(@Nonnull String hostFolderId) {
            this.hostFolderId = hostFolderId;
            return this;
        }

        /**
         * What the search does about System Host content: keeps it out, admits it alongside the
         * named site, or returns nothing else.
         * <p>
         * Replaces a boolean that could only say the first two. Left unset it is
         * {@link SystemHostMode#EXCLUDE}, which is what the boolean {@code false} meant, so a
         * caller that never mentions System Host is unaffected.
         *
         * @param systemHostMode how System Host content is treated, never null
         * @return this builder
         */
        public Builder systemHostMode(@Nonnull SystemHostMode systemHostMode) {
            this.systemHostMode = systemHostMode;
            return this;
        }

        /**
         * When set, search includes items that belong to system-host.
         *
         * @param forceSystemHost whether System Host content joins the results
         * @return this builder
         * @deprecated since 26.09, use {@link #systemHostMode(SystemHostMode)}. The boolean can
         * only name two of the three shapes the host predicate has, and not the one Content Drive
         * needs ({@link SystemHostMode#ONLY}). It is kept because it is public API that has
         * shipped for years and may be held by a static plugin, a jar on the container classpath,
         * or customer code compiled against an older core; it delegates, so it cannot drift.
         */
        @Deprecated
        public Builder forceSystemHost(final boolean forceSystemHost) {
            return systemHostMode(
                    forceSystemHost ? SystemHostMode.INCLUDE : SystemHostMode.EXCLUDE);
        }

        /**
         * Introduced to allow skipping the inclusion of a calculated folder path in the base query
         * This property ensures we don't break prior functionality.
         * This is useful if we want to retrieve everything under a site root. No folder should be included
         * @param skipFolder flag
         * @return this
         */
        public Builder skipFolder(boolean skipFolder) {
            this.skipFolder = skipFolder;
            return this;
        }

        /**
         * When enabled, a folder listing drops the site clause and matches the folder by its path
         * alone. Every site with a folder at the same path then contributes its content to the
         * listing, which is rarely what a caller wants.
         *
         * @param ignoreSiteForFolders {@code true} to drop the site clause inside a folder
         * @return this builder
         * @deprecated Content Drive, the only production caller, stopped using it because it mixed
         *             sites inside a folder (issue #38280). Leave it unset: the site is already
         *             taken from the folder, so the default listing is the folder's own content.
         */
        @Deprecated
        public Builder ignoreSiteForFolders(boolean ignoreSiteForFolders) {
            this.ignoreSiteForFolders = ignoreSiteForFolders;
            return this;
        }

        /**
         * This activates search text using ElasticSearch
         * @param useElasticsearchFiltering flag
         * @return this
         */
        public Builder useElasticsearchFiltering(boolean useElasticsearchFiltering) {
            this.useElasticsearchFiltering = useElasticsearchFiltering;
            return this;
        }

        /**
         * Which fields the text filter is matched against. Only Content Drive sets this; every
         * other caller leaves it at {@link SearchScope#ALL_FIELDS} and is therefore unaffected.
         *
         * @param searchScope the {@link SearchScope}
         * @return this
         */
        public Builder searchScope(final SearchScope searchScope) {
            this.searchScope = null == searchScope ? SearchScope.ALL_FIELDS : searchScope;
            return this;
        }

        /**
         * if we want to filter folder names when searching with Text filters
         * @param filterFolderNames flag
         * @return this
         */
        public Builder filterFolderNames(boolean filterFolderNames) {
            this.filterFolderNames = filterFolderNames;
            return this;
        }

        public Builder withFilter(@Nonnull String filter) {
            if (UtilMethods.isSet(filter)) {
                luceneQuery.append(StringPool.SPACE).append(filter);
                this.filter = filter;
            }
            return this;
        }

        public Builder withFileName(@Nonnull String fileName) {
            if (UtilMethods.isSet(fileName)) {
                // for exact file-name match we need to relay exclusively on the database
                // we cannot trust on the use of the title field indexed in lucene
                // As different files can share the same title. We need an exact match on identifier.asset_name.
                // Therefore, we need to make it fail on purpose by adding a non-existing value to the query
                // If we include this fileNAme here BrowserAPI will try to match the title in lucene bringing back false positives
                luceneQuery.append(StringPool.SPACE).append("___").append(fileName).append("___");
                this.fileName = fileName;
            }
            return this;
        }

        public Builder showOnlyMenuItems(boolean menuItems) {
            this.showMenuItemsOnly = menuItems;
            return this;
        }

        /**
         * Sets browser MIME filters: bare types such as {@code application/pdf}, partial types
         * such as {@code image}, wildcard forms such as {@code image/*}, and parameter forms such
         * as {@code text/plain; charset=iso-8859-1}. The parameter form matters because that is
         * how Tika reports text files and how the value is stored in asset metadata, so a caller
         * that reads {@code metadata.contentType} and feeds it back as a filter keeps working.
         *
         * <p>Each filter must be 1–255 characters drawn from {@link #MIME_TYPE_PATTERN}. This is a
         * restricted browser filter syntax rather than a general MIME parser: a quoted parameter
         * value such as {@code charset="utf-8"} is not accepted, since dotCMS does not produce
         * one. Existing regex matching semantics are preserved.</p>
         *
         * <p>Validation is defence in depth. What prevents SQL injection is that the JSONPath
         * expression is bound as a parameter rather than placed into the statement text, so this
         * pattern is kept as permissive as the surrounding quoting safely allows.</p>
         *
         * <p>A {@code null} list means "no MIME type filter" and is normalised to an empty list.
         * Callers such as {@code BrowserAjax} pass null on their default path, and the query
         * builder already treats null and empty identically.</p>
         *
         * @throws IllegalArgumentException if any value is null or outside the filter syntax
         */
        public Builder showMimeTypes(final List<String> mimeTypes) {
            if (mimeTypes == null) {
                this.mimeTypes = List.of();
                return this;
            }
            for (int i = 0; i < mimeTypes.size(); i++) {
                final String mimeType = mimeTypes.get(i);
                if (mimeType == null || !MIME_TYPE_PATTERN.matcher(mimeType).matches()) {
                    // The rejected value is deliberately not echoed back to the caller or the log.
                    throw new IllegalArgumentException("Invalid MIME type filter at index " + i
                            + ". Allowed characters are letters, digits, space and ! # $ & ^ _ . + * / ; = ~ -");
                }
                if (ORPHANED_QUANTIFIER.matcher(mimeType).find()) {
                    throw new IllegalArgumentException("Invalid MIME type filter at index " + i
                            + ". '*' and '+' must follow the character they repeat, as in image/*");
                }
            }
            this.mimeTypes = List.copyOf(mimeTypes);
            return this;
        }

        public Builder showExtensions(@Nonnull List<String> extensions) {
            this.extensions = extensions;
            return this;
        }

        public Builder sortBy(@Nonnull String sortBy) {
            this.sortBy = sortBy;
            return this;
        }

        /**
         * @param offset row offset for the content query; negatives are treated as 0
         * @return this builder
         * @see #contentCursor(int)
         */
        public Builder offset(@Nonnull int offset) {
            this.offset = Math.max(0, offset);
            return this;
        }

        public Builder maxResults(@Nonnull int maxResults) {
            this.maxResults = maxResults < 0 ? this.maxResults : maxResults;
            return this;
        }

        public Builder showWorking(@Nonnull boolean showWorking) {
            this.showWorking = showWorking;
            return this;
        }

        public Builder showArchived(@Nonnull boolean showArchived) {
            this.showArchived = showArchived;
            return this;
        }

        public Builder showContent(@Nonnull boolean showContent) {
            this.showContent = showContent;
            return this;
        }

        /**
         * Determines if the Shorty IDs of a given dotCMS object must be included in the result set.
         *
         * @param showShorties If Shorty IDs are required, set to {@code true}.
         *
         * @return The current Builder instance.
         */
        public Builder showShorties(@Nonnull boolean showShorties) {
            this.showShorties = showShorties;
            return this;
        }

        public Builder showFolders(@Nonnull boolean showFolders) {
            this.showFolders = showFolders;
            return this;
        }

        public Builder showFiles(@Nonnull boolean showFiles) {
            if (showFiles) {
                baseTypes.add(BaseContentType.FILEASSET);
            }
            return this;
        }

        public Builder sortByDesc(@Nonnull boolean sortByDesc) {
            this.sortByDesc = sortByDesc;
            return this;
        }

        public Builder showLinks(@Nonnull boolean showLinks) {
            this.showLinks = showLinks;
            return this;
        }

        public Builder showPages(@Nonnull boolean showPages) {
            if (showPages) {
                baseTypes.add(BaseContentType.HTMLPAGE);
            }
            return this;
        }

        public Builder showDotAssets(@Nonnull boolean dotAssets) {
            if (dotAssets) {
                baseTypes.add(BaseContentType.DOTASSET);
            }
            return this;
        }

        public Builder showImages(@Nonnull boolean showImages) {
            if(showImages){
                baseTypes.add(BaseContentType.FILEASSET);
            }
            return this;
        }

        public Builder withLanguageId(@Nonnull long languageId) {
            this.languageIds.clear();
            if (languageId > 0) {
                this.languageIds.add(languageId);
            }
            return this;
        }

        public Builder withLanguageIds(@Nonnull Set<Long> languageIds) {
            this.languageIds.clear();
            this.languageIds.addAll(languageIds);
            return this;
        }

        public Builder withLanguageIds(@Nonnull List<Long> languageIds) {
            this.languageIds.clear();
            this.languageIds.addAll(languageIds);
            return this;
        }

        public Builder addLanguageId(@Nonnull long languageId) {
            if (languageId > 0) {
                this.languageIds.add(languageId);
            }
            return this;
        }

        public Builder withContentTypes(@Nonnull Set<String> contentTypes) {
            this.contentTypes.clear();
            this.contentTypes.addAll(contentTypes);
            return this;
        }

        public Builder addContentType(@Nonnull String contentType) {
            if (UtilMethods.isSet(contentType)) {
                this.contentTypes.add(contentType);
            }
            return this;
        }

        /**
         * Workflow scheme ids matched by content-type assignment (scheme-only filter
         * entries) — includes content with no workflow task yet (import/push-publish).
         */
        public Builder withWorkflowSchemeIds(@Nonnull Set<String> workflowSchemeIds) {
            this.workflowSchemeIds.clear();
            this.workflowSchemeIds.addAll(workflowSchemeIds);
            return this;
        }

        /**
         * Workflow step ids matched by the contentlet's current task (step-pinned
         * filter entries).
         */
        public Builder withWorkflowStepIds(@Nonnull Set<String> workflowStepIds) {
            this.workflowStepIds.clear();
            this.workflowStepIds.addAll(workflowStepIds);
            return this;
        }

        /**
         * Per-field value filters for the Content Drive path. Typed so the resolver can route each
         * criterion deterministically (DB vs index). Not used by the legacy Site Browser.
         *
         * @param fieldCriteria the parsed field criteria
         * @return this
         */
        public Builder withFieldCriteria(@Nonnull List<FieldSearchCriteria> fieldCriteria) {
            this.fieldCriteria.clear();
            this.fieldCriteria.addAll(fieldCriteria);
            return this;
        }

        /**
         * Content states to filter by ({@link ContentStatus}). The selected statuses are OR'd into
         * one group and that group is AND'd against the archived baseline, which only
         * {@link ContentStatus#ARCHIVED} lifts. Empty means no status filtering and emits no clause
         * at all. Not used by the legacy Site Browser.
         *
         * @param contentStatuses the states to match
         * @return this
         */
        public Builder withContentStatuses(@Nonnull Set<ContentStatus> contentStatuses) {
            this.contentStatuses.clear();
            this.contentStatuses.addAll(contentStatuses);
            return this;
        }

        /**
         * This option is useful if we want to build a query that implicitly takes into account every content-type except for the ones specified.
         * @param excludedContentTypes
         * @return
         */
        public Builder excludedContentTypes(@Nonnull Set<String> excludedContentTypes) {
            this.excludedContentTypes.clear();
            this.excludedContentTypes.addAll(excludedContentTypes);
            this.contentTypes.removeAll(excludedContentTypes);
            return this;
        }

        /**
         * Base Types override content-types
         * @param types baseTypes
         * @return
         */
        public Builder withBaseTypes(@Nonnull List<BaseContentType> types) {
            baseTypes.addAll(types);
            return this;
        }

        public Builder hostIdSystemFolder(@Nonnull String hostIdSystemFolder) {
            this.hostIdSystemFolder = hostIdSystemFolder;
            return this;
        }

        public Builder showDefaultLangItems(@Nonnull boolean showDefaultLangItems) {
            this.showDefaultLangItems = showDefaultLangItems;
            return this;
        }

        public BrowserQuery build() {
            return new BrowserQuery(this);
        }

    }

}

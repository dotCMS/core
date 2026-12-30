package com.dotcms.featureflag;

/**
 * This class is in charge of encapsulating all the feature flag names
 * @author jsanca
 */
public interface FeatureFlagName {

    // Experiments and Analytics
    String FEATURE_FLAG_EXPERIMENTS = "FEATURE_FLAG_EXPERIMENTS";

    /**
     * Selects which experiments experience the Universal Visual Editor's Experiments navigation
     * item leads to: the new site-wide Experiments portlet when on, the legacy per-page screens
     * when off. Off by default ({@code dotmarketing-config.properties} sets
     * {@code FEATURE_FLAG_EXPERIMENTS_PORTLET=false}) so existing customers keep the flow they
     * have until they opt in.
     *
     * <p><b>Not</b> a kill-switch for experiments. {@link #FEATURE_FLAG_EXPERIMENTS} is that, and
     * this value has no bearing on whether experiments are served to site visitors, on experiment
     * JavaScript injection, or on experiment resolution during page render.
     *
     * <p>The explicit {@code false} in the properties file is required rather than decorative: the
     * shared frontend flag readers treat an absent property as <i>enabled</i>, so declaring this
     * switch without shipping a value would deliver it on.
     *
     * <p>Retired by #37008, which removes the legacy per-page screens. Frontend equivalent:
     * {@code FeaturedFlags.FEATURE_FLAG_EXPERIMENTS_PORTLET}.
     */
    String FEATURE_FLAG_EXPERIMENTS_PORTLET = "FEATURE_FLAG_EXPERIMENTS_PORTLET";

    /**
     * Turns on the backend of the Observability (Beta) portlet: its REST endpoints, which answer
     * 404 Not Found while this is off, and the background work later parts of the feature start
     * at boot. Off by default ({@code dotmarketing-config.properties} sets
     * {@code FEATURE_FLAG_OBSERVABILITY_PORTLET=false}), so an install that does not opt in is
     * unaffected by the feature.
     *
     * <p>Set it in {@code dotmarketing-config.properties} or with the
     * {@code DOT_FEATURE_FLAG_OBSERVABILITY_PORTLET} environment variable. The system table is not
     * consulted, so a value kept there has no effect. The value is read once, when first needed, and
     * kept until the node restarts, so every check in the feature gives the same answer: changing
     * the property needs a restart. Read it
     * through {@code com.dotcms.observability.ObservabilityFeature#isEnabled()}, never directly.
     *
     * <p>What stays regardless of this flag: the portlet's registration in {@code portlet.xml}
     * (it is in no layout until an administrator adds it) and, when it is off, the portlet
     * itself, which shows a notice naming this property instead of loading data.
     */
    String FEATURE_FLAG_OBSERVABILITY_PORTLET = "FEATURE_FLAG_OBSERVABILITY_PORTLET";

    /**
     * Lets a template hand {@code $xslttool} a URL as the XML to transform, instead of a document
     * stored in dotCMS. Off by default: the tool is meant to transform content that already lives
     * in the instance, and the remote fetch is deprecated.
     *
     * <p>When it is turned on the download is performed by the platform's outbound HTTP client
     * ({@link com.dotcms.http.CircuitBreakerUrl}) and follows its network policy, timeouts and size
     * limits. Turning this off does not affect stylesheets or XML files that are stored in dotCMS,
     * which is how the tool is normally used.
     */
    String FEATURE_FLAG_XSLT_REMOTE_XML = "FEATURE_FLAG_XSLT_REMOTE_XML";

    String FEATURE_FLAG_TELEMETRY_CORE_ENABLED = "FEATURE_FLAG_TELEMETRY_CORE_ENABLED";

    String FEATURE_FLAG_CONTENT_ANALYTICS = "FEATURE_FLAG_CONTENT_ANALYTICS";

    String FEATURE_FLAG_CONTENT_ANALYTICS_AUTO_INJECT = "FEATURE_FLAG_CONTENT_ANALYTICS_AUTO_INJECT";

    // Unique Fields
    String FEATURE_FLAG_DB_UNIQUE_FIELD_VALIDATION = "FEATURE_FLAG_DB_UNIQUE_FIELD_VALIDATION";

    /**
     * Kill switch for widget field scripting over REST ({@code /api/widget},
     * {@code /api/content?render=true} and {@code _search} with {@code render}). On by default:
     * Velocity found in a widget's field values is evaluated when the widget was last modified by
     * a user holding the Scripting Developer role, and rendered as text otherwise. Off: field
     * values render as text for every widget. Pages are not affected either way.
     */
    String FEATURE_FLAG_WIDGET_FIELD_VELOCITY_RENDER = "FEATURE_FLAG_WIDGET_FIELD_VELOCITY_RENDER";

    /**
     * Kill switch for the destination check on checkin. On by default: creating a contentlet
     * somewhere other than where its content type places content by default (the type's own
     * folder or site, or the default site for a type on the System Host) requires, besides WRITE
     * on the content type, "Can Add Children" or WRITE on that folder or site; the former is what
     * the content editor and the move operation already enforce. Saving an existing contentlet
     * with a different site or folder, which moves it there, requires the same grant on the new
     * place besides WRITE on the contentlet. Off: only the content-type or contentlet WRITE check
     * runs, as before. Default placements, content on the System Host, Host contentlets
     * themselves, existing contentlets that stay where they are, and the system user are not
     * affected either way. Environment form:
     * {@code DOT_FEATURE_FLAG_CHECKIN_DESTINATION_PERMISSION_CHECK}.
     */
    String FEATURE_FLAG_CHECKIN_DESTINATION_PERMISSION_CHECK = "FEATURE_FLAG_CHECKIN_DESTINATION_PERMISSION_CHECK";

    // others
    String FULLSCREEN_FIELD_FEATURE_FLAG = "content.edit.ui.fullscreen";

    String DOTFAVORITEPAGE_FEATURE_ENABLE = "DOTFAVORITEPAGE_FEATURE_ENABLE";

    String FEATURE_FLAG_TEMPLATE_BUILDER_2 = "FEATURE_FLAG_TEMPLATE_BUILDER_2";

    String FEATURE_FLAG_SEO_IMPROVEMENTS = "FEATURE_FLAG_SEO_IMPROVEMENTS";

    String FEATURE_FLAG_SEO_PAGE_TOOLS = "FEATURE_FLAG_SEO_PAGE_TOOLS";

    String FEATURE_FLAG_EDIT_URL_CONTENT_MAP = "FEATURE_FLAG_EDIT_URL_CONTENT_MAP";

    String FEATURE_FLAG_NEW_BINARY_FIELD = "FEATURE_FLAG_NEW_BINARY_FIELD";

    String FEATURE_FLAG_ANNOUNCEMENTS = "FEATURE_FLAG_ANNOUNCEMENTS";

    String FEATURE_FLAG_NEW_EDIT_PAGE = "FEATURE_FLAG_NEW_EDIT_PAGE";

    String FEATURE_FLAG_UVE_PREVIEW_MODE = "FEATURE_FLAG_UVE_PREVIEW_MODE";

    String FEATURE_FLAG_UVE_TOGGLE_LOCK = "FEATURE_FLAG_UVE_TOGGLE_LOCK";

    String FEATURE_FLAG_UVE_STYLE_EDITOR = "FEATURE_FLAG_UVE_STYLE_EDITOR";

    String FEATURE_FLAG_PAGE_SCANNER = "FEATURE_FLAG_PAGE_SCANNER";

    /**
     * Controls the active ES → OpenSearch migration phase (integer ordinal 0–3).
     *
     * <ul>
     *   <li>0 — ES only (default)</li>
     *   <li>1 — dual-write, ES reads</li>
     *   <li>2 — dual-write, OS reads</li>
     *   <li>3 — OS only</li>
     * </ul>
     *
     * @see com.dotcms.content.index.IndexConfigHelper.MigrationPhase
     */
    String FEATURE_FLAG_OPEN_SEARCH_PHASE = "FEATURE_FLAG_OPEN_SEARCH_PHASE";

    /**
     * No longer has any effect (#38914). It used to make {@code $estool.esSearch()} /
     * {@code $estool.esRaw()} return {@code null} in Phase 3 instead of failing the page. Since
     * #38914 those calls are served by the vendor-neutral search in Phase 3 and return results, so
     * there is nothing left to switch: the value is ignored. Kept only so that existing
     * configuration that still sets it does not refer to an unknown name.
     *
     * @deprecated ignored; see {@link #FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT}
     */
    @Deprecated(forRemoval = true)
    String FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_RETURNS_NULL =
            "FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_RETURNS_NULL";

    /**
     * Serves the deprecated {@code $estool.esSearch()} / {@code $estool.esRaw()} with the
     * vendor-neutral search instead of the old Elasticsearch-only path (#38914). The neutral types
     * answer the Elasticsearch member names templates use, so the template syntax keeps working.
     *
     * <p>Default: not set, which means on in Phase 2 and off in Phases 0 and 1. An explicit value wins
     * before Phase 3. In Phase 3 the neutral search is always used and this flag is ignored. Read on
     * every call, so changing it takes effect without a restart. It changes nothing for
     * {@code $estool.search()} / {@code $estool.raw()} or for the Java API.</p>
     */
    String FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT =
            "FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT";

    String FEATURE_FLAG_NEW_BLOCK_EDITOR = "FEATURE_FLAG_NEW_BLOCK_EDITOR";

    String FEATURE_FLAG_REPORT_ISSUE_ENABLED = "FEATURE_FLAG_REPORT_ISSUE_ENABLED";
    /**
     * Enables the new content editor (Edit Content v2).
     * Also checked in content-type metadata to opt individual types out.
     * Frontend equivalent: {@code FeaturedFlags.FEATURE_FLAG_CONTENT_EDITOR2_ENABLED}.
     */
    String FEATURE_FLAG_CONTENT_EDITOR2_ENABLED = "CONTENT_EDITOR2_ENABLED";

    /**
     * Opens the new content editor (Edit Content v2) in a right slide-in side panel instead of
     * navigating full-screen (Content Drive) or a centered dialog (UVE). On by default
     * ({@code dotmarketing-config.properties} sets {@code FEATURE_FLAG_EDIT_CONTENT_SIDE_PANEL=true}).
     * Frontend equivalent: {@code FeaturedFlags.FEATURE_FLAG_EDIT_CONTENT_SIDE_PANEL}.
     */
    String FEATURE_FLAG_EDIT_CONTENT_SIDE_PANEL = "FEATURE_FLAG_EDIT_CONTENT_SIDE_PANEL";

    /**
     * Minifies rendered page HTML (collapses insignificant whitespace and strips comments) before
     * it is written to the response. Off by default.
     *
     * @see com.dotcms.rendering.util.HtmlMinifier
     */
    String FEATURE_FLAG_MINIFY_HTML = "FEATURE_FLAG_MINIFY_HTML";

    /**
     * libvips image-engine toggle (off by default; the legacy Java2D engine is used
     * otherwise). The new image editor reads this through the configuration endpoint
     * to gate the libvips-only AVIF output format. Not a UI feature flag — kept here so
     * {@code ConfigurationResource} can reference it as a constant like the others.
     */
    String IMAGE_API_USE_LIBVIPS = "IMAGE_API_USE_LIBVIPS";

    /**
     * Gates the redesigned dotAI provider configuration page ({@code dot-ai-config-detail}).
     * Off by default so existing customers keep seeing the restored pre-redesign dotAI config
     * screen ({@code dot-ai-config-detail-legacy}) until they opt in.
     * Frontend equivalent: {@code FeaturedFlags.FEATURE_FLAG_DOTAI_CONFIG_UI}.
     */
    String FEATURE_FLAG_DOTAI_CONFIG_UI = "FEATURE_FLAG_DOTAI_CONFIG_UI";

    /**
     * Routes experiment result queries to the CAEM analytics backend instead of CubeJS.
     * Off by default; enable only after CAEM endpoints (#37223, #37224) are deployed and
     * customer data has been migrated to CAEM.
     */
    String FEATURE_FLAG_CAEM_EXPERIMENT_RESULTS = "FEATURE_FLAG_CAEM_EXPERIMENT_RESULTS";

    /**
     * Lets users with the Apps portlet change and read Apps configuration, upload app descriptors
     * and remove apps, as they could before Apps configuration became an administrator setting.
     * Off by default; kept for one release for installations that delegated Apps configuration to
     * non-administrator roles.
     *
     * @see com.dotcms.security.apps.AppsAPIImpl
     */
    String FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION =
            "FEATURE_FLAG_APPS_ALLOW_PORTLET_CONFIGURATION";

    /**
     * Makes the {@code $cmsuser} Velocity tool's lookups ({@code getUserByEmail},
     * {@code getUserByUserId}, {@code getAllUsersInGroup}) return read-only
     * {@code UserProfile} objects. On by default: when the flag is not set, it is treated as
     * {@code true}. Turn it off only for installations whose templates pass looked-up accounts to
     * methods that require a {@code User}; lookups then return detached {@code User} copies with
     * the credential fields cleared.
     */
    String FEATURE_FLAG_CMSUSER_READ_ONLY_PROFILES = "FEATURE_FLAG_CMSUSER_READ_ONLY_PROFILES";

    /**
     * Also sends the dotCMS version headers ({@code X-DotCMS-Version}, {@code X-DotCMS-Min-SDK})
     * and the {@code x-dot-server} node header on requests that carry no valid credentials. Off by
     * default: those headers go only to requests with a logged-in session or a valid bearer token,
     * which is what the {@code @dotcms/client} SDK sends. Turn it on to restore the earlier
     * behavior of sending them on every response.
     *
     * <p>Does not override {@code RESPONSE_HEADER_ADD_NODE_ID=false}, which still removes
     * {@code x-dot-server} from every response, nor the {@code ?nodeid=true} request parameter,
     * which still requests it on a single response.
     *
     * @see com.dotcms.filters.interceptor.meta.SdkVersionWebInterceptor
     * @see com.dotcms.filters.interceptor.meta.ResponseMetaDataWebInterceptor
     */
    String FEATURE_FLAG_RESPONSE_META_HEADERS_FOR_ANONYMOUS =
            "FEATURE_FLAG_RESPONSE_META_HEADERS_FOR_ANONYMOUS";

    /**
     * Opt-in protection against the scheduled publish job re-publishing content that someone
     * deliberately unpublished. Off by default.
     *
     * <p>The publish job normally skips not-live content whose publish date it already covered in
     * an earlier run. When it cannot tell when it last ran (typically its first run after a
     * restart), it publishes every not-live item whose publish date has passed. With this flag on,
     * it instead skips any such item that was modified after its publish date, which is what a
     * manual unpublish leaves behind, and logs each skip. Content last saved before its publish
     * date is still published.
     *
     * <p>Has no effect on runs where the previous run time is known, and is overridden by
     * {@code PUBLISH_JOB_QUEUE_FORCE_INCLUDE_PAST_CONTENT=true}.
     *
     * @see com.dotcms.enterprise.publishing.PublishDateUpdater#shouldPublishContent(
     *      com.dotmarketing.portlets.contentlet.model.Contentlet, java.util.Date, boolean)
     */
    String FEATURE_FLAG_PUBLISH_JOB_QUEUE_PROTECT_UNPUBLISHED_CONTENT =
            "FEATURE_FLAG_PUBLISH_JOB_QUEUE_PROTECT_UNPUBLISHED_CONTENT";

    /**
     * Lets the Custom Field preview in the Content Editor render the output of the Velocity
     * view tools reserved for the Scripting Developer role ({@code $xslttool}, {@code $sql},
     * {@code $macro}). On by default: the preview names the user it is being rendered for when
     * that user both holds the role and is allowed to change the Content Type the field belongs
     * to, so what runs is code that user could have written themselves. Turn it off to keep
     * those tools from rendering anything in the preview at all; the rest of the field renders
     * either way.
     *
     * <p>A field rendered on a page is unaffected: there it is judged by the author of the
     * container or template it is embedded in.
     *
     * @see com.dotcms.rendering.velocity.viewtools.RestrictedViewToolAccess
     */
    String FEATURE_FLAG_CUSTOM_FIELD_VIEW_TOOL_PREVIEW_ENABLED =
            "FEATURE_FLAG_CUSTOM_FIELD_VIEW_TOOL_PREVIEW_ENABLED";

    /**
     * Lets template code change content, site, container, template, folder and identifier objects:
     * call their setters and other changing methods, assign their properties with {@code #set}, and
     * write into a content object's field map. Off by default: these objects are read-only in
     * templates, the changing call is ignored and logged once, and a date, map, list or array a
     * template reads from one of them (a content object's field map, for instance) is its own
     * copy. The content a workflow action is processing stays editable from the action's Velocity
     * either way. Read on each call, so a change made at runtime applies without a restart.
     *
     * @see org.apache.velocity.util.introspection.SecureUberspector
     */
    String FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS = "FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS";

    /**
     * Opt-in switch that makes a Push Publishing receiver keep the workflow step of received content
     * in sync with its state. Off by default.
     *
     * <p>Off: the receiver publishes, unpublishes, archives and unarchives received content directly,
     * with workflow disabled, so the workflow step is left as it was (live content can still show
     * "Draft"). On: for those four operations the receiver lets the content API fire the content
     * type's default {@code PUBLISH}, {@code UNPUBLISH}, {@code ARCHIVE} or {@code UNARCHIVE}
     * workflow action, as the system user, with all its actionlets, when that action is available
     * from the content's current step. When there is no such action the receiver logs a warning and
     * does the direct call as before.
     *
     * <p>Not affected either way: saving received content (check-in keeps workflow disabled),
     * removals that destroy the content, the sender, and the bundle format. Because the actionlets of
     * the default action run on the receiver, enable it only when those actionlets are safe there
     * (notifications, external calls, onward push publishing). Publishing a page this way also
     * publishes the unpublished content and template the page uses, including any that are not in
     * the bundle, exactly as publishing it through the workflow does on the sender. A default action
     * that saves the content, as the one of the System Workflow does, leaves a version of its own
     * stored on the receiver; once the action has run, the receiver points at the sender's inodes
     * again, so a delivery is compared with what the sender sent. Delivering the same state again
     * fires nothing, and neither does a newer draft over an unchanged live version; a new live
     * version, even one the receiver stored earlier as a draft, runs the actionlets again. When an
     * actionlet changes the content (for example generated tags), the receiver keeps the version
     * the workflow saved, so a redelivery of that item runs the actionlets again.
     *
     * @see com.dotcms.enterprise.publishing.remote.handler.ContentHandler
     */
    String FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER =
            "FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER";

    /**
     * Opt-in switch that picks which page editor (UVE) the admin UI loads. Off by default.
     *
     * <p>Off: the editor with its separate Layout screen. On: the editor that shows the page on a canvas and
     * changes its rows, columns and containers on the page itself, for that page or for every page on its
     * template. Read when the admin UI loads, so a change made at runtime applies after reloading
     * the browser, without a restart. The REST API, the Templates screen and the pages visitors see are the same either way.
     *
     * <p>Frontend equivalent: {@code FeaturedFlags.FEATURE_FLAG_UVE_CANVAS}.
     */
    String FEATURE_FLAG_UVE_CANVAS = "FEATURE_FLAG_UVE_CANVAS";
}

package com.dotcms.rest;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.contenttype.model.field.BinaryField;
import com.dotcms.contenttype.model.field.CategoryField;
import com.dotcms.contenttype.model.field.LegacyFieldTypes;
import com.dotcms.contenttype.model.field.RelationshipField;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.transform.field.LegacyFieldTransformer;
import com.dotcms.rest.api.v1.temp.DotTempFile;
import com.dotcms.tiptap.TiptapHtml;
import com.dotcms.tiptap.TiptapMarkdown;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.DotPreconditions;
import com.dotcms.util.RelationshipUtil;
import com.dotcms.util.SecurityUtils;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.business.RelationshipAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.categories.business.CategoryAPI;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.contentlet.model.IndexPolicyProvider;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.structure.model.ContentletRelationships;
import com.dotmarketing.portlets.structure.model.ContentletRelationships.ContentletRelationshipRecords;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.portlets.structure.model.Field.FieldType;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.structure.transform.ContentletRelationshipsTransformer;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.FileUtil;
import com.dotmarketing.util.InodeUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONObject;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import org.apache.commons.collections.CollectionUtils;
import org.apache.tools.ant.filters.StringInputStream;
import org.apache.tools.ant.util.ReaderInputStream;
import org.jetbrains.annotations.NotNull;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.StringReader;
import java.util.*;
import java.util.Map.Entry;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.dotmarketing.portlets.contentlet.model.Contentlet.VARIANT_ID;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_ASSIGN_KEY;
import static com.dotmarketing.portlets.contentlet.model.Contentlet.WORKFLOW_COMMENTS_KEY;
import static com.liferay.util.StringPool.BLANK;
import static com.liferay.util.StringPool.COMMA;

/**
 * Complete populator to populate a contentlet from a map (from a resources form) using all logic needed
 *
 * @author jsanca
 */
public class MapToContentletPopulator  {

    public  static final MapToContentletPopulator INSTANCE = new MapToContentletPopulator();
    private static final SecurityUtils securityUtils = new SecurityUtils();
    private static final String RELATIONSHIP_KEY           = Contentlet.RELATIONSHIP_KEY;
    private static final String LANGUAGE_ID                = "languageId";
    private static final String IDENTIFIER                 = "identifier";
    private static final String INDEX_POLICY = "indexPolicy";

    /**
     * Matches a value that opens with a real HTML tag or comment, so a Story Block value can be
     * routed to the HTML converter. A leading {@code '<'} alone is not enough — a CommonMark autolink
     * ({@code <https://x>}) or text like {@code "<3"} also start with it and must go to Markdown; a
     * real tag name is ASCII letters/digits terminated by whitespace, {@code '/'} or {@code '>'}.
     * A leading {@code '<!'} (comment, {@code <!DOCTYPE>}, CDATA) is markup too, so a full HTML
     * document routes to the HTML converter rather than being mistaken for Markdown.
     */
    private static final Pattern HTML_START =
            Pattern.compile("^<(!|/?[a-zA-Z][a-zA-Z0-9]*[\\s/>])");

    /**
     * Populates the given {@link Contentlet} from the submitted map, resolving relationship targets
     * as the user bound to the current request, or the system user when there is no request in scope
     * (see {@link #resolveSavingUser()}). Callers that know the acting user -- in particular
     * front-end view tools, where the request belongs to the site visitor rather than the saving
     * user -- should call {@link #populate(Contentlet, Map, User)} and pass it explicitly. A caller
     * that must force the system user while a request is in scope can wrap the call in
     * {@code SystemUserScope}, which {@code RequestUserResolver} honors ahead of the request.
     *
     * @param contentlet      the contentlet to populate
     * @param stringObjectMap the submitted field values
     * @return the populated contentlet
     */
    @CloseDBIfOpened
    public Contentlet populate(final Contentlet contentlet, final Map<String, Object> stringObjectMap) {

        try {

            this.processMap(contentlet, stringObjectMap, resolveSavingUser());
        } catch (DotDataException | DotSecurityException e) {

            throw new DotStateException(e);
        }

        return contentlet;
    }

    /**
     * Populates the given {@link Contentlet} from the submitted map, resolving and READ-filtering
     * relationship targets on behalf of {@code user} (private-issues#930). Use this overload from
     * callers that know the saving user and must not rely on the request bound to the current thread
     * -- for example front-end view tools, where the request belongs to the site visitor.
     *
     * @param contentlet      the contentlet to populate
     * @param stringObjectMap the submitted field values
     * @param user            the user on whose behalf the save runs
     * @return the populated contentlet
     */
    @CloseDBIfOpened
    public Contentlet populate(final Contentlet contentlet, final Map<String, Object> stringObjectMap,
            final User user) {

        try {

            this.processMap(contentlet, stringObjectMap, user);
        } catch (DotDataException | DotSecurityException e) {

            throw new DotStateException(e);
        }

        return contentlet;
    }

    protected String getStInode (final Map<String, Object> map, final Contentlet contentlet) {

        String stInode = getContentTypeInode(map);

        if (!UtilMethods.isSet(stInode) && null != contentlet.getContentType()) {

            stInode = contentlet.getContentType().inode();
        }

        return stInode;
    }

    @CloseDBIfOpened
    public String getContentTypeInode (final Map<String, Object> map) {

        String stInode = (String) map.get(Contentlet.STRUCTURE_INODE_KEY);

        if (!UtilMethods.isSet(stInode)) {

            final String stName = (String) map.get(Contentlet.STRUCTURE_NAME_KEY);
            if (UtilMethods.isSet(stName)) {
                stInode = CacheLocator.getContentTypeCache().getStructureByVelocityVarName(stName)
                        .getInode();
            } else {
                final String contentType = (String) map.get(Contentlet.CONTENT_TYPE_KEY);
                if (UtilMethods.isSet(contentType)) {
                    stInode = CacheLocator.getContentTypeCache()
                            .getStructureByVelocityVarName(contentType).getInode();
                }
            }
        }

        return stInode;
    }

    private void processMap(final Contentlet contentlet,
                              final Map<String, Object> map, final User user) throws DotDataException, DotSecurityException {

        final String stInode = this.getStInode(map, contentlet);

        if (UtilMethods.isSet(stInode)) {

            final ContentType type = APILocator.getContentTypeAPI
                    (APILocator.systemUser()).find(stInode);

            if (type != null && InodeUtils.isSet(type.inode())) {
                // basic data
                contentlet.setContentTypeId(type.inode());

                contentlet.setLanguageId(map.containsKey(LANGUAGE_ID) ?
                        Long.parseLong(map.get(LANGUAGE_ID).toString()) :
                        fallbackLanguage(contentlet)
                    );

                this.processIdentifier(contentlet, map);

                this.processWorkflow(contentlet, map);

                // build a field map for easy lookup
                final Map<String, Field> fieldMap = new HashMap<>();
                for (final Field field : new LegacyFieldTransformer(type.fields()).asOldFieldList()) {
                    fieldMap.put(field.getVelocityVarName(), field);
                }

                // Keys that only match a field by case are ignored like any unknown key; say so.
                caseMismatchedFieldKeys(map.keySet(), fieldMap.keySet()).forEach(
                        (key, variable) -> appendSaveWarning(contentlet, String.format(
                                "Key '%s' was ignored: field variables are case-sensitive. "
                                        + "Did you mean '%s'?", key, variable)));

                // look for relationships
                contentlet.setProperty(RELATIONSHIP_KEY, this.getContentletRelationships(map, contentlet, user));

                // fill fields
                this.fillFields(contentlet, map, type, fieldMap);

                contentlet.setVariantId(map.get(VARIANT_ID) != null ? map.get(VARIANT_ID).toString() : contentlet.getVariantId());

                //fill up disabledWYSIWYG
                contentlet.setDisabledWysiwyg(map.get("disabledWYSIWYG") != null ? (List<String>) map.get("disabledWYSIWYG") : new ArrayList<>());
            }


            this.setIndexPolicy (contentlet, map);
        }
    } // processMap.

    /**
     * if we fail to establish a language param then we need to supply a fallback
     * @param contentlet
     * @return
     */
    private long fallbackLanguage(Contentlet contentlet) {
        return Try.of(() -> {
            if(contentlet.getLanguageId() > 0){
                return contentlet.getLanguageId();
            }
            if (UtilMethods.isSet(contentlet.getInode())) {
                return APILocator.getContentletAPI().find(contentlet.getInode(), APILocator.systemUser(), false).getLanguageId();
            }
            //We shouldn't be relying on the default lang if we know the inode (which has a lang of its own)
            //That's why we're trying other options first as fallback
            return APILocator.getLanguageAPI().getDefaultLanguage().getId();
        }).getOrElse(()->0L);
    }

    private void setIndexPolicy(final Contentlet contentlet, final Map<String, Object> map) {

        contentlet.setIndexPolicy(recoverIndexPolicy(map,
                IndexPolicyProvider.getInstance().forSingleContent(),
                HttpServletRequestThreadLocal.INSTANCE.getRequest()));
    }

    public static IndexPolicy recoverIndexPolicy (final Map<String, Object> map, final IndexPolicy defaultIndexPolicy,
                                                  final HttpServletRequest request) {

        Object indexPolicyValue          = null;
        if (null != request) {

            indexPolicyValue = request.getParameter(INDEX_POLICY);
        }

        indexPolicyValue  = null != indexPolicyValue? indexPolicyValue:
                map.getOrDefault(INDEX_POLICY, defaultIndexPolicy);

        return IndexPolicy.parseIndexPolicy(indexPolicyValue);
    }


    private void processWorkflow(final Contentlet contentlet, final Map<String,Object> map) {
        if(map.containsKey(WORKFLOW_ASSIGN_KEY)) {
            contentlet.setStringProperty(WORKFLOW_ASSIGN_KEY, String.valueOf(map.get(WORKFLOW_ASSIGN_KEY)));
        }
        if(map.containsKey(WORKFLOW_COMMENTS_KEY)) {
            contentlet.setStringProperty(WORKFLOW_COMMENTS_KEY, String.valueOf(map.get(WORKFLOW_COMMENTS_KEY)));
        }
    }

    private void fillFields(final Contentlet contentlet,
                            final Map<String, Object> map,
                            final ContentType type,
                            final Map<String, Field> fieldMap) {

        for (final Map.Entry<String, Object> entry : map.entrySet()) {

            final String key = entry.getKey();
            final Object value = entry.getValue();
            final Field field = fieldMap.get(key);

            if (field != null) {
                if (field.getFieldType().equals(FieldType.HOST_OR_FOLDER.toString())) {
                    // it can be hostId, folderId, hostname, hostname:/folder/path
                    this.processHostOrFolderField(contentlet, type, value);
                } else if (field.getFieldType().equals(FieldType.CATEGORY.toString())) {
                   if(value instanceof String){
                       contentlet.setStringProperty(field.getVelocityVarName(), value.toString());
                   } else {
                       contentlet.setProperty(field.getVelocityVarName(), value);
                   }
                } else if (
                         (field.getFieldType().equals(FieldType.FILE.toString()) || field.getFieldType().equals(FieldType.IMAGE.toString()))
                                 && (value != null && value.toString().startsWith("//"))
                       ) {

                    this.processFileOrImageField(contentlet, value, field);
                } else if ((BinaryField.class.getName().equals(field.getFieldType()) ||
                        LegacyFieldTypes.BINARY.legacyValue().equals(field.getFieldType()))
                        && null != value && value instanceof Map) {

                    this.processPlainValueForBinaryField(map, field, value, contentlet);
                } else if (FieldType.STORY_BLOCK_FIELD.toString().equals(field.getFieldType())
                        && value instanceof String) {

                    this.processStoryBlockField(contentlet, field, (String) value);
                } else {
                    APILocator.getContentletAPI()
                            .setContentletProperty(contentlet, field, value);
                }
            }
        }

    } // fillFields.

    /**
     * Story Block fields store a Tiptap/ProseMirror JSON document. Non-interactive clients
     * (AI agents, headless imports) may instead send Markdown or HTML. We convert either to
     * ProseMirror JSON here, on the shared save path, so the field reads back as structured
     * content with no human editor round-trip. Values that are already JSON (the dominant editor
     * traffic) are stored unchanged, and a conversion failure never blocks the save.
     */
    private void processStoryBlockField(final Contentlet contentlet, final Field field,
                                        final String value) {

        final String storyBlockJson = this.toStoryBlockJson(contentlet, field, value);
        APILocator.getContentletAPI().setContentletProperty(contentlet, field, storyBlockJson);
    }

    /**
     * Emergency rollback switch for the #36658 semantic change: when {@code true}, a
     * Markdown/HTML write to a Story Block document holding rich blocks is discarded and the
     * existing document kept — the pre-#36658 behavior — instead of applying the write and
     * surfacing a replacement warning. Default {@code false} (writes apply).
     */
    public static final String STORY_BLOCK_RICH_OVERWRITE_PROTECT_PROP =
            "STORY_BLOCK_MARKDOWN_RICH_OVERWRITE_PROTECT";

    /** Cap on the rich-block descriptors enumerated inside a single warning message. */
    private static final int WARNING_DETAIL_LIMIT = 5;

    private String toStoryBlockJson(final Contentlet contentlet, final Field field,
                                    final String value) {

        // Editor-authored JSON is stored as-is (it begins with '{'); a value that opens with an HTML
        // tag is converted from HTML, and anything else is treated as Markdown. This mirrors the Block
        // Editor's own client-side routing and avoids re-parsing an existing document.
        final String trimmed = value.stripLeading();
        if (trimmed.isEmpty() || trimmed.charAt(0) == '{') {
            return value;
        }
        // Route on what follows any leading dotcms:attrs decoration comments — the comment is
        // shared vocabulary (#36658 §2.4, #36659): before a Markdown block it must reach the
        // Markdown converter (the '<!--' start would otherwise match the HTML regex and shred
        // the dotcms-* fences), before an HTML block it must reach the HTML converter, which
        // now honors it too. A leading <dotcms-*> element is the HTML rich-node vocabulary; the
        // HTML_START regex only matches spec-simple tag names, so without its own carve-out a
        // hyphenated custom element would misroute to Markdown and store as literal text.
        final String probe = skipLeadingDotcmsAttrsComments(trimmed);
        // The re-check keeps an UNTERMINATED dotcms:attrs comment (no '-->', so it cannot be
        // skipped) on the Markdown route, exactly as #36658 shipped it.
        final boolean html = !TiptapMarkdown.startsWithDotcmsAttrsComment(probe)
                && (looksLikeHtml(probe) || TiptapHtml.startsWithDotcmsElement(probe));
        final String sourceName = html ? "HTML" : "Markdown";
        final String existing = contentlet.getStringProperty(field.getVelocityVarName());

        // Rich nodes are expressible in Markdown via the dotcms-* fence vocabulary (#36658), so a
        // Markdown/HTML write to a rich document now APPLIES with full-replace semantics; when the
        // incoming value lacks rich blocks the stored document has, an advisory warning rides the
        // response envelope's messages. The config flag restores the pre-#36658 keep-existing
        // behavior as an emergency rollback of that semantic change.
        if (Config.getBooleanProperty(STORY_BLOCK_RICH_OVERWRITE_PROTECT_PROP, false)
                && TiptapMarkdown.isTiptapDoc(existing)
                && !TiptapMarkdown.isMarkdownRepresentable(existing)) {
            final String message = String.format(
                    "Story Block field [%s] holds rich content that plain %s cannot represent and "
                            + "%s is enabled; the value was ignored and the existing document kept. "
                            + "Send a full Tiptap/ProseMirror JSON document to modify this field.",
                    field.getVelocityVarName(), sourceName, STORY_BLOCK_RICH_OVERWRITE_PROTECT_PROP);
            Logger.warn(this, message);
            appendSaveWarning(contentlet, message);
            return existing;
        }

        try {
            final ObjectNode converted = html ? TiptapHtml.toTiptap(value) : TiptapMarkdown.toTiptap(value);
            // Non-blank input whose content is entirely stripped (sanitization / unparseable) converts to
            // an empty document. Storing it would silently clear a field the client meant to populate and
            // wipe any prior value, so keep the existing value and warn instead. A genuine field-clear
            // arrives as a blank value (handled above), so this never blocks an intended clear.
            if (converted.path("content").size() == 0 && UtilMethods.isSet(existing)) {
                final String message = String.format(
                        "Story Block field [%s]: %s input converted to an empty document; keeping the "
                                + "existing value rather than clearing the field.",
                        field.getVelocityVarName(), sourceName);
                Logger.warn(this, message);
                appendSaveWarning(contentlet, message);
                return existing;
            }
            // Full-replace applies; tell the caller which stored rich blocks the submitted value
            // did not carry (compare by type + identifier) so nothing is destroyed silently.
            if (TiptapMarkdown.isTiptapDoc(existing)) {
                final List<String> missing = TiptapMarkdown.missingRichBlocks(existing, converted);
                if (!missing.isEmpty()) {
                    final String message = String.format(
                            "Story Block field [%s]: %d rich block(s) in the stored document are not "
                                    + "present in the submitted %s and were replaced (%s). Carry them "
                                    + "over as dotcms-* fences to preserve them.",
                            field.getVelocityVarName(), missing.size(), sourceName,
                            summarize(missing));
                    Logger.warn(this, message);
                    appendSaveWarning(contentlet, message);
                }
            }
            return converted.toString();
        } catch (final Exception e) {
            // Graceful degradation (consistent with the converters' contract): a conversion failure
            // must never block the save — store the original value and move on.
            Logger.warn(this, String.format(
                    "Story Block field [%s]: %s conversion failed, storing value unchanged. %s",
                    field.getVelocityVarName(), sourceName, e.getMessage()));
            return value;
        }
    }

    /**
     * Stashes an advisory warning on the contentlet under
     * {@link Contentlet#SAVE_WARNINGS_KEY}. The REST layer pops the key and
     * surfaces each entry in the response envelope's {@code messages}; the key is transient and
     * stripped before persistence like the other workflow bookkeeping keys.
     */
    @SuppressWarnings("unchecked")
    private void appendSaveWarning(final Contentlet contentlet, final String message) {
        final Object current = contentlet.getMap().get(Contentlet.SAVE_WARNINGS_KEY);
        final List<String> warnings;
        if (current instanceof List) {
            warnings = (List<String>) current;
        } else {
            warnings = new ArrayList<>();
            contentlet.getMap().put(Contentlet.SAVE_WARNINGS_KEY, warnings);
        }
        warnings.add(message);
    }

    private static String summarize(final List<String> descriptors) {
        if (descriptors.size() <= WARNING_DETAIL_LIMIT) {
            return String.join(", ", descriptors);
        }
        return String.join(", ", descriptors.subList(0, WARNING_DETAIL_LIMIT))
                + ", +" + (descriptors.size() - WARNING_DETAIL_LIMIT) + " more";
    }

    /**
     * Pops the transient save warnings off the given contentlets (first
     * non-empty batch wins; the key is removed from every one so it can never leak into a
     * response entity map) and converts them to {@link MessageEntity} items for the response
     * envelope's {@code messages}. Returns {@code null} when there is nothing to report.
     */
    public static List<MessageEntity> popSaveWarningMessages(final Contentlet... contentlets) {
        List<MessageEntity> result = null;
        for (final Contentlet contentlet : contentlets) {
            if (contentlet == null) {
                continue;
            }
            final Object popped = contentlet.getMap()
                    .remove(Contentlet.SAVE_WARNINGS_KEY);
            if (result == null && popped instanceof List && !((List<?>) popped).isEmpty()) {
                result = ((List<?>) popped).stream()
                        .map(String::valueOf)
                        .map(MessageEntity::new)
                        .collect(Collectors.toList());
            }
        }
        return result;
    }

    /**
     * @deprecated Returns every save warning, not only Story Block conversion ones. Use
     * {@link #popSaveWarningMessages(Contentlet...)}.
     */
    @Deprecated
    public static List<MessageEntity> popStoryBlockConversionMessages(final Contentlet... contentlets) {
        return popSaveWarningMessages(contentlets);
    }

    /**
     * Distinguishes a genuine HTML fragment (an opening/closing tag or a comment) from a Markdown
     * value that merely starts with {@code '<'} — e.g. a CommonMark autolink {@code <https://x>} or
     * text like {@code "<3 things"} — which must be routed to the Markdown converter instead. The
     * argument is expected to be already left-trimmed.
     */
    private static boolean looksLikeHtml(final String trimmed) {
        return HTML_START.matcher(trimmed).find();
    }

    /**
     * Skips past any leading {@code <!-- dotcms:attrs ... -->} decoration comments so the
     * HTML-vs-Markdown routing decision is made on the first piece of real content. The
     * comment itself is understood by both converters (#36658 §2.4 for Markdown, #36659 for
     * HTML), so it must not decide the route.
     */
    private static String skipLeadingDotcmsAttrsComments(final String trimmed) {
        String probe = trimmed;
        while (TiptapMarkdown.startsWithDotcmsAttrsComment(probe)) {
            final int end = probe.indexOf("-->");
            if (end < 0) {
                break;
            }
            probe = probe.substring(end + "-->".length()).stripLeading();
        }
        return probe;
    }

    private static void processPlainValueForBinaryField(final Map<String, Object> map,
                                                        final Field field,
                                                        final Object value,
                                                        final Contentlet contentlet) {

        final HttpServletRequest request = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        if (null != request) {

            try {

                final Map valueMap = (Map) value;

                if (valueMap.containsKey("content")) {

                    final String fileName = FileUtil.sanitizeFileName((String) valueMap.getOrDefault("fileName", map.getOrDefault("fileName",
                            map.getOrDefault("title", "unknown"))));
                    if (fileName == null || fileName.startsWith(".") || fileName.contains("/.")) {

                        throw new IllegalArgumentException("Invalid FileName: " + fileName);
                    }

                    securityUtils.validateFile(fileName);

                    final String content  = valueMap.get("content").toString(); // todo: we need to discuss how to validate the file content
                    final DotTempFile dotTempFile = APILocator.getTempFileAPI().createTempFile(FileUtil.sanitizeFileName(fileName), request,
                            new ReaderInputStream(new StringReader(content), UtilMethods.getCharsetConfiguration()));
                    if (null != dotTempFile) {
                        APILocator.getContentletAPI()
                                .setContentletProperty(contentlet, field, dotTempFile.id);
                    } else {

                        Logger.debug(MapToContentletPopulator.class, ()-> "The file: " + fileName + "couldn't be created");
                    }
                }
            } catch (DotSecurityException e) {

                Logger.debug(MapToContentletPopulator.class, e.getMessage(), e);
                throw new RuntimeException(e);
            }
        }
    }

    private void processFileOrImageField(final Contentlet contentlet,
                                         final Object value,
                                         final Field field) {
        try {

            final String str      = value.toString().substring(2);
            final String hostname = str.substring(0, str.indexOf('/'));
            final String uri      = str.substring(str.indexOf('/'));
            final Host host       = APILocator.getHostAPI().findByName(hostname,
                    APILocator.getUserAPI().getSystemUser(), false);

            if (host != null && InodeUtils.isSet(host.getIdentifier())) {

                final Identifier ident = APILocator.getIdentifierAPI().find(host, uri);

                if (ident != null && InodeUtils.isSet(ident.getId())) {

                    contentlet.setStringProperty(field.getVelocityVarName(),
                            ident.getId());
                    return;
                }
            }

            throw new Exception("asset " + value + " not found");
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    } // processFileOrImageField.

    private void processHostOrFolderField(final Contentlet contentlet,
                                          final ContentType type,
                                          final Object value) {

        try {

            final User systemUser = APILocator.getUserAPI().getSystemUser();
            Host host             = APILocator.getHostAPI()
                    .find(value.toString(), systemUser, false);

            if (host != null && InodeUtils.isSet(host.getIdentifier())) {

                contentlet.setHost(host.getIdentifier());
            } else {

                Folder folder = null;
                try {
                    folder = APILocator.getFolderAPI()
                            .find(value.toString(), systemUser, false);
                } catch (Exception ex) { /*Quiet*/ }

                if (folder != null && InodeUtils.isSet(folder.getInode())) {
                    contentlet.setFolder(folder.getInode());
                    contentlet.setHost(folder.getHostId());
                } else {
                    if (value.toString().contains(":")) {

                        this.processSeveralHostsOrFolders(contentlet, type, value, systemUser);
                    } else {

                        host = APILocator.getHostAPI()
                                .findByName(value.toString(), systemUser, false);

                        if (host != null && InodeUtils.isSet(host.getIdentifier())) {

                            contentlet.setHost(host.getIdentifier());
                        }
                    }
                }
            }
        } catch (Exception ex) {
            // just pass
        }
    }

    private void processSeveralHostsOrFolders(final Contentlet contentlet,
                                              final ContentType type,
                                              final Object value,
                                              final User systemUser) throws DotDataException, DotSecurityException {
        Folder folder         = null;
        final String[] split  = value.toString().split(":");
        Host     host   = APILocator.getHostAPI()
                .findByName(split[0], systemUser, false);

        if (null == host || !InodeUtils.isSet(host.getIdentifier())) {

            host = APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false);
        }

        if (host != null && InodeUtils.isSet(host.getIdentifier())) {

            folder = APILocator.getFolderAPI()
                    .findFolderByPath(split[1], host, systemUser,
                            false);
            if (folder != null && InodeUtils.isSet(folder.getInode())) {

                contentlet.setHost(host.getIdentifier());
                contentlet.setFolder(folder.getInode());

                if (BaseContentType.FILEASSET.equals(type.baseType())) {

                    final StringBuilder fileUri = new StringBuilder()
                            .append(split[1].endsWith("/") ? split[1]: split[1] + "/")
                            .append(contentlet.getMap().get("fileName").toString());

                    final Identifier existingIdent = APILocator
                            .getIdentifierAPI()
                            .find(host, fileUri.toString());

                    if (existingIdent != null && UtilMethods.isSet(existingIdent.getId())
                            && UtilMethods.isSet(contentlet.getIdentifier())) {

                        contentlet.setIdentifier(existingIdent.getId());
                    }
                }
            }
        }
    } // processSeveralHostsOrFolders.

    /**
     * @deprecated Use {@link MapToContentletPopulator#fetchCategories(Contentlet, User, boolean)} instead
     * @param contentlet
     * @param user
     * @param respectFrontendRoles
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Deprecated
    public List<Category> getCategories (final Contentlet contentlet, final User user,
                                         final boolean respectFrontendRoles) throws DotDataException, DotSecurityException {

        DotPreconditions.checkNotNull(contentlet, IllegalArgumentException.class, "Invalid Contentlet");
        DotPreconditions.checkNotNull(contentlet.getContentType(), IllegalArgumentException.class, "Invalid Content Type");

        return internalFetchCategories(contentlet, user, respectFrontendRoles).orElseGet(
                ImmutableList::of);
    }

    /**
     * The List of Categories generated by this method is what will be set directly into the checkin method
     * Meaning that if this method generates an empty list, The categories in the contentlet will be wiped-out. An empty Optional means nothing should be sent down into the checkin pipeline
     * @param contentlet
     * @param user
     * @param respectFrontendRoles
     * @return Empty Optional means no categories were found if something comes back within the Optional that's what must be applied there.
     * If an empty Collection of categories is returned that means we need to wipe out the categories from the contentlet
     * @throws DotDataException
     * @throws DotSecurityException
     */
    public Optional<List<Category>> fetchCategories (final Contentlet contentlet, final User user,
            final boolean respectFrontendRoles) throws DotDataException, DotSecurityException {

        DotPreconditions.checkNotNull(contentlet, IllegalArgumentException.class, "Invalid Contentlet");
        DotPreconditions.checkNotNull(contentlet.getIdentifier(), IllegalArgumentException.class, "A valid identifier is mandatory");
        DotPreconditions.checkNotNull(contentlet.getContentType(), IllegalArgumentException.class, "A valid Content Type or stInode is mandatory.");

        return internalFetchCategories(contentlet, user, respectFrontendRoles);
    }

    /**
     * This basically works at the contentlet level to extract the respective field value that represents the category
     * @param contentlet
     * @param user
     * @param respectFrontendRoles
     * @return
     */
    @CloseDBIfOpened
    private Optional<List<Category>> internalFetchCategories(final Contentlet contentlet, final User user,
            final boolean respectFrontendRoles) throws DotDataException, DotSecurityException {

        final ImmutableMap.Builder<CategoryField, Set<Category>> builder = ImmutableMap.builder();
        final Set<CategoryField> fields = contentlet.getContentType().fields(CategoryField.class)
                .stream().map(field -> (CategoryField) field)
                .collect(Collectors.toSet());
        if (fields.isEmpty()) {
            return Optional.empty();
        }

        for (final CategoryField field : fields) {
            final Map<String, Object> map = contentlet.getMap();
            final Object object = map.get(field.variable());
            if (object instanceof Collection) {
                final Collection<?> list = (Collection<?>) object;
                if(list.isEmpty()){
                    //upfront en empty list must be interpreted as an attempt to wipe out categories from the current field.
                    builder.put(field, ImmutableSet.of());
                } else {
                    final String joinedCategories = list.stream().filter(Objects::nonNull).map(Object::toString).collect(Collectors.joining(COMMA));
                    builder.put(field, getCategoriesFromStringValue(joinedCategories, user, respectFrontendRoles));
                }
                continue;
            }
            if (object instanceof String) {
                final String value =  (String) object;
                if(!"null".equalsIgnoreCase(value)){
                   builder.put(field, getCategoriesFromStringValue(value, user, respectFrontendRoles));
                }
                continue;
            }
            if (object == null && map.containsKey(field.variable())) {
                //something was set to null on purpose
                //The requirement says that null must not even be considered
                //We should only remove a category if an empty array is passed
                map.remove(field.variable());
                continue;
            }
            if (null == object || JSONObject.NULL == object) {
                //the value wasn't set. Just ignore it.
                continue;
            }

            throw new IllegalArgumentException(String.format(
                    "Attempt to set unrecognized object [%s] as category. This field only accepts arrays like ['cat-key','cat-var','cat-inode'] or a string like 'cat-key','cat-var','cat-inode' ",
                    object));
        }
        final Map<CategoryField, Set<Category>> existingCategories = fetchExistingCategories(contentlet, user);
        final Map<CategoryField, Set<Category>> fetchedCategories = builder.build();
        final Map<CategoryField, Set<Category>> merged = merge(existingCategories, fetchedCategories);

        if(merged.isEmpty()){
            return Optional.empty();
        }
        final List<Category> collect = merged.values().stream().flatMap(Collection::stream).collect(Collectors.toList());

        return Optional.of(collect);
    }

    /**
     * here we have two maps first one comes from the db the second one comes from the request passed
     * if a category isn't include on the request. it should remind the same. it doesnt not need to be touched or removed
     * therefore it must be included on the result of this maps operation
     * @param existing saved categories
     * @param fetched fetched from the user request
     * @return
     */
    private final Map<CategoryField, Set<Category>> merge(final Map<CategoryField, Set<Category>> existing, final Map<CategoryField, Set<Category>> fetched){
        if(existing.isEmpty()){
            return fetched;
        }
        final Map<CategoryField, Set<Category>> builder = new HashMap<>(existing);
        existing.forEach((categoryField, categories) -> {
            if(fetched.containsKey(categoryField)){
               builder.put(categoryField,fetched.get(categoryField));
            }
        });

        return builder;
    }

    /**
     * given a List and a string representation of a category
     * This will try to find different criterion to get the respective category
     * @param stringValue
     * @param user
     * @param respectFrontendRoles
     */
    private Set<Category> getCategoriesFromStringValue(final String stringValue, final User user, boolean respectFrontendRoles) {

        if (UtilMethods.isNotSet(stringValue)) {
            throw new IllegalArgumentException(String.format("Unable to resolve the raw string value [%s] as a valid form of category name or identifier.",stringValue));
        }

            final Set<Category> categories = new HashSet<>();
            final CategoryAPI categoryAPI = APILocator.getCategoryAPI();
            final String[] parts = stringValue.split("\\s*,\\s*");
            for (final String categoryValue : parts) {

                // try it as catId
                Category category = Try.of(
                                () -> categoryAPI.find(categoryValue, user, respectFrontendRoles))
                        .getOrNull();
                if (category != null && InodeUtils.isSet(category.getCategoryId())) {
                    categories.add(category);
                    Logger.debug(MapToContentletPopulator.class,
                            () -> String.format(" value [%s] resolved as a valid Category-Inode.",
                                    categoryValue));
                    continue;
                }

                // try it as catKey
                category = Try.of(
                                () -> categoryAPI.findByKey(categoryValue, user, respectFrontendRoles))
                        .getOrNull();
                if (category != null && InodeUtils.isSet(category.getCategoryId())) {
                    categories.add(category);
                    Logger.debug(MapToContentletPopulator.class,
                            () -> String.format(" value [%s] resolved as a valid Category-Key.",
                                    categoryValue));
                    continue;
                }

                // try it as variable
                category = Try.of(
                                () -> categoryAPI.findByVariable(categoryValue, user, respectFrontendRoles))
                        .getOrNull();
                if (category != null && InodeUtils.isSet(category.getCategoryId())) {
                    categories.add(category);
                    Logger.debug(MapToContentletPopulator.class,
                            () -> String.format(" value [%s] resolved as a valid Category-Variable.",
                                    categoryValue));
                    continue;
                }

                throw new IllegalArgumentException(String.format("Unable to resolve the string value [%s] as a valid form of category name/var/key or identifier.", categoryValue));
            }
        return categories;
    }

    /**
     * Let's say we have a CT with 2 Category fields we pass an empty list (to erase the first field) and we ignore the second field
     * We need to be able to reconstruct the contents on the second field. Cuz the list of categories expected by the checkin method
     * Persists what is passed to it. It doesn't do any internal arithmetic to reconstruct the other categories.
     * We need to do such logic here. And that is why we need to be able to fetch the exising categories
     * @param contentlet
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    private Map<CategoryField, Set<Category>> fetchExistingCategories(final Contentlet contentlet, final User user)
            throws DotDataException, DotSecurityException {

        final ImmutableMap.Builder<CategoryField, Set<Category>> builder = ImmutableMap.builder();
        //Since we can not rely there will always be a inode on the incoming request  we must lookup the current working contentlet
        final Contentlet workingContentlet = APILocator.getContentletAPI()
                .findContentletByIdentifier(contentlet.getIdentifier(), false,
                        contentlet.getLanguageId(), APILocator.systemUser(), false);
        if(null != workingContentlet){
            final CategoryAPI categoryAPI = APILocator.getCategoryAPI();
            //Parents are the categories assigned to the contentlet. But they this does not tell you how they are assigned through the fields
            final List<Category> parents = categoryAPI.getParents(workingContentlet, user, false);
            final List<CategoryField> categoryFields = workingContentlet.getContentType()
                    .fields(CategoryField.class).stream().map(field -> (CategoryField) field)
                    .collect(Collectors.toList());
            for (final CategoryField categoryField : categoryFields) {
                //We need to know how categories are saved by field on the given contentlet
                final Set<Category> selected = findSelected(categoryField, parents, user);
                if(null != selected){
                   builder.put(categoryField, selected);
                }
            }
        }
        return builder.build();
    }

    /**
     * This is basically tells how we bind categories to the fields they belong to
     * @param categoryField
     * @param categories
     * @param user
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     */
    private Set<Category> findSelected(final CategoryField categoryField, final List<Category> categories,
            final User user)
            throws DotDataException, DotSecurityException {
        final CategoryAPI categoryAPI = APILocator.getCategoryAPI();
        final Category parent = categoryAPI.find(categoryField.values(), user,
                false);

        if (categoryAPI.canUseCategory(parent, user, false)) {
            return categories.stream()
                    //in order to make sure we include all categories We need to take into account also the actual parent and verify it against the current category
                    .filter(category -> category.equals(parent) || categoryAPI.isParent(category, parent, user, false))
                    .collect(Collectors.toSet());
        }
        return null;
    }

    /**
     * @deprecated This method should not be used because it does not consider self related content.
     * We suggest to manually create ContentletRelationships
     * @param contentlet
     * @param contentRelationships
     * @return
     */
    public ContentletRelationships getContentletRelationshipsFromMap(final Contentlet contentlet,
                                                                      final Map<Relationship, List<Contentlet>> contentRelationships) {

        return new ContentletRelationshipsTransformer(contentlet, contentRelationships).findFirst();
    }

    /**
     * Resolves the {@link User} on whose behalf the current save is running, so relationship
     * targets are gated by that user's READ permission instead of being resolved as the system
     * user (private-issues#930). The authenticated REST user is placed on the request by
     * {@code WebResource} for every save endpoint (session and API-token auth alike), so it is read
     * from the request bound to the current thread. When there is no request in scope -- internal,
     * non-request callers -- this falls back to the system user, preserving their existing behavior.
     *
     * @return the user bound to the current request (the anonymous user when the request carries no
     *         authenticated user), or the system user only when there is no request in scope
     * @throws DotDataException if the system user cannot be loaded
     */
    private User resolveSavingUser() throws DotDataException {

        final HttpServletRequest request = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        if (null != request) {
            // getUser returns the anonymous user (never null) when the request has no logged-in
            // user, so an anonymous save is gated against the anonymous user's READ rather than
            // falling back to the system user and skipping the gate. This matches the checkin leg,
            // which resolves relationships as the incoming user or the anonymous user, never system.
            final User requestUser = WebAPILocator.getUserWebAPI().getUser(request);
            if (null != requestUser) {
                return requestUser;
            }
        }

        return APILocator.getUserAPI().getSystemUser();
    }

    private ContentletRelationships getContentletRelationships(final Map<String, Object> map,
                                                                       final Contentlet contentlet,
                                                                       final User user) throws DotDataException {

        final RelationshipAPI relationshipAPI = APILocator.getRelationshipAPI();
        final ContentType contentType = contentlet.getContentType();
        ContentletRelationships contentletRelationships = null;

        for (final Relationship relationship : relationshipAPI.byContentType(contentType)) {

            //searches for legacy relationships(those with legacy relation type value) and field
            //relationships (those with period. For example: News.comments)
            final Map<String, String> queryMap = getRelationshipQuery(contentType, map, relationship);

            for (Entry<String, String> queryEntry: queryMap.entrySet()){
                String query = queryEntry.getValue();

                if (UtilMethods.isSet(query)) {

                    try {

                        // Resolve the relationship targets on behalf of the user performing the
                        // save, not the system user, and drop any the user cannot READ. Otherwise
                        // an editor could relate their content to content they cannot see
                        // (private-issues#930). This mirrors the CSV-import entry point
                        // RelationshipUtil.getRelatedContentFromQuery (#35222): filterContentlet
                        // applies no permission check on the identifier branch and its Lucene
                        // branch searches as the given user, so the explicit READ filter below is
                        // what closes the gap for both value shapes. Batch-filter in one
                        // round-trip (see JAVA_STANDARDS permission checks: batch vs scalar).
                        // This relationship-resolution subsystem does not apply front-end roles:
                        // filterContentlet searches with respectFrontendRoles=false and the checkin
                        // preservation net (addRestrictedContentForLimitedUser) uses false as well,
                        // so the gate is evaluated against the user's back-end roles only. Both the
                        // populate (REST-reachable) leg here and the checkin identifier leg in
                        // ESContentletAPIImpl.getContentletRelationships filter the same way.
                        final List<Contentlet> resolvedContentlets = RelationshipUtil
                                .filterContentlet(contentlet.getLanguageId(), query, user, false);
                        final List<Contentlet> contentlets = APILocator.getPermissionAPI()
                                .filterCollection(resolvedContentlets,
                                        PermissionAPI.PERMISSION_READ, user, false);

                        // Built from what is actually related (after the READ filter), so the
                        // messages describe the saved result and never tell a caller anything
                        // about content they cannot read.
                        relationshipResultWarnings(queryEntry.getKey(), query,
                                contentlets.stream().collect(Collectors.toMap(
                                        Contentlet::getIdentifier, Contentlet::getLanguageId,
                                        (first, second) -> first, LinkedHashMap::new)),
                                contentlet.getLanguageId(), this::languageLabel)
                                .forEach(message -> appendSaveWarning(contentlet, message));

                        if (contentlets.size() > 0) {

                            if (contentletRelationships == null){
                                contentletRelationships = new ContentletRelationships(contentlet);
                            }

                            addContentletRelationships(contentlet,
                                    relationshipAPI, contentletRelationships,
                                    relationship, queryEntry, contentlets);
                        }

                        Logger.debug(this, () -> "got " + contentlets.size() + " related contents");
                    } catch (Exception e) {

                        Logger.warn(this, e.getMessage(), e);
                        // The detail stays in the log above: a Lucene value can produce search
                        // engine errors that should not reach API clients.
                        appendSaveWarning(contentlet, String.format(
                                "Relationship field '%s' was not changed: its value could not be "
                                        + "resolved. Send related identifiers as a "
                                        + "comma-separated string or an array, or a Lucene query.",
                                queryEntry.getKey()));
                    }
                } else if (query != null && query.trim().equals("")){

                    if (contentletRelationships == null){
                        contentletRelationships = new ContentletRelationships(contentlet);
                    }

                    //wipe out relationship
                    addContentletRelationships(contentlet,
                            relationshipAPI, contentletRelationships,
                            relationship, queryEntry, new ArrayList<>());
                }
            }
        }

        return contentletRelationships;
    } // getContentletRelationships.

    @NotNull
    private void addContentletRelationships(Contentlet contentlet, RelationshipAPI relationshipAPI,
            ContentletRelationships contentletRelationships, Relationship relationship,
            Entry<String, String> queryEntry, List<Contentlet> contentlets) {

        final boolean isParent =
                relationshipAPI.sameParentAndChild(relationship) ? queryEntry.getKey()
                        .equalsIgnoreCase(relationship.getChildRelationName())
                        : relationshipAPI.isParent(relationship, contentlet.getContentType());

        final ContentletRelationshipRecords records = contentletRelationships.new ContentletRelationshipRecords(
                relationship, isParent);
        records.setRecords(contentlets);
        contentletRelationships.getRelationshipsRecords().add(records);

    }

    /**
     * The value of a relationship field as the comma-separated filter
     * {@link RelationshipUtil#filterContentlet} reads: identifiers and/or Lucene queries. Besides
     * that string, accepts an array of them (a JSON array arrives as a {@link Collection}). An
     * empty array, like an empty string, clears the relationship.
     */
    @VisibleForTesting
    static String relationshipFilter(final Object value) {
        final Collection<?> values = value instanceof Collection
                ? (Collection<?>) value
                : value instanceof Object[] ? Arrays.asList((Object[]) value) : null;
        if (null == values) {
            return String.valueOf(value);
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(element -> String.valueOf(element).trim())
                .filter(element -> !element.isEmpty())
                .collect(Collectors.joining(COMMA));
    }

    /**
     * Keys of the request that are not a field variable of the type but match one when case is
     * ignored, mapped to that variable. Such a key is ignored on save, like any unknown key.
     */
    @VisibleForTesting
    static Map<String, String> caseMismatchedFieldKeys(final Collection<String> keys,
                                                       final Collection<String> fieldVariables) {
        final Map<String, String> byLowerCase = new HashMap<>();
        fieldVariables.stream().filter(Objects::nonNull)
                .forEach(variable -> byLowerCase.putIfAbsent(variable.toLowerCase(), variable));
        final Map<String, String> mismatched = new LinkedHashMap<>();
        for (final String key : keys) {
            if (null == key || fieldVariables.contains(key)) {
                continue;
            }
            final String variable = byLowerCase.get(key.toLowerCase());
            if (null != variable) {
                mismatched.put(key, variable);
            }
        }
        return mismatched;
    }

    /**
     * Save warnings for one relationship field, computed from the contentlets that were actually
     * related (identifier to language id, after the READ permission filter):
     * <ul>
     *     <li>each identifier in {@code filter} that was not related, without telling apart
     *     content that does not exist from content the caller cannot read;</li>
     *     <li>each related contentlet resolved from another language, which is how
     *     {@link RelationshipUtil#filterContentlet} relates an identifier with no version in the
     *     language being saved. Reads in that language may return this content without it. Only
     *     reported when the filter has identifiers only: a Lucene query does not prefer the
     *     saved language, so another language there does not mean a version is missing.</li>
     * </ul>
     * Lucene queries in the filter are not checked for unrelated items; identifiers in it are.
     */
    @VisibleForTesting
    static List<String> relationshipResultWarnings(final String fieldName, final String filter,
                                                   final Map<String, Long> related,
                                                   final long languageId,
                                                   final LongFunction<String> languageLabel) {
        final List<String> warnings = new ArrayList<>();
        final Set<String> requested = new LinkedHashSet<>();
        boolean hasLuceneQuery = false;
        for (final String element : filter.split(COMMA)) {
            final String id = element.trim();
            if (UUIDUtil.isUUID(id)) {
                requested.add(id);
            } else if (UtilMethods.isSet(id)) {
                hasLuceneQuery = true;
            }
        }
        // Identifiers are stored with or without dashes; compare them in one form, ignoring case.
        final Set<String> relatedKeys = related.keySet().stream()
                .map(id -> UUIDUtil.unUidIfy(id).toLowerCase())
                .collect(Collectors.toSet());
        requested.stream()
                .filter(id -> !relatedKeys.contains(UUIDUtil.unUidIfy(id).toLowerCase()))
                .forEach(id -> warnings.add(
                String.format("Relationship field '%s': '%s' was not related: no content with "
                        + "that identifier exists, or you do not have permission to read it.",
                        fieldName, id)));
        // Only identifiers named in the filter are looked up in the saved language first, so only
        // for them does another language mean there is no version in this one. A Lucene query
        // keeps whichever version it finds first, and it can also resolve an identifier named
        // after it, so a filter with a query gets no language warnings.
        if (languageId > 0 && !hasLuceneQuery) {
            related.forEach((id, relatedLanguageId) -> {
                if (null != relatedLanguageId && relatedLanguageId != languageId) {
                    warnings.add(String.format("Relationship field '%s': related content '%s' "
                            + "has no version in language %s. The relationship is saved, but "
                            + "reads of this content in that language (for example _search with "
                            + "depth) may return it without the related content. To fix it, save "
                            + "'%s' with languageId %d and the same identifier, then read this "
                            + "content again.",
                            fieldName, id, languageLabel.apply(languageId), id, languageId));
                }
            });
        }
        return warnings;
    }

    private String languageLabel(final long languageId) {
        final Language language = Try.of(() -> APILocator.getLanguageAPI().getLanguage(languageId))
                .getOrNull();
        return null != language && UtilMethods.isSet(language.getIsoCode())
                ? language.getIsoCode() + " (id " + languageId + ")"
                : "id " + languageId;
    }

    /**
     * Gets the query to be used for filtering related contentlet. It supports legacy and field relationships
     * @param contentType
     * @param fieldsMap
     * @param relationship
     * @return
     */
    private Map<String, String> getRelationshipQuery(final ContentType contentType,
            final Map<String, Object> fieldsMap, final Relationship relationship) {
        final String relationTypeValue = relationship.getRelationTypeValue();

        final Map<String, String> queryMap = new HashMap<>();

        //Important: On this method fieldsMap.contains is not valid
        if (!relationship.isRelationshipField() && fieldsMap.get(relationTypeValue) != null) {
            //returns a legacy relationship
            queryMap.put(relationTypeValue, relationshipFilter(fieldsMap.get(relationTypeValue)));
        } else if (relationship.isRelationshipField()) {
            //returns a field relationship if exists
            final Set<String> relationshipFields = contentType.fields().stream()
                    .filter(field -> field instanceof RelationshipField)
                    .map(field -> field.variable()).collect(
                            Collectors.toSet());
            if (fieldsMap.get(relationship.getChildRelationName()) != null && relationshipFields
                    .contains(relationship.getChildRelationName())) {
                queryMap.put(relationship.getChildRelationName(),
                        relationshipFilter(fieldsMap.get(relationship.getChildRelationName())));
            }

            if (fieldsMap.get(relationship.getParentRelationName()) != null && relationshipFields
                    .contains(relationship.getParentRelationName())) {
                queryMap.put(relationship.getParentRelationName(),
                        relationshipFilter(fieldsMap.get(relationship.getParentRelationName())));
            }
        }

        return queryMap;
    }

    private void processIdentifier(final Contentlet contentlet,
                                   final Map<String, Object> map) {

        if (map.containsKey(IDENTIFIER)) {

            contentlet.setIdentifier(String.valueOf(map.get(IDENTIFIER)));
            try {

                final Contentlet existing = APILocator.getContentletAPI()
                        .findContentletByIdentifier((String) map.get(IDENTIFIER), false,
                                contentlet.getLanguageId(),
                                APILocator.getUserAPI().getSystemUser(), false);
                APILocator.getContentletAPI().copyProperties(contentlet, existing.getMap());
                contentlet.setInode(BLANK);
            } catch (Exception e) {

                Logger.debug(this.getClass(),
                        () -> "can't get existing content for ident " + map.get(IDENTIFIER)
                                + " lang " + contentlet.getLanguageId()
                                + " - creating new one");
            }
        }
    } // processIdentifier.
}

package com.dotcms.rest.api.v1.contenttype;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.api.web.HttpServletResponseThreadLocal;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.lock.IdentifierStripedLock;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.rendering.velocity.viewtools.RestrictedViewToolAccess;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotcms.rest.api.v1.contenttype.ContentTypeForm.ContentTypeFormDeserialize;
import com.dotcms.rest.exception.BadRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dotcms.contenttype.model.field.CustomField;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.ImmutableCustomField;
import com.dotcms.contenttype.model.field.layout.FieldLayout;
import com.dotcms.contenttype.model.field.layout.FieldUtil;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.transform.contenttype.ContentTypeInternationalization;
import com.dotcms.contenttype.transform.contenttype.DetailPageTransformerImpl;
import com.dotcms.contenttype.transform.contenttype.JsonContentTypeTransformer;
import com.dotcms.contenttype.transform.field.JsonFieldTransformer;
import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.exception.ExceptionUtil;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.workflow.form.WorkflowSystemActionForm;
import com.dotcms.workflow.helper.WorkflowHelper;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.workflows.business.DotWorkflowException;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI.SystemAction;
import com.dotmarketing.portlets.workflows.model.SystemActionWorkflowActionMapping;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.VelocityUtil;
import com.dotmarketing.util.web.VelocityWebUtil;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.util.LocaleUtil;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import org.apache.commons.lang.StringUtils;
import org.apache.velocity.context.Context;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.Serializable;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.dotcms.util.CollectionsUtils.list;
import static com.liferay.util.StringPool.BLANK;

/**
 * Contentlet helper.
 * @author jsanca
 */
public class ContentTypeHelper implements Serializable {

    private static final String DETAIL_PAGE = "detailPage";
    private static final String DETAIL_PAGE_PATH = "detailPagePath";

    private static class SingletonHolder {
        private static final ContentTypeHelper INSTANCE = new ContentTypeHelper();
    }

    public static ContentTypeHelper getInstance() {

        return ContentTypeHelper.SingletonHolder.INSTANCE;
    }

    /**
     * Evaluates the content type request and returns a modified content type if necessary.
     *
     * @param contentType The content type to evaluate.
     * @param user        The user making the request.
     * @param isNew       If the content type is new or it is an update.
     * @return The resulting content type after evaluation.
     * @throws DotDataException     If an error occurs while accessing data.
     * @throws DotSecurityException If there are security restrictions preventing the evaluation.
     * @throws URISyntaxException   If the URI syntax is invalid.
     */
    public ContentType evaluateContentTypeRequest(final ContentType contentType, final User user,
            final boolean isNew) throws DotDataException, DotSecurityException, URISyntaxException {
        return evaluateContentTypeRequest(null, contentType, user, isNew);
    }

    /**
     * Evaluates the request content type data and returns a modified content type if necessary.
     *
     * @param idOrVarParameter The id or variable parameter to evaluate.
     * @param contentType      The content type to evaluate.
     * @param user             The user making the request.
     * @param isNew            If the content type is new or it is an update.
     * @return The resulting content type after evaluation.
     * @throws DotDataException     If an error occurs while accessing data.
     * @throws DotSecurityException If there are security restrictions preventing the evaluation.
     * @throws URISyntaxException   If the URI syntax is invalid.
     */
    public ContentType evaluateContentTypeRequest(final String idOrVarParameter,
            final ContentType contentType, final User user, final boolean isNew)
            throws DotDataException, DotSecurityException, URISyntaxException {

        ContentTypeBuilder updatedContentTypeBuilder = null;

        // Evaluate the id of the content type
        var foundId = resolveContentTypeId(idOrVarParameter, contentType, user, isNew);
        if (foundId != null && !foundId.equals(contentType.id())) {
            updatedContentTypeBuilder = setContentTypeId(
                    contentType,
                    updatedContentTypeBuilder,
                    foundId
            );
        }

        // Evaluate if the content type has a detail page and if it is a URI, if so, get the
        // detail page identifier and set it back into the content type detail page but as an
        // identifier.
        // If not conversion is made, the content type is returned as it is.
        var pageDetailIdentifierOptional = new DetailPageTransformerImpl(
                contentType, user).uriToId();
        if (pageDetailIdentifierOptional.isPresent() &&
                !pageDetailIdentifierOptional.get().equals(contentType.detailPage())) {
            updatedContentTypeBuilder = setContentTypeDetailPage(
                    contentType,
                    updatedContentTypeBuilder,
                    pageDetailIdentifierOptional.get()
            );
        }

        // Sort and fix the content type fields
        return sortAndFixContentTypeFields(contentType, updatedContentTypeBuilder);
    }

    /**
     * This method processes the workflow action mappings for a given content type. It adds or
     * updates the mappings based on the formSystemActionMappings parameter. If isNew is false, it
     * also checks for mappings that need to be deleted.
     *
     * @param contentType              The content type for which the mappings need to be
     *                                 processed.
     * @param user                     The user performing the action.
     * @param formSystemActionMappings The list of system action mappings to be added or updated.
     * @param isNew                    A flag indicating whether the content type is new or not.
     * @return The updated version of the action mappings for the given content type.
     * @throws DotDataException     If there is an issue with the data storage.
     * @throws DotSecurityException If there is a security violation.
     */
    @WrapInTransaction
    public List<SystemActionWorkflowActionMapping> processWorkflowActionMapping(
            final ContentType contentType, final User user,
            final List<Tuple2<SystemAction, String>> formSystemActionMappings, final boolean isNew)
            throws DotDataException, DotSecurityException {

        // If not mapping was sent at all by the user, we should ignore this processing,
        // nothing to do.
        if (null != formSystemActionMappings) {

            // Add/update the given mappings
            saveSystemActions(formSystemActionMappings, contentType, user);

            // Compare to identify what needs to be deleted
            if (!isNew) {
                deleteSystemActionsIfNecessary(formSystemActionMappings, contentType, user);
            }
        }

        // Regarding what we do, we need to return the updated version of the action mappings
        return WorkflowHelper.getInstance().findSystemActionsByContentType(contentType, user);
    }

    /**
     * Saves the system actions for a given list of system action mappings.
     *
     * @param formSystemActionMappings a list of tuples containing system actions and workflow
     *                                 action IDs
     * @param contentType              the content type to save the system actions for
     * @param user                     the user performing the action
     * @throws DotDataException     if there is an error accessing the data
     * @throws DotSecurityException if the user does not have permission to perform the action
     */
    private void saveSystemActions(
            final List<Tuple2<SystemAction, String>> formSystemActionMappings,
            final ContentType contentType, final User user)
            throws DotDataException, DotSecurityException {

        final WorkflowHelper workflowHelper = WorkflowHelper.getInstance();

        // Now we add/update the given mappings
        for (final Tuple2<WorkflowAPI.SystemAction, String> tuple2 : formSystemActionMappings) {

            final WorkflowAPI.SystemAction systemAction = tuple2._1;
            final String workflowActionId = tuple2._2;
            if (UtilMethods.isSet(workflowActionId)) {

                Logger.warn(this, "Saving the system action: " + systemAction +
                        ", for content type: " + contentType.variable()
                        + ", with the workflow action: "
                        + workflowActionId);

                workflowHelper.mapSystemActionToWorkflowAction(
                        new WorkflowSystemActionForm.Builder().
                                systemAction(systemAction).
                                actionId(workflowActionId).
                                contentTypeVariable(contentType.variable()).build(),
                        user
                );
            }
        }
    }

    /**
     * Deletes system actions if necessary, comparing given system actions with the existing ones.
     *
     * @param formSystemActionMappings a list of tuple containing system actions and their
     *                                 respective IDs
     * @param contentType              the content type
     * @param user                     the user performing the operation
     * @throws DotDataException     if there is an error accessing the data
     * @throws DotSecurityException if there is an error with security permissions
     */
    private void deleteSystemActionsIfNecessary(
            final List<Tuple2<SystemAction, String>> formSystemActionMappings,
            final ContentType contentType, final User user)
            throws DotDataException, DotSecurityException {

        final WorkflowHelper workflowHelper = WorkflowHelper.getInstance();

        // Handle a special case where having the system action name without an ID implies we
        // want to delete the mapping.
        for (final Tuple2<WorkflowAPI.SystemAction, String> tuple2 : formSystemActionMappings) {

            final WorkflowAPI.SystemAction systemAction = tuple2._1;
            final String workflowActionId = tuple2._2;

            if (UtilMethods.isNotSet(workflowActionId) && UtilMethods.isSet(systemAction)) {
                deleteSystemAction(
                        systemAction, contentType, user
                );
            }
        }

        // Getting the existing mappings
        final var existingSystemActionMappings = workflowHelper.findSystemActionsByContentType(
                contentType, user
        );

        // Comparing existing mappings with the mappings in the form to decide whether
        //  they should be deleted.
        for (final var existingSystemActionMapping : existingSystemActionMappings) {

            var found = false;

            for (final Tuple2<SystemAction, String> formMappingData : formSystemActionMappings) {

                if (existingSystemActionMapping.getSystemAction().name().
                        equalsIgnoreCase(formMappingData._1().name())) {
                    found = true;
                    break;
                }
            }

            if (!found) {

                // Was not found in the user request, needs to be deleted.
                deleteSystemAction(
                        existingSystemActionMapping.getSystemAction(), contentType, user
                );
            }

        }
    }

    /**
     * Deletes a system action for a specific content type and user.
     *
     * @param systemAction The system action to be deleted.
     * @param contentType  The content type associated with the system action.
     * @param user         The user performing the deletion.
     * @throws DotDataException     if there is an issue with the data layer.
     * @throws DotSecurityException if there is a security violation.
     */
    private void deleteSystemAction(final SystemAction systemAction, final ContentType contentType,
            final User user) throws DotDataException, DotSecurityException {

        final WorkflowHelper workflowHelper = WorkflowHelper.getInstance();

        Logger.warn(this, "Deleting the system action: " + systemAction +
                ", for content type: " + contentType.variable());

        final var mappingDeleted = workflowHelper.deleteSystemAction(
                systemAction, contentType, user
        );

        Logger.warn(this, "Deleted the system action mapping: " + mappingDeleted);
    }

    /**
     * Saves the associated schemes for the provided content type.
     *
     * @param contentType The content type to save the schemes for.
     * @param workflows   The list of workflow form entries to save.
     */
    @WrapInTransaction
    public void saveSchemesByContentType(final ContentType contentType,
            final List<WorkflowFormEntry> workflows) {

        final WorkflowAPI workflowAPI = APILocator.getWorkflowAPI();

        final var workflowIds = workflows.stream().
                map(workflowFormEntry -> {
                    try {
                        return resolveWorkflowId(contentType.variable(), workflowFormEntry);
                    } catch (DotDataException | DotSecurityException e) {
                        throw new DotWorkflowException(e.getMessage(), e);
                    }
                }).
                collect(Collectors.toSet());

        try {

            Logger.debug(this, () -> String.format(
                    "Saving the schemes [%s] by content type [%s]",
                    String.join(",", workflowIds), contentType.variable())
            );

            workflowAPI.saveSchemeIdsForContentType(contentType, workflowIds);
        } catch (DotDataException e) {

            Logger.error(this, e.getMessage());
            Logger.debug(this, e.getMessage(), e);
            throw new DotWorkflowException(e.getMessage(), e);
        }

    }

    /**
     * Resolves the workflow id based on the provided workflow form entry.
     *
     * @param contentTypeVariable The content type variable name.
     * @param workflowFormEntry   The workflow form entry to resolve the id for.
     * @return The resolved workflow id.
     * @throws DotDataException     If an error occurs while accessing data.
     * @throws DotSecurityException If there are security restrictions preventing the resolution.
     */
    private String resolveWorkflowId(final String contentTypeVariable,
            final WorkflowFormEntry workflowFormEntry)
            throws DotDataException, DotSecurityException {

        // Trying to find the workflow by id
        var existingWorkflowScheme = getWorkflow(workflowFormEntry.id());

        // Now trying to find by variable if not found by id
        if (null == existingWorkflowScheme) {
            existingWorkflowScheme = getWorkflow(workflowFormEntry.variableName());
        }

        if (null == existingWorkflowScheme) {

            final var key = StringUtils.isNotEmpty(workflowFormEntry.id()) ?
                    workflowFormEntry.id() : workflowFormEntry.variableName();

            final var message = String.format(
                    "Workflow Scheme [%s] in Content Type [%s] not found.",
                    key, contentTypeVariable
            );
            throw new NotFoundInDbException(message);
        }

        return existingWorkflowScheme.getId();
    }

    /**
     * Resolves the content type id based on the provided id or variable parameter, content type,
     * user, and if it's new or an update. First, it tries to resolve the content type using the
     * provided id or variable as a path parameter, if nothing is found, it will use the content
     * type found in the request form.
     *
     * @param idOrVarParameter The id or variable parameter to resolve the id for.
     * @param contentType      The content type to resolve the id for.
     * @param user             The user making the request.
     * @param isNew            Flag indicating if the content type is new or an update.
     * @return The resolved content type id.
     * @throws DotSecurityException If there are security restrictions preventing the resolution.
     * @throws DotDataException     If an error occurs while accessing data.
     */
    private String resolveContentTypeId(final String idOrVarParameter, ContentType contentType,
            final User user, boolean isNew) throws DotSecurityException, DotDataException {

        if (!isNew) {

            // First, we need to try to resolve the content type using the provided id or variable
            // as path parameter, if nothing is found, we will use the content type found in the
            // request form.
            var existingContentType = findContentType(idOrVarParameter, user);
            if (null == existingContentType) {

                // Trying to find the content type by id
                existingContentType = findContentType(contentType.id(), user);

                // Now trying to find by variable if not found by id
                if (null == existingContentType) {
                    existingContentType = findContentType(contentType.variable(), user);
                }
            }

            if (null == existingContentType) {

                final var message = String.format(
                        "Content Type [%s] not found.",
                        idOrVarParameter
                );
                throw new NotFoundInDbException(message);
            }

            if (!existingContentType.id().equals(contentType.id()) && (contentType.id() != null)) {

                // We found a content type with the same variable but different id
                final var message = String.format(
                        "Content Type to update with id [%s] not found, using existing "
                                + "Content Type with variable [%s] and id [%s] instead.",
                        contentType.id(), existingContentType.variable(),
                        existingContentType.id()
                );
                Logger.warn(ContentTypeHelper.class, message);
            }

            return existingContentType.id();
        }

        return contentType.id();
    }

    /**
     * Converts a ContentType object to a Map representation to be used as a response.
     *
     * @param contentType The ContentType object to convert.
     * @param user        The user making the request.
     * @return The converted ContentType object as a Map.
     * @throws DotDataException     If an error occurs while accessing data.
     * @throws DotSecurityException If there are security restrictions preventing the conversion.
     */
    public Map<String, Object> contentTypeToMap(final ContentType contentType, final User user)
            throws DotDataException, DotSecurityException {
        return contentTypeToMap(contentType, null, false, user);
    }

    /**
     * Converts a ContentType object to a Map representation for use as a response.
     *
     * @param contentType                     The {@link ContentType} object to convert.
     * @param contentTypeInternationalization The {@link ContentTypeInternationalization} object
     *                                        with the parameters to internationalize the Content
     *                                        Type's fields.
     * @param renderCustomFields              Defaults to {@code false}. If Custom Fields must
     *                                        include an attribute with their Velocity code parsed,
     *                                        set this to {@code true}.
     * @param user                            The {@link User} requesting this information.
     *
     * @return The Map with properties from the specified Content Type.
     *
     * @throws DotDataException     An error occurred while interacting with the database.
     * @throws DotSecurityException If there are security restrictions preventing the conversion.
     */
    public Map<String, Object> contentTypeToMap(final ContentType contentType,
                                                final ContentTypeInternationalization contentTypeInternationalization,
                                                final boolean renderCustomFields, final User user)
            throws DotDataException, DotSecurityException {
        return contentTypeToMap(contentType, contentTypeInternationalization,
                renderCustomFields, user, null);
    }

    /**
     * Converts a ContentType object to a Map representation for use as a response.
     *
     * @param contentType                     The {@link ContentType} object to convert.
     * @param contentTypeInternationalization The {@link ContentTypeInternationalization} object
     *                                        with the parameters to internationalize the Content
     *                                        Type's fields.
     * @param renderCustomFields              Defaults to {@code false}. If Custom Fields must
     *                                        include an attribute with their Velocity code parsed,
     *                                        set this to {@code true}.
     * @param user                            The {@link User} requesting this information.
     * @param contentletInode                 Optional contentlet inode for providing
     *                                        contentlet-specific Velocity variables when rendering.
     *
     * @return The Map with properties from the specified Content Type.
     *
     * @throws DotDataException     An error occurred while interacting with the database.
     * @throws DotSecurityException If there are security restrictions preventing the conversion.
     */
    public Map<String, Object> contentTypeToMap(final ContentType contentType,
                                                final ContentTypeInternationalization contentTypeInternationalization,
                                                final boolean renderCustomFields, final User user,
                                                final String contentletInode)
            throws DotDataException, DotSecurityException {
        // Transform the content type to a map
        var contentTypeMap = new JsonContentTypeTransformer(
                contentType, contentTypeInternationalization
        ).mapObject();
        if (renderCustomFields) {
            this.includeRenderedCustomFields(contentTypeMap, contentType, user, contentletInode);
        }
        try {
            // Add the detail page path to the map
            final var pageDetailURIOptional = new DetailPageTransformerImpl(
                    contentType, user).idToUri();
            pageDetailURIOptional.ifPresent(s -> contentTypeMap.put(DETAIL_PAGE_PATH, s));
        } catch (final DoesNotExistException e) {
            // The idToUri method throws a DoesNotExistException and logs a warning if the detail
            // page is not found.
            contentTypeMap.remove(DETAIL_PAGE);
        }
        return contentTypeMap;
    }

    /**
     * Inspects the fields inside a Content Type, and parses the Velocity code in every single
     * Custom Field. When it does that, it adds a new attribute named {@code 'rendered'} with the
     * generated HTML/JavaScript code.
     * <p>
     * The following Velocity variables are always available during rendering:
     * {@code $structure} (the Content Type) and {@code $field} (the current field being rendered).
     * <p>
     * If a contentlet inode is provided, contentlet-specific variables ({@code $inode},
     * {@code $identifier}, {@code $lang}, {@code $contentlet}) are also injected when the
     * contentlet can be loaded and belongs to the requested content type.
     * <p>
     * The user the preview is being rendered for is named on the request while the code runs,
     * so the view tools reserved for the Scripting Developer role can answer to that user's own
     * role, and only when that user may change this Content Type. This can be turned off with
     * {@link com.dotcms.featureflag.FeatureFlagName#FEATURE_FLAG_CUSTOM_FIELD_VIEW_TOOL_PREVIEW_ENABLED};
     * see
     * {@link com.dotcms.rendering.velocity.viewtools.RestrictedViewToolAccess#announceFieldPreviewAuthor}.
     *
     * @param contentTypeMap  The {@link Map} containing all the Content Type's properties,
     *                        including its fields.
     * @param contentType     The {@link ContentType} object being rendered.
     * @param user            The {@link User} requesting this information.
     * @param contentletInode Optional contentlet inode for enriching the Velocity context.
     *
     * @throws DotSecurityException If the user lacks permission to read the specified contentlet.
     */
    @SuppressWarnings("unchecked")
    private void includeRenderedCustomFields(final Map<String, Object> contentTypeMap,
                                             final ContentType contentType,
                                             final User user,
                                             final String contentletInode) throws DotSecurityException {
        final List<Map<String, Object>> fieldsMap = (List<Map<String, Object>>) contentTypeMap.get("fields");
        final HttpServletRequest request = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        final HttpServletResponse response = HttpServletResponseThreadLocal.INSTANCE.getResponse();
        final Contentlet contentlet = loadContentletIfPresent(contentletInode, contentType, user);
        final Map<String, Field> fieldsByVar = contentType.fields().stream()
                .collect(Collectors.toMap(Field::variable, f -> f, (a, b) -> a));
        try {
            final Context velocityContext = VelocityWebUtil.getVelocityContext(request, response);
            // The fields' code is about to run as a preview for this user alone, so name them:
            // the restricted view tools it calls answer to their role, and nothing else on this
            // path names anybody.
            RestrictedViewToolAccess.withFieldPreviewAuthor(request, contentType, user, () ->
                fieldsMap.forEach(fieldMap -> {
                    if (fieldMap.get("clazz").equals(ImmutableCustomField.class.getName())
                            && getCustomFieldRenderMode(fieldMap).equals(CustomField.RenderMode.COMPONENT)) {
                        try {
                            final Field fieldObj = fieldsByVar.get(fieldMap.get("variable"));
                            loadVelocityContextVariables(velocityContext, contentType, contentlet, fieldObj);
                            final String textValue = (String) fieldMap.getOrDefault("values", BLANK);
                            final String htmlString = new VelocityUtil().parseVelocity(textValue, velocityContext);
                            fieldMap.put("rendered", htmlString);
                        } catch (final Exception e) {
                            Logger.error(JsonContentTypeTransformer.class, String.format("Failed to render Custom Field " +
                                    "'%s': %s", fieldMap.get("variable"), ExceptionUtil.getErrorMessage(e)));
                        }
                    }
                }));
        } catch (final Exception e) {
            Logger.error(ContentTypeHelper.class, String.format(
                    "Failed to initialize Velocity context for Custom Field rendering: %s",
                    ExceptionUtil.getErrorMessage(e)));
        }
    }

    /**
     * Injects Velocity context variables available during Custom Field rendering.
     * <p>
     * Always: {@code $structure}. Per field: {@code $field}.
     * When a contentlet is present: {@code $inode}, {@code $identifier}, {@code $lang},
     * {@code $contentlet}.
     *
     * @param velocityContext The Velocity context to enrich.
     * @param contentType     The content type being rendered.
     * @param contentlet      The contentlet being edited, or {@code null} for new content.
     * @param field           The field currently being rendered, or {@code null} if not found.
     */
    private void loadVelocityContextVariables(final Context velocityContext,
                                              final ContentType contentType,
                                              final Contentlet contentlet,
                                              final Field field) {
        velocityContext.put("structure", contentType);
        if (contentlet != null) {
            velocityContext.put("inode", contentlet.getInode());
            velocityContext.put("identifier", contentlet.getIdentifier());
            velocityContext.put("lang", contentlet.getLanguageId());
            velocityContext.put("contentlet", contentlet);
        }
        if (field != null) {
            velocityContext.put("field", field);
        } else {
            velocityContext.remove("field");
        }
    }

    /**
     * Loads a {@link Contentlet} by inode if the inode is set and belongs to the given content type.
     *
     * @param contentletInode The inode of the contentlet to load.
     * @param contentType     The content type being rendered; used to validate the contentlet.
     * @param user            The user performing the lookup.
     *
     * @return The {@link Contentlet} if found and matching the content type, or {@code null} if
     *         the inode is not set, the contentlet cannot be found, or it belongs to another type.
     *
     * @throws DotSecurityException If the user lacks permission to read the contentlet.
     */
    @VisibleForTesting
    Contentlet loadContentletIfPresent(final String contentletInode, final ContentType contentType,
                                       final User user) throws DotSecurityException {
        if (!UtilMethods.isSet(contentletInode)) {
            return null;
        }
        try {
            final Contentlet contentlet = APILocator.getContentletAPI().find(contentletInode, user, false);
            if (contentlet != null && !contentType.id().equals(contentlet.getContentType().id())) {
                Logger.warn(ContentTypeHelper.class, String.format(
                        "Contentlet inode '%s' does not belong to content type '%s'; ignoring inode for Custom Field rendering.",
                        contentletInode, contentType.id()));
                return null;
            }
            return contentlet;
        } catch (final DotSecurityException e) {
            throw e;
        } catch (final Exception e) {
            Logger.warn(ContentTypeHelper.class,
                    String.format("Could not load contentlet with inode '%s' for Custom Field " +
                            "rendering: %s", contentletInode, e.getMessage()));
            return null;
        }
    }

    /**
     * Tries to get the render mode for the specified Custom Field. Such a mode is set via Field
     * Variable. If it exists, then the specified mode is returned.
     *
     * @param fieldData A map with all the properties and attributes of the Custom Field.
     *
     * @return The render mode for the specified Custom Field, as specified by the
     * {@link CustomField.RenderMode} enum.
     */
    @SuppressWarnings("unchecked")
    private CustomField.RenderMode getCustomFieldRenderMode(final Map<String, Object> fieldData) {
        final List<Map<String, Object>> fieldVariables =
                (List<Map<String, Object>>) fieldData.get(JsonFieldTransformer.FIELDS_VARIABLES_PROPERTY_NAME);
        if (!fieldVariables.isEmpty()) {
            final Optional<Map<String, Object>> renderMode = fieldVariables.stream()
                    .filter(fieldVariable -> fieldVariable.get("key").equals("newRenderMode"))
                    .findFirst();
            if (renderMode.isPresent()) {
                return Try.of(
                        () -> CustomField.RenderMode.valueOf(renderMode.get().get("value").toString().trim().toUpperCase()))
                        .getOrElse(CustomField.RenderMode.COMPONENT);
            }
        }
        return CustomField.RenderMode.IFRAME;
    }

    /**
     * Sets the content type identifier for a given content type to the provided builder.
     *
     * @param contentType               The content type to set the identifier for.
     * @param updatedContentTypeBuilder The updated content type builder, or null if not available.
     * @param identifier                The identifier to set for the content type.
     * @return The content type builder with the identifier set.
     */
    private ContentTypeBuilder setContentTypeId(final ContentType contentType,
            final ContentTypeBuilder updatedContentTypeBuilder, final String identifier) {

        if (null != updatedContentTypeBuilder) {
            return updatedContentTypeBuilder.id(identifier);
        } else {
            return ContentTypeBuilder.builder(contentType).id(identifier);
        }
    }

    /**
     * Sets the detail page for a given content type to the provided builder.
     *
     * @param contentType               The content type to set the detail page for.
     * @param updatedContentTypeBuilder The updated content type builder, or null if not available.
     * @param pageDetail                The detail page to set for the content type.
     * @return The content type builder with the detail page set.
     * @throws NullPointerException if contentType is null
     */
    private ContentTypeBuilder setContentTypeDetailPage(final ContentType contentType,
            final ContentTypeBuilder updatedContentTypeBuilder, final String pageDetail) {

        if (null != updatedContentTypeBuilder) {
            return updatedContentTypeBuilder.detailPage(pageDetail);
        } else {
            return ContentTypeBuilder.builder(contentType).detailPage(pageDetail);
        }
    }

    /**
     * Prepares the content type fields by ordering them based on the sort order. If
     * updatedContentTypeBuilder is provided, it constructs a new ContentType with the ordered
     * fields and returns the new instance. If updatedContentTypeBuilder is null, it constructs a
     * new ContentTypeBuilder with the original contentType and constructs a new ContentType with
     * the ordered fields. If there are no fields, it returns the original contentType.
     *
     * @param contentType               The content type to prepare.
     * @param updatedContentTypeBuilder The updated content type builder, or null.
     * @return The prepared content type.
     */
    private ContentType sortAndFixContentTypeFields(final ContentType contentType,
            final ContentTypeBuilder updatedContentTypeBuilder) {

        if (null != contentType.fields()) {

            // Ordering the fields
            final var orderedFields = contentType.fields().stream().
                    sorted(Comparator.comparing(Field::sortOrder)).
                    collect(Collectors.toList());
            final var sortOrderFix = FieldUtil.fixSortOrder(orderedFields);
            final var fixedFields = sortOrderFix.getNewFields();

            if (!contentType.fields().equals(fixedFields)) {
                if (null != updatedContentTypeBuilder) {
                    final var updatedContentType = updatedContentTypeBuilder.build();
                    updatedContentType.constructWithFields(fixedFields);

                    return updatedContentType;
                } else {
                    final var contentTypeBuilder = ContentTypeBuilder.builder(contentType);
                    final var updatedContentType = contentTypeBuilder.build();
                    updatedContentType.constructWithFields(fixedFields);

                    return contentType;
                }
            }
        }

        if (null != updatedContentTypeBuilder) {
            return updatedContentTypeBuilder.build();
        } else {
            return contentType;
        }
    }

    /**
     * Fixes the layout of a content type if necessary.
     *
     * @param contentTypeId The ID of the content type to fix the layout for.
     * @param user          The user performing the operation.
     * @return The fixed content type, or the original content type if no fixes were necessary.
     * @throws DotDataException     If an error occurs in the data layer.
     * @throws DotSecurityException If the user doesn't have permission to perform the operation.
     */
    public ContentType fixLayoutIfNecessary(final String contentTypeId, final User user)
            throws DotDataException, DotSecurityException {

        // Looking for the most recent version of the content type and fields
        final var contentTypeAPI = APILocator.getContentTypeAPI(user, true);
        final var contentType = contentTypeAPI.find(contentTypeId);

        // Verifying if the layout is valid to fix it if necessary
        final FieldLayout fieldLayout = new FieldLayout(contentType);
        if (!fieldLayout.isValidate()) {

            // Fixing the layout
            APILocator.getContentTypeFieldLayoutAPI().fixLayout(fieldLayout, user);

            // Return an updated content type with the fixed layout fields
            final var fixedContentType = contentTypeAPI.find(contentTypeId);
            return setFields(contentType, fixedContentType.fields());
        }

        return contentType;
    }

    /**
     * Sets the fields of the given content type and returns the updated content type.
     *
     * @param contentType The content type to update.
     * @param fields      The list of fields to set for the content type.
     * @return The updated content type with the new fields.
     */
    private ContentType setFields(final ContentType contentType, final List<Field> fields) {

        final var contentTypeBuilder = ContentTypeBuilder.builder(contentType);
        final var updatedContentType = contentTypeBuilder.build();
        updatedContentType.constructWithFields(fields);

        return updatedContentType;
    }

    /**
     * Retrieves the existing content type based on the id or variable of the given content type.
     *
     * @param idOrVar The id or variable of the content type to evaluate.
     * @param user    The user making the request.
     * @return The existing content type if found, otherwise null.
     * @throws DotSecurityException If there are security restrictions preventing the evaluation.
     * @throws DotDataException     If an error occurs while accessing data.
     */
    private ContentType findContentType(final String idOrVar, final User user)
            throws DotSecurityException, DotDataException {

        if (StringUtils.isEmpty(idOrVar)) {
            return null;
        }

        final var contentTypeAPI = APILocator.getContentTypeAPI(user, true);

        ContentType existingContentType = null;

        try {
            existingContentType = contentTypeAPI.find(idOrVar);
        } catch (NotFoundInDbException e) {
            final var message = String.format(
                    "Content Type [%s] not found.", idOrVar
            );
            Logger.warn(ContentTypeHelper.class, message);
        }

        return existingContentType;
    }

    /**
     * Retrieves an existing workflow
     *
     * @param workflowIdOrVar The workflow id or variable to search for.
     * @return The existing workflow if found, otherwise null.
     * @throws DotSecurityException If there are security restrictions preventing the evaluation.
     * @throws DotDataException     If an error occurs while accessing data.
     */
    private WorkflowScheme getWorkflow(final String workflowIdOrVar)
            throws DotSecurityException, DotDataException {

        WorkflowScheme existingWorkflowScheme = null;

        try {
            if (StringUtils.isNotEmpty(workflowIdOrVar)) {
                existingWorkflowScheme = APILocator.getWorkflowAPI().findScheme(workflowIdOrVar);
            }
        } catch (DoesNotExistException e) {
            final var message = String.format(
                    "Workflow Scheme [%s] not found.", workflowIdOrVar
            );
            Logger.debug(ContentTypeHelper.class, message);
        }

        return existingWorkflowScheme;
    }

    /**
     * Return  a {@link List} of BaseContentTypesView
     *
     * @param request
     * @return
     * @throws DotDataException
     * @throws LanguageException
     */
    public List<BaseContentTypesView> getTypes(HttpServletRequest request)
            throws LanguageException, IllegalArgumentException{
        List<BaseContentTypesView> result = list();

        Locale locale = LocaleUtil.getLocale(request);
        Map<String, String> baseContentTypeNames = this.getBaseContentTypeNames(locale);

        for (Map.Entry<String, String> baseType : baseContentTypeNames.entrySet()) {
            result.add(new BaseContentTypesView(
                    baseType.getKey(),
                    baseType.getValue(),
                    null,
                    this.getBaseTypeIndex(baseType.getKey())));
        }

        return result;
    }

    /**
     * Get Str Type Names
     * @param locale {@link Locale}
     * @return Map (type Id -> i18n value)
     * @throws LanguageException
     */
    public synchronized Map<String, String> getBaseContentTypeNames(final Locale locale) throws LanguageException {

        Map<String, String> contentTypesLabelsMap = new LinkedHashMap<>();
        contentTypesLabelsMap.put(BaseContentType.CONTENT.name(), LanguageUtil.get(locale, "Content"));
        contentTypesLabelsMap.put(BaseContentType.WIDGET.name(), LanguageUtil.get(locale, "Widget"));
        contentTypesLabelsMap.put(BaseContentType.FILEASSET.name(), LanguageUtil.get(locale, "File"));
        contentTypesLabelsMap.put(BaseContentType.HTMLPAGE.name(), LanguageUtil.get(locale, "HTMLPage"));
        contentTypesLabelsMap.put(BaseContentType.KEY_VALUE.name(), LanguageUtil.get(locale, "KeyValue"));
        contentTypesLabelsMap.put(BaseContentType.VANITY_URL.name(), LanguageUtil.get(locale, "VanityURL"));
        contentTypesLabelsMap.put(BaseContentType.DOTASSET.name(), LanguageUtil.get(locale, "DotAsset"));

        if(isStandardOrEnterprise()) {
            contentTypesLabelsMap.put(BaseContentType.FORM.name(), LanguageUtil.get(locale, "Form"));
            contentTypesLabelsMap.put(BaseContentType.PERSONA.name(), LanguageUtil.get(locale, "Persona"));
        }

        return contentTypesLabelsMap;

    } // getBaseContentTypeNames.

    /**
     * Retrieves the index for a given base content type name.
     * <p>
     * This method searches for a match in the predefined {@BaseContentType} enum
     * and returns its corresponding index.
     * <p>
     * @param baseTypeName The name of the base content type to find. (e.g., "CONTENT", "WIDGET").
     * @return The integer corresponding to the base type, otherwise throws an IllegalArgumentException.
     * @see BaseContentType
     */
    public int getBaseTypeIndex(String baseTypeName) throws IllegalArgumentException {
        try {
            return BaseContentType.getBaseContentType(baseTypeName).getType();
        } catch (IllegalArgumentException e) {
            final var message = String.format(
                    "No enum BaseContentType with name [%s] was found",
                    baseTypeName
            );
            Logger.warn(this, message);
            throw new IllegalArgumentException(message);
        }
    }

    @VisibleForTesting
    boolean isStandardOrEnterprise() {
        return LicenseUtil.getLevel() > LicenseLevel.COMMUNITY.level;
    }

    /**
     * Generates a key to be use when calling the {@link ContentType#fieldMap(Function)} method.
     * <p>
     * The regular {@link ContentType#fieldMap()} throws a NPE if the key (variable name) is null as
     * it is used as a key for the map.
     * <p>
     * When the {@link ContentType#fieldMap()} is called from a resource we could have cases where
     * fields are sent without a variable name.
     *
     * @param field {@link Field} to generate the key for.
     * @return The generated key.
     */
    public String generateFieldKey(final Field field) {

        final String key;
        if (StringUtils.isNotEmpty(field.id()) && StringUtils.isNotEmpty(field.variable())) {
            key = String.format("%s-%s", field.id(), field.variable());
        } else if (StringUtils.isNotEmpty(field.variable())) {
            key = field.variable();
        } else if (StringUtils.isNotEmpty(field.id())) {
            key = field.id();
        } else {
            key = field.name();
        }

        return key;
    }

    /**
     * Maps a comma-separated Content Types (String) to a List of Content Types (List<String>)
     * <p>
     *
     * @param ensuredContentTypes List of Content Types requested to be included in the response
     * @return List of Content Types names in lowercase (e.g. [video, content]).
     */
    public List<String> getEnsuredContentTypes(final String ensuredContentTypes) {
        return ensuredContentTypes == null || ensuredContentTypes.isBlank()
                ? Collections.emptyList()
                : Arrays.stream(ensuredContentTypes.split("\\s*,\\s*"))
                        .map(s -> s.trim().toLowerCase())
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toList());
    }

    /**
     * Atomically merges the given metadata patch into the specified Content Type's metadata and
     * persists the result.
     * <p>
     * The operation is serialized per Content Type using a JVM-local striped lock keyed on the
     * content type ID. This prevents lost updates when two concurrent PATCH requests target the
     * same Content Type: the second request waits until the first has committed, then re-reads the
     * freshest metadata before applying its own changes.
     * <p>
     * Note: the lock is JVM-local. Concurrent writes across cluster nodes are still subject to
     * last-write-wins; true multi-node safety requires either optimistic locking on {@code modDate}
     * or an atomic DB-level JSON merge, and should be addressed in a follow-up.
     *
     * @param idOrVar        ID or velocity variable name of the Content Type to patch
     * @param metadataPatch  keys to merge; a {@code null} value removes the key from the map
     * @param contentTypeAPI the API instance to use for reading and saving the Content Type
     * @return the saved Content Type with the merged metadata
     * @throws DotDataException     if a database error occurs
     * @throws DotSecurityException if the user does not have permission to edit the Content Type
     * @throws BadRequestException  if {@code DOT_STYLE_EDITOR_SCHEMA} is present but cannot be
     *                              serialized to a JSON string
     */
    public ContentType mergeAndSaveMetadata(
            final String idOrVar,
            final Map<String, Object> metadataPatch,
            final ContentTypeAPI contentTypeAPI) throws DotDataException, DotSecurityException {

        // Defensive copy — protects against callers passing immutable maps (e.g. Map.of(...)),
        // which would cause UnsupportedOperationException inside normalizeStyleEditorSchemaToString
        final Map<String, Object> patch = new HashMap<>(metadataPatch);

        // Validate/normalize before acquiring the lock — fail fast on bad input
        normalizeStyleEditorSchemaToString(patch);

        final IdentifierStripedLock lockManager =
                DotConcurrentFactory.getInstance().getIdentifierStripedLock();
        try {
            // Initial find to obtain the stable ID used as the lock key
            final ContentType initial = contentTypeAPI.find(idOrVar);

            return lockManager.tryLock("ct-metadata-" + initial.id(), () -> {
                // Re-read inside the lock to pick up any writes committed before we acquired it
                final ContentType current = contentTypeAPI.find(initial.id());
                final Map<String, Object> merged = new HashMap<>(
                        current.metadata() != null ? current.metadata() : Map.of());
                patch.forEach((k, v) -> {
                    if (v == null) {
                        merged.remove(k);
                    } else {
                        merged.put(k, v);
                    }
                });
                return contentTypeAPI.save(
                        ContentTypeBuilder.builder(current).metadata(merged).build());
            });
        } catch (final DotDataException | DotSecurityException e) {
            throw e;
        } catch (final Throwable t) {
            throw new DotDataException(
                    "Error patching metadata for Content Type '" + idOrVar + "': " + t.getMessage(), t);
        }
    }

    /**
     * Normalizes the {@code DOT_STYLE_EDITOR_SCHEMA} entry in the given metadata patch map so that
     * its value is always stored as a JSON string rather than a raw JSON object.
     * <p>
     * When a client sends the schema as a JSON object (e.g. a deserialized {@link java.util.Map}),
     * Jackson binds it as a {@code LinkedHashMap}. Page-rendering code downstream casts the stored
     * value directly to {@code String}, so tolerating a non-String value would cause a
     * {@link ClassCastException} at render time. This method serializes any non-String, non-null
     * value back to a compact JSON string and writes it in-place into {@code metadataPatch}.
     * <p>
     * Keys other than {@code DOT_STYLE_EDITOR_SCHEMA}, and a {@code null} value for that key
     * (which signals "remove the key"), are left untouched.
     *
     * @param metadataPatch the mutable metadata patch map; modified in place when normalization
     *                      is needed
     * @throws BadRequestException if the value cannot be serialized to a JSON string
     */
    private static void normalizeStyleEditorSchemaToString(final Map<String, Object> metadataPatch) {
        final Object rawSchema = metadataPatch.get("DOT_STYLE_EDITOR_SCHEMA");
        if (rawSchema == null || rawSchema instanceof String) {
            return;
        }

        final ObjectMapper mapper = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();
        final String schemaStr;
        try {
            schemaStr = mapper.writeValueAsString(rawSchema);
        } catch (final Exception e) {
            Logger.warn(ContentTypeHelper.class,
                    "Could not serialize DOT_STYLE_EDITOR_SCHEMA to JSON string: " + e.getMessage());
            throw new BadRequestException(
                    "DOT_STYLE_EDITOR_SCHEMA must be a serializable JSON value");
        }
        metadataPatch.put("DOT_STYLE_EDITOR_SCHEMA", schemaStr);
    }

    /**
     * Preserves the existing Content Type metadata when the request body did not include a
     * {@code metadata} key at all (i.e. the client is unaware of metadata and did not intend to
     * clear it). Sending {@code "metadata": null} in the request body still clears it explicitly.
     * <p>
     * Because {@link ContentTypeBuilder#builder(ContentType)} does not copy the {@code innerFields}
     * list (it is a plain private field, not an Immutables {@code @Value} property), this method
     * re-attaches the field list via {@link ContentType#constructWithFields} after rebuilding the
     * object so that the caller's field changes are not silently discarded.
     *
     * @param contentType    the Content Type produced from the request body, with fields already
     *                       set via {@code constructWithFields}
     * @param requestJson    the raw JSON body of the request, used to detect whether
     *                       {@code metadata} was explicitly present
     * @param contentTypeAPI the API instance used to fetch the current persisted state
     * @return the original {@code contentType} if no metadata preservation was needed, or a new
     *         instance with the existing metadata merged in (and the original fields re-attached)
     * @throws DotDataException     if a database error occurs while fetching the existing type
     * @throws DotSecurityException if the user lacks permission to read the existing type
     */
    public ContentType preserveMetadataIfAbsent(
            final ContentType contentType,
            final Object requestJson,
            final ContentTypeAPI contentTypeAPI) throws DotDataException, DotSecurityException {

        if (contentType.metadata() != null || requestContainsKey(requestJson, "metadata")) {
            return contentType;
        }
        final ContentType existing = contentTypeAPI.find(contentType.id());
        if (existing.metadata() == null) {
            return contentType;
        }
        final List<Field> fields = contentType.fields();
        final ContentType rebuilt = ContentTypeBuilder.builder(contentType)
                .metadata(existing.metadata())
                .build();
        rebuilt.constructWithFields(fields);
        return rebuilt;
    }

    /**
     * The field to create on the content type named in the path. A body without
     * {@code contentTypeId} gets the path's type; a body whose {@code contentTypeId} names another
     * type (by id or variable) is refused rather than saved on that other type. The returned field
     * always carries the type's id. Without a type in the path, the field is returned as given,
     * so the body decides as before.
     *
     * @throws DotStateException (400) when the body and the path name different content types
     */
    public Field withContentTypeFromPath(final Field field, final String typeIdOrVarName,
                                                final User user)
            throws DotDataException, DotSecurityException {
        if (!UtilMethods.isSet(typeIdOrVarName)) {
            return field;
        }
        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user);
        final ContentType contentType = contentTypeAPI.find(typeIdOrVarName);
        final String bodyType = field.contentTypeId();
        if (UtilMethods.isSet(bodyType) && !bodyType.equals(contentType.id())) {
            // The body may name the type by id or by variable, like the path does.
            final String bodyTypeId = Try.of(() -> contentTypeAPI.find(bodyType).id())
                    .getOrNull();
            if (!contentType.id().equals(bodyTypeId)) {
                throw new DotStateException(String.format(
                        "The field's contentTypeId '%s' does not match the content type in the "
                                + "path ('%s', id '%s'). Omit contentTypeId: the path decides "
                                + "the type.",
                        bodyType, typeIdOrVarName, contentType.id()));
            }
        }
        return FieldBuilder.builder(field).contentTypeId(contentType.id()).build();
    }

    /**
     * Returns {@code true} if the raw request JSON has a {@code workflow} key, the only key that
     * sets workflow schemes. When it is absent, an update leaves the content type's schemes as
     * they are. The {@code workflows} key that GET returns is read-only and ignored on write. For
     * a JSON array body, the first entry is checked, the same one the update form reads.
     *
     * @param requestJson the raw request body
     * @return whether the body (or its first entry) has a {@code workflow} key
     */
    public static boolean requestContainsWorkflow(final Object requestJson) {
        final JsonNode root = readRequestTree(requestJson);
        final JsonNode entry = null != root && root.isArray() ? root.path(0) : root;
        return null != entry && entry.has(ContentTypeFormDeserialize.WORKFLOW_ATTRIBUTE_NAME);
    }

    /**
     * Rejects a request whose {@code workflow} value has a shape the form cannot read. Accepted
     * shapes are an array, a string (one scheme id or variable name, or several comma-separated)
     * and {@code null}; anything else, such as a number, a boolean or an object, would otherwise
     * be read as an empty list and silently remove every scheme. Every content type in the body
     * is checked: a single object, or each entry of an array body.
     *
     * @param requestJson the raw request body, may be {@code null}
     * @throws BadRequestException if any {@code workflow} value has another shape
     */
    public static void checkWorkflowShape(final Object requestJson) {
        final JsonNode root = readRequestTree(requestJson);
        if (null == root) {
            return;
        }
        final Iterable<JsonNode> entries = root.isArray() ? root : List.of(root);
        for (final JsonNode entry : entries) {
            final JsonNode workflow = entry.get(ContentTypeFormDeserialize.WORKFLOW_ATTRIBUTE_NAME);
            if (null != workflow && !workflow.isArray() && !workflow.isTextual() && !workflow.isNull()) {
                throw new BadRequestException("`workflow` must be an array of workflow scheme ids "
                        + "or scheme objects, a comma-separated string of scheme ids, or null");
            }
        }
    }

    /**
     * Parses the raw request body into a JSON tree.
     *
     * @param requestJson the raw request body, may be {@code null}
     * @return the parsed tree, or {@code null} if there is no body or it cannot be parsed
     */
    private static JsonNode readRequestTree(final Object requestJson) {
        if (requestJson == null) {
            return null;
        }
        try {
            return DotObjectMapperProvider.getInstance().getDefaultObjectMapper()
                    .readTree(requestJson.toString());
        } catch (final Exception e) {
            Logger.warn(ContentTypeResource.class,
                    "Could not parse request JSON to check the workflow key: " + e.getMessage());
            return null;
        }
    }

    /**
     * Returns {@code true} if the raw request JSON contains the given top-level key, regardless of
     * whether its value is {@code null} or a non-null object. Used to distinguish "key absent"
     * (preserve server-side value) from "key explicitly set to null" (clear server-side value).
     */
    public static boolean requestContainsKey(final Object requestJson, final String key) {
        if (requestJson == null) {
            return false;
        }
        try {
            return DotObjectMapperProvider.getInstance().getDefaultObjectMapper()
                    .readTree(requestJson.toString()).has(key);
        } catch (final Exception e) {
            Logger.warn(ContentTypeResource.class,
                    "Could not parse request JSON to check for key '" + key + "': " + e.getMessage());
            return false;
        }
    }

    /**
     * Lists the content types a user can write to, sorted by name, for a selector that must not
     * offer types the user can only read (#37896: Content Drive's CSV import). Permissions are
     * resolved for the whole list in one round-trip, rather than once per type.
     *
     * @param user    the user whose WRITE permission decides the list
     * @param filter  text the name or variable must contain, ignoring case, or {@code null} for all
     * @param exclude variables of content types to leave out, compared ignoring case; may be empty
     * @return the matching content types, never {@code null}
     * @throws DotDataException     if the content types or their permissions can't be read
     * @throws DotSecurityException if the user can't list content types
     */
    public List<ContentTypeSummaryView> getWritableContentTypes(final User user, final String filter,
            final Collection<String> exclude) throws DotDataException, DotSecurityException {
        final String search = UtilMethods.isSet(filter) ? filter.trim().toLowerCase() : null;
        final Set<String> excluded = exclude.stream()
                .map(String::toLowerCase).collect(Collectors.toSet());
        final List<ContentType> types = APILocator.getContentTypeAPI(user, false).findAll();
        return APILocator.getPermissionAPI()
                .filterCollection(types, PermissionAPI.PERMISSION_WRITE, user, false)
                .stream()
                .filter(type -> !excluded.contains(type.variable().toLowerCase()))
                .filter(type -> search == null
                        || type.name().toLowerCase().contains(search)
                        || type.variable().toLowerCase().contains(search))
                .sorted(Comparator.comparing(ContentType::name, String.CASE_INSENSITIVE_ORDER))
                .map(type -> new ContentTypeSummaryView(type.id(), type.variable(), type.name(),
                        type.baseType().name(), type.icon()))
                .collect(Collectors.toList());
    }

    /**
     * Lists the base types that have at least one non-system content type the user can read: the
     * ones a "new content" menu can offer without leading to an empty list of types (#38089,
     * Content Drive's New menu). The content types are listed without a permission check and
     * then filtered for the user in one batch, since listing them as the user would check each
     * type on its own. Only base types this server offers are returned, in the order
     * {@link #getBaseContentTypeNames(Locale)} lists them, so Form and Persona appear only on a
     * Standard or Enterprise license.
     *
     * @param user the {@link User} whose READ permission decides the list
     * @return the base type names, possibly empty, never {@code null}
     * @throws DotDataException     if the content types or their permissions can't be read
     * @throws DotSecurityException if the user's permissions can't be checked
     * @throws LanguageException    if the base type labels can't be read
     */
    public List<String> getAvailableBaseTypes(final User user)
            throws DotDataException, DotSecurityException, LanguageException {
        final List<ContentType> types =
                APILocator.getContentTypeAPI(APILocator.systemUser(), false).findAll();
        final Set<String> readable = APILocator.getPermissionAPI()
                .filterCollection(types, PermissionAPI.PERMISSION_READ, user, false)
                .stream()
                .filter(type -> !type.system())
                .map(type -> type.baseType().name())
                .collect(Collectors.toSet());
        return this.getBaseContentTypeNames(Locale.getDefault()).keySet().stream()
                .filter(readable::contains)
                .collect(Collectors.toList());
    }
}

package com.dotmarketing.portlets.contentlet.transform.strategy;

import com.dotcms.api.APIProvider;
import com.dotcms.api.vtl.model.DotJSON;
import com.dotcms.api.web.HttpServletRequestImpersonator;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.api.web.HttpServletResponseThreadLocal;
import com.dotcms.contenttype.model.field.ConstantField;
import com.dotcms.contenttype.model.field.CustomField;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.StoryBlockField;
import com.dotcms.contenttype.model.field.TextAreaField;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.field.WysiwygField;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.rendering.velocity.WidgetRenderer;
import com.dotcms.rendering.velocity.services.VelocityResourceKey;
import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.rendering.velocity.viewtools.RestrictedViewToolAccess;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.htmlpageasset.business.render.ContainerRenderedBuilder;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import java.io.StringWriter;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.velocity.tools.view.context.ChainedContext;

/**
 * Class intended to collect the {@link Field}s that are velocity renderable and present them in their
 * rendered form in the content map
 */
public class RenderFieldStrategy extends AbstractTransformStrategy<Contentlet> {

    /**
     * Regular constructor takes a toolbox
     * @param toolBox
     */
    public RenderFieldStrategy(final APIProvider toolBox) {
        super(toolBox);
    }

    /**
     * Replaces every Velocity-renderable field of the content map with the text its value produces
     * when evaluated as Velocity. A widget whose field values must stay as text is returned
     * untouched, so the map carries the same literal values the widget endpoint returns.
     *
     * @param contentlet the {@link Contentlet} being transformed
     * @param map the content map built so far, modified in place
     * @param options the options the caller asked the transformer for
     * @param user the {@link User} the transformation runs for
     * @return the content map, with the renderable fields rendered unless the widget rule says otherwise
     */
    @Override
    protected Map<String, Object> transform(final Contentlet contentlet,
    final Map<String, Object> map, final Set<TransformOptions> options, final User user) {

        final ContentType contentType = contentlet.getContentType();
        final List<Field> rederableFields = contentType.fields().stream()
                .filter(RenderFieldStrategy::isFieldRenderable).collect(Collectors.toList());

        final HttpServletRequestImpersonator impersonator = HttpServletRequestImpersonator.newInstance();
        // Resolved once here rather than per field: it reads the widget's last modifier
        final boolean renderVelocity = rendersFieldValues(contentlet);

        if (UtilMethods.isSet(rederableFields)) {
            rederableFields.forEach(field ->
                    map.put(field.variable(),
                            renderFieldValue(impersonator.request(),
                                    HttpServletResponseThreadLocal.INSTANCE.getResponse(),
                                    RenderFieldStrategy.getFieldValue(contentlet, field), contentlet,
                                    field.variable(), renderVelocity)));
        }

        return map;
    }

    /**
     * Decides whether a contentlet's field values may be evaluated as Velocity. Only widgets are
     * restricted: their field values run exactly when {@link WidgetRenderer} would evaluate them,
     * which keeps every caller that renders a field telling the same story about the same widget.
     * Every other content type renders as it always has.
     *
     * @param contentlet the {@link Contentlet} whose field is about to be rendered
     * @return {@code true} when the field values may be evaluated
     */
    public static boolean rendersFieldValues(final Contentlet contentlet) {
        final ContentType contentType = null == contentlet ? null : contentlet.getContentType();
        if (null == contentType || BaseContentType.WIDGET != contentType.baseType()) {
            return true;
        }
        if (WidgetRenderer.getInstance().rendersFieldVelocity(contentlet)) {
            return true;
        }
        Logger.debug(RenderFieldStrategy.class.getName(), () -> String.format(
                "Widget %s: field values left as text, widget field scripting is off for this widget",
                contentlet.getIdentifier()));
        return false;
    }

    private static String getFieldValue(final Contentlet contentlet, final Field field) {
        String fieldValue = (String) contentlet.get(field.variable());

        if(!UtilMethods.isSet(fieldValue)) {
            // null value - maybe a constant field
            if(field instanceof ConstantField) {
                fieldValue = field.values();
            } else {
                fieldValue = field.defaultValue();
            }
        }

        return fieldValue;
    }


    public static boolean isFieldRenderable(final Field field) {
        return field instanceof WysiwygField || field instanceof TextField ||
                field instanceof TextAreaField || field instanceof CustomField
                || field instanceof ConstantField || field instanceof StoryBlockField;
    }

    /**
     * Evaluates the content's Velocity and returns what it put in {@code $dotJSON}. The code cannot
     * change any content, site, container or template object, even inside a workflow action's
     * editing scope (see {@link TemplateEditableObject}).
     *
     * @param request the current request, or {@code null} for the one bound to the thread
     * @param response the current response, or {@code null} for the one bound to the thread
     * @param fieldValue the raw field value; nothing is evaluated when it is empty
     * @param contentlet the {@link Contentlet} whose Velocity is evaluated
     * @param fieldVar the field's variable name, which also tells whether the value is stored on
     *                 the content type, and then runs with no author (see {@link #codeAuthorOf})
     * @return the {@code $dotJSON} map, an empty map when nothing was put in it, or {@code null}
     *         when there is no value or no request and response
     */
    public static Object parseAsJSON(HttpServletRequest request,
            HttpServletResponse response, final String fieldValue,
            final Contentlet contentlet, final String fieldVar) {
        if(!UtilMethods.isSet(fieldValue)) return null;

        request = request == null ? HttpServletRequestThreadLocal.INSTANCE.getRequest()
                : request;

        response = response == null ? HttpServletResponseThreadLocal.INSTANCE.getResponse()
                : response;

        if(request==null || response==null) return null;

        final org.apache.velocity.context.Context context = (request!=null && response!=null)
                ? VelocityUtil.getInstance().getContext(request, response)
                : VelocityUtil.getBasicContext();

        final Language lang = WebAPILocator.getLanguageWebAPI().getLanguage(request);
        final PageMode pageMode = PageMode.get(request);

        final String author = codeAuthorOf(contentlet, fieldVar);
        final Map<String, Object> removedTools = restrictViewToolsFor(context, author);
        final Object previousAuthor = RestrictedViewToolAccess.announceRenderingAuthor(request,
                author);
        try {
            context.put("content", contentlet);
            context.put("contentlet", contentlet);
            context.put("dotJSON", new DotJSON());

            final VelocityResourceKey key = new VelocityResourceKey(contentlet, pageMode, lang.getId());
            try {
                // Merged with nothing editable (see VelocityUtil.mergeTemplate)
                VelocityUtil.mergeTemplate(key.path, context);
            } catch (Exception e) {
                Logger.warn(ContainerRenderedBuilder.class, e.getMessage());
            }
        } finally {
            restoreViewTools(context, removedTools);
            RestrictedViewToolAccess.restoreRenderingAuthor(request, previousAuthor);
        }

        final DotJSON dotJSON = (DotJSON) context.get("dotJSON");

        return UtilMethods.isSet(dotJSON) ? dotJSON.getMap() : Collections.emptyMap();
    }

    /**
     * Returns the text a field value produces when evaluated as Velocity, with the view tools the
     * value's author may use (see {@link #codeAuthorOf}), or the value itself when this
     * contentlet's field values must not be evaluated.
     *
     * @param request the current request, used to build the Velocity context
     * @param response the current response, used to build the Velocity context
     * @param fieldValue the raw field value
     * @param contentlet the {@link Contentlet} the value belongs to
     * @param fieldVar the field's variable name, which also tells whether the value is stored on
     *                 the content type
     * @return the rendered value, the {@code $dotJSON} map the value produced, or the raw value
     */
    public static Object renderFieldValue(final HttpServletRequest request,
            final HttpServletResponse response, final String fieldValue,
            final Contentlet contentlet, final String fieldVar) {
        return renderFieldValue(request, response, fieldValue, contentlet, fieldVar,
                rendersFieldValues(contentlet));
    }

    /**
     * Same as {@link #renderFieldValue(HttpServletRequest, HttpServletResponse, String, Contentlet,
     * String)} for a caller that already resolved the rule, so a whole content map costs one
     * lookup instead of one per field. The value cannot change any content, site, container or
     * template object, even inside a workflow action's editing scope (see
     * {@link TemplateEditableObject}).
     *
     * @param request the current request, used to build the Velocity context
     * @param response the current response, used to build the Velocity context
     * @param fieldValue the raw field value
     * @param contentlet the {@link Contentlet} the value belongs to
     * @param fieldVar the field's variable name, which also tells whether the value is stored on the
     *                 content type
     * @param renderVelocity {@code false} to return the value as it is stored
     * @return the rendered value, the {@code $dotJSON} map the value produced, or the raw value
     */
    static Object renderFieldValue(final HttpServletRequest request,
            final HttpServletResponse response, final String fieldValue,
            final Contentlet contentlet, final String fieldVar, final boolean renderVelocity) {
        if(!UtilMethods.isSet(fieldValue)) return null;

        if (!renderVelocity) {
            return fieldValue;
        }

        final org.apache.velocity.context.Context context = (request!=null && response!=null)
                ? VelocityUtil.getInstance().getContext(request, response)
                : VelocityUtil.getBasicContext();

        final StringWriter evalResult = new StringWriter();
        final String author = codeAuthorOf(contentlet, fieldVar);
        final Map<String, Object> removedTools = restrictViewToolsFor(context, author);
        final Object previousAuthor = RestrictedViewToolAccess.announceRenderingAuthor(request,
                author);
        try {
            context.put("content", contentlet);
            context.put("contentlet", contentlet);
            context.put("dotJSON", new DotJSON());

            // The value was written by whoever edited the content, not by a workflow action that may be rendering it
            try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
                Try.runRunnable(()-> com.dotmarketing.util.VelocityUtil
                        .getEngine()
                        .evaluate(context, evalResult, "", fieldValue)).onFailure((error)->
                        Logger.warnAndDebug(RenderFieldStrategy.class, "Unable to render velocity in field: "
                                + fieldVar, error)
                );
            }
        } finally {
            restoreViewTools(context, removedTools);
            RestrictedViewToolAccess.restoreRenderingAuthor(request, previousAuthor);
        }

        final DotJSON dotJSON = (DotJSON) context.get("dotJSON");

        return UtilMethods.isSet(evalResult.toString())
                ? dotJSON.size() > 0
                    ? dotJSON.getMap() : evalResult.toString()
                : fieldValue;
    }

    /**
     * Names the user who wrote a field value that is about to be evaluated as Velocity.
     *
     * <p>The value of a constant field is stored on the content type, not on the content, and so
     * is the default value a field shows when the content holds none. The user who saved the
     * content did not write either, and whoever edited the type cannot be told apart: nobody is
     * named, and the value runs as code no particular user wrote. A value the content holds in a
     * field of its own is credited to the user who last saved the content, and so is a value for
     * a variable that is not a field of the content's type.
     *
     * @param contentlet the content the value belongs to, may be {@code null}
     * @param fieldVar   the variable of the field the value comes from
     *
     * @return the ID of the user to credit, or {@code null} when nobody can be named
     */
    static String codeAuthorOf(final Contentlet contentlet, final String fieldVar) {
        if (null == contentlet) {
            return null;
        }
        final ContentType contentType = Try.of(contentlet::getContentType).getOrNull();
        final Field field = null == contentType || null == contentType.fields() ? null
                : contentType.fields().stream()
                        .filter(candidate -> candidate.variable().equals(fieldVar))
                        .findFirst().orElse(null);
        if (null == field) {
            return contentlet.getModUser();
        }
        final Object ownValue = Try.of(() -> contentlet.get(fieldVar)).getOrNull();
        // the same test getFieldValue applies before it falls back to the type's default value
        final boolean holdsOwnValue = ownValue instanceof String
                ? UtilMethods.isSet((String) ownValue)
                : null != ownValue;
        final boolean storedOnType = field instanceof ConstantField || !holdsOwnValue;
        return storedOnType ? null : contentlet.getModUser();
    }

    /**
     * Removes the view tools listed in
     * {@link RestrictedViewToolAccess#RESTRICTED_TOOLS_PROPERTY} from the context unless the user
     * that last modified the content is allowed to use them. The user of the request plays no
     * part: what the content's code may do depends on who wrote it, not on who reads it.
     *
     * @param context    the Velocity context about to render the content
     * @param contentlet the {@link Contentlet} whose code is about to be rendered
     *
     * @return the tools that were removed, by key, so that {@link #restoreViewTools} can put
     * them back once the content is rendered; empty when nothing was removed
     */
    static Map<String, Object> restrictViewTools(final org.apache.velocity.context.Context context,
            final Contentlet contentlet) {
        return restrictViewToolsFor(context, null != contentlet ? contentlet.getModUser() : null);
    }

    /**
     * Removes the view tools listed in
     * {@link RestrictedViewToolAccess#RESTRICTED_TOOLS_PROPERTY} from the context unless the given
     * user, the author of the code about to be rendered, is allowed to use them.
     *
     * @param context  the Velocity context about to render the code
     * @param authorId ID of the user who wrote the code, or {@code null} when nobody can be named
     *
     * @return the tools that were removed, by key, so that {@link #restoreViewTools} can put
     * them back once the code is rendered; empty when nothing was removed
     */
    static Map<String, Object> restrictViewToolsFor(final org.apache.velocity.context.Context context,
            final String authorId) {
        if (!(context instanceof ChainedContext)) {
            return Map.of();
        }
        if (UtilMethods.isSet(authorId) && RestrictedViewToolAccess.userIdHasAccess(authorId)) {
            return Map.of();
        }
        final ChainedContext chainedContext = (ChainedContext) context;
        final Map<String, Object> removed = new HashMap<>();
        for (final String key : RestrictedViewToolAccess.restrictedToolKeys()) {
            final Object tool = chainedContext.removeTool(key);
            if (null != tool) {
                removed.put(key, tool);
            }
        }
        return removed;
    }

    /**
     * Puts back the tools removed by {@link #restrictViewTools}. The context may be shared by
     * the rest of the request (for example a page in preview mode), so one field's restrictions
     * must not outlive its rendering.
     *
     * @param context the Velocity context the tools were removed from
     * @param tools   the removed tools, by key
     */
    static void restoreViewTools(final org.apache.velocity.context.Context context,
            final Map<String, Object> tools) {
        if (context instanceof ChainedContext && null != tools) {
            tools.forEach(((ChainedContext) context)::putTool);
        }
    }
}

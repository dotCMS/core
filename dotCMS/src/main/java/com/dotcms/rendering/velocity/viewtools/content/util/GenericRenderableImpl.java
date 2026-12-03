package com.dotcms.rendering.velocity.viewtools.content.util;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.api.web.HttpServletResponseThreadLocal;
import com.dotcms.mock.request.FakeHttpRequest;
import com.dotcms.mock.response.BaseResponse;
import com.dotcms.rendering.velocity.viewtools.content.Renderable;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.HostUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.VelocityUtil;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.Tuple;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.function.Supplier;
import org.apache.velocity.context.Context;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import com.dotmarketing.util.json.JSONObject;

import java.io.File;
import java.io.StringWriter;

/**
 * Generic render for items based on a type.
 * It is controlled by convention, basically the component has base default template, it concat the type as a vtl in order to find the resource
 * Also, users can pass their own base path, in case the item render velocity template does not exists will fallbacks to the default one.
 * @author jsanca
 */
class GenericRenderableImpl implements Renderable { 

    private final String defaultPath;
    private final String defaultTemplateName;
    private final Object item;
    private final String type;
    private final Context externalContext;

    public GenericRenderableImpl(final String defaultPath, final String templateName,
                                 final Object item, final String type, final Context context) {

        this.defaultPath     = defaultPath;
        this.defaultTemplateName = templateName;
        this.item            = item;
        this.type            = type;
        this.externalContext = context;
    }

    @Override
    public String toHtml() {

        try {

            final Context context = resolveRenderContext(this::defaultHostName);
            context.put("item", item);

            final String template = this.existsInFileSystem(this.defaultPath + type + ".vtl")?
                    this.defaultPath + type + ".vtl": this.defaultPath + defaultTemplateName;
            return VelocityUtil.getInstance().mergeTemplate(template, context);
        } catch (Exception e) {

            Logger.error(this, e.getMessage(), e);
            throw new DotRuntimeException(e);
        }
    }

    private boolean existsInFileSystem(final String filePath) {
        return Files.exists(Paths.get(VelocityUtil.getVelocityRootPath(),filePath));
    }

    /**
     * Resolves the Velocity context used to render this block.
     * <p>
     * When the caller supplied an external context it is used as-is. Otherwise we prefer the real
     * request/response bound to the current thread - so host resolution and request-scoped velocity
     * tools behave correctly in multi-host environments - and only fall back to a mock request
     * (bound to {@code fallbackHostName}) when no request is bound to the thread, e.g. programmatic
     * or background rendering. {@code fallbackHostName} is a supplier so the (potentially remote)
     * default-host lookup is skipped whenever a real request is available.
     *
     * @param fallbackHostNameSupplier provides the host name for the mock request fallback
     * @return the Velocity context to render with
     */
    private Context resolveRenderContext(final Supplier<String> fallbackHostNameSupplier) {

        if (null != externalContext) {
            return externalContext;
        }

        final HttpServletRequest request = null != HttpServletRequestThreadLocal.INSTANCE.getRequest()
                ? HttpServletRequestThreadLocal.INSTANCE.getRequest()
                : new FakeHttpRequest(fallbackHostNameSupplier.get(), null).request();
        final HttpServletResponse response = null != HttpServletResponseThreadLocal.INSTANCE.getResponse()
                ? HttpServletResponseThreadLocal.INSTANCE.getResponse()
                : new BaseResponse().response();
        return VelocityUtil.getInstance().getContext(request, response);
    }

    /**
     * Best-effort default host name, used only to build the mock request when no real request is
     * bound to the thread.
     */
    private String defaultHostName() {
        final Host host = Try.of(() -> APILocator.getHostAPI().findDefaultHost(
                APILocator.systemUser(), false)).getOrNull();
        return null != host ? host.getHostname() : "dotcms.com";
    }

    private Tuple2<Boolean, String> existsFile (final String path, final Host host, final User user)  {

        final Tuple2<Boolean, String> notFoundResult =  Tuple.of(false, null);

        Logger.debug(this, ()-> "host: " + host.getHostname() + ", type: " + type);
        Logger.debug(this, ()-> "item: " + item.toString());
        try {

            Folder folder = APILocator.getFolderAPI().findFolderByPath(path, host, user, false);
            String contentType = StringPool.BLANK;

            if ("dotContent".equalsIgnoreCase(this.type) && this.item instanceof JSONObject) {

                if (JSONObject.class.cast(this.item).has("attrs")) {

                    final JSONObject attrs = JSONObject.class.cast(this.item).getJSONObject("attrs");
                    if (attrs.has("data")) {

                        final JSONObject data = attrs.getJSONObject("data");
                        if (data.has("contentType")) {

                            contentType = StringPool.DASH + data.getString("contentType");
                        }
                    }
                }
            }

            // this one is just the type.vtl
            final String fileNameType = type + ".vtl";
            // this one would be when there is a cotentlet aka dotContent to check if exists the content type implement
            final String fileNameContentType = type + contentType + ".vtl";

            Logger.debug(this, ()-> "fileNameType: " + fileNameType + ", fileNameContentType: " + fileNameContentType);
             if(null != folder && null != folder.getIdentifier()) {

                 if(APILocator.getFileAssetAPI().fileNameExists(host, folder, fileNameContentType)) {

                     return Tuple.of(true, fileNameContentType);
                 }

                 if (APILocator.getFileAssetAPI().fileNameExists(host, folder, fileNameType)){

                     return Tuple.of(true, fileNameType);
                 }
             }
        } catch (Exception  e) {

            return notFoundResult;
        }

        return notFoundResult;
    }

    @Override
    public String toHtml(final String baseTemplatePath) {

        try {

            final User user = APILocator.systemUser();
            final Tuple2<String, Host> hostPathTuple = resolveHost(baseTemplatePath, user);
            final Host host = hostPathTuple._2();
            final String relativePath = hostPathTuple._1();
            final Tuple2<Boolean, String> existFileResult = existsFile(relativePath, host, user);
            Logger.debug(this, ()-> "Checking if exists the path: " + relativePath + ", existFileResult: "
                    + existFileResult._1() + ", " + existFileResult._2());

            final Context context = resolveRenderContext(host::getHostname);

            // Expose a render helper so blocks nested inside container blocks (e.g. gridBlock)
            // resolve their custom renders the same way top-level blocks do. The recursive render
            // macro in static/storyblock/render.vtl uses it for dotContent/dotImage/dotVideo nodes.
            // baseTemplatePath is constant for the whole tree, so a single helper is shared across
            // the recursion - only create one if the context does not already carry it.
            if (null == context.get(StoryBlockRenderHelper.CONTEXT_KEY)) {
                context.put(StoryBlockRenderHelper.CONTEXT_KEY, new StoryBlockRenderHelper(baseTemplatePath, context));
            }

            // The Velocity context is shared across nested renders, so snapshot $item and restore it
            // afterwards. Otherwise $item would leak the last nested node's value back to the caller.
            final Object previousItem = context.get("item");
            context.put("item", item);
            try {
                if (existFileResult._1()) {

                    return renderCustomTemplate(baseTemplatePath + existFileResult._2(), context);
                }

                // No custom template for this block: render the default one, keeping the helper in
                // context so any nested blocks can still resolve their own custom renders.
                final String defaultTemplate = this.existsInFileSystem(this.defaultPath + type + ".vtl")
                        ? this.defaultPath + type + ".vtl"
                        : this.defaultPath + defaultTemplateName;
                return VelocityUtil.getInstance().mergeTemplate(defaultTemplate, context);
            } finally {
                if (null == previousItem) {
                    context.remove("item");
                } else {
                    context.put("item", previousItem);
                }
            }
        } catch (DotStateException | DotDataException | DotSecurityException e) {

            Logger.error(this, e.getMessage(), e);
            return this.toHtml();
        } catch (Exception e) {

            Logger.error(this, e.getMessage(), e);
            throw new DotRuntimeException(e);
        }
    }

    /**
     * Renders a site's custom {@code .vtl} renderer for this block with {@code #dotParse}, as the file it is: it keeps
     * the caller's scope, as any {@code .vtl} file does, so inside a workflow action it can change the content the
     * action processes. {@code parseVelocity} is for stored code and would make it read-only. An error is logged and
     * what rendered before it is returned, as {@code parseVelocity} did.
     *
     * @param templatePath the renderer's path, with its site
     * @param context the context to render with
     * @return the rendered block
     */
    private String renderCustomTemplate(final String templatePath, final Context context) {

        final String customTemplate = String.format("#dotParse(\"%s\")", templatePath);
        Logger.debug(this, ()-> "Using the customTemplate: " + customTemplate);
        final StringWriter writer = new StringWriter();
        try {
            VelocityUtil.getEngine().evaluate(context, writer, templatePath, customTemplate);
        } catch (Exception e) {
            Logger.error(this, e.getMessage(), e);
        }
        return writer.toString();
    }

    private Tuple2<String, Host>  resolveHost(final String baseTemplatePath, final User user) throws DotSecurityException, DotDataException {

        final Tuple2<String, Host> hostPathTuple = Try.of(()-> HostUtil.splitPathHost(baseTemplatePath, user,
                StringPool.FORWARD_SLASH)).get();
        return hostPathTuple._2() == null?
                Tuple.of(hostPathTuple._1(), APILocator.getHostAPI().findDefaultHost(user, false)):
                hostPathTuple;
    }
}

package com.dotcms.rendering.velocity.directive;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.web.WebAPILocator;
import java.io.File;
import java.io.Serializable;
import java.io.Writer;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.StringTokenizer;
import javax.servlet.http.HttpServletRequest;
import org.apache.velocity.context.Context;
import org.apache.velocity.context.InternalContextAdapter;
import org.apache.velocity.exception.ResourceNotFoundException;
import com.dotcms.contenttype.model.type.DotAssetContentType;
import com.dotcms.contenttype.model.type.FileAssetContentType;
import com.dotcms.util.ConversionUtils;
import com.dotcms.uuid.shorty.ShortType;
import com.dotcms.uuid.shorty.ShortyId;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import com.liferay.util.Xss;
import io.vavr.Tuple;
import io.vavr.Tuple2;
import org.apache.velocity.runtime.parser.node.Node;


public class DotParse extends DotDirective {

    private final static String RENDER = "render";
    private static final long serialVersionUID = 1L;

    /**
     * One-shot context flag that suppresses the EDIT_MODE edit-control icon for a single
     * {@code #dotParse} include. When present (set to {@code true}) the icon for the very next
     * resolved file asset is skipped and the flag is immediately removed, so nested {@code #dotParse}
     * calls within the included template keep emitting their own icons. Used by the page render to
     * include the theme {@code template.vtl} shell without injecting a stray {@code vtl-file} control
     * before the document root.
     */
    static final String DONT_SHOW_THEME_TEMPLATE_ICON = "dontShowThemeTemplateIcon";

    private final String hostIndicator = "//";
    private final String EDIT_ICON =
                    "<div data-dot-object='vtl-file' data-dot-inode='%s' data-dot-url='%s' data-dot-path='%s' data-dot-can-read='%s' data-dot-can-edit='%s'></div>";

    @Override
    public final String getName() {

        return "dotParse";
    }


    private static final String CONTENT_LANGUAGE_ID = "_contentlanguageid";

    /**
     * In case than an upper component needs to overrides the language to get the version of the
     * content, you can use this method to do it in advance. note: the change will just affect the calls
     * to dotParse at request scope.
     *
     * @param request {@link HttpServletRequest}
     * @param identifier {@link String} contentlet identifier
     * @param languageId {@link Long} language identifier
     */
    public static void setContentLanguageId(final HttpServletRequest request, final String identifier, final long languageId) {

        final String contentLanguageId = identifier + CONTENT_LANGUAGE_ID;
        request.setAttribute(contentLanguageId, languageId);
    }

    private static long getContentLanguageId(final HttpServletRequest request, final String identifier,
                    final long defaultLanguageId) {

        final String contentLanguageId = identifier + CONTENT_LANGUAGE_ID;
        return null != request && null != request.getAttribute(contentLanguageId)
                        ? ConversionUtils.toLong(request.getAttribute(contentLanguageId), defaultLanguageId)
                        : defaultLanguageId;
    }


    /**
     * Finds the file or asset that a {@code #dotParse} names, in the version the page shows. While
     * the page is edited it also writes a marker with the file's name, its folder and what the user
     * may do with it, so that the editor can offer to open its code.
     *
     * @param context the Velocity {@link Context} of the page
     * @param writer where the page is written to
     * @param params the {@link User}, site, language and mode the page is rendered with
     * @param arguments the path of the file, optionally followed by how long to cache it
     * @return the path of the file on disk, or {@code null} when it has none
     */
    @Override
    String resolveTemplatePath(final Context context, final Writer writer, final RenderParams params, final String[] arguments) {


        final String templatePath = arguments[0];

        final User user = params.user;
        final HttpServletRequest request = (HttpServletRequest) context.get("request");


        try {
            Optional<Tuple2<Identifier, String>> optIdAndField = resolveDotAsset(params, templatePath);

            if (optIdAndField.isEmpty()) {
                optIdAndField = resolveFileAsset(params, templatePath);
            }


            if (optIdAndField.isEmpty()) {
                throwNotResourceNotFoundException(params, templatePath);
            }


            final Tuple2<Identifier, String> idAndField = optIdAndField.get();

            final long languageId = getContentLanguageId(request, idAndField._1.getId(), params.language.getId());

            // Verify if we found a resource with the given path
            if (null == idAndField._1 || !UtilMethods.isSet(idAndField._1.getId())) {

                throwNotResourceNotFoundException(params, templatePath);
            }

            final String currentVariantId = WebAPILocator.getVariantWebAPI().currentVariantId();

            Optional<ContentletVersionInfo> contentletVersionInfo =
                    APILocator.getVersionableAPI().getContentletVersionInfo(idAndField._1.getId(),
                            languageId, currentVariantId);

            if (contentletVersionInfo.isEmpty()) {
                contentletVersionInfo = APILocator.getVersionableAPI()
                        .getContentletVersionInfo(idAndField._1.getId(), languageId);
            }

            if (contentletVersionInfo.isEmpty()
                    || UtilMethods.isNotSet(contentletVersionInfo.get().getIdentifier())
                            || contentletVersionInfo.get().isDeleted()) {

                final long defaultLang = APILocator.getLanguageAPI().getDefaultLanguage().getId();
                if (defaultLang != languageId) {
                    contentletVersionInfo =
                                    APILocator.getVersionableAPI().getContentletVersionInfo(idAndField._1.getId(), defaultLang);
                }
            }

            if (contentletVersionInfo.isEmpty()
                    || UtilMethods.isNotSet(contentletVersionInfo.get().getIdentifier())) {
                throwNotResourceNotFoundException(params, templatePath);
            }

            // Prefer live inode in LIVE mode; fall back to working when no live version exists so
            // that a never-published file-asset (e.g. a theme template.vtl in the starter) still
            // renders rather than silently disappearing (which is the same behaviour as the legacy
            // #parse directive that served the working file from disk unconditionally).
            String inode = params.mode.showLive ? contentletVersionInfo.get().getLiveInode()
                                    : contentletVersionInfo.get().getWorkingInode();
            if (!UtilMethods.isSet(inode) && params.mode.showLive) {
                inode = contentletVersionInfo.get().getWorkingInode();
            }

            // We found the resource but not the version we are looking for
            if (!UtilMethods.isSet(inode)) {
                throwNotResourceNotFoundException(params, templatePath);
            }

            final boolean respectFrontEndRolesForVTL =
                            Config.getBooleanProperty("RESPECT_FRONTEND_ROLES_FOR_DOTPARSE", params.mode.respectAnonPerms);
            final Contentlet contentlet = APILocator.getContentletAPI().find(inode, APILocator.getUserAPI().getSystemUser(),
                            respectFrontEndRolesForVTL);
            final File fileToServe = contentlet.getBinary(idAndField._2);
            
            
            

            // One-shot suppression: the page render sets this flag for the theme template.vtl shell
            // so it is not wrapped in an edit-control icon. Consume it here so nested #dotParse calls
            // (html_head/header/footer) inside the theme still emit their own icons as before.
            final boolean dontShowThemeTemplateIcon = Boolean.TRUE.equals(context.get(DONT_SHOW_THEME_TEMPLATE_ICON));
            if (dontShowThemeTemplateIcon) {
                context.remove(DONT_SHOW_THEME_TEMPLATE_ICON);
            }

            // add the edit control if we have run through a page render
            if (!dontShowThemeTemplateIcon && !context.containsKey("dontShowIcon") && PageMode.EDIT_MODE == params.mode && context.containsKey("dotPageContent")) {
                final String editIcon = String.format(EDIT_ICON, contentlet.getInode(),
                                Xss.encodeForHTMLAttribute(idAndField._1.getAssetName()),
                                Xss.encodeForHTMLAttribute(idAndField._1.getParentPath()),
                                APILocator.getPermissionAPI().doesUserHavePermission(contentlet, PermissionAPI.PERMISSION_READ,
                                                user),
                                APILocator.getPermissionAPI().doesUserHavePermission(contentlet, PermissionAPI.PERMISSION_EDIT,
                                                user));
                writer.append(editIcon);
            }

            return UtilMethods.isSet(fileToServe) ? fileToServe.getAbsolutePath() : null;
        } catch (ResourceNotFoundException e) {
            Logger.warn(this.getClass(), " - unable to resolve " + templatePath + " getting this: " + e.getMessage());
            if (e.getStackTrace().length > 0) {
                Logger.warn(this.getClass(), " - at " + e.getStackTrace()[0]);
            }
            throw e;
        } catch (DotSecurityException e) {
            Logger.warn(this.getClass(), " - unable to resolve " + templatePath + " getting this: " + e.getMessage());
            if (e.getStackTrace().length > 0) {
                Logger.warn(this.getClass(), " - at " + e.getStackTrace()[0]);
            }
            throw new ResourceNotFoundException(e);
        } catch (Exception e) {
            Logger.warn(this.getClass(), " - unable to resolve " + templatePath + " getting this: " + e.getMessage());
            if (e.getStackTrace().length > 0) {
                Logger.warn(this.getClass(), " - at " + e.getStackTrace()[0]);
            }
            throw new DotStateException(e);
        }
    }

    private void throwNotResourceNotFoundException(final RenderParams params, final String templatePath) {
        final String errorMessage = String.format("Not found %s version of [%s]", params.mode, templatePath);
        throw new ResourceNotFoundException(errorMessage);
    }

    /**
     * Call after render the Template, it allow you to do something before the return of
     * the {@link DotDirective#render(InternalContextAdapter, Writer, Node)}
     *
     * @param render    Template content after render
     * @param arguments
     * @param context
     */
    void afterRender(final String render, String[] arguments, Context context) {
        if (arguments.length > 1) {
            try {
                int ttl = Integer.parseInt(arguments[1]);
                CacheLocator.getBlockDirectiveCache().add(getTTLCacheKey(arguments), Map.of(RENDER, render), Duration.ofSeconds(ttl));
            } catch (NumberFormatException e) {
                Logger.debug(this.getClass(), () -> "Invalid TTL value in dotParse: " + arguments[1]);
            }
        }
    }

    public Optional<String> getFromCache(final String[] arguments) {
        final  Map<String, Serializable> valueFromCache =
                CacheLocator.getBlockDirectiveCache().get(getTTLCacheKey(arguments));
        return UtilMethods.isSet(valueFromCache.get(RENDER)) ? Optional.of(valueFromCache.get(RENDER).toString()) :
                Optional.empty();
    }

    private String getTTLCacheKey(String[] arguments) {
        return getName() + "_" + arguments[0];
    }

    private Optional<Tuple2<Identifier, String>> resolveDotAsset(final RenderParams params,
                    final String templatePath) throws DotDataException, DotSecurityException {

        // if we have a dotAsset
        if (!templatePath.startsWith("/dA")) {
            return Optional.empty();
        }

        final StringTokenizer tokens = new StringTokenizer(templatePath, StringPool.FORWARD_SLASH);

        if (tokens.countTokens() < 2) {
            final String errorMessage = String.format("No resource found for [%s]", templatePath);
            throw new ResourceNotFoundException(errorMessage);
        }

        tokens.nextToken();
        final String inodeOrIdentifier = tokens.nextToken();
        final String explicitFieldVar = tokens.hasMoreTokens() ? tokens.nextToken() : null;
        final Optional<ShortyId> shortOpt = APILocator.getShortyAPI().getShorty(inodeOrIdentifier);

        if (shortOpt.isEmpty()) {
            return Optional.empty();
        }

        final ShortyId shorty = shortOpt.get();
        final Optional<Contentlet> conOpt = (shorty.type == ShortType.IDENTIFIER)
                        ? APILocator.getContentletAPI().findContentletByIdentifierOrFallback(shorty.longId, params.mode.showLive,
                                        params.language.getId(), params.user, false)
                        : Optional.ofNullable(
                                        APILocator.getContentletAPI().find(shorty.longId, params.user, Config.getBooleanProperty("RESPECT_FRONTEND_ROLES_FOR_DOTPARSE", params.mode.respectAnonPerms)));

        if (conOpt.isEmpty()) {
            return Optional.empty();
        }

        final String defaultFieldVar = conOpt.get().getContentType() instanceof FileAssetContentType
                        ? FileAssetContentType.FILEASSET_FILEASSET_FIELD_VAR
                        : DotAssetContentType.ASSET_FIELD_VAR;
        final String fieldVar = (explicitFieldVar != null) ? explicitFieldVar : defaultFieldVar;

        final Identifier identifier = APILocator.getIdentifierAPI().find(conOpt.get().getIdentifier());
        return Optional.of(Tuple.of(identifier, fieldVar));
    }

    private Optional<Tuple2<Identifier, String>> resolveFileAsset(final RenderParams params,
                    String templatePath) throws DotDataException, DotSecurityException {
        final User user = params.user;
        Host host = params.currentHost;
        // if we have a host
        if (templatePath.startsWith(hostIndicator)) {
            templatePath = templatePath.substring(hostIndicator.length(), templatePath.length());
            final String hostName = templatePath.substring(0, templatePath.indexOf('/'));
            templatePath = templatePath.substring(templatePath.indexOf('/'), templatePath.length());
            host = APILocator.getHostAPI().resolveHostName(hostName, user, Config.getBooleanProperty("RESPECT_FRONTEND_ROLES_FOR_DOTPARSE", params.mode.respectAnonPerms));
        }


        final Identifier identifier = APILocator.getIdentifierAPI().find(host, templatePath);
        return Optional.of(Tuple.of(identifier, FileAssetAPI.BINARY_FIELD));
    }

}

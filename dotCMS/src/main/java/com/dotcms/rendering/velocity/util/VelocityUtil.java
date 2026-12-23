package com.dotcms.rendering.velocity.util;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.cost.RequestCost;
import com.dotcms.cost.RequestPrices.Price;
import com.dotcms.mock.request.FakeHttpRequest;
import com.dotcms.mock.response.BaseResponse;
import com.dotcms.rendering.velocity.directive.DotCacheDirective;
import com.dotcms.rendering.velocity.viewtools.VelocityRequestWrapper;
import com.dotcms.rendering.velocity.viewtools.content.ContentMap;
import com.dotcms.rendering.velocity.viewtools.content.ContentTool;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.rest.api.v1.container.ContainerResource;
import com.dotcms.visitor.domain.Visitor;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.languagesmanager.model.DisplayedLanguage;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.dotmarketing.util.*;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.util.PortalUtil;
import com.liferay.util.StringPool;
import com.liferay.util.SystemProperties;
import io.vavr.Lazy;
import io.vavr.control.Try;
import java.io.File;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.apache.velocity.Template;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.context.Context;
import org.apache.velocity.exception.ParseErrorException;
import org.apache.velocity.exception.ResourceNotFoundException;
import org.apache.velocity.tools.view.ToolboxManager;
import org.apache.velocity.tools.view.context.ChainedContext;
import org.apache.velocity.tools.view.servlet.ServletToolboxManager;

public class VelocityUtil {
    public final static String REFRESH="refresh";
    public final static String NO="no";
    public final static String DOTCACHE="dotcache";
    private static final Lazy<VelocityEngine> velocityEngine = Lazy.of(() -> {
        VelocityEngine engine = new VelocityEngine();
        try {
            engine.init(SystemProperties.getProperties());

            Logger.debug(VelocityUtil.class, () -> SystemProperties.getProperties().toString());
        } catch (Exception e) {
            Logger.error(VelocityUtil.class, e.getMessage(), e);
            throw new DotRuntimeException(e);
        }
        return engine;
    });
	private static Map<String, String> digitToLetter = new HashMap<>();

	static {
		digitToLetter.put("0", "zero");
		digitToLetter.put("1", "one");
		digitToLetter.put("2", "two");
		digitToLetter.put("3", "three");
		digitToLetter.put("4", "four");
		digitToLetter.put("5", "five");
		digitToLetter.put("6", "six");
		digitToLetter.put("7", "seven");
		digitToLetter.put("8", "eight");
		digitToLetter.put("9", "nine");
	}

    private static Lazy<com.dotcms.rendering.velocity.util.VelocityUtil> INSTANCE = Lazy.of(VelocityUtil::new);

	protected VelocityUtil(){}

	public static VelocityUtil getInstance() {
        return INSTANCE.get();
	}

	public static VelocityEngine getEngine(){
        return velocityEngine.get();
    }

	/**
	 * Changes $ and # to velocity escapes.  This is helps filter out velocity code injections.
	 * @param s 
	 * @return
	 */
	public static String cleanVelocity(String s) {
		if (s==null) {
			return null;
		}
		s=s.replace("$", "${esc.dollar}");
		s=s.replace("#", "${esc.hash}");
		return s;
	}


	/**
	 * Evaluates stored Velocity, such as a container's code for a content type that
	 * {@code $containerAPI.getStructureCode} renders, with the given context. The code cannot change any content,
	 * site, container or template object, nor a workflow's state, even inside a workflow action's editing scope (see
	 * {@link TemplateEditableObject}): it was written by whoever saved it, not by the workflow.
	 *
	 * @param velocityCode the Velocity to evaluate
	 * @param ctx the context to evaluate it with
	 * @return the rendered text; what was rendered before an error, which is logged
	 */
    @RequestCost(Price.VELOCITY_PARSE)
	public String parseVelocity(String velocityCode, Context ctx){
		VelocityEngine ve = VelocityUtil.getEngine();
		StringWriter stringWriter = new StringWriter();
		try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
		   ve.evaluate(ctx, stringWriter, "VelocityUtil:parseVelocity", velocityCode);
		}catch (Exception e) {
		Logger.error(this,e.getMessage(),e);
		}
		return stringWriter.toString(); 
		
	}

	/**
	 * Evaluates Velocity that dotCMS builds to render a file read by path, such as the {@code #dotParse} of a story
	 * block's custom {@code .vtl} renderer, under the file's name. Unlike {@link #parseVelocity(String, Context)} it
	 * opens no scope: the file keeps the caller's scope, as a {@code .vtl} file a template parses does, and
	 * {@code #dotParse} decides by the file it resolves to.
	 *
	 * @param velocityCode the Velocity that renders the file
	 * @param templateName the file's path, under which the code is evaluated
	 * @param ctx the context to evaluate it with
	 * @return the rendered text; what was rendered before an error, which is logged
	 */
	@RequestCost(Price.VELOCITY_PARSE)
	public String parseFileVelocity(final String velocityCode, final String templateName, final Context ctx) {
		final StringWriter stringWriter = new StringWriter();
		try {
			VelocityUtil.getEngine().evaluate(ctx, stringWriter, templateName, velocityCode);
		} catch (Exception e) {
			Logger.error(this, e.getMessage(), e);
		}
		return stringWriter.toString();
	}


	public static String convertToVelocityVariable(final String variable, boolean firstLetterUppercase){

		String variableToReturn = variable;

		// starts with number
		if(variableToReturn.matches("^\\d.*")) {
			variableToReturn = replaceStartingNumberWithWrittenNumber(variableToReturn);
		}

		// start with char different than "_A-Za-z"
		if(variableToReturn.matches("[^_A-Za-z].*")) {
			variableToReturn = variableToReturn.replaceAll("[^_0-9A-Za-z]", "_");
		}

		if(variableToReturn.matches("[a-zA-Z].*")) {
			variableToReturn = (firstLetterUppercase)
					? StringUtils.camelCaseUpper(variableToReturn)
					: StringUtils.camelCaseLower(variableToReturn);
		}

		return variableToReturn;
	}

	/**
	 * Replace invalid tokens on the parameter "contextTokenIdentifier"  by allowed tokens for the velocity context identifier
	 * For instance, the tokens / and : are not allowed, so they are replaced by -
	 *
	 * so if you need to add a key into the velocity context that might have invalid token, you can do
	 *
	 * velocityContext.put(VelocityUtil.escapeContextTokenIdentifier(myWeirdKey), value)
	 *
	 * @param contextTokenIdentifier String
	 * @return String
	 */
	public static String escapeContextTokenIdentifier(final String contextTokenIdentifier) {

		final String escapeToken = UtilMethods.isSet(contextTokenIdentifier)?
				org.apache.commons.lang3.StringUtils.replace(contextTokenIdentifier, StringPool.COLON, StringPool.DASH):StringPool.BLANK;

		return org.apache.commons.lang3.StringUtils.replace(escapeToken, StringPool.FORWARD_SLASH, StringPool.DASH);
	}

	@VisibleForTesting
	static String replaceStartingNumberWithWrittenNumber(final String string) {

		final String subString = string.substring(0, 1);

		if(!subString.matches("[0-9]")) {
			return string;
		}

		return digitToLetter.get(subString) + string.substring(1);

	}
	
	
	public static Boolean isNotAllowedVelocityVariableName(String variable){
		

		String [] notallwdvelvars={"inode","type", "modDate", "owner", "ownerCanRead", "ownerCanWrite", "ownerCanPublish",
				"modUser", "working", "live", "deleted", "locked","structureInode", "languageId", "permissions",
				"identifier", "conHost", "conFolder", "Host", "folder"}; 
		Boolean found=false;
		for(String notallowed : notallwdvelvars){
			 if(variable.equalsIgnoreCase(notallowed)){
				 found=true;
			 }
			
		}
		return found;
	}

	/**
	 * Returns a basic Velocity Context without any toolbox or request
	 * response, session objects;
	 * @return
	 */

	public static Context getBasicContext() {
		Context context = new VelocityContext();
		context.put("UtilMethods", new UtilMethods());
		context.put("PortletURLUtil", new PortletURLUtil());
		context.put("quote", "\"");
		context.put("pounds", "##");
		context.put("return", "\n");
		context.put("velocityContext", context);
		context.put("language", "1");
		context.put("InodeUtils", new InodeUtils());

		return context;
	}
	
	
	/**
	 * Gets creates Velocity context will all the toolbox, user, host, language and request stuff
	 * inside the map
	 * @param request
	 * @param response
	 * @return
	 *
	 * @deprecated Use the mockable version instead {@link VelocityUtil#getContext(HttpServletRequest, HttpServletResponse)}
	 */
	@Deprecated()
	public static ChainedContext getWebContext(HttpServletRequest request, HttpServletResponse response) {
		return getWebContext(getBasicContext(), request, response);
	}

	public ChainedContext getContext(final HttpServletRequest request, final HttpServletResponse response) {
		return getWebContext(getBasicContext(), request, response);
	}
	
  /**
   * This will return a velocity context for workflow actionlet.
   * It will mock a Request and Response and then use
   */
  @RequestCost(Price.VELOCITY_BUILD_CONTEXT)
  public Context getWorkflowContext(final WorkflowProcessor processor) {
    
    final Contentlet contentlet = processor.getContentlet();
    final ContentType contentType = contentlet.getContentType();
    final Host host =  Try
        .of(() -> Host.SYSTEM_HOST.equals(contentlet.getHost()) || null == contentlet.getHost() 
        ? APILocator.getHostAPI().findDefaultHost(APILocator.systemUser(), false)
            : APILocator.getHostAPI().find(contentlet.getHost(), APILocator.systemUser(), false))
        .getOrElse(APILocator.systemHost());
    
    final HttpServletRequest requestProxy= (HttpServletRequestThreadLocal.INSTANCE.getRequest() != null) ? HttpServletRequestThreadLocal.INSTANCE.getRequest()
        : new FakeHttpRequest(host.getHostname(), null).request();
    
    
    
    
    final HttpServletResponse responseProxy = new BaseResponse().response();


    
    
    Context context = getWebContext(VelocityUtil.getBasicContext(), requestProxy, responseProxy);
    context.put("host", host);
    context.put("contentType", contentType);
    context.put("host_id", host.getIdentifier());
    context.put("user", processor.getUser());
    context.put("company", workflowCompany());
    context.put("workflow", processor);
    context.put("actionName", processor.getAction().getName());
    context.put("stepName", processor.getStep().getName());
    context.put("stepId", processor.getStep().getId());
    context.put("nextAssign", processor.getNextAssign().getName());
    context.put("workflowMessage", processor.getWorkflowMessage());
    context.put("nextStepResolved", processor.getNextStep().isResolved());
    context.put("nextStepId", processor.getNextStep().getId());
    context.put("nextStepName", processor.getNextStep().getName());
    context.put("ipAddress", requestProxy.getRemoteAddr());
    
    // set the link to the contentlet
    if(UtilMethods.isSet(contentlet.getInode())) {
      final Company company = APILocator.getCompanyAPI().getDefaultCompany();
      if(UtilMethods.isSet(contentlet.getInode())) {
        context.put("linkToContent", company.getPortalURL() + "/dotAdmin/#/c/content/" + contentlet.getInode());
      }
    }
    
    
    
    
    if (UtilMethods.isSet(processor.getTask())) {
      context.put("workflowTask", processor.getTask());
      context.put("workflowTaskTitle",
          UtilMethods.isSet(processor.getTask().getTitle()) ? processor.getTask().getTitle() : processor.getContentlet().getTitle());
      context.put("modDate", UtilMethods.detached(processor.getTask().getModDate()));
    } else {
      context.put("workflowTaskTitle", processor.getContentlet().getTitle());
      context.put("modDate", UtilMethods.detached(processor.getContentlet().getModDate()));
    }
    context.put("contentTypeName", processor.getContentlet().getContentType().name());
    context.put("content", contentlet);
    context.put("contentlet", contentlet);
    context.put("contentMap", new ContentMap(contentlet, processor.getUser(),PageMode.PREVIEW_MODE,host,context));
    return context;
   }
 

  /**
   * Returns the company that workflow sub-action parameters see as {@code $company}: a new copy of the default
   * company, without its key. Sub-action parameters are written by workflow editors and the key is only for server
   * code. Each context gets its own copy, so a parameter that changes {@code $company} changes neither the cached
   * default company nor the {@code $company} of any other context.
   *
   * @return a copy of the default {@link Company} with no key
   */
  private static Company workflowCompany() {
    final Company company = (Company) APILocator.getCompanyAPI().getDefaultCompany().clone();
    company.setKey(null);
    return company;
  }

  public ChainedContext getWorkflowContext(final HttpServletRequest request, final HttpServletResponse response,
      final WorkflowProcessor processor) {

    return getWebContext(getBasicContext(), request, response);
  }

    /**
     * Builds a Velocity context for the request, including its host, user, and language.
     *
     * @param ctx the base context, or null to use the basic context
     * @param requestIn the request being rendered
     * @param response the response available to templates
     * @return the Velocity context for the request
     */
    @RequestCost(Price.VELOCITY_BUILD_CONTEXT)
	public static ChainedContext getWebContext(Context ctx, final HttpServletRequest requestIn, HttpServletResponse response) {


        final VelocityRequestWrapper request = VelocityRequestWrapper.wrapVelocityRequest(requestIn );


        if ( request.getAttribute( com.dotcms.rendering.velocity.Constants.VELOCITY_CONTEXT ) != null && request.getAttribute( com.dotcms.rendering.velocity.Constants.VELOCITY_CONTEXT ) instanceof ChainedContext ) {
            return (ChainedContext) request.getAttribute( com.dotcms.rendering.velocity.Constants.VELOCITY_CONTEXT  );
        } 
        
        if ( request.getAttribute( "User-Agent" ) != null && request.getAttribute( "User-Agent" ).equals( Constants.USER_AGENT_DOTCMS_BROWSER ) ) {
            request.setCustomUserAgentHeader( Constants.USER_AGENT_DOTCMS_BROWSER );
        }
        
        final ChainedContext context = new ChainedContext( ctx== null ? getBasicContext() : ctx , getEngine(), request, response );
    
        
        // template code gets the Context methods only, not the full request behind them
        context.put("context", context.templateContext());

		/*
		 * if we have a toolbox manager, get a toolbox from it See
		 * /WEB-INF/toolbox.xml
		 */
		
		context.setToolbox(getToolboxManager().getToolboxContext(context));

        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(WebKeys.REDIRECT_AFTER_LOGIN);
        }
        if (request != null && request.getAttribute(WebKeys.WIKI_CONTENTLET) != null) {
            final String urlMapId = (request.getAttribute(WebKeys.WIKI_CONTENTLET_INODE) != null)
                    ? (String) request.getAttribute(WebKeys.WIKI_CONTENTLET_INODE)
                    : (String) request.getAttribute(WebKeys.WIKI_CONTENTLET);
            ContentTool tool = new ContentTool();
            tool.init(context);
            ContentMap cMap = tool.find(urlMapId);
            context.put("URLMapContent", cMap);
            if (session != null && request.getAttribute(WebKeys.WIKI_CONTENTLET_URL) != null) {
                session.setAttribute(WebKeys.REDIRECT_AFTER_LOGIN, request.getAttribute(WebKeys.WIKI_CONTENTLET_URL));
            }
        }
		
		
		

		// put the list of languages on the page
		context.put("languages", getLanguages());
		
		// Fall back to the configured default without creating a session.
		final Object requestLanguage = request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE);
		final Object language = !UtilMethods.isSet(requestLanguage) && session != null
				? session.getAttribute(WebKeys.HTMLPAGE_LANGUAGE) : requestLanguage;
		context.put("language", UtilMethods.isSet(language)
				? language : String.valueOf(APILocator.getLanguageAPI().getDefaultLanguage().getId()));
		

		Host host= WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request);
		context.put("host", host);

		context.put("pdfExport", false);
        context.put("dotPageMode", PageMode.get(request));


		User user = PortalUtil.getUser(request);
		context.put("user", user);

		Optional<Visitor> visitor = APILocator.getVisitorAPI().getVisitor(request, false);
		if(visitor.isPresent()){
		    context.put("visitor", visitor.get());
		}
		
		return context;

	}

    @RequestCost(Price.VELOCITY_MERGE)
	public String  merge(final String templatePath, final Context ctx) {
		try {
			return mergeTemplate(templatePath, ctx);
		} catch (ResourceNotFoundException | ParseErrorException e) {
			Logger.error(ContainerResource.class, e.getMessage());
			throw e;
		} catch (Exception e) {
			Logger.error(ContainerResource.class, e.getMessage());
			throw new DotRuntimeException(e);
		}
	}

	/**
	 * Merges a Velocity resource, such as a field's value or a content item's generated template, with the context.
	 * A resource built from a stored object cannot change any content, site, container or template object, nor a
	 * workflow's state, even inside a workflow action's editing scope: it was written by whoever saved that object,
	 * not by the workflow. A file such as a {@code .vtl} keeps the caller's scope (see
	 * {@link TemplateEditableObject#openForResource(String)}).
	 *
	 * @param templatePath the resource's path
	 * @param ctx the context to merge with
	 * @return the merged text
	 * @throws ResourceNotFoundException if there is no resource at the path
	 * @throws ParseErrorException if the resource is not valid Velocity
	 * @throws Exception if the merge fails
	 *
	 * @deprecated Use the mockable version instead {@link VelocityUtil#merge(String, Context)}
	 */
    @RequestCost(Price.VELOCITY_MERGE)
	public static String mergeTemplate(String templatePath, Context ctx) throws ResourceNotFoundException, ParseErrorException, Exception{
		VelocityEngine ve = VelocityUtil.getEngine();
		Template template = null;
		StringWriter sw = new StringWriter();
		// Opened before loading too: a stored object's loader may evaluate its Velocity, such as a page's template body
		try (TemplateEditableObject ignored = TemplateEditableObject.openForResource(templatePath)) {
			template = ve.getTemplate(templatePath);
			template.merge(ctx, sw);
		}

		return sw.toString();
	}

    @RequestCost(Price.VELOCITY_MERGE)
	public static String eval(String velocity, Context ctx) throws ResourceNotFoundException, ParseErrorException, Exception{
		VelocityEngine ve = VelocityUtil.getEngine();
		StringWriter sw = new StringWriter();
		ve.evaluate(ctx, sw, "velocity eval", velocity);
		return sw.toString();
		
	}
	private static ToolboxManager toolboxManager=null;
    public static ToolboxManager getToolboxManager () {
        if ( toolboxManager == null ) {
            synchronized ( VelocityUtil.class ) {
                if ( toolboxManager == null ) {
                    toolboxManager = ServletToolboxManager.getInstance( Config.CONTEXT, Config.getStringProperty("TOOLBOX_MANAGER_PATH", "/WEB-INF/toolbox.xml"));
                }
            }

        }
        return toolboxManager;
    }
	

	private static List<Language> getLanguages(){
		return APILocator.getLanguageAPI().getLanguages();
	}
	

	
	   

    /**
     * This method tries to build a cache key based on information given in the request. Post
     * requests are ignored and will not be cached.
     *
     * @param request - The {@link HttpServletRequest} object.
     * @return The page cache key if the page can be cached. If it can't be cached or caching is not
     *         available, returns <code>null</code>.
     * @throws DotSecurityException
     * @throws DotDataException
     */
    public static boolean shouldPageCache(final HttpServletRequest request, final IHTMLPage page)
            throws DotDataException, DotSecurityException {

        if (page == null || page.getCacheTTL() < 1) {
            return false;
        }

		final User user = PortalUtil.getUser(request);
		if (null != user && PageMode.LIVE.equals(PageMode.get(request)) && LoginMode.BE.equals(LoginMode.get(request))) {
			return false;
		}

        // don't cache posts
        if (!"GET".equalsIgnoreCase(request.getMethod()) && !"HEAD".equalsIgnoreCase(request.getMethod()) ) {
            return false;
        }

        // nocache passed either as a session var, as a request var or as a
        // request attribute
        if (NO.equals(request.getParameter(DOTCACHE))
                || REFRESH.equals(request.getParameter(DOTCACHE))
                || NO.equals(request.getAttribute(DOTCACHE))
                || (request.getSession(false) != null && NO.equals(request.getSession(true).getAttribute(DOTCACHE)))
				|| (request.getSession(false) != null && REFRESH.equals(request.getSession(true).getAttribute(DOTCACHE))) ) {
            return false;
        }

        return true;
    }

	/**
	 * Retrieves the list of languages a given Content Page ({@link Contentlet})
	 * is available on. This is useful for keeping users from selecting a page
	 * language that has no associated content at the moment.
	 *
	 * @param contentlet
	 *            - The Content Page.
	 * @return The {@link List} of languages the content page is available on.
	 */
	public static List<DisplayedLanguage> getAvailableContentPageLanguages(
			Contentlet contentlet) {
		List<DisplayedLanguage> languages = new ArrayList<>();
		List<DisplayedLanguage> allDisplayLanguages = new ArrayList<>();

		boolean doesContentHaveDefaultLang = false;

		for (Language language : APILocator.getLanguageAPI().getLanguages()) {
			if (language.getId() != contentlet.getLanguageId()) {
				try {
					APILocator.getContentletAPI()
							.findContentletByIdentifier(
									contentlet.getIdentifier(), false,
									language.getId(),
									APILocator.getUserAPI().getSystemUser(),
									false);
				} catch (Exception e) {
					Logger.debug(
					        VelocityUtil.class,
							() -> "The page is not available in language "
									+ language.getId() + ". Just keep going.");

					if(APILocator.getLanguageAPI().canDefaultPageToDefaultLanguage()) {
						allDisplayLanguages.add(new DisplayedLanguage(language, true));
					}

					continue;
				}
			}
			if(language.getId()==APILocator.getLanguageAPI().getDefaultLanguage().getId()) {
				doesContentHaveDefaultLang = true;
			}

			languages.add(new DisplayedLanguage(language, false));

			if(APILocator.getLanguageAPI().canDefaultPageToDefaultLanguage()) {
				allDisplayLanguages.add(new DisplayedLanguage(language, false));
			}
		}

		if(APILocator.getLanguageAPI().canDefaultPageToDefaultLanguage() && doesContentHaveDefaultLang){
			return allDisplayLanguages;
		}

		return languages;
	}



	/**
	 * Gets the Velocity Root Path. Looks for it on the Config, if not found the it get defaulted to /WEB-INF/velocity
	 *
	 * @return String
	 */
	public static String getVelocityRootPath() {
		Logger.debug(VelocityUtil.class, "Fetching the velocity ROOT path...");

		String velocityRootPath;

		velocityRootPath = Config.getStringProperty("VELOCITY_ROOT", "/WEB-INF/velocity");
		if (velocityRootPath.startsWith("/WEB-INF")) {
			Logger.debug(VelocityUtil.class, "Velocity ROOT Path not found, defaulting it to '/WEB-INF/velocity'");
			String startPath = velocityRootPath.substring(0, 8);
			String endPath = velocityRootPath.substring(9, velocityRootPath.length());
			velocityRootPath = com.liferay.util.FileUtil.getRealPath(startPath) + File.separator + endPath;
		}

		Logger.debug(VelocityUtil.class, String.format("Velocity ROOT path found: %s", velocityRootPath));
		return velocityRootPath;
	}

	/**
	 * Gets the value of the DONT_USE_DIRECTIVE_CACHE from the context.
	 * If the value is a Boolean, it returns it as is.
	 * If the value is a String, it parses it to a Boolean.
	 * If the value is not set or not a Boolean or String, it returns false.
	 *
	 * @param context The context from which to retrieve the value.
	 * @return true if the directive cache should not be used, false otherwise.
	 */
	public static boolean getDontUseDirectiveCache(Context context) {
		final Object dontCacheObj = context.get(DotCacheDirective.DONT_USE_DIRECTIVE_CACHE);
		if (dontCacheObj instanceof Boolean) {
			return (Boolean) dontCacheObj;
		} else if (dontCacheObj instanceof String) {
			return Boolean.parseBoolean((String) dontCacheObj);
		}
		return false;
	}


}

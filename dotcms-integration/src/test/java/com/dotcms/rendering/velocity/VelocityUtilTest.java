package com.dotcms.rendering.velocity;

import static com.dotmarketing.util.WebKeys.LOGIN_MODE_PARAMETER;
import static com.dotmarketing.util.WebKeys.PAGE_MODE_PARAMETER;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.rendering.velocity.viewtools.VelocityRequestWrapper;
import com.dotcms.rendering.velocity.viewtools.VelocitySessionWrapper;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.portlets.workflows.model.WorkflowAction;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.portlets.workflows.model.WorkflowTask;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.LoginMode;
import com.dotmarketing.util.PageMode;
import com.liferay.portal.model.Company;
import com.liferay.portal.util.WebKeys;
import java.util.Date;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.apache.velocity.context.Context;
import org.apache.velocity.tools.view.context.ChainedContext;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;

/**
 * VelocityUtilTest
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class VelocityUtilTest {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Test the velocity path is the default path
     */
    @Test
    public void test01DefaultVelocityPath() throws Exception {
        String velocityPath = VelocityUtil.getVelocityRootPath();

        Assert.assertNotNull(velocityPath);
        assertThat("Path ends with /WEB-INF/velocity", velocityPath.endsWith("/WEB-INF/velocity"));
    }

    /**
     * Test the velocity path is a custom path
     */
    @Test
    public void test02CustomVelocityPath() throws Exception {
        String originalVelocityPath = Config.getStringProperty("VELOCITY_ROOT", "/WEB-INF/velocity");
        String newVelocityPath = "/WEB-INF/customVelocity";
        Config.setProperty("VELOCITY_ROOT", newVelocityPath);

        String customVelocityPath = VelocityUtil.getVelocityRootPath();

        Assert.assertNotNull(customVelocityPath);
        assertThat("Path ends with /WEB-INF/customVelocity", customVelocityPath.endsWith("/WEB-INF/customVelocity"));

        // restore the default value (used on other tests)
        Config.setProperty("VELOCITY_ROOT", originalVelocityPath);
        String velocityRoot = Config.getStringProperty("VELOCITY_ROOT");
        assertThat("Path velocity root has been successfully restored", originalVelocityPath.equals(velocityRoot));
    }

    @Test
    public void test_getPageCacheKey_returnNull() throws Exception{
        final HttpServletRequest request = new MockSessionRequest(
                new MockAttributeRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/").request()
                ).request())
                .request();

        final Host site = new SiteDataGen().nextPersisted();
        final Template template = new TemplateDataGen().nextPersisted();
        HTMLPageAsset page = new HTMLPageDataGen(site, template)
                .nextPersisted();
        HTMLPageDataGen.publish(page);

        //DotCache set to Refresh must return null (not use cached page)
        request.getSession().setAttribute(VelocityUtil.DOTCACHE, VelocityUtil.REFRESH);
        boolean pageCacheKey = VelocityUtil.shouldPageCache(request,page);
        Assert.assertFalse(pageCacheKey);

        request.getSession().removeAttribute(VelocityUtil.DOTCACHE);

        //DotCache set to No must return null (not use cached page)
        request.getSession().setAttribute(VelocityUtil.DOTCACHE, VelocityUtil.NO);
        pageCacheKey = VelocityUtil.shouldPageCache(request,page);
        Assert.assertFalse(pageCacheKey);

        request.getSession().removeAttribute(VelocityUtil.DOTCACHE);

        //TTL of a page is set 0 must return null (not use cached page)
        page.setCacheTTL(0);
        pageCacheKey = VelocityUtil.shouldPageCache(request,page);
        Assert.assertFalse(pageCacheKey);

        page.setCacheTTL(15);

        //Use Cached Page Scenario
        when(request.getMethod()).thenReturn("GET");
        pageCacheKey = VelocityUtil.shouldPageCache(request,page);
        Assert.assertTrue(pageCacheKey);

        page.setCacheTTL(15);

        //Use Cached Page Scenario
        when(request.getMethod()).thenReturn("POST");
        pageCacheKey = VelocityUtil.shouldPageCache(request,page);
        Assert.assertFalse(pageCacheKey);

        //Live mode and BE user (not use cached page)
        request.getSession().setAttribute(LOGIN_MODE_PARAMETER, LoginMode.BE);
        request.setAttribute(PAGE_MODE_PARAMETER, PageMode.LIVE);
        pageCacheKey = VelocityUtil.shouldPageCache(request,page);
        Assert.assertFalse(pageCacheKey);

    }
    
    
    /** Verifies live rendering uses the configured default language without creating a session. */
    @Test
    public void usesDefaultWithoutSession() throws Exception {
        final LanguageAPI languages = APILocator.getLanguageAPI();
        final Language original = languages.getDefaultLanguage();
        final Language defaultLanguage = new LanguageDataGen().nextPersisted();

        try {
            languages.makeDefault(defaultLanguage.getId(), APILocator.systemUser());
            final HttpServletRequest request = new MockHttpRequestIntegrationTest("localhost", "/").request();
            final HttpServletResponse response = new MockHttpResponse().response();

            // Live rendering resolves the request language before building the Velocity context.
            WebAPILocator.getLanguageWebAPI().getLanguage(request);
            final Context context = VelocityUtil.getInstance().getContext(request, response);

            Assert.assertNull("Default language should not create a session", request.getSession(false));
            Assert.assertEquals(String.valueOf(defaultLanguage.getId()), context.get("language"));
        } finally {
            languages.makeDefault(original.getId(), APILocator.systemUser());
            LanguageDataGen.remove(defaultLanguage, false);
        }
    }

    @Test
    public void test_unable_to_modify_userid_in_velocity_session() throws Exception{
    
        final HttpServletRequest request = new MockSessionRequest(
                new MockAttributeRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/").request()
                ).request())
                .request();
    
        final HttpServletResponse response = new MockHttpResponse().response();

        
        Context context = VelocityUtil.getWebContext(request, response);
        HttpServletRequest velRequest = (HttpServletRequest) context.get("request");
        HttpSession velSession = velRequest.getSession();
        
        
        Assert.assertTrue(velRequest instanceof VelocityRequestWrapper);
        Assert.assertTrue(velSession instanceof VelocitySessionWrapper);
        
        final String TEST_KEY="TEST_KEY";
        final String TEST_VALUE="TEST_VALUE";
        
        
        // Test setting normal value
        velSession.setAttribute(TEST_KEY, TEST_VALUE);
        assertTrue(TEST_VALUE.equals(velSession.getAttribute(TEST_KEY).toString()));
        
        // Test that it made it to the underlying session
        assertTrue(TEST_VALUE.equals(request.getSession().getAttribute(TEST_KEY).toString()));
        
        // Test setting USER_ID 
        velSession.setAttribute(WebKeys.USER_ID, TEST_VALUE);
        
        // Test that it fails to set
        
        assertTrue(velSession.getAttribute(WebKeys.USER_ID) ==null);
        
        // Test that it fails to set the underlying session
        assertTrue(request.getSession().getAttribute(WebKeys.USER_ID) ==null);
    }
    
    
    /**
     * https://github.com/dotCMS/core/issues/18318
     * 
     * The servlet context is too dangerous to expose to velocity and allows for arbitrary 
     * code execution
     * 
     * @throws Exception
     */
    
    @Test
    public void test_servlet_context_is_not_available_in_velocity() throws Exception {

        final HttpServletRequest request = new MockSessionRequest(
                        new MockAttributeRequest(new MockHttpRequestIntegrationTest("localhost", "/").request()).request()).request();

        final HttpServletResponse response = new MockHttpResponse().response();


        ChainedContext context = (ChainedContext) VelocityUtil.getWebContext(request, response);

        assert (context.getServletContext() == null);
        assert (context.get("application") == null);
        assert (context.getRequest().getServletContext() == null);
        assert (context.getAttribute("application") == null);
        assert (context.getVelocityContext().get("application") == null);



    }

    /**
     * Method to test: {@link VelocityUtil#getWorkflowContext(WorkflowProcessor)}.
     * Given scenario: the context a workflow sub-action evaluates its Velocity parameters in, for a saved content.
     * Expected result: {@code $company} is the default company without its key, in any form, while its other values,
     * such as the email address sub-actions use as their default sender, stay available.
     */
    @Test
    public void test_workflow_context_company_has_no_key() throws Exception {
        final Company defaultCompany = APILocator.getCompanyAPI().getDefaultCompany();
        Assert.assertNotNull("the default company holds a key", defaultCompany.getKey());

        final Context context = VelocityUtil.getInstance().getWorkflowContext(workflowProcessor());
        final Company company = (Company) context.get("company");

        // Checked without printing the values, so a failure does not write a key to the build log
        Assert.assertTrue("the company must not hold the key", company.getKey() == null);
        Assert.assertTrue("the company must not hold the key object", company.getKeyObj() == null);
        Assert.assertTrue("the company must not hold the key digest", company.getKeyDigest() == null);
        Assert.assertEquals(defaultCompany.getCompanyId(), company.getCompanyId());
        Assert.assertEquals(defaultCompany.getEmailAddress(), company.getEmailAddress());
        Assert.assertEquals(defaultCompany.getPortalURL(), company.getPortalURL());
        Assert.assertNotNull("the default company keeps its key", defaultCompany.getKey());
    }

    /**
     * Method to test: {@link VelocityUtil#getWorkflowContext(WorkflowProcessor)}.
     * Given scenario: a sub-action changes the {@code $company} of its context, then another context is built.
     * Expected result: each context gets its own company, so the change reaches neither the next context nor the
     * default company.
     */
    @Test
    public void test_workflow_context_company_is_a_copy_per_context() throws Exception {
        final Company defaultCompany = APILocator.getCompanyAPI().getDefaultCompany();
        final String emailAddress = defaultCompany.getEmailAddress();
        final String backgroundColor = defaultCompany.getBackgroundColor();
        final WorkflowProcessor processor = workflowProcessor();

        final Company first = (Company) VelocityUtil.getInstance().getWorkflowContext(processor).get("company");
        try {
            first.setEmailAddress("changed@example.test");
            first.setSize("#000000");

            final Company second = (Company) VelocityUtil.getInstance().getWorkflowContext(processor).get("company");

            Assert.assertNotSame(first, second);
            Assert.assertEquals(emailAddress, second.getEmailAddress());
            Assert.assertEquals(backgroundColor, second.getBackgroundColor());
            Assert.assertEquals(emailAddress, defaultCompany.getEmailAddress());
            Assert.assertEquals(backgroundColor, defaultCompany.getBackgroundColor());
        } finally {
            // Undo the change in case the copy is shared, so other tests see the company as it was
            first.setEmailAddress(emailAddress);
            first.setSize(backgroundColor);
        }
    }

    /**
     * Method to test: {@link VelocityUtil#getWorkflowContext(WorkflowProcessor)}.
     * Given scenario: Velocity that runs with nothing editable (a field's value read during a workflow action) calls
     * {@code $modDate.setTime(0)}, for a processor with a task and for one without.
     * Expected result: {@code $modDate} holds the date the task or the content has, as a copy, so the task's and the
     * content's own dates are unchanged.
     */
    @Test
    public void test_workflow_context_mod_date_is_a_copy() throws Exception {
        final WorkflowProcessor withoutTask = workflowProcessor();
        final Date contentDate = withoutTask.getContentlet().getModDate();
        final long contentTime = contentDate.getTime();
        final WorkflowProcessor withTask = workflowProcessor();
        final WorkflowTask task = new WorkflowTask();
        task.setModDate(new Date(86_400_000L));
        when(withTask.getTask()).thenReturn(task);

        for (final WorkflowProcessor processor : List.of(withoutTask, withTask)) {
            final Context context = VelocityUtil.getInstance().getWorkflowContext(processor);
            try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
                VelocityUtil.eval("$modDate.setTime(0)", context);
            }
        }

        Assert.assertEquals("the content's date is unchanged", contentTime, contentDate.getTime());
        Assert.assertEquals("the task's date is unchanged", 86_400_000L, task.getModDate().getTime());
    }

    /**
     * Method to test: {@link VelocityUtil#getWebContext(HttpServletRequest, HttpServletResponse)}
     * with {@link VelocityUtil#eval(String, Context)}
     * Given Scenario: a request with a session, Cookie, Authorization and Referer headers, rendered
     * as Velocity
     * ExpectedResult: the code gets no value for the session id, the Cookie and Authorization
     * headers or {@code $context.getRequest()}, and keeps the Referer header and
     * {@code $context.put}; the Java side of the context keeps the full request
     */
    @Test
    public void templateCode_getsNoSessionIdOrTokenHeaders() throws Exception {
        final HttpServletRequest base = new MockSessionRequest(
                new MockAttributeRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/").request()
                ).request())
                .request();
        final HttpServletRequest request = new MockHeaderRequest(new MockHeaderRequest(
                new MockHeaderRequest(base, "Cookie", "JSESSIONID=cookie-value"),
                "Authorization", "Bearer token-value"), "Referer", "https://example.com/from");
        final String sessionId = request.getSession().getId();
        final HttpServletResponse response = new MockHttpResponse().response();

        final ChainedContext context = VelocityUtil.getWebContext(request, response);
        final String output = VelocityUtil.eval(
                "[$!request.getHeader('Cookie')]"
                        + "[$!request.getHeader('Authorization')]"
                        + "[$!session.id]"
                        + "[$!request.getSession().getId()]"
                        + "[$!context.getRequest()]"
                        + "[$!request.getHeader('Referer')]"
                        + "#set($previous = $context.put('greeting', 'hello'))[$greeting]",
                context);

        Assert.assertFalse(output.contains("cookie-value"));
        Assert.assertFalse(output.contains("token-value"));
        Assert.assertFalse(output.contains(sessionId));
        Assert.assertEquals("[][][][][][https://example.com/from][hello]", output);
        Assert.assertEquals("Bearer token-value", context.getRequest().getHeader("Authorization"));
        Assert.assertEquals(sessionId, context.getRequest().getSession().getId());
    }

    /**
     * Builds a workflow processor for a new saved content, with the action, steps and next assignee the workflow
     * context reads.
     *
     * @return the {@link WorkflowProcessor}
     */
    private static WorkflowProcessor workflowProcessor() {
        final ContentType contentType = new ContentTypeDataGen().nextPersisted();
        final Contentlet contentlet = new ContentletDataGen(contentType.id()).nextPersisted();
        final WorkflowStep step = new WorkflowStep();
        step.setName("step");
        final WorkflowAction action = new WorkflowAction();
        action.setName("action");
        final Role nextAssign = new Role();
        nextAssign.setName("next assign");
        final WorkflowProcessor processor = mock(WorkflowProcessor.class);
        when(processor.getContentlet()).thenReturn(contentlet);
        when(processor.getUser()).thenReturn(APILocator.systemUser());
        when(processor.getAction()).thenReturn(action);
        when(processor.getStep()).thenReturn(step);
        when(processor.getNextStep()).thenReturn(step);
        when(processor.getNextAssign()).thenReturn(nextAssign);
        return processor;
    }

}

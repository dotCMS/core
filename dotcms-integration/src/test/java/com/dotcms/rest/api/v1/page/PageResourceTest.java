package com.dotcms.rest.api.v1.page;

import static com.dotcms.rest.api.v1.page.PageScenarioUtils.extractPageViewFromResponse;
import static com.dotcms.rest.api.v1.page.PageScenarioUtils.validateAllContentletTitlesContaining;
import static com.dotcms.rest.api.v1.page.PageScenarioUtils.validateContentletTitlesContainingInternal;
import static com.dotcms.rest.api.v1.page.PageScenarioUtils.validateNoContentlets;
import static com.dotcms.util.CollectionsUtils.list;
import static com.dotmarketing.portlets.htmlpageasset.business.render.page.HTMLPageAssetRenderedBuilder.SDK_EDITOR_SCRIPT_SOURCE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.JUnit4WeldRunner;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.api.web.HttpServletResponseThreadLocal;
import com.dotcms.content.index.domain.ContentSearchResponse;
import com.dotcms.content.index.domain.ContentSearchResults;
import com.dotcms.content.index.domain.SearchHits;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.model.field.TextField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.datagen.ContainerAsFileDataGen;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.PersonaDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.StructureDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TemplateLayoutDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.rendering.velocity.viewtools.content.util.ContentUtils;
import com.dotcms.repackage.org.apache.struts.config.ModuleConfig;
import com.dotcms.rest.EmptyHttpResponse;
import com.dotcms.util.ContentSearchLimit;
import com.dotcms.util.PaginationUtil;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.RestUtilTest;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.v1.page.PageScenarioUtils.ContentConfig;
import com.dotcms.rest.api.v1.personalization.PersonalizationPersonaPageView;
import com.dotcms.util.FiltersUtil;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.variant.VariantAPI;
import com.dotmarketing.beans.Clickstream;
import com.dotmarketing.beans.ContainerStructure;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.VersionableAPI;
import com.dotmarketing.business.web.HostWebAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.WebAssetException;
import com.dotmarketing.factories.MultiTreeAPI;
import com.dotmarketing.portlets.containers.business.FileAssetContainerUtil;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.containers.model.FileAssetContainer;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.business.HTMLPageAssetAPI;
import com.dotmarketing.portlets.htmlpageasset.business.render.ContainerRaw;
import com.dotmarketing.portlets.htmlpageasset.business.render.ContainerRendered;
import com.dotmarketing.portlets.htmlpageasset.business.render.HTMLPageAssetNotFoundException;
import com.dotmarketing.portlets.htmlpageasset.business.render.HTMLPageAssetRenderedAPI;
import com.dotmarketing.portlets.htmlpageasset.business.render.HTMLPageAssetRenderedAPIImpl;
import com.dotmarketing.portlets.htmlpageasset.business.render.page.EmptyPageView;
import com.dotmarketing.portlets.htmlpageasset.business.render.page.HTMLPageAssetRendered;
import com.dotmarketing.portlets.htmlpageasset.business.render.page.PageView;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.personas.business.PersonaAPI;
import com.dotmarketing.portlets.personas.model.Persona;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.templates.design.bean.TemplateLayout;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.LuceneQueryUtils;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.PaginatedContentList;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.Tuple;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.core.Response;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;

/**
 * {@link PageResource} test
 */
@ApplicationScoped
@RunWith(JUnit4WeldRunner.class)
public class PageResourceTest {

    /** A method, not a field: this class is a CDI bean, and Weld rejects public fields on normal-scoped beans. */
    @org.junit.Rule
    public com.dotcms.junit.SystemUserScopeRule systemUserScope() {
        return new com.dotcms.junit.SystemUserScopeRule();
    }
    private ContentletAPI esapi;
    private PageResource pageResource;
    private PageResource pageResourceWithHelper;
    private User user;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private HttpSession session;
    private Host host;
    private String pageName = "index" + System.currentTimeMillis();
    private String folderName = "about-us" + System.currentTimeMillis();
    private String hostName = "my.host.com" + System.currentTimeMillis();
    private String pagePath = String.format("/%s/%s",folderName,pageName);
    private HTMLPageAsset pageAsset;
    private Template template;
    private Container container1;
    private Container container2;
    private InitDataObject initDataObject;
    private ContentType contentGenericType;
    private HostWebAPI hostWebAPI;
    private FiltersUtil filtersUtil;

    private final Map<String, Object> sessionAttributes = new ConcurrentHashMap<>(
            Map.of("clickstream",new Clickstream())
    );

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }

    @Before
    public void init()
            throws DotSecurityException, DotDataException, SystemException, PortalException {
        user = APILocator.getUserAPI().loadByUserByEmail("admin@dotcms.com", APILocator.getUserAPI().getSystemUser(), false);
        hostName = "my.host.com" + System.currentTimeMillis();
        host = new SiteDataGen().name(hostName).nextPersisted();
        filtersUtil = FiltersUtil.getInstance();
        initWith(user, host);
    }

    private void initWith(User user, Host host)
            throws DotDataException, DotSecurityException, PortalException, SystemException {
        pageName = "index" + System.currentTimeMillis();
        folderName = "about-us" + System.currentTimeMillis();
        pagePath = String.format("/%s/%s", folderName, pageName);

        // Collection to store attributes keys/values
        final Map<String, Object> attributes = new ConcurrentHashMap<>();
        session = mock(HttpSession.class);
        request  = mock(HttpServletRequest.class);
        response  = mock(HttpServletResponse.class);

        final ModuleConfig moduleConfig     = mock(ModuleConfig.class);
        initDataObject = mock(InitDataObject.class);

        final PageResourceHelper pageResourceHelper = mock(PageResourceHelper.class);
        final WebResource webResource = mock(WebResource.class);
        final HTMLPageAssetRenderedAPI htmlPageAssetRenderedAPI = new HTMLPageAssetRenderedAPIImpl();
        esapi = mock(ContentletAPI.class);
        when(pageResourceHelper.decorateRequest(request)).thenReturn(request);

        when(webResource.init(nullable(String.class), any(HttpServletRequest.class), any(HttpServletResponse.class), any(Boolean.class), nullable(String.class))).thenReturn(initDataObject);
        when(webResource.init(any(HttpServletRequest.class), any(HttpServletResponse.class), any(Boolean.class))).thenReturn(initDataObject);
        when(webResource.init(false, request, true)).thenReturn(initDataObject);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);
        when(initDataObject.getUser()).thenReturn(user);

        hostWebAPI = mock(HostWebAPI.class);
        when(hostWebAPI.getCurrentHost(request, user)).thenReturn(host);
        when(hostWebAPI.getCurrentHost(request)).thenReturn(host);
        when(hostWebAPI.getCurrentHost()).thenReturn(host);
        when(hostWebAPI.getCurrentHostNoThrow(any(HttpServletRequest.class))).thenReturn(host);
        when(hostWebAPI.findDefaultHost(any(User.class),anyBoolean())).thenReturn(host);

        pageResource = new PageResource(pageResourceHelper, webResource, htmlPageAssetRenderedAPI, esapi, hostWebAPI);
        this.pageResourceWithHelper = new PageResource(PageResourceHelper.getInstance(), webResource, htmlPageAssetRenderedAPI, this.esapi, hostWebAPI);

        when(request.getRequestURI()).thenReturn("/test");
        when(request.getSession()).thenReturn(session);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);

        //Set up the behavior of setAttribute to store values in the map
        doAnswer(invocation -> {
            final String key = invocation.getArgument(0);
            final Object value = invocation.getArgument(1);
            sessionAttributes.put(key, value);
            return null;
        }).when(session).setAttribute(anyString(), any());

        // Set up the behavior of getAttribute to retrieve values from the map
        when(session.getAttribute(anyString())).thenAnswer(invocation -> sessionAttributes.get(invocation.getArgument(0)));

        //Set up the behavior of removeAttribute to remove values from the map
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            sessionAttributes.remove(key);
            return null;
        }).when(session).removeAttribute(anyString());

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();

        APILocator.getVersionableAPI().setWorking(host);
        APILocator.getVersionableAPI().setLive(host);
        when(request.getParameter("host_id")).thenReturn(host.getIdentifier());
        when(request.getAttribute(WebKeys.CURRENT_HOST)).thenReturn(host);
        when(request.getAttribute("com.dotcms.repackage.org.apache.struts.action.MODULE")).thenReturn(moduleConfig);
        // Mock setAttribute
        doAnswer((InvocationOnMock invocation)-> {

                String key = invocation.getArgument(0, String.class);
                Object value = invocation.getArgument(1, Object.class);
                if (null != key && null != value) {
                    attributes.put(key, value);
                }
                return null;
        }).when(request).setAttribute(anyString(), Mockito.any());

        Folder aboutUs = APILocator.getFolderAPI().findFolderByPath(String.format("/%s/",folderName), host, APILocator.systemUser(), false);
        if(null == aboutUs || !UtilMethods.isSet(aboutUs.getIdentifier())) {
            aboutUs = new FolderDataGen().site(host).name(folderName).nextPersisted();
        }
        container1 = new ContainerDataGen().nextPersisted();
        container2 = new ContainerDataGen().nextPersisted();
        template = new TemplateDataGen().withContainer(container1.getIdentifier()).withContainer(container2.getIdentifier()).nextPersisted();
        APILocator.getVersionableAPI().setWorking(template);
        APILocator.getVersionableAPI().setLive(template);
        pageAsset = new HTMLPageDataGen(aboutUs, template)
                .languageId(defaultLang.getId()).friendlyName(pageName).pageURL(pageName)
                .title(pageName).nextPersisted();
        APILocator.getVersionableAPI().setWorking(pageAsset);
        APILocator.getVersionableAPI().setLive(pageAsset);
        pageAsset = HTMLPageAsset.class.cast(APILocator.getHTMLPageAssetAPI().getPageByPath(pagePath, host, defaultLang.getId(), true));
        assertNotNull(pageAsset.getIdentifier());

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
        contentGenericType = contentTypeAPI.find("webPageContent");

        final ContainerStructure cs = new ContainerStructure();
        cs.setStructureId(contentGenericType.id());
        cs.setCode("$!{body}");
        container1 = APILocator.getContainerAPI().save(container1, list(cs), host, APILocator.systemUser(), false);
    }

    /**
     * Method to test: PageResource#addContent
     * Given Scenario: Add invalid contentlet (by invalid content type)
     * ExpectedResult: Since the contentlet has a content type that is not part of the types allowed on the container, expected the Bad request
     *
     */
    @Test (expected = com.dotcms.rest.exception.BadRequestException.class)
    public void test_addContent_invalid_content_type() throws Exception {

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(1, host);
        final HTMLPageAsset pagetest = pageRenderTest.getPage();
        final Container container = pageRenderTest.getFirstContainer();

        final ContentType bannerLikeContentType = TestDataUtils.getBannerLikeContentType();
        final Contentlet contentlet = TestDataUtils.getBannerLikeContent(true, 1, bannerLikeContentType.id(),
                host);
        final List<ContainerEntry> entries = new ArrayList<>();
        final String requestJson = null;
        final ContainerEntry containerEntry = new ContainerEntry(null, container.getIdentifier(), "1");
        containerEntry.addContentId(contentlet.getIdentifier());
        entries.add(containerEntry);
        final PageContainerForm pageContainerForm = new PageContainerForm(entries, requestJson);
        this.pageResource.addContent(request, response, pagetest.getIdentifier(), VariantAPI.DEFAULT_VARIANT.name(), pageContainerForm);
    }

    /**
     * Method to test: {@link PageResource#addContent} with styleProperties
     * When: Add content to a page with styleProperties using the PageAPI
     * Should: Save styleProperties in the {@link MultiTree} and be retrievable
     */
    @Test
    public void test_addContent_with_styleProperties() throws Exception {
        // Save the original feature flag value
        final boolean originalFeatureFlagValue = Config.getBooleanProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);

        try {
            // Enable the Style Editor feature flag
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);
            final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(1, host);
            final HTMLPageAsset testPage = pageRenderTest.getPage();
            final Container container = pageRenderTest.getFirstContainer();

            // Create contentlet
            final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
            final ContentType contentGenericType = contentTypeAPI.find("webPageContent");
            final Contentlet contentlet = new ContentletDataGen(contentGenericType.id())
                    .languageId(1)
                    .folder(APILocator.getFolderAPI().findSystemFolder())
                    .host(host)
                    .setProperty("title", "Test Content with Style Properties")
                    .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                    .nextPersisted();

            contentlet.setIndexPolicy(IndexPolicy.WAIT_FOR);
            contentlet.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
            contentlet.setBoolProperty(Contentlet.IS_TEST_MODE, true);
            APILocator.getContentletAPI().publish(contentlet, user, false);

            // Prepare styleProperties
            final Map<String, Object> styleProperties = new HashMap<>();
            styleProperties.put("backgroundColor", "red");
            styleProperties.put("fontSize", "16px");
            styleProperties.put("padding", "10px");

            // Create ContainerEntry
            final List<ContainerEntry> entries = new ArrayList<>();
            final String containerUUID = UUIDGenerator.generateUuid();
            final Map<String, Map<String, Object>> stylePropertiesMap = new HashMap<>();
            stylePropertiesMap.put(contentlet.getIdentifier(), styleProperties);

            final ContainerEntry containerEntry = new ContainerEntry(
                    null,
                    container.getIdentifier(),
                    containerUUID,
                    list(contentlet.getIdentifier())
            );

            entries.add(containerEntry);
            final PageContainerForm pageContainerForm = new PageContainerForm(entries, null);

            // Save content
            final Response addContentResponse = this.pageResourceWithHelper.addContent(
                    request,
                    response,
                    testPage.getIdentifier(),
                    VariantAPI.DEFAULT_VARIANT.name(),
                    pageContainerForm
            );

            // Verify response is successful
            assertNotNull(addContentResponse);
            assertEquals(200, addContentResponse.getStatus());

            // create ContentWithStylesForm with styleProperties
            final ContentWithStylesForm contentWithStylesForm = new ContentWithStylesForm(
                    container.getIdentifier(),
                    containerUUID,
                    null
            );
            contentWithStylesForm.addContentletStyle(contentlet.getIdentifier(), styleProperties);

            // Save styleProperties for the content previously created
            final Response addContentStylesResponse = this.pageResourceWithHelper.updateStyles(
                    request,
                    response,
                    testPage.getIdentifier(),
                    List.of(contentWithStylesForm)
            );

            // Verify response is successful Styles definition
            assertNotNull(addContentStylesResponse);
            assertEquals(200, addContentStylesResponse.getStatus());

            // Retrieve MultiTree and verify styleProperties are saved
            final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
            final List<MultiTree> multiTrees = multiTreeAPI.getMultiTrees(testPage.getIdentifier());

            assertNotNull("MultiTrees should not be null", multiTrees);
            assertFalse("MultiTrees should not be empty", multiTrees.isEmpty());

            // Find the MultiTree for our contentlet
            final Optional<MultiTree> multiTreeOpt = multiTrees.stream()
                    .filter(mt -> mt.getContentlet().equals(contentlet.getIdentifier()))
                    .findFirst();

            assertTrue("MultiTree for the contentlet should exist", multiTreeOpt.isPresent());

            final MultiTree multiTree = multiTreeOpt.get();
            final Map<String, Object> savedStyleProperties = multiTree.getStyleProperties();

            // Verify styleProperties were saved correctly
            assertNotNull("StyleProperties should not be null", savedStyleProperties);
            assertFalse("StyleProperties should not be empty", savedStyleProperties.isEmpty());
            assertEquals("backgroundColor should match", "red", savedStyleProperties.get("backgroundColor"));
            assertEquals("fontSize should match", "16px", savedStyleProperties.get("fontSize"));
            assertEquals("padding should match", "10px", savedStyleProperties.get("padding"));

            Logger.info(this, "StyleProperties saved successfully: " + savedStyleProperties);
        } finally {
            // Restore the original feature flag value
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", originalFeatureFlagValue);
        }
    }

    /**
     * methodToTest {@link PageResource#updateStyles(HttpServletRequest, HttpServletResponse, String, List)}
     * Given Scenario: A contentlet is personalized under a non-default Persona (not {@code dot:default})
     * and the Style Editor sends a style update carrying that Persona's {@code personaTag}.
     * ExpectedResult: The save succeeds (no CONTENT_NOT_FOUND/400) and the styles are persisted on the
     * MultiTree row personalized for that Persona -- not on the default-personalization row. This is the
     * regression scenario for issue #36597, where {@code reduceStyleForms()} used to hardcode a {@code null}
     * persona tag, always resolving to {@code dot:default} and causing the lookup to fail for any other
     * Persona.
     */
    @Test
    public void test_updateStyles_with_nonDefaultPersona() throws Exception {
        // Save the original feature flag value
        final boolean originalFeatureFlagValue = Config.getBooleanProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);

        try {
            // Enable the Style Editor feature flag
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);
            final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(1, host);
            final HTMLPageAsset testPage = pageRenderTest.getPage();
            final Container container = pageRenderTest.getFirstContainer();

            // Create a non-default Persona
            final Persona persona = new PersonaDataGen()
                    .keyTag("persona" + System.currentTimeMillis())
                    .hostFolder(host.getIdentifier())
                    .nextPersisted();
            persona.setIndexPolicy(IndexPolicy.WAIT_FOR);
            APILocator.getContentletAPI().publish(persona, user, false);
            final String personaTag = persona.getKeyTag();
            final String personalization = Persona.DOT_PERSONA_PREFIX_SCHEME + StringPool.COLON + personaTag;

            // Create contentlet
            final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
            final ContentType contentGenericType = contentTypeAPI.find("webPageContent");
            final Contentlet contentlet = new ContentletDataGen(contentGenericType.id())
                    .languageId(1)
                    .folder(APILocator.getFolderAPI().findSystemFolder())
                    .host(host)
                    .setProperty("title", "Test Content Personalized for Non-Default Persona")
                    .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                    .nextPersisted();

            contentlet.setIndexPolicy(IndexPolicy.WAIT_FOR);
            contentlet.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
            contentlet.setBoolProperty(Contentlet.IS_TEST_MODE, true);
            APILocator.getContentletAPI().publish(contentlet, user, false);

            // Add the contentlet to the container under the non-default Persona
            final List<ContainerEntry> entries = new ArrayList<>();
            final String containerUUID = UUIDGenerator.generateUuid();

            final ContainerEntry containerEntry = new ContainerEntry(
                    personaTag,
                    container.getIdentifier(),
                    containerUUID,
                    list(contentlet.getIdentifier())
            );

            entries.add(containerEntry);
            final PageContainerForm pageContainerForm = new PageContainerForm(entries, null);

            final Response addContentResponse = this.pageResourceWithHelper.addContent(
                    request,
                    response,
                    testPage.getIdentifier(),
                    VariantAPI.DEFAULT_VARIANT.name(),
                    pageContainerForm
            );

            assertNotNull(addContentResponse);
            assertEquals(200, addContentResponse.getStatus());

            // Prepare styleProperties, including the same personaTag used above
            final Map<String, Object> styleProperties = new HashMap<>();
            styleProperties.put("backgroundColor", "blue");
            styleProperties.put("fontSize", "20px");

            final ContentWithStylesForm contentWithStylesForm = new ContentWithStylesForm(
                    container.getIdentifier(),
                    containerUUID,
                    personaTag
            );
            contentWithStylesForm.addContentletStyle(contentlet.getIdentifier(), styleProperties);

            // Save styleProperties for the non-default-Persona content -- this used to fail with
            // a 400 CONTENT_NOT_FOUND because the personaTag was silently dropped.
            final Response updateStylesResponse = this.pageResourceWithHelper.updateStyles(
                    request,
                    response,
                    testPage.getIdentifier(),
                    List.of(contentWithStylesForm)
            );

            assertNotNull(updateStylesResponse);
            assertEquals(200, updateStylesResponse.getStatus());

            // Verify the styles were saved on the row personalized for our Persona, not on default
            final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
            final List<MultiTree> multiTrees = multiTreeAPI.getMultiTrees(testPage.getIdentifier());

            assertNotNull("MultiTrees should not be null", multiTrees);

            final Optional<MultiTree> personalizedMultiTreeOpt = multiTrees.stream()
                    .filter(mt -> mt.getContentlet().equals(contentlet.getIdentifier()))
                    .filter(mt -> personalization.equals(mt.getPersonalization()))
                    .findFirst();

            assertTrue("MultiTree personalized for the non-default Persona should exist",
                    personalizedMultiTreeOpt.isPresent());

            final Map<String, Object> savedStyleProperties = personalizedMultiTreeOpt.get().getStyleProperties();
            assertNotNull("StyleProperties should not be null", savedStyleProperties);
            assertEquals("backgroundColor should match", "blue", savedStyleProperties.get("backgroundColor"));
            assertEquals("fontSize should match", "20px", savedStyleProperties.get("fontSize"));

            Logger.info(this, "Non-default Persona styleProperties saved successfully: " + savedStyleProperties);
        } finally {
            // Restore the original feature flag value
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", originalFeatureFlagValue);
        }
    }

    /**
     * methodToTest {@link PageResource#updateStyles(HttpServletRequest, HttpServletResponse, String, List)}
     * Given Scenario: The Style Editor saves a style update for the Default Visitor -- i.e. with no
     * {@code personaTag} (null), and separately with the bare {@code "dot:persona"} prefix scheme sent
     * as the tag (an edge case a client should never send, but the backend must not misinterpret).
     * ExpectedResult: Both cases resolve to the default personalization ({@code dot:default}), not to
     * {@code dot:persona:dot:persona}. Locks down the contract behind.
     */
    @Test
    public void test_updateStyles_with_defaultVisitor() throws Exception {
        final boolean originalFeatureFlagValue = Config.getBooleanProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);

        try {
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);
            final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(1, host);
            final HTMLPageAsset testPage = pageRenderTest.getPage();
            final Container container = pageRenderTest.getFirstContainer();

            final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
            final ContentType contentGenericType = contentTypeAPI.find("webPageContent");
            final Contentlet contentlet = new ContentletDataGen(contentGenericType.id())
                    .languageId(1)
                    .folder(APILocator.getFolderAPI().findSystemFolder())
                    .host(host)
                    .setProperty("title", "Test Content for Default Visitor")
                    .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                    .nextPersisted();

            contentlet.setIndexPolicy(IndexPolicy.WAIT_FOR);
            contentlet.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
            contentlet.setBoolProperty(Contentlet.IS_TEST_MODE, true);
            APILocator.getContentletAPI().publish(contentlet, user, false);

            final List<ContainerEntry> entries = new ArrayList<>();
            final String containerUUID = UUIDGenerator.generateUuid();

            final ContainerEntry containerEntry = new ContainerEntry(
                    null,
                    container.getIdentifier(),
                    containerUUID,
                    list(contentlet.getIdentifier())
            );

            entries.add(containerEntry);
            final PageContainerForm pageContainerForm = new PageContainerForm(entries, null);

            final Response addContentResponse = this.pageResourceWithHelper.addContent(
                    request,
                    response,
                    testPage.getIdentifier(),
                    VariantAPI.DEFAULT_VARIANT.name(),
                    pageContainerForm
            );

            assertNotNull(addContentResponse);
            assertEquals(200, addContentResponse.getStatus());

            final Map<String, Object> styleProperties = new HashMap<>();
            styleProperties.put("backgroundColor", "green");

            // Simulate the edge case: a client sending the bare "dot:persona" prefix instead of
            // omitting personaTag. Must still resolve to the default personalization.
            final ContentWithStylesForm contentWithStylesForm = new ContentWithStylesForm(
                    container.getIdentifier(),
                    containerUUID,
                    Persona.DOT_PERSONA_PREFIX_SCHEME
            );
            contentWithStylesForm.addContentletStyle(contentlet.getIdentifier(), styleProperties);

            final Response updateStylesResponse = this.pageResourceWithHelper.updateStyles(
                    request,
                    response,
                    testPage.getIdentifier(),
                    List.of(contentWithStylesForm)
            );

            assertNotNull(updateStylesResponse);
            assertEquals(200, updateStylesResponse.getStatus());

            final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
            final List<MultiTree> multiTrees = multiTreeAPI.getMultiTrees(testPage.getIdentifier());

            final Optional<MultiTree> defaultMultiTreeOpt = multiTrees.stream()
                    .filter(mt -> mt.getContentlet().equals(contentlet.getIdentifier()))
                    .filter(mt -> MultiTree.DOT_PERSONALIZATION_DEFAULT.equals(mt.getPersonalization()))
                    .findFirst();

            assertTrue("MultiTree should be personalized as dot:default, not dot:persona:dot:persona",
                    defaultMultiTreeOpt.isPresent());

            final Map<String, Object> savedStyleProperties = defaultMultiTreeOpt.get().getStyleProperties();
            assertNotNull("StyleProperties should not be null", savedStyleProperties);
            assertEquals("backgroundColor should match", "green", savedStyleProperties.get("backgroundColor"));
        } finally {
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", originalFeatureFlagValue);
        }
    }

    /**
     * Should return at least one persona personalized
     *
     * @throws JSONException
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void testGetPersonalizedPersonasOnPage()
            throws Exception {


        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final String  htmlPage            = UUIDGenerator.generateUuid();

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
        final ContentType contentGenericType = contentTypeAPI.find("webPageContent");

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(1, host);
        final HTMLPageAsset pagetest = pageRenderTest.getPage();
        final Container container = pageRenderTest.getFirstContainer();
        //Create Contentlet in English
        final Contentlet content = new ContentletDataGen(contentGenericType.id())
                .languageId(1)
                .folder(APILocator.getFolderAPI().findSystemFolder())
                .host(host)
                .setProperty("title", "content1")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .nextPersisted();

        final Persona persona    = new PersonaDataGen().keyTag("persona"+System.currentTimeMillis()).hostFolder(host.getIdentifier()).nextPersisted();
        final String personaTag  = persona.getKeyTag();
        final String personalization = Persona.DOT_PERSONA_PREFIX_SCHEME + StringPool.COLON + personaTag;

        multiTreeAPI.saveMultiTree(new MultiTree(pagetest.getIdentifier(), container.getIdentifier(), content.getIdentifier(), UUIDGenerator.generateUuid(), 1)); // dot:default
        multiTreeAPI.saveMultiTree(new MultiTree(pagetest.getIdentifier(), container.getIdentifier(), content.getIdentifier(), UUIDGenerator.generateUuid(), 2, personalization)); // dot:somepersona


        
        
        
        persona.setIndexPolicy(IndexPolicy.WAIT_FOR);
        APILocator.getContentletAPI().publish(persona, user, false);

        when(request.getRequestURI()).thenReturn(pagetest.getURI());
        final Response response = pageResource.getPersonalizedPersonasOnPage(request, new EmptyHttpResponse(),
                null, 0, 10, "title", "ASC", host.getIdentifier(), pagetest.getIdentifier(), null);

        final ResponseEntityView entityView = (ResponseEntityView) response.getEntity();
        assertNotNull(entityView);
        System.out.println(entityView);
        final PaginatedArrayList<PersonalizationPersonaPageView> paginatedArrayList = (PaginatedArrayList) entityView.getEntity();
        assertNotNull(paginatedArrayList);

        Logger.info(this, "************ htmlPage: " + htmlPage + ", container: " + container + ", personaTag: " + personaTag);
        Logger.info(this, "************ PaginatedArrayList1: " + paginatedArrayList);
        Logger.info(this, "************ PaginatedArrayList2: " + paginatedArrayList.stream()
                .map(p -> Tuple.of(p.getPersona().get(PersonaAPI.KEY_TAG_FIELD), p.getPersona().get("personalized"))).collect(Collectors.toList()));

        paginatedArrayList.stream()
                .anyMatch(personalizationPersonaPageView ->
                        personalizationPersonaPageView.getPersona().get(PersonaAPI.KEY_TAG_FIELD).equals(personaTag) &&
                                Boolean.TRUE.equals(personalizationPersonaPageView.getPersona().get("personalized")));
    }

    /**
     * methodToTest {@link PageResource#getPersonalizedPersonasOnPage(HttpServletRequest, HttpServletResponse, String, int, int, String, String, String, String, Boolean)}
     * Given Scenario: four personas on the site and a configured maximum of 2 search results; the second page is
     * requested with a page size of 5
     * ExpectedResult: the page size reported is 2, and the page holds the third and fourth personas, so no persona
     * is skipped between pages
     */
    @Test
    public void getPersonas_perPageAboveTheConfiguredMaximum_pagesWithTheMaximum() throws Exception {
        final HTMLPageAsset page = PageRenderTestUtil.createPage(1, host).getPage();
        for (int i = 0; i < 4; i++) {
            final Persona persona = new PersonaDataGen().keyTag("persona" + i + System.currentTimeMillis())
                    .hostFolder(host.getIdentifier()).nextPersisted();
            persona.setIndexPolicy(IndexPolicy.WAIT_FOR);
            APILocator.getContentletAPI().publish(persona, user, false);
        }
        when(request.getRequestURI()).thenReturn(page.getURI());

        final List<Object> allKeyTags = personaKeyTags(pageResource.getPersonalizedPersonasOnPage(request,
                new EmptyHttpResponse(), null, 1, 4, "title", "ASC", host.getIdentifier(), page.getIdentifier(),
                null));
        assertEquals("fixture problem: the first four personas are not all returned", 4, allKeyTags.size());

        final String previous = Config.getStringProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, null);
        Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, "2");
        try {
            final Response response = pageResource.getPersonalizedPersonasOnPage(request, new EmptyHttpResponse(),
                    null, 2, 5, "title", "ASC", host.getIdentifier(), page.getIdentifier(), null);

            assertEquals("2", String.valueOf(response.getMetadata()
                    .getFirst(PaginationUtil.PAGINATION_PER_PAGE_HEADER_NAME)));
            assertEquals(allKeyTags.subList(2, 4), personaKeyTags(response));
        } finally {
            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, previous);
        }
    }

    /**
     * Reads the key tag of every persona in a personas response, in the order returned.
     *
     * @param response the personas response
     * @return the key tags
     */
    @SuppressWarnings("unchecked")
    private static List<Object> personaKeyTags(final Response response) {
        return ((List<PersonalizationPersonaPageView>) ((ResponseEntityView<?>) response.getEntity()).getEntity())
                .stream().map(view -> view.getPersona().get(PersonaAPI.KEY_TAG_FIELD))
                .collect(Collectors.toList());
    }

    /**
     * methodToTest {@link PageResource#getPersonalizedPersonasOnPage(HttpServletRequest, HttpServletResponse, String, int, int, String, String, String, String, Boolean)}
     * Given Scenario: Request the persona list with a limited user that can READ the site holding the page
     * ExpectedResult: Should respect front end roles when the parameter is set to true and not respect it when the
     * parameter is set to false
     */
    @Test
    public void getPersonasForLimitedUser() throws DotDataException, DotSecurityException, PortalException, SystemException {
        final Persona persona    = new PersonaDataGen()
                .keyTag("persona"+System.currentTimeMillis())
                .hostFolder(host.getIdentifier())
                .host(host)
                .nextPersisted();
        persona.setIndexPolicy(IndexPolicy.WAIT_FOR);

        APILocator.getContentletAPI().publish(persona, user, false);


        final User user = new UserDataGen().nextPersisted();
        when(initDataObject.getUser()).thenReturn(user);
        PageRenderTestUtil.grantPageReadOnSite(host, user);

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(1, host);
        final HTMLPageAsset pagetest = pageRenderTest.getPage();

        when(request.getRequestURI()).thenReturn(pagetest.getURI());

        Response response = pageResource.getPersonalizedPersonasOnPage(request, new EmptyHttpResponse(),
                null, 0, 10, "title", "ASC", host.getIdentifier(),
                pagetest.getIdentifier(), true);

        List<PersonalizationPersonaPageView> personas = (List<PersonalizationPersonaPageView> ) ((ResponseEntityView) response.getEntity()).getEntity();
        assertTrue(personas.size() > 1);
        assertEquals("dot:persona", ((PersonalizationPersonaPageView) personas.get(0)).getPersona().get("keyTag"));
        personas.stream()
                .anyMatch(personalizationPersonaPageView ->
                        personalizationPersonaPageView.getPersona().get(PersonaAPI.KEY_TAG_FIELD).equals(persona.getKeyTag())
                );

        response = pageResource.getPersonalizedPersonasOnPage(request, new EmptyHttpResponse(),
                null, 0, 10, "title", "ASC", host.getIdentifier(),
                pagetest.getIdentifier(), false);

         personas = (List<PersonalizationPersonaPageView> ) ((ResponseEntityView) response.getEntity()).getEntity();
         assertEquals(1, personas.size());
    }


    /**
     * Should return about-us/index page
     *
     * @throws JSONException
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void testPathParam()
            throws DotSecurityException, DotDataException {
        final String path = pagePath;

        final Contentlet contentlet = pageAsset;

        final List contentlets = list(contentlet);
        final ContentSearchResults<Contentlet> results = new ContentSearchResults<>(
                ContentSearchResponse.builder().hits(SearchHits.empty()).tookMillis(0).build(),
                contentlets);
        when(esapi.search(anyString(), eq(false), eq(user), eq(false))).thenReturn(results);

        final Response response = pageResource.searchPage(request,  new EmptyHttpResponse(), path, false, true);
        RestUtilTest.verifySuccessResponse(response);
        assertEquals("+basetype:5 +path:*" + LuceneQueryUtils.escape(path) + "* languageid:1^10",
                capturedPageSearchQuery());

        final Collection contentLetsResponse = (Collection) ((ResponseEntityView) response.getEntity()).getEntity();
        assertEquals(contentLetsResponse.size(), 1);

        final Map responseMap = (Map) contentLetsResponse.iterator().next();
        assertEquals(responseMap.get("identifier"), contentlet.getIdentifier());
        assertEquals(responseMap.get("inode"), contentlet.getInode());
    }

    /**
     * Reads the query text of the last request the page search sent to the mocked content API.
     *
     * @return the {@code query_string} text of that request
     */
    private String capturedPageSearchQuery() throws DotDataException, DotSecurityException {
        final ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(esapi).search(request.capture(), eq(false), eq(user), eq(false));
        return new JSONObject(request.getValue()).getJSONObject("query")
                .getJSONObject("query_string").getString("query");
    }

    /**
     * Should return about-us/index page, when pass path with the host
     *
     * @throws JSONException
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void testPathParamWithHost()
            throws DotSecurityException, DotDataException {

        final String path = String.format("//%s/%s/%s", hostName, folderName, pageName);
        final List contentlets = list(pageAsset);
        final ContentSearchResults<Contentlet> results = new ContentSearchResults<>(
                ContentSearchResponse.builder().hits(SearchHits.empty()).tookMillis(0).build(),
                contentlets);
        when(esapi.search(anyString(), eq(false), eq(user), eq(false))).thenReturn(results);

        final Response response = pageResource.searchPage(request,  new EmptyHttpResponse(), path, false, true);
        RestUtilTest.verifySuccessResponse(response);
        assertEquals("+basetype:5 +path:*" + LuceneQueryUtils.escape(folderName + "/" + pageName)
                        + "* +conhostName:" + LuceneQueryUtils.escape(host.getHostname()) + " languageid:1^10",
                capturedPageSearchQuery());

        final Collection contentLetsResponse = (Collection) ((ResponseEntityView) response.getEntity()).getEntity();
        assertEquals(contentLetsResponse.size(), 1);

        final Map responseMap = (Map) contentLetsResponse.iterator().next();
        assertEquals(responseMap.get("identifier"), pageAsset.getIdentifier());
        assertEquals(responseMap.get("inode"), pageAsset.getInode());
    }

    /**
     * Should return about-us/index page
     *
     * @throws JSONException
     * @throws DotSecurityException
     * @throws DotDataException
     */
    /**
     * Method to test: {@link PageResource#loadJson(HttpServletRequest, HttpServletResponse, String,
     * String, String, String, String, String, String)}
     * <p>
     * Given Scenario: A page with content is requested as JSON.
     * <p>
     * Expected Result: Every contentlet in the response carries a {@code canEdit} flag whose value
     * matches an independent permission check for the requesting user. Headless editors have no
     * rendered markup to read {@code data-dot-can-edit} from, so this field is the only way they can
     * gate the edit affordances -- see issue #37376.
     */
    @Test
    public void test_loadJson_exposes_contentlet_edit_permission()
            throws DotDataException, DotSecurityException {

        final PageRenderTestUtil.PageRenderTest pageRenderTest =
                PageRenderTestUtil.createPage(1, host);
        final HTMLPageAsset page = pageRenderTest.getPage();

        // createPage() only wires up the containers; content has to be placed
        // explicitly, otherwise the assertion loop below has nothing to iterate.
        pageRenderTest.addContent(pageRenderTest.getFirstContainer());

        when(request.getRequestURI()).thenReturn(page.getURI());

        final Response response = pageResource.loadJson(request, this.response, page.getURI(),
                null, null, null, "1", null, null);

        RestUtilTest.verifySuccessResponse(response);

        final PageView pageView =
                (PageView) ((ResponseEntityView) response.getEntity()).getEntity();

        int assertedContentlets = 0;

        for (final ContainerRaw containerRaw : pageView.getContainers()) {
            for (final List<Contentlet> contentlets : containerRaw.getContentlets().values()) {
                for (final Contentlet contentlet : contentlets) {

                    final Object canEdit = contentlet.getMap().get("canEdit");

                    assertNotNull("Contentlet " + contentlet.getIdentifier()
                            + " must expose a canEdit flag", canEdit);

                    // Compare against an independent check rather than a literal, so the test
                    // fails if the value is ever hardcoded instead of derived.
                    final boolean expected = APILocator.getPermissionAPI()
                            .doesUserHavePermission(contentlet, PermissionAPI.PERMISSION_WRITE,
                                    user);

                    assertEquals("canEdit must reflect the requesting user's WRITE permission on "
                            + contentlet.getIdentifier(), expected, canEdit);

                    assertedContentlets++;
                }
            }
        }

        assertTrue("The fixture must place at least one contentlet on the page, otherwise this "
                + "test asserts nothing", assertedContentlets > 0);
    }

    @Test
    public void testRender() throws DotDataException, DotSecurityException {

        final String pageUri =  pagePath;
        final long languageId = 1;

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final HTMLPageAsset pageByPath = (HTMLPageAsset) APILocator.getHTMLPageAssetAPI().getPageByPath(pageUri, host, languageId, false);

        final Structure structure1 = new StructureDataGen().nextPersisted();
        final Container localContainer1 = new ContainerDataGen().withStructure(structure1,"").friendlyName("container-1-friendly-name").title("container-1-title").nextPersisted();
        final Structure structure2 = new StructureDataGen().nextPersisted();
        final Container localContainer2 = new ContainerDataGen().withStructure(structure2,"").friendlyName("container-2-friendly-name").title("container-2-title").nextPersisted();
        final Template newTemplate = new TemplateDataGen().withContainer(localContainer1.getIdentifier()).withContainer(localContainer2.getIdentifier()).nextPersisted();
        APILocator.getVersionableAPI().setWorking(newTemplate);
        APILocator.getVersionableAPI().setLive(newTemplate);

        final Contentlet checkout = APILocator.getContentletAPIImpl().checkout(pageByPath.getInode(), systemUser, false);
        checkout.setStringProperty(HTMLPageAssetAPI.TEMPLATE_FIELD, newTemplate.getIdentifier());

        final Contentlet checkin = APILocator.getContentletAPIImpl().checkin(checkout, systemUser, false);
        final Response response = pageResource
                .loadJson(request, this.response, pageUri, null, null, null,
                        String.valueOf(languageId), null, null);

        RestUtilTest.verifySuccessResponse(response);

        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        final Collection<? extends ContainerRaw> pageContainers = pageView.getContainers();
        final List<String> containerIds = pageContainers.stream()
                .map((ContainerRaw containerRaw) -> containerRaw.getContainer().getIdentifier())
                .collect(Collectors.toList());

        assertEquals(pageView.getNumberContents(), 0);
        assertTrue(containerIds.contains(localContainer1.getIdentifier()));
        assertTrue(containerIds.contains(localContainer1.getIdentifier()));
        assertFalse(containerIds.contains(container1.getIdentifier()));
        assertFalse(containerIds.contains(container2.getIdentifier()));

        for (final ContainerRaw pageContainer : pageContainers) {
            final Map<String, List<Contentlet>> contentlets = pageContainer.getContentlets();
            final Container container = pageContainer.getContainer();
            final List<Structure> structures = APILocator.getContainerAPI().getStructuresInContainer(container);
            if(container.getIdentifier().equals(localContainer1.getIdentifier())){
                assertEquals(localContainer1.getTitle(),container.getTitle());
                assertEquals(structures.size(),1);
            } else if(container.getIdentifier().equals(localContainer2.getIdentifier())){
                assertEquals(localContainer2.getTitle(),container.getTitle());
                assertEquals(structures.size(),1);
            } else {
                fail("Unknown container with id "+container.getIdentifier());
            }
            assertEquals(contentlets.size(), 1);
        }

    }

    /**
     * Should return haveContent equals to true for a page with MultiTree linked
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testRenderWithContent() throws DotDataException, DotSecurityException {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1l;

        final Structure structure = new StructureDataGen().nextPersisted();
        final Container localContainer = new ContainerDataGen().withStructure(structure,"").friendlyName("container-1-friendly-name").title("container-1-title").nextPersisted();

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(localContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(localContainer.getIdentifier()
                ).nextPersisted();
        APILocator.getVersionableAPI().setWorking(newTemplate);
        APILocator.getVersionableAPI().setLive(newTemplate);

        final Contentlet checkout = APILocator.getContentletAPIImpl().checkout(pageAsset.getInode(), systemUser, false);
        checkout.setStringProperty(HTMLPageAssetAPI.TEMPLATE_FIELD, newTemplate.getIdentifier());

        APILocator.getContentletAPIImpl().checkin(checkout, systemUser, false);

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
        final ContentType contentGenericType = contentTypeAPI.find("webPageContent");

        final ContentletDataGen contentletDataGen = new ContentletDataGen(contentGenericType.id());
        final Contentlet contentlet = contentletDataGen.setProperty("title", "title")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT).languageId(languageId).nextPersisted();


        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final MultiTree multiTree = new MultiTree(pageAsset.getIdentifier(), localContainer.getIdentifier(), contentlet.getIdentifier(), "1", 1);
        multiTreeAPI.saveMultiTree(multiTree);

        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));

        final Response response = pageResource
                .loadJson(request, this.response, pagePath, null, "PREVIEW_MODE", null,
                        "1", null, null);

        RestUtilTest.verifySuccessResponse(response);

        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        assertEquals(pageView.getNumberContents(), 1);
    }

    /**
     * Method to test: {@link PageResource#loadJson(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}
     * Given Scenario: A page has a container with a single contentlet, and that contentlet is then
     *                 archived. Archiving keeps the working version (it only sets deleted=true on the
     *                 version info), so a showLive=false lookup still resolves it in EDIT/PREVIEW mode.
     * Expected Result: The archived contentlet must NOT be rendered on the page in EDIT or PREVIEW mode,
     *                 consistent with LIVE-mode behavior. See issue #35993.
     */
    @Test
    public void testArchivedContentNotRenderedInEditAndPreviewMode()
            throws DotDataException, DotSecurityException {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1L;

        final ContentType containerContentType = new ContentTypeDataGen().nextPersisted();
        final Container localContainer = new ContainerDataGen().withContentType(containerContentType, "")
                .friendlyName("container-archived-friendly-name").title("container-archived-title")
                .nextPersisted();

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(localContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(localContainer.getIdentifier())
                .nextPersisted();
        APILocator.getVersionableAPI().setWorking(newTemplate);
        APILocator.getVersionableAPI().setLive(newTemplate);

        final Contentlet checkout = APILocator.getContentletAPI().checkout(pageAsset.getInode(), systemUser, false);
        checkout.setStringProperty(HTMLPageAssetAPI.TEMPLATE_FIELD, newTemplate.getIdentifier());
        APILocator.getContentletAPI().checkin(checkout, systemUser, false);

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(systemUser);
        final ContentType contentGenericType = contentTypeAPI.find("webPageContent");

        final ContentletDataGen contentletDataGen = new ContentletDataGen(contentGenericType.id());
        final Contentlet contentlet = contentletDataGen.setProperty("title", "title")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT).languageId(languageId).nextPersisted();

        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final MultiTree multiTree = new MultiTree(pageAsset.getIdentifier(), localContainer.getIdentifier(),
                contentlet.getIdentifier(), "1", 1);
        multiTreeAPI.saveMultiTree(multiTree);

        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));

        // Baseline: while the contentlet is live/working it must render in PREVIEW mode.
        // This proves the test setup actually places the content on the page.
        final int previewCountBeforeArchive = renderAndCountContents(PageMode.PREVIEW_MODE);
        assertEquals("Content should render in PREVIEW mode before archiving", 1,
                previewCountBeforeArchive);

        // Archive the contentlet placed in the container
        APILocator.getContentletAPI().archive(contentlet, systemUser, false);
        assertTrue("Contentlet should be archived", contentlet.isArchived());

        // PREVIEW_MODE: archived content must not render
        assertEquals("Archived content must not render in PREVIEW mode", 0,
                renderAndCountContents(PageMode.PREVIEW_MODE));

        // EDIT_MODE: archived content must not render
        assertEquals("Archived content must not render in EDIT mode", 0,
                renderAndCountContents(PageMode.EDIT_MODE));
    }

    /**
     * Renders {@code pagePath} in the given {@link PageMode} via {@link PageResource#loadJson} and
     * returns the number of contentlets placed in the page's containers.
     */
    private int renderAndCountContents(final PageMode mode)
            throws DotDataException, DotSecurityException {
        final Response response = pageResource
                .loadJson(request, this.response, pagePath, null, mode.name(), null, "1", null, null);
        RestUtilTest.verifySuccessResponse(response);
        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        return pageView.getNumberContents();
    }

    @Test
    public void shouldReturnPageByURLPattern()
            throws DotDataException, DotSecurityException, InterruptedException, SystemException, PortalException {

        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);

        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final String baseUrl = String.format("/test%s", System.currentTimeMillis());

        final User systemUser = APILocator.getUserAPI().getSystemUser();

        final ContentType contentType = new ContentTypeDataGen().user(systemUser)
                .host(host)
                .detailPage(pageAsset.getIdentifier())
                .urlMapPattern(String.format("%s/{text}", baseUrl))
                .nextPersisted();

        new FieldDataGen()
                .name("text")
                .velocityVarName("text")
                .type(TextField.class)
                .contentTypeId(contentType.id())
                .nextPersisted();


        final ContentletDataGen contentletDataGen = new ContentletDataGen(contentType.id());
        contentletDataGen
                .setProperty("text", "text")
                .languageId(1)
                .host(host)
                .nextPersisted();

        Thread.sleep(500);

        final Response response = pageResource
                .render(request, this.response, String.format("%s/text", baseUrl), null, "PREVIEW_MODE", null,
                        "1", null, null);

        RestUtilTest.verifySuccessResponse(response);
    }


    /**
     * methodToTest {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}
     * Given Scenario: Create a page with URL Pattern, with a no publish content, and try to get it in ADMIN_MODE
     * ExpectedResult: Should return a 404 HTTP error
     *
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws InterruptedException
     */
    @Test(expected = HTMLPageAssetNotFoundException.class)
    public void shouldReturn404ForPageWithURLPatternWithNotLIVEContentInAdminMode()
            throws DotDataException, DotSecurityException, InterruptedException, SystemException, PortalException {
        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final String baseUrl = String.format("/test%s", System.currentTimeMillis());

        final User systemUser = APILocator.getUserAPI().getSystemUser();

        final ContentType contentType = new ContentTypeDataGen().user(systemUser)
                .host(host)
                .detailPage(pageAsset.getIdentifier())
                .urlMapPattern(String.format("%s/{text}", baseUrl))
                .nextPersisted();

        new FieldDataGen()
                .name("text")
                .velocityVarName("text")
                .type(TextField.class)
                .contentTypeId(contentType.id())
                .nextPersisted();


        final ContentletDataGen contentletDataGen = new ContentletDataGen(contentType.id());
        contentletDataGen
                .setProperty("text", "text")
                .languageId(1)
                .nextPersisted();

        Thread.sleep(500);

        pageResource
                .render(request, this.response, String.format("%s/text", baseUrl), null, PageMode.ADMIN_MODE.toString(), null,
                        "1", null, null);
    }

    /**
     * methodToTest {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}
     * Given Scenario: Create a page with URL Pattern, with a no publish content, and try to get it in ADMIN_MODE
     * ExpectedResult: Should return a 404 HTTP error
     *
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws InterruptedException
     */
    @Test(expected = HTMLPageAssetNotFoundException.class)
    public void shouldReturn404ForPageWithURLPatternWithNotLIVEContentInLiveMode()
            throws DotDataException, DotSecurityException, InterruptedException, SystemException, PortalException {
        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final String baseUrl = String.format("/test%s", System.currentTimeMillis());

        final User systemUser = APILocator.getUserAPI().getSystemUser();

        final ContentType contentType = new ContentTypeDataGen().user(systemUser)
                .host(host)
                .detailPage(pageAsset.getIdentifier())
                .urlMapPattern(String.format("%s/{text}", baseUrl))
                .nextPersisted();

        new FieldDataGen()
                .name("text")
                .velocityVarName("text")
                .type(TextField.class)
                .contentTypeId(contentType.id())
                .nextPersisted();


        final ContentletDataGen contentletDataGen = new ContentletDataGen(contentType.id());
        contentletDataGen
                .setProperty("text", "text")
                .languageId(1)
                .nextPersisted();

        Thread.sleep(500);

        pageResource
                .render(request, this.response, String.format("%s/text", baseUrl), null, PageMode.LIVE.toString(), null,
                        "1", null, null);
    }

    /**
     * Should return about-us/index page
     *
     * @throws JSONException
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void testNumberContentWithNotDrawTemplate() throws DotDataException, DotSecurityException {

        final String pageUri =  pagePath;
        final long languageId = 1;

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final HTMLPageAsset pageByPath = (HTMLPageAsset) APILocator.getHTMLPageAssetAPI().getPageByPath(pageUri, host, languageId, false);

        final Structure structure1 = new StructureDataGen().nextPersisted();
        final Container localContainer1 = new ContainerDataGen()
                .withStructure(structure1,"")
                .friendlyName("container-1-friendly-name")
                .title("container-1-title")
                .nextPersisted();

        final Structure structure2 = new StructureDataGen().nextPersisted();
        final Container localContainer2 = new ContainerDataGen()
                .withStructure(structure2,"")
                .friendlyName("container-2-friendly-name")
                .title("container-2-title")
                .nextPersisted();

        final Template newTemplate = new TemplateDataGen()
                .withContainer(localContainer1.getIdentifier())
                .withContainer(localContainer2.getIdentifier())
                .nextPersisted();

        APILocator.getVersionableAPI().setWorking(newTemplate);
        APILocator.getVersionableAPI().setLive(newTemplate);

        final Contentlet checkout = APILocator.getContentletAPIImpl().checkout(pageByPath.getInode(), systemUser, false);
        checkout.setStringProperty(HTMLPageAssetAPI.TEMPLATE_FIELD, newTemplate.getIdentifier());

        final Contentlet checkin = APILocator.getContentletAPIImpl().checkin(checkout, systemUser, false);

        final Contentlet contentlet =  TestDataUtils.getGenericContentContent(true, 1);

        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final MultiTree multiTree = new MultiTree(pageAsset.getIdentifier(), localContainer1.getIdentifier(), contentlet.getIdentifier(), "1", 1);
        multiTreeAPI.saveMultiTree(multiTree);

        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));

        final Response response = pageResource
                .loadJson(request, this.response, pageUri, null, null, null,
                        String.valueOf(languageId), null, null);

        RestUtilTest.verifySuccessResponse(response);

        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        assertEquals(pageView.getNumberContents(), 1);

    }

    /***
     * Should return page for default persona
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testRenderNotPersonalizationVersion()
            throws DotDataException, DotSecurityException, SystemException, PortalException {
        final String modeParam = "PREVIEW_MODE";
        when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.get(modeParam));
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(2, host);
        final HTMLPageAsset page = pageRenderTest.getPage();

        final ContentType contentTypePersona = APILocator.getContentTypeAPI(APILocator.systemUser()).find("persona");
        final Contentlet persona = new ContentletDataGen(contentTypePersona.id())
                .setProperty("name", "name")
                .setProperty("keyTag", "keyTag")
                .host(host)
                .languageId(1)
                .nextPersisted();

        when(initDataObject.getUser()).thenReturn(APILocator.systemUser());

        final Response response = pageResource
                .render(request, this.response, page.getURI(), null, modeParam, persona.getIdentifier(),
                        String.valueOf(languageId), null, null);

        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        PageRenderVerifier.verifyPageView(pageView, pageRenderTest, APILocator.systemUser());

        assertNull(pageView.getViewAs().getPersona());
    }

    /***
     * Given Scenario: Page with /folder/example url is created and also Vanity urls with regex and forward to group matching parameters (${number})
     * ExpectedResult: Should return the correct forwardTo value for the regex vanity url when the action is 301
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testRenderWithVanityUrlWithRegex()
            throws DotDataException, DotSecurityException, SystemException, PortalException {
        final String modeParam = "PREVIEW_MODE";
        when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.get(modeParam));
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);


        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();

        final Folder folder = new FolderDataGen()
                .site(host)
                .name("folder")
                .nextPersisted();

        final HTMLPageAsset pageAsset = (HTMLPageAsset) new HTMLPageDataGen(folder, template)
                .host(host)
                .languageId(1)
                .pageURL("example")
                .nextPersisted();

        //Full path would be /folder/example/

        APILocator.getVersionableAPI().setWorking(pageAsset);
        APILocator.getVersionableAPI().setLive(pageAsset);

        Contentlet vanityURLContentlet = null;
        long i = System.currentTimeMillis();
        String title = "VanityURL" + i;
        String forwardTo = "$1";
        int action = 301;
        int order = 1;


        // First case - regex with group matching to the first group $1, should forward to what the url has to the left

        String uri = "(.*)/example.*";

        vanityURLContentlet = filtersUtil.createVanityUrl(title, host, uri,
                forwardTo, action, order, languageId);

        filtersUtil.publishVanityUrl(vanityURLContentlet);

        when(initDataObject.getUser()).thenReturn(APILocator.systemUser());

        final Response response = pageResourceWithHelper
                .render(request, this.response, pageAsset.getURI(), null, modeParam, null,
                        String.valueOf(languageId), null, null);

        final EmptyPageView pageView = (EmptyPageView) ((ResponseEntityView) response.getEntity()).getEntity();

        assertEquals(pageView.getCachedVanityUrl().forwardTo, "/folder");

        filtersUtil.unpublishVanityURL(vanityURLContentlet);


        //Second case - should forward to the left group, and should be the root

        uri = "(.*)/folder/.*";

        Contentlet vanityURLContentlet2 = filtersUtil.createVanityUrl(title, host, uri,
                forwardTo, action, order, languageId);

        filtersUtil.publishVanityUrl(vanityURLContentlet2);

        final Response response2 = pageResourceWithHelper
                .render(request, this.response, pageAsset.getURI(), null, modeParam, null,
                        String.valueOf(languageId), null, null);

        final EmptyPageView pageView2 = (EmptyPageView) ((ResponseEntityView) response2.getEntity()).getEntity();

        assertEquals(pageView2.getCachedVanityUrl().forwardTo, "/");
    }

    /***
     * Should return page for a persona
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testRenderPersonalizationVersion()
            throws DotDataException, DotSecurityException, SystemException, PortalException {

        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(2, host);
        final HTMLPageAsset page = pageRenderTest.getPage();

        final ContentType contentTypePersona = APILocator.getContentTypeAPI(APILocator.systemUser()).find("persona");
        final Contentlet persona = new ContentletDataGen(contentTypePersona.id())
                .setProperty("name", "name")
                .setProperty("keyTag", "keyTag")
                .host(host)
                .languageId(languageId)
                .nextPersisted();

        final Container container = pageRenderTest.getFirstContainer();
        pageRenderTest.addContent(container);

        APILocator.getMultiTreeAPI().copyPersonalizationForPage(
                page.getIdentifier(),
                Persona.DOT_PERSONA_PREFIX_SCHEME + StringPool.COLON + persona.getIdentifier(),
                VariantAPI.DEFAULT_VARIANT.name()
        );

        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));

        final Response response = pageResource
                .render(request, this.response, page.getURI(), null, null, persona.getIdentifier(),
                        String.valueOf(languageId), null, null);

        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        PageRenderVerifier.verifyPageView(pageView, pageRenderTest, user);

        assertNull(pageView.getViewAs().getPersona());
    }

    /***
     * methodToTest {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}
     * Given Scenario: Create a page with two containers and a content in each of then
     * ExpectedResult: Should render the containers with the contents, the check it look into the render code the
     * content div <pre>assertTrue(code.indexOf("data-dot-object=\"contentlet\"") != -1)</pre>
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testShouldRenderContainers()
            throws DotDataException, DotSecurityException, InterruptedException, SystemException, PortalException {
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(APILocator.systemUser());

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(2, host);
        final HTMLPageAsset page = pageRenderTest.getPage();

        when(initDataObject.getUser()).thenReturn(APILocator.systemUser());

        final Collection<String> containersId = pageRenderTest.getContainersId();

        for (final String id : containersId) {
            final Container container = pageRenderTest.getContainer(id);
            pageRenderTest.addContent(container);
        }

        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));

        final Response response = pageResource
                .render(request, this.response, page.getURI(), null, "EDIT_MODE", null,
                        String.valueOf(languageId), null, null);

        final PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        PageRenderVerifier.verifyPageView(pageView, pageRenderTest, APILocator.systemUser());

        final Collection<? extends ContainerRendered> containers = (Collection<ContainerRendered>) pageView.getContainers();
        assertFalse(containers.isEmpty());

        for (ContainerRendered container : containers) {
            final Map<String, Object> rendered = container.getRendered();
            final Collection<Object> codes = rendered.values();
            assertFalse(codes.isEmpty());

            for (final Object code : codes) {
                assertTrue(code.toString().contains("data-dot-object=\"container\""));
                assertTrue(code.toString().contains("data-dot-object=\"contentlet\""));
            }
        }
        assertNull(pageView.getViewAs().getPersona());
    }


    /**
     * methodToTest {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}
     * Given Scenario: Create a page with not LIVE version, then publish the page, and then update the page to crate a
     * new working version
     * ExpectedResult: Should return a LIVE attribute to true just in after the page is publish
     */

    @Test()
    public void shouldReturnLIVE()
            throws DotDataException, DotSecurityException, SystemException, PortalException {
        when(request.getParameter(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.PREVIEW_MODE.toString());
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(APILocator.systemUser());

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();

        final PageRenderTestUtil.PageRenderTest pageRenderTest = PageRenderTestUtil.createPage(2, host, false);
        HTMLPageAsset page = pageRenderTest.getPage();

        when(initDataObject.getUser()).thenReturn(APILocator.systemUser());

        Response response = pageResource
                .render(request, this.response, page.getURI(), null, PageMode.PREVIEW_MODE.toString(), null,
                        String.valueOf(languageId), null, null);

        PageView pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        assertFalse(pageView.isLive());


        //Publish the page
        APILocator.getContentletAPI().publish(page, user, false);

        response = pageResource
                .render(request, this.response, page.getURI(), null, PageMode.PREVIEW_MODE.toString(), null,
                        String.valueOf(languageId), null, null);

        pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        assertTrue(pageView.isLive());

        //Create a new working version
        final Contentlet checkout = APILocator.getContentletAPI().checkout(page.getInode(), user, false);
        APILocator.getContentletAPI().checkin(checkout, user, false);

        response = pageResource
                .render(request, this.response, page.getURI(), null, PageMode.PREVIEW_MODE.toString(), null,
                        String.valueOf(languageId), null, null);

        pageView = (PageView) ((ResponseEntityView) response.getEntity()).getEntity();
        assertTrue(pageView.isLive());
    }


    /**
     * Method to test: {@link PageResource#saveLayout(HttpServletRequest, HttpServletResponse, PageForm)}
     * Given Scenario: Create a page with a content into a container add using #parseContainer, and save a new layout to this page
     * ExpectedResult: The content should not blows away (the UUID should kepp with the same value)
     *
     * @throws Exception
     */
    @Test
    public void shouldKeepTheAParserContainerContentAfterLayoutSaved()
            throws DotDataException, DotSecurityException, IOException, SystemException, PortalException {
        final Folder folder = new FolderDataGen().site(host).nextPersisted();

        final User systemUser = APILocator.systemUser();
        final String modeParam = "PREVIEW_MODE";
        when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.get(modeParam));
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(systemUser);

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();
        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));

        final String pageName = "testPage-"+System.currentTimeMillis();
        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(languageId)
                .pageURL(pageName)
                .title(pageName)
                .nextPersisted();

        page.setIndexPolicy(IndexPolicy.WAIT_FOR);
        page.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
        page.setBoolProperty(Contentlet.IS_TEST_MODE, true);
        APILocator.getContentletAPI().publish(page, systemUser, false);

        when(initDataObject.getUser()).thenReturn(systemUser);

        final Contentlet contentlet1 = new ContentletDataGen(contentGenericType.id())
                .languageId(languageId)
                .folder(folder)
                .host(host)
                .setProperty("title", "content1")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .nextPersisted();

        contentlet1.setIndexPolicy(IndexPolicy.WAIT_FOR);
        contentlet1.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
        contentlet1.setBoolProperty(Contentlet.IS_TEST_MODE, true);
        APILocator.getContentletAPI().publish(contentlet1, systemUser, false);

        final MultiTree multiTree = new MultiTree(page.getIdentifier(), container1.getIdentifier(), contentlet1.getIdentifier(),"1",0);
        APILocator.getMultiTreeAPI().saveMultiTree(multiTree);

        final Response response = pageResource
                .render(request, this.response, page.getURI(), null, modeParam, null,
                        String.valueOf(languageId), null, null);

        final HTMLPageAssetRendered htmlPageAssetRendered = (HTMLPageAssetRendered) ((ResponseEntityView) response.getEntity()).getEntity();

        assertEquals("Rendered HTML Page is NOT the same as the expected one", "<div>" + TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT + "</div><div></div>"
                + SDK_EDITOR_SCRIPT_SOURCE, htmlPageAssetRendered.getHtml());

        final ObjectMapper MAPPER = new ObjectMapper();
        final String layoutString =
                "{" +
                    "\"layout\": {" +
                        "\"body\": {" +
                            "\"rows\": [" +
                                "{" +
                                    "\"columns\": [" +
                                        "{" +
                                            "\"leftOffset\": 1," +
                                            "\"width\": 12," +
                                            "\"containers\": [" +
                                                "{" +
                                                    "\"identifier\":\"" + container2.getIdentifier() + "\"," +
                                                    "\"uuid\": \"1\"" +
                                                "}" +
                                            "]" +
                                        "}" +
                                    "]" +
                                "}" +
                             "]" +
                          "}" +
                    "}" +
                "}";

        final PageForm.Builder builder = MAPPER.readValue(layoutString, PageForm.Builder.class);
        pageResource.saveLayout(request, this.response, builder.build());

        final List<MultiTree> multiTrees = APILocator.getMultiTreeAPI().getMultiTrees(page.getIdentifier());

        assertEquals(1, multiTrees.size());
        assertEquals("1", multiTrees.get(0).getRelationType());
    }

    /**
     * Method to test: {@link PageResource#saveLayout(HttpServletRequest, HttpServletResponse, PageForm)}
     * Given Scenario: When a Template have a {@link FileAssetContainer}
     * ExpectedResult: Should response with the absolute path
     *
     * @throws Exception
     */
    @Test
    public void shouldResponseWith()
            throws DotDataException, DotSecurityException, IOException, SystemException, PortalException {
        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final Folder folder = new FolderDataGen().site(host).nextPersisted();

        final User systemUser = APILocator.systemUser();
        final String modeParam = "PREVIEW_MODE";
        when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.get(modeParam));
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(systemUser);

        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();
        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(String.valueOf(languageId));
        when(request.getParameter("host_id")).thenReturn(host.getIdentifier());

        final String pageName = "testPage-"+System.currentTimeMillis();

        final String testContainer = "/test-get-container" + System.currentTimeMillis();
        Container container  = new ContainerAsFileDataGen().host(host).folderName(testContainer).nextPersisted();

        container = APILocator.getContainerAPI().find(container.getInode(), systemUser, true);

        final Template template = new TemplateDataGen()
                .withContainer(container.getIdentifier())
                .nextPersisted();

        final HTMLPageAsset page = new HTMLPageDataGen(folder, template)
                .languageId(languageId)
                .pageURL(pageName)
                .title(pageName)
                .nextPersisted();

        page.setIndexPolicy(IndexPolicy.WAIT_FOR);
        page.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
        page.setBoolProperty(Contentlet.IS_TEST_MODE, true);
        APILocator.getContentletAPI().publish(page, systemUser, false);

        when(initDataObject.getUser()).thenReturn(systemUser);

        final Contentlet contentlet1 = new ContentletDataGen(contentGenericType.id())
                .languageId(languageId)
                .folder(folder)
                .host(host)
                .setProperty("title", "content1")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .nextPersisted();

        contentlet1.setIndexPolicy(IndexPolicy.WAIT_FOR);
        contentlet1.setIndexPolicyDependencies(IndexPolicy.WAIT_FOR);
        contentlet1.setBoolProperty(Contentlet.IS_TEST_MODE, true);
        APILocator.getContentletAPI().publish(contentlet1, systemUser, false);

        final MultiTree multiTree = new MultiTree(page.getIdentifier(), ((FileAssetContainer) container).getPath(), contentlet1.getIdentifier(),"1",0);
        APILocator.getMultiTreeAPI().saveMultiTree(multiTree);

        final Response response = pageResource
                .render(request, this.response, page.getURI(), null, modeParam, null,
                        String.valueOf(languageId), null, null);

        final HTMLPageAssetRendered htmlPageAssetRendered = (HTMLPageAssetRendered) ((ResponseEntityView) response.getEntity()).getEntity();

        assertEquals(1, htmlPageAssetRendered.getContainers().size());
        final ContainerRaw containerRaw = htmlPageAssetRendered.getContainers().iterator().next();

        assertEquals(
                FileAssetContainerUtil.getInstance().getFullPath((FileAssetContainer) container),
                containerRaw.getContainerView().getPath()
        );
    }

    /**
     * Utility method used to create an instance of the {@link PageContainerForm} object with the provided data.
     *
     * @param containerId   The Container ID.
     * @param contentletIds The Contentlets being added to the Container.
     * @param containerUUID The unique Container UUID.
     *
     * @return The {@link PageContainerForm} object.
     */
    private PageContainerForm createPageContainerForm(final String containerId, final List<String> contentletIds,
                                                      final String containerUUID) {
        final List<ContainerEntry> entries = new ArrayList<>();
        final ContainerEntry containerEntry = new ContainerEntry(null, containerId, containerUUID);
        contentletIds.forEach(containerEntry::addContentId);
        entries.add(containerEntry);
        return new PageContainerForm(entries, null);
    }

    /**
     * <ul>
     *     <li><b>Method to Test:</b> {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}</li>
     *     <li><b>Given Scenario:</b> In Edit Mode, test the rest API</li>
     *     <li><b>Expected Result:</b> Receive the on-number-of-pages data attribute for the contentlet object inside rendered element.</li>
     * </ul>
     */
    @Test
    public void testOnNumberOfPagesDataAttribute_render() throws DotDataException, SystemException, DotSecurityException,
                                                                PortalException {

        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);

        // Initialization
        final String modeParam = "EDIT_MODE";
        final Language defaultLang = APILocator.getLanguageAPI().getDefaultLanguage();
        final long languageId = defaultLang.getId();

        // Test data generation
        final PageRenderTestUtil.PageRenderTest pageRenderTestOne = PageRenderTestUtil.createPage(1, this.host);
        final HTMLPageAsset pageOne = pageRenderTestOne.getPage();
        final Container container = pageRenderTestOne.getFirstContainer();
        final Contentlet testContent = pageRenderTestOne.addContent(container);
        Response pageResponse = this.pageResource.render(this.request, this.response, pageOne.getURI(), null, modeParam, null,
                String.valueOf(languageId), null, null);

        final HTMLPageAssetRendered htmlPageAssetRendered =
                (HTMLPageAssetRendered) ((ResponseEntityView<?>) pageResponse.getEntity()).getEntity();

        final ContainerRaw containerRaw = htmlPageAssetRendered.getContainers().stream().findFirst().orElse(null);
        // Assertions
        assertTrue(containerRaw.toString().contains("data-dot-on-number-of-pages="));
    }

    /**
     * <ul>
     *     <li><b>Method to Test:</b> {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}</li>
     *     <li><b>Given Scenario:</b> The deviceInode is not set as part of the request</li>
     *     <li><b>Expected Result:</b> The {@link WebKeys#CURRENT_DEVICE} is removed from session</li>
     * </ul>
     */
    @Test
    public void testCleanUpSessionWhenDeviceInodeIsNull() throws Exception {
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);

        pageResource.render(request, response, pagePath, null, null, null, APILocator.getLanguageAPI().getDefaultLanguage().getLanguage(), null, null);

        verify(session).removeAttribute(WebKeys.CURRENT_DEVICE);
    }

    /**
     * <ul>
     *     <li><b>Method to Test:</b> {@link PageResource#render(HttpServletRequest, HttpServletResponse, String, String, String, String, String, String, String)}</li>
     *     <li><b>Given Scenario:</b> The deviceInode in the request is blank</li>
     *     <li><b>Expected Result:</b> The {@link WebKeys#CURRENT_DEVICE} is removed from session</li>
     * </ul>
     */
    @Test
    public void testCleanUpSessionWhenDeviceInodeIsBlank() throws Exception {
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);

        pageResource.render(request, response, pagePath, null, null, null, APILocator.getLanguageAPI().getDefaultLanguage().getLanguage(), "", null);

        verify(session).removeAttribute(WebKeys.CURRENT_DEVICE);
    }

    /**
     * This is probably the most intricate test in this class.
     * It tests the behavior of the page rendering when a contentlet is published in the future.
     * This explains the complexity of the test:
     * 1. We need to create a page with a container and a contentlet.
     * 2. The container has to hold a widget that will render the contentlet in the future using the dotcontent velocity tool.
     * 3. The container and the widget must be published.
     * 4. Then we need to create a contentlet that will be published in the future. in this case we're going to use a blog
     * 5. We need to publish the page and everything else. But the blog. The blog is set to be published in the future using the publishDate property.
     * 6. The blog content-type must be prepared indicating what property will be used as the publish date.
     * Given scenario: A page with a container and a contentlet is created. The contentlet is published in a future date.
     * Expected result: The contentlet should be rendered in the page once we pass the future date as a parameter.
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testRenderWithTimeMachineUsingDotContentViewTool()
            throws DotDataException, DotSecurityException, WebAssetException, JsonProcessingException {

        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);

            // Calculate the date relative to today
            // Publish Date is 10 days from now
            final LocalDateTime relativeDate1 = LocalDateTime.now().plusDays(10);
            final Instant relativeInstant1 = relativeDate1.atZone(utc.toZoneId()).toInstant();
            final Date publishDate = Date.from(relativeInstant1);

            // Time Machine Date is 11 days from now
            final LocalDateTime relativeDate2 = LocalDateTime.now().plusDays(10).plusHours(1);
            final Instant relativeInstant2 = relativeDate2.atZone(utc.toZoneId()).toInstant();
            final Date timeMachineDate = Date.from(relativeInstant2);

            final LocalDateTime relativeDate3 = LocalDateTime.now().plusDays(4);
            final Instant relativeInstant3 = relativeDate3.atZone(utc.toZoneId()).toInstant();
            final Date timeMachineDateBefore = Date.from(relativeInstant3);

            //Then we should get the content after publish date
            validatePageRendering(PageMode.LIVE, false, null, null);
            validatePageRendering(PageMode.PREVIEW_MODE, false, null, null);
            validatePageRendering(PageMode.EDIT_MODE, false, null, null);
            validatePageRendering(PageMode.ADMIN_MODE, false, null, null);

            validatePageRendering(PageMode.LIVE, true, publishDate, timeMachineDate);
            validatePageRendering(PageMode.PREVIEW_MODE, true, publishDate, timeMachineDate);
            validatePageRendering(PageMode.EDIT_MODE, true, publishDate, timeMachineDate);
            validatePageRendering(PageMode.ADMIN_MODE, true, publishDate, timeMachineDate);

            validatePageRendering(PageMode.LIVE, false, publishDate, timeMachineDateBefore);
            validatePageRendering(PageMode.PREVIEW_MODE, false, publishDate, timeMachineDateBefore);
            validatePageRendering(PageMode.EDIT_MODE, false, publishDate, timeMachineDateBefore);
            validatePageRendering(PageMode.ADMIN_MODE, false, publishDate, timeMachineDateBefore);
        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    /**
     * Widget code that will render the contentlet in the future
     * This mirrors the code we ship with the dotCMS this is how we actually render the contentlets in the future
     * @param host the host our content is in
     * @param contentType the content type of the content we want to render
     * @return the widget code
     */
    String widgetCode(final Host host, final ContentType contentType) {
        return String.format(
                "#set($blogs = $dotcontent.pullPerPage(\"+contentType:%s +(conhost:%s conhost:SYSTEM_HOST) +variant:default\", 0, 100, null))\n" +
                "#set($resultList = []) \n" +
                "#foreach($con in $blogs)\n" +
                   "    #set($resultdoc = {})\n" +
                   "    #set($resultdoc.identifier = ${con.identifier})\n" +
                   "    #set($resultdoc.inode = ${con.inode})\n" +
                   "    #set($resultdoc.title = $!{con.title})\n" +
                   "    #set($notUsedValue = $resultList.add($resultdoc))\n" +
                 "#end\n" +
                 "!$dotJSON.put(\"posts\", $resultList)",
                contentType.variable(), host.getIdentifier()
        );
    }

    /**
     *
     * @param mode PageMode
     * @param expectContentlet true if we expect a contentlet to be rendered, false otherwise
     * @param publishDate the publish-date of the contentlet null if the contentlet is needed to be published right away
     * @param timeMachineDate the date to be used as time machine
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws WebAssetException
     */
    private void validatePageRendering(final PageMode mode, final boolean expectContentlet, final Date publishDate, final Date timeMachineDate)
            throws DotDataException, DotSecurityException, WebAssetException, JsonProcessingException {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1L;
        final ContentType blogLikeContentType = TestDataUtils.getBlogLikeContentType();

        final Structure structure = new StructureDataGen().nextPersisted();
        final Container myContainer = new ContainerDataGen()
                .withStructure(structure, "")
                .friendlyName("container-friendly-name" + System.currentTimeMillis())
                .title("container-title")
                .site(host)
                .nextPersisted();

        ContainerDataGen.publish(myContainer);

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(myContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(myContainer.getIdentifier())
                .nextPersisted();

        final VersionableAPI versionableAPI = APILocator.getVersionableAPI();
        versionableAPI.setWorking(newTemplate);
        versionableAPI.setLive(newTemplate);

        final String myFolderName = "folder-" + System.currentTimeMillis();
        final Folder myFolder = new FolderDataGen().name(myFolderName).site(host).nextPersisted();
        final String myPageName = "my-testPage-" + System.currentTimeMillis();
        final HTMLPageAsset myPage = new HTMLPageDataGen(myFolder, newTemplate)
                .languageId(languageId)
                .pageURL(myPageName)
                .title(myPageName)
                .nextPersisted();

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        contentletAPI.publish(myPage, systemUser, false);
        //  These are the blogs that will be shown in the widget
        // if it's published then it'll show immediately otherwise it'll show in the future
        // if it's set to show then we need to pass the time machine date to show it
        //Our blog content type has to have a publishDate field set otherwise it will never make it properly into the index
        assertNotNull(blogLikeContentType.publishDateVar());

        final ContentletDataGen blogsDataGen = new ContentletDataGen(blogLikeContentType.id())
                .languageId(languageId)
                .host(host)
                .setProperty("title", "myBlogTest")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .languageId(languageId)
                .setProperty(Contentlet.IS_TEST_MODE, true);

        if (null != publishDate) {
            blogsDataGen.setProperty("publishDate", publishDate);  // Set the publish-date in the future
        }
        final Contentlet blog = blogsDataGen.nextPersisted();
        assertNotNull(blog.getIdentifier());
        if (null != publishDate) {
            assertFalse(blog.isLive());
        }

        //Here we're testing the time machine  query will return contentlets that are published in the future
        if(null != timeMachineDate ) {
            final String query = String.format(
                    "+contentType:%s +(conhost:%s conhost:SYSTEM_HOST) +variant:default +live:true",
                    blogLikeContentType.variable(), host.getIdentifier());
            final PaginatedContentList<Contentlet> pull = ContentUtils.pullPerPage(query, 0, 10,
                    null, APILocator.systemUser(), String.valueOf(timeMachineDate.getTime()));
            if(expectContentlet) {
                assertFalse("We should get items from using the time-machine date", pull.isEmpty());
            } else {
                assertTrue("We should not get items from using the time-machine date", pull.isEmpty());
            }
        }

        // Create a widget to show the blog
        //The widget hold the code that calls the $dotcontent.pullPerPage view tool which takes into consideration the tm date
        //in a nutshell, the widget will show the blog if the tm date is greater than the publish-date
        //This is how we accomplish the time machine feature
        final ContentType widgetLikeContentType = TestDataUtils.getWidgetLikeContentType(()-> widgetCode(host, blogLikeContentType));
        final Contentlet myWidget = new ContentletDataGen(widgetLikeContentType)
                .languageId(languageId)
                .host(host)
                .setProperty("widgetTitle", "myWidgetThatCallsDotContent#pullPerPageSoThatTimeMachineWorks")
                .setProperty("code","meh.")
                .nextPersisted();
        ContentletDataGen.publish(myWidget);

        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final MultiTree multiTree = new MultiTree(myPage.getIdentifier(),
                myContainer.getIdentifier(), myWidget.getIdentifier(), "1", 1);
        multiTreeAPI.saveMultiTree(multiTree);

        when(request.getAttribute(WebKeys.HTMLPAGE_LANGUAGE)).thenReturn(
                String.valueOf(languageId));

        String futureIso8601 = null;
        if (null != timeMachineDate) {
            // Convert the date to ISO 8601 format if necessary
            futureIso8601 = timeMachineDate.toInstant().toString();
        }

        HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
        HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);

        //This param is required to be live to behave correctly when building the query
        when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
        when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(systemUser);

        final String myPagePath = String.format("/%s/%s", myFolderName, myPageName);
        final Response myResponse = pageResource
                .loadJson(this.request, this.response, myPagePath, null, mode.name(), null,
                        String.valueOf(languageId), null, futureIso8601);

        RestUtilTest.verifySuccessResponse(myResponse);

        final PageView pageView = (PageView) ((ResponseEntityView<?>) myResponse.getEntity()).getEntity();
        final ObjectMapper objectMapper = new ObjectMapper();
        final String json = objectMapper.writeValueAsString(pageView);
        final JsonNode node = objectMapper.readTree(json);
        final Optional<JsonNode> widgetCodeJSON = findNode(node, "widgetCodeJSON");

        if(widgetCodeJSON.isPresent()){
            final JsonNode posts = widgetCodeJSON.get().get("posts");
            if(expectContentlet){
                assertFalse(posts.isEmpty());
            } else {
                assertTrue(posts.isEmpty());
            }
        } else {
            assertFalse(expectContentlet);
        }
    }

    /**
     * Given scenario: A page with a container and a contentlet is created. The contentlet is published in a future date.
     * Expected result:  The contentlet should be rendered in the page once we pass the future date as a parameter.
     * When no future date is passed, the contentlet should not be rendered. we should get the last published version
     * @throws WebAssetException
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void TestRenderWithTimeMachineUsingContainers()
            throws WebAssetException, DotDataException, DotSecurityException {
        final User systemUser = APILocator.systemUser();
        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);
            final Instant instant = LocalDateTime.now().plusDays(4).atZone(utc.toZoneId()).toInstant();
            final String matchingFutureIso8601 = instant.toString();
            final Date publishDate = Date.from(instant);
            final PageInfo pageInfo = createTestPage(List.of("Blog 1", "Blog 2", "Blog 3"), publishDate);

            final List<Contentlet> versions = APILocator.getContentletAPI()
                    .findAllVersions(new Identifier(pageInfo.identifier), systemUser,
                            false);
            //sort in ascending order given that the first version is the oldest
            versions.sort(Comparator.comparing(Contentlet::getModDate));
            // This remains an old working version
            assertFalse(versions.get(0).isLive());
            assertEquals("Blog 1", versions.get(0).getTitle());
            // This is published right away
            assertTrue(versions.get(1).isLive());
            assertEquals("Blog 2", versions.get(1).getTitle());
            // This remains unpublished as it's set to be published in the future
            assertFalse(versions.get(2).isLive());
            assertEquals("Blog 3", versions.get(2).getTitle());

            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);

            //This param is required to be live to behave correctly when building the query
            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(systemUser);

            validatePageContents(pageInfo.pageUri, matchingFutureIso8601, "Blog 3", false);
            validatePageContents(pageInfo.pageUri, null, "Blog 2", true);


        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    /**
     * Validate the page contents
     * @param pageUri the page URI to render
     * @param futureTimeMachineIso8601 the future time machine date
     * @param expectedTitle the expected title of the contentlet
     * @param live true if the contentlet is expected to be live, false otherwise
     * @throws DotDataException
     * @throws DotSecurityException
     */
    private void validatePageContents(final String pageUri, final String futureTimeMachineIso8601, final String expectedTitle, final boolean live)
            throws DotDataException, DotSecurityException {
        final Response endpointResponse = pageResource
                .loadJson(this.request, this.response, pageUri, null, PageMode.LIVE.name(), null,
                        "1", null, futureTimeMachineIso8601);

        RestUtilTest.verifySuccessResponse(endpointResponse);
        final PageView pageView = (PageView) ((ResponseEntityView<?>) endpointResponse.getEntity()).getEntity();
        final List<? extends ContainerRaw> containers = (List<? extends ContainerRaw>)pageView.getContainers();
        assertEquals(1, containers.size());
        assertEquals(1, containers.get(0).getContentlets().size());
        final Contentlet contentlet = containers.get(0).getContentlets().get("uuid-1").get(0);
        assertEquals(expectedTitle, contentlet.getTitle());
        assertEquals(live, contentlet.isLive());
    }


    /**
     * Page information containing the page URI, the identifier of the last blog and the inodes of all the blogs
     */
    static class PageInfo {

        final String pageUri;
        final String identifier;
        final Set<String> inodes;
        final Set<String> expiredInodes;
        final Set<String> validInodes;

        PageInfo(String pageUri, final String identifier, Set<String> inodes) {
           this(pageUri, identifier, inodes, new HashSet<>(), new HashSet<>());
        }

        PageInfo(String pageUri, final String identifier, Set<String> inodes, Set<String> expiredInodes, Set<String> validInodes) {
            this.pageUri = pageUri;
            this.identifier = identifier;
            this.inodes = inodes;
            this.expiredInodes = expiredInodes;
            this.validInodes = validInodes;
        }

    }

    /**
     * Create a test page with a container and a blog contentlet
     * Only the last blog will be published in the future. The rest of them will be published right away
     * @param titles the titles of the blogs to be created
     * @param publishDate the date will be set on the last blog to be published in the future
     * @return the page information containing the page URI, the identifier of the last blog and the inodes of all the blogs
     * @throws DotDataException if there is an error creating the page
     * @throws DotSecurityException if there is an error creating the page
     * @throws WebAssetException if there is an error creating the page
     */
    PageInfo createTestPage(final List<String> titles, final Date publishDate)
            throws DotDataException, DotSecurityException, WebAssetException {
        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1L;
        final ContentType blogLikeContentType = TestDataUtils.getBlogLikeContentType();

        final Structure structure = new StructureDataGen().nextPersisted();
        final Container myContainer = new ContainerDataGen()
                .withStructure(structure, "")
                .friendlyName("container-friendly-name" + System.currentTimeMillis())
                .title("container-title")
                .site(host)
                .nextPersisted();

        ContainerDataGen.publish(myContainer);

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(myContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(myContainer.getIdentifier())
                .nextPersisted();

        final VersionableAPI versionableAPI = APILocator.getVersionableAPI();
        versionableAPI.setWorking(newTemplate);
        versionableAPI.setLive(newTemplate);

        final String myFolderName = "folder-" + System.currentTimeMillis();
        final Folder myFolder = new FolderDataGen().name(myFolderName).site(host).nextPersisted();
        final String myPageName = "my-future-tm-test-page-" + System.currentTimeMillis();
        final HTMLPageAsset myPage = new HTMLPageDataGen(myFolder, newTemplate)
                .languageId(languageId)
                .pageURL(myPageName)
                .title(myPageName)
                .nextPersisted();

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        contentletAPI.publish(myPage, systemUser, false);
        //  These are the blogs that will be shown in the widget
        // if it's published then it'll show immediately otherwise it'll show in the future
        // if it's set to show then we need to pass the time machine date to show it
        //Our blog content type has to have a publishDate field set otherwise it will never make it properly into the index
        assertNotNull(blogLikeContentType.publishDateVar());
        final Set<String> inodes = new HashSet<>();
        String identifier = null;
        Contentlet blog = null;
        final ListIterator<String> iterator = titles.listIterator();
        while (iterator.hasNext()) {
            final String title = iterator.next();
            final boolean isLast = !iterator.hasNext();
            if (null == blog) {
                final ContentletDataGen blogsDataGen = new ContentletDataGen(blogLikeContentType.id())
                        .languageId(languageId)
                        .host(host)
                        .setProperty("title", title)
                        .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                        .setPolicy(IndexPolicy.WAIT_FOR)
                        .languageId(languageId)
                        .setProperty(Contentlet.IS_TEST_MODE, true);
                // only the last element we push should have a publish-date
                if (isLast && null != publishDate) {
                    blogsDataGen.setProperty("publishDate", publishDate);  // Set the publish-date in the future
                    blog = blogsDataGen.nextPersisted();
                } else {
                    blog = blogsDataGen.nextPersistedAndPublish();
                }
            } else {
                final Map <String, Object> newProps = new HashMap<>();
                newProps.put("title", title);
                if (isLast && null != publishDate) {
                    newProps.put("publishDate", publishDate);  // Set the publish-date in the future
                }
                blog = ContentletDataGen.createNewVersion(blog, VariantAPI.DEFAULT_VARIANT, newProps);
                // This should take care of publishing in the future given that we have provided a publish-date
                ContentletDataGen.publish(blog);
            }

            inodes.add(blog.getInode());

            assertNotNull(blog.getIdentifier());

            if(null != identifier){
                //This should never fail all versions should share the same identifier just making sure
               assertEquals(identifier, blog.getIdentifier());
            }

            identifier = blog.getIdentifier();

            if (isLast){
                //finally we add the blog to the container and the container to the page
                final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
                final MultiTree multiTree = new MultiTree(myPage.getIdentifier(),
                        myContainer.getIdentifier(), blog.getIdentifier(), "1", 1);
                multiTreeAPI.saveMultiTree(multiTree);
            }
        }
        assertEquals(titles.size(), inodes.size());
        final String myPagePath = String.format("/%s/%s", myFolderName, myPageName);
        Logger.info(this, "Page Path: " + myPagePath);
        return new PageInfo(myPagePath, identifier, inodes);

    }

        /**
         * Utility method to find a node in a JSON tree
         * @param currentNode
         * @param nodeName
         * @return
         */
    public static Optional<JsonNode> findNode(final JsonNode currentNode, final String nodeName) {
        if (currentNode.has(nodeName)) {
            return Optional.of(currentNode.get(nodeName));  // Node found in the current level
        }

        // if the current node is an object or array, iterate over its children
        Iterator<JsonNode> elements = currentNode.elements();
        while (elements.hasNext()) {
            JsonNode child = elements.next();
            Optional<JsonNode> result = findNode(child, nodeName);  // recursive call
            if (result.isPresent()) {
                return result;
            }
        }

        return Optional.empty();  // Node not found
    }

    /**
     * Create a page with a container and a blog contentlet that has a publish-date set but isn't published
     * @param title
     * @param publishDate
     * @return
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws WebAssetException
     */
    PageInfo createPageWithWorkingContentAndPublishDateSet(String title, Date publishDate) throws DotDataException, DotSecurityException, WebAssetException {
        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1L;
        final ContentType blogLikeContentType = TestDataUtils.getBlogLikeContentType();

        final Structure structure = new StructureDataGen().nextPersisted();
        final Container myContainer = new ContainerDataGen()
                .withStructure(structure, "")
                .friendlyName("container-friendly-name" + System.currentTimeMillis())
                .title("container-title")
                .site(host)
                .nextPersisted();

        ContainerDataGen.publish(myContainer);

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(myContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(myContainer.getIdentifier())
                .nextPersisted();

        final VersionableAPI versionableAPI = APILocator.getVersionableAPI();
        versionableAPI.setWorking(newTemplate);
        versionableAPI.setLive(newTemplate);

        final String myFolderName = "folder-" + System.currentTimeMillis();
        final Folder myFolder = new FolderDataGen().name(myFolderName).site(host).nextPersisted();
        final String myPageName = "my-future-tm-test-page-working-saved-content-" + System.currentTimeMillis();
        final HTMLPageAsset myPage = new HTMLPageDataGen(myFolder, newTemplate)
                .languageId(languageId)
                .pageURL(myPageName)
                .title(myPageName)
                .nextPersisted();

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        contentletAPI.publish(myPage, systemUser, false);
        //  These are the blogs that will be shown in the widget
        // if it's published then it'll show immediately otherwise it'll show in the future
        // if it's set to show then we need to pass the time machine date to show it
        //Our blog content type has to have a publishDate field set otherwise it will never make it properly into the index
        assertNotNull(blogLikeContentType.publishDateVar());
        final Contentlet blog = new ContentletDataGen(blogLikeContentType.id())
                .languageId(languageId)
                .host(host)
                .setProperty("title", title)
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .languageId(languageId)
                .setProperty(Contentlet.IS_TEST_MODE, true)
                .setProperty("publishDate", publishDate)
                .nextPersisted();

        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final MultiTree multiTree = new MultiTree(myPage.getIdentifier(),
                myContainer.getIdentifier(), blog.getIdentifier(), "1", 1);
        multiTreeAPI.saveMultiTree(multiTree);
        return new PageInfo(String.format("/%s/%s", myFolderName, myPageName), blog.getIdentifier(), Set.of(blog.getInode()));
    }

    /**
     * Initialize the test
     * @throws SystemException
     * @throws DotDataException
     * @throws DotSecurityException
     * @throws PortalException
     */
    private void overrideInitWithLimitedUser()
            throws SystemException, DotDataException, DotSecurityException, PortalException {
        user = new UserDataGen().roles(TestUserUtils.getFrontendRole()).nextPersisted();
        hostName = "my.host.com" + System.currentTimeMillis();
        host = new SiteDataGen().name(hostName).nextPersisted();
        initWith(user, host);
    }

    /**
     * Add permission to a user
     * @param permissionable
     * @param limitedUser
     * @param permissionType
     * @param permissions
     * @throws Exception
     */
    private static void addPermission(final Permissionable permissionable,
            final User limitedUser, final String permissionType, final int... permissions) throws Exception {
        final int permission = Arrays.stream(permissions).sum();
        final Permission permissionObject = new Permission(permissionType,
                permissionable.getPermissionId(),
                APILocator.getRoleAPI().loadRoleByKey(limitedUser.getUserId()).getId(),
                permission, true);

        APILocator.getPermissionAPI().save(permissionObject, permissionable,
                APILocator.systemUser(), false);

    }

    /**
     * Given scenario: A page with a container and a contentlet is created. The contentlet is set to be published in the future.
     * But it is saved not published. Therefor it only has a working version.
     * Now we use a limited user to render the page. The limited user only has READ permissions on the contentlet.
     * But as this contentlet is in working state we should not allow the user to see it.
     * Expected result: A Security exception should be thrown resulting in a 403 status code.
     * @throws Exception a Security exception should be thrown
     */
    @Test(expected = DotSecurityException.class)
    public void Test_Rendering_Working_Content_Using_Limited_User() throws Exception{
        overrideInitWithLimitedUser();
        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);
            final Instant instant = LocalDateTime.now().plusDays(4).atZone(utc.toZoneId()).toInstant();
            final String matchingFutureIso8601 = instant.toString();
            final Date publishDate = Date.from(instant);
            final PageInfo pageInfo = createPageWithWorkingContentAndPublishDateSet("Blog in working state with a publish-date set", publishDate);

            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);

            //This param is required to be live to behave correctly when building the query
            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);
            addPermission(host, user, PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, PermissionAPI.PERMISSION_READ);

            final Response endpointResponse = pageResource
                    .loadJson(this.request, this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null,
                            "1", null, matchingFutureIso8601);

            RestUtilTest.verifySuccessResponse(endpointResponse);

        } finally {
            TimeZone.setDefault(defaultZone);
        }

    }



    /**
     * Create a test page with expired and valid content using configurable date ranges
     * Each content configuration determines if content will be expired or valid relative to reference date
     *
     * @param contentConfigs List of content configurations
     * @param referenceDate The reference date to calculate all other dates from (usually current date)
     * @return PageInfo with detailed information about created content
     * @throws DotDataException if there is an error creating the page
     * @throws DotSecurityException if there is an error creating the page
     * @throws WebAssetException if there is an error creating the page
     */
    PageInfo createTestPageWithContentConfigs(final List<ContentConfig> contentConfigs,
            final Date referenceDate)
            throws DotDataException, DotSecurityException, WebAssetException {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1L;
        final ContentType blogLikeContentType = TestDataUtils.getBlogLikeContentType();

        final Structure structure = new StructureDataGen().nextPersisted();
        final Container myContainer = new ContainerDataGen()
                .withStructure(structure, "")
                .friendlyName("container-friendly-name" + System.currentTimeMillis())
                .title("container-title")
                .site(host)
                .nextPersisted();

        ContainerDataGen.publish(myContainer);

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(myContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(myContainer.getIdentifier())
                .nextPersisted();

        final VersionableAPI versionableAPI = APILocator.getVersionableAPI();
        versionableAPI.setWorking(newTemplate);
        versionableAPI.setLive(newTemplate);

        final String myFolderName = "folder-" + System.currentTimeMillis();
        final Folder myFolder = new FolderDataGen().name(myFolderName).site(host).nextPersisted();
        final String myPageName = "my-content-config-test-page-" + System.currentTimeMillis();
        final HTMLPageAsset myPage = new HTMLPageDataGen(myFolder, newTemplate)
                .languageId(languageId)
                .pageURL(myPageName)
                .title(myPageName)
                .nextPersisted();

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        contentletAPI.publish(myPage, systemUser, false);

        // Verify required fields
        assertNotNull(blogLikeContentType.publishDateVar());
        assertNotNull(blogLikeContentType.expireDateVar());

        final Set<String> allInodes = new HashSet<>();
        final Set<String> expiredInodes = new HashSet<>();
        final Set<String> validInodes = new HashSet<>();
        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();
        final Calendar calendar = Calendar.getInstance();
        String identifier = null;
        Contentlet blog = null;
        int orderPosition = 1;

        // Process all content configurations
        for (ContentConfig config : contentConfigs) {
            // Calculate publishDate
            calendar.setTime(referenceDate);
            calendar.add(Calendar.DAY_OF_MONTH, -config.daysBeforeCurrentForPublish);
            final Date publishDate = calendar.getTime();

            // Calculate expireDate based on configuration
            Date expireDate = null;
            if (config.daysBeforeCurrentForExpire != null) {
                // Content that expires before reference date (expired content)
                calendar.setTime(referenceDate);
                calendar.add(Calendar.DAY_OF_MONTH, -config.daysBeforeCurrentForExpire);
                expireDate = calendar.getTime();

                // Ensure expireDate is after publishDate for expired content
                if (expireDate.before(publishDate)) {
                    throw new IllegalArgumentException(
                            String.format("Expire date (%d days before current) must be after publish date (%d days before current) for content: %s",
                                    config.daysBeforeCurrentForExpire, config.daysBeforeCurrentForPublish, config.title));
                }
            } else if (config.daysAfterCurrentForExpire != null) {
                // Content that expires after reference date (valid content)
                calendar.setTime(referenceDate);
                calendar.add(Calendar.DAY_OF_MONTH, config.daysAfterCurrentForExpire);
                expireDate = calendar.getTime();
            }
            // If both are null, content never expires

            // Create contentlet
            final ContentletDataGen blogsDataGen = new ContentletDataGen(blogLikeContentType.id())
                    .languageId(languageId)
                    .host(host)
                    .setProperty("title", config.title)
                    .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                    .setProperty("publishDate", publishDate)
                    .setPolicy(IndexPolicy.WAIT_FOR)
                    .languageId(languageId)
                    .setProperty(Contentlet.IS_TEST_MODE, true);

            // Set expireDate only if specified
            if (expireDate != null) {
                blogsDataGen.setProperty("expireDate", expireDate);
            }

            blog = blogsDataGen.nextPersistedAndPublish();

            allInodes.add(blog.getInode());

            // Classify content based on whether it's expired or valid
            if (config.isExpiredContent()) {
                expiredInodes.add(blog.getInode());
                Logger.info(this, String.format("Created EXPIRED content: '%s' | Published: %s | Expired: %s",
                        config.title, publishDate, expireDate));
            } else {
                validInodes.add(blog.getInode());
                String expireInfo = (expireDate != null) ? expireDate.toString() : "NEVER";
                Logger.info(this, String.format("Created VALID content: '%s' | Published: %s | Expires: %s",
                        config.title, publishDate, expireInfo));
            }

            assertNotNull(blog.getIdentifier());
            identifier = blog.getIdentifier();

            // Add each blog to the container and page
            final MultiTree multiTree = new MultiTree(myPage.getIdentifier(),
                    myContainer.getIdentifier(), blog.getIdentifier(), UUIDUtil.uuid(), orderPosition++);
            multiTreeAPI.saveMultiTree(multiTree);
        }

        // Count expired and valid content
        final long expiredCount = contentConfigs.stream().filter(ContentConfig::isExpiredContent).count();
        final long validCount = contentConfigs.size() - expiredCount;

        assertEquals(contentConfigs.size(), allInodes.size());
        assertEquals(expiredCount, expiredInodes.size());
        assertEquals(validCount, validInodes.size());

        final String myPagePath = String.format("/%s/%s", myFolderName, myPageName);
        Logger.info(this, "Page Path: " + myPagePath);
        Logger.info(this, "Reference Date: " + referenceDate);
        Logger.info(this, "Total content created: " + allInodes.size());
        Logger.info(this, "Expired content: " + expiredInodes.size());
        Logger.info(this, "Valid content: " + validInodes.size());

        return new PageInfo(myPagePath, identifier, allInodes, expiredInodes, validInodes);
    }

    /**
     * Convenience method with predefined common scenarios using unified ContentConfig
     * Creates content with typical expiration patterns for testing
     */
    PageInfo createTestPageWithTypicalExpiredContent(final Date referenceDate)
            throws DotDataException, DotSecurityException, WebAssetException {

        final List<ContentConfig> contentConfigs = Arrays.asList(
                // Expired content
                ContentConfig.expired("Expired Blog 1 - Old", 30, 7),      // Published 30 days ago, expired 7 days ago
                ContentConfig.expired("Expired Blog 2 - Recent", 14, 2),   // Published 14 days ago, expired 2 days ago
                ContentConfig.expired("Expired Blog 3 - Yesterday", 5, 1), // Published 5 days ago, expired yesterday

                // Valid content
                ContentConfig.neverExpires("Valid Blog 1 - No Expiration", 10),           // Published 10 days ago, never expires
                ContentConfig.validWithExpiration("Valid Blog 2 - Future Expiration", 7, 30), // Published 7 days ago, expires in 30 days
                ContentConfig.validWithExpiration("Valid Blog 3 - Recent", 3, 60)        // Published 3 days ago, expires in 60 days
        );

        return createTestPageWithContentConfigs(contentConfigs, referenceDate);
    }

    /**
     * Creates content with overlapping time ranges for comprehensive testing
     * This method creates various scenarios to test content visibility at different dates
     *
     * @param referenceDate The reference date (usually current date for testing)
     * @return PageInfo with content that has overlapping time ranges
     * @throws DotDataException if there is an error creating the page
     * @throws DotSecurityException if there is an error creating the page
     * @throws WebAssetException if there is an error creating the page
     */
    PageInfo createTestPageWithOverlappingTimeRanges(final Date referenceDate)
            throws DotDataException, DotSecurityException, WebAssetException {

        final List<ContentConfig> contentConfigs = Arrays.asList(
                // Content published in the past and already expired (should NOT appear on reference date)
                ContentConfig.expired("Past Published - Already Expired", 20, 5),

                // Content published in the past, expires today (should appear on reference date but expire today)
                ContentConfig.expired("Past Published - Expires Today", 15, 0),

                // Content published in the past, expires in the future (should appear on reference date)
                ContentConfig.validWithExpiration("Past Published - Future Expiration", 10, 30),

                // Content published in the past, never expires (should appear on reference date)
                ContentConfig.neverExpires("Past Published - Never Expires", 12),

                // Content published today, expires in the future (should appear on reference date)
                ContentConfig.validWithExpiration("Published Today - Future Expiration", 0, 15),

                // Content published today, never expires (should appear on reference date)
                ContentConfig.neverExpires("Published Today - Never Expires", 0),

                // Edge case: Published yesterday, expired yesterday (should NOT appear)
                ContentConfig.expired("Yesterday Published - Yesterday Expired", 1, 1)
        );

        return createTestPageWithContentConfigs(contentConfigs, referenceDate);
    }

    /**
     * Test validates that PageMode.LIVE + future date returns correct content versions.
     * Creates 2 contentlets:
     * - Contentlet A: Single LIVE version
     * - Contentlet B: LIVE version + scheduled future version
     *
     * When querying with PageMode.LIVE + future date BEFORE scheduled publication:
     * - Contentlet A: Should return LIVE version
     * - Contentlet B: Should return LIVE version (NOT future version)
     *
     * @throws Exception
     */
    @Test
    public void TestPageWithFutureDateShowsCorrectVersions() throws Exception {
        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);

            // Setup dates: query date is before scheduled publication
            final Date queryDate = Date.from(LocalDateTime.now().plusDays(5).atZone(utc.toZoneId()).toInstant());
            final Date futurePublishDate = Date.from(LocalDateTime.now().plusDays(10).atZone(utc.toZoneId()).toInstant());
            final String queryDateIso8601 = queryDate.toInstant().toString();

            final PageInfo pageInfo = createPageWithMixedContentVersions(queryDate, futurePublishDate);

            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);

            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);
            addPermission(host, user, PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, PermissionAPI.PERMISSION_READ);

            // Test: PageMode.LIVE with future date before scheduled publication
            final Response pareResponse = pageResource
                    .loadJson(this.request, this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null,
                            "1", null, queryDateIso8601);

            final PageView pageView = PageScenarioUtils.extractPageViewFromResponse(pareResponse);

            // Validate: Should get exactly 2 contentlets
            final List<? extends ContainerRaw> containers = (List<? extends ContainerRaw>) pageView.getContainers();
            assertEquals(1, containers.size());
            final Map<String, List<Contentlet>> contentlets = containers.get(0).getContentlets();

            final List<Contentlet> contentletList = contentlets.values().iterator().next();
            assertEquals("Should have exactly 2 contentlets", 2, contentletList.size());

            // Validate titles: Should get LIVE versions only
            List<String> titles = contentletList.stream()
                    .map(c -> c.getStringProperty("title"))
                    .sorted()
                    .collect(Collectors.toList());

            //This is the regular Live Contentlet
            assertEquals("Contentlet A - LIVE Version", titles.get(0));
            //This is the Live version that should still show, regardless of having a new version set to be published in the future
            //Remember that this one has two versions
            assertEquals("Contentlet B - LIVE Version", titles.get(1));

        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    /**
     * Given scenario: A page with a container and a contentlet is created. The contentlet is set to be published in the future.
     * Expected result: When no publish date is passed, the contentlet should not be shown.
     * @throws Exception
     */
    @Test
    public void TestPageWithExpiredContentNotShowing() throws Exception{
        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);
            //Let's start by creating a content that will be published or expired one year from now, cuz the API does not allow me to create it using past dates
            final Instant instant = LocalDateTime.now().plusDays(365).atZone(utc.toZoneId()).toInstant();
            final String matchingFutureIso8601 = instant.toString();
            final Date publishDate = Date.from(instant);
            final PageInfo pageInfo = createTestPageWithTypicalExpiredContent(publishDate);

            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);

            //This param is required to be live to behave correctly when building the query
            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);
            addPermission(host, user, PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, PermissionAPI.PERMISSION_READ);

            final Response noPublishDateResponse = pageResource
                    .loadJson(this.request, this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null,
                            "1", null, null);

            //When no publish date is passed, we should get all contentlets that are valid!
            assertTrue("No contentlets should be present as they're all set to publish in the future ",
                    validateNoContentlets(noPublishDateResponse));

            final Response withFutureDatePassed = pageResource
                    .loadJson(this.request, this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null,
                            "1", null, matchingFutureIso8601);

            //When publish date is passed, we should still get only valid content since the base case only created expired content in the past, so we should only get valid content
            assertTrue("All content returned should be the valid - publish date provided",
                    validateAllContentletTitlesContaining(withFutureDatePassed, "Valid"));

        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    /**
     * Method to test: {@link PageResource#loadJson}
     * Given scenario: A headless page holds content that is live right now: one item expiring in 2 days,
     *                 one expiring in 30 days, one that never expires, and one not published until day 20.
     *                 The page is requested with a Time Machine date of now + 10 days.
     * Expected result: The item whose Online To has passed at the Time Machine date is excluded, while the
     *                 still-valid items are returned. Requesting now + 25 days additionally shows the
     *                 not-yet-published item, proving the Online From fallback is preserved.
     * @see <a href="https://github.com/dotCMS/core/issues/36731">#36731</a>
     */
    @Test
    public void TestFutureTimeMachineExcludesLiveContentExpiredAtTimeMachineDate() throws Exception {
        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);

            // Reference date is NOW, so this content really is live at request time -- that is precisely the
            // scenario in which the live fallback used to resurrect expired content.
            final Date now = new Date();
            final PageInfo pageInfo = createTestPageWithContentConfigs(List.of(
                    ContentConfig.validWithExpiration("TM Live Expiring Soon", 1, 2),
                    ContentConfig.validWithExpiration("TM Live Expiring Later", 1, 30),
                    ContentConfig.neverExpires("TM Live Never Expires", 1),
                    ContentConfig.neverExpires("TM Not Published Yet", -20)
            ), now);

            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);
            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);
            addPermission(host, user, PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, PermissionAPI.PERMISSION_READ);

            // Sanity check: with no Time Machine date the expiring content IS live and returned. Without this,
            // the assertions below could pass simply because the content was never live to begin with.
            final PageView livePageView = extractPageViewFromResponse(pageResource.loadJson(this.request,
                    this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null, "1", null, null));
            assertEquals("Content expiring in 2 days must be live right now", 1,
                    validateContentletTitlesContainingInternal(livePageView, "TM Live Expiring Soon").matched);
            assertEquals("Content with a future publish date must not be live yet", 0,
                    validateContentletTitlesContainingInternal(livePageView, "TM Not Published Yet").matched);

            // Time Machine 10 days ahead: past the Online To of "Expiring Soon", before the Online From of
            // "Not Published Yet".
            final String tenDaysAhead = now.toInstant().plus(Duration.ofDays(10)).toString();
            final PageView tenDaysView = extractPageViewFromResponse(pageResource.loadJson(this.request,
                    this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null, "1", null, tenDaysAhead));

            assertEquals("Content expired at the Time Machine date must be excluded", 0,
                    validateContentletTitlesContainingInternal(tenDaysView, "TM Live Expiring Soon").matched);
            assertEquals("Content expiring after the Time Machine date must be included", 1,
                    validateContentletTitlesContainingInternal(tenDaysView, "TM Live Expiring Later").matched);
            assertEquals("Content with no expire date must be included", 1,
                    validateContentletTitlesContainingInternal(tenDaysView, "TM Live Never Expires").matched);
            assertEquals("Content not yet published at the Time Machine date must be excluded", 0,
                    validateContentletTitlesContainingInternal(tenDaysView, "TM Not Published Yet").matched);

            // Time Machine 25 days ahead: the scheduled content is now past its Online From, so the live
            // fallback for the publish-date case must keep working.
            final String twentyFiveDaysAhead = now.toInstant().plus(Duration.ofDays(25)).toString();
            final PageView twentyFiveDaysView = extractPageViewFromResponse(pageResource.loadJson(this.request,
                    this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null, "1", null, twentyFiveDaysAhead));

            assertEquals("Content past its publish date must be included", 1,
                    validateContentletTitlesContainingInternal(twentyFiveDaysView, "TM Not Published Yet").matched);
            assertEquals("Expired content must stay excluded further into the future", 0,
                    validateContentletTitlesContainingInternal(twentyFiveDaysView, "TM Live Expiring Soon").matched);
            assertEquals("Content expiring after the Time Machine date must still be included", 1,
                    validateContentletTitlesContainingInternal(twentyFiveDaysView, "TM Live Expiring Later").matched);

        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    /**
     * Given scenario: A page with a container and a contentlet is created. The contentlet has overlapping time ranges.
     * Expected result: The contentlet should be rendered in the page when the current date is used.
     * @throws Exception
     */
    @Test
    public void TestPageWithOverlappingTimeRanges() throws Exception{
        final TimeZone defaultZone = TimeZone.getDefault();
        try {
            final TimeZone utc = TimeZone.getTimeZone("UTC");
            TimeZone.setDefault(utc);

            // Use current day + 365 days in the future as reference to avoid API throwing errors for past dates
            final Instant instant = LocalDateTime.now().plusDays(365).atZone(utc.toZoneId()).toInstant();
            final String matchingFutureIso8601 = instant.toString();
            final Date publishDate = Date.from(instant);
            final PageInfo pageInfo = createTestPageWithOverlappingTimeRanges(publishDate);

            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);

            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER)).thenReturn(user);
            addPermission(host, user, PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, PermissionAPI.PERMISSION_READ);

            // Test with current date - should only show valid content
            final Response currentDateResponse = pageResource
                    .loadJson(this.request, this.response, pageInfo.pageUri, null, PageMode.LIVE.name(), null,
                            "1", null, matchingFutureIso8601);

            final PageView pageView = extractPageViewFromResponse(currentDateResponse);
            //Already expired content should not be present
            assertEquals(0, validateContentletTitlesContainingInternal(pageView, "Past Published - Already Expired").matched);
            //Expires today but still makes the cut
            assertEquals(1, validateContentletTitlesContainingInternal(pageView, "Past Published - Expires Today").matched);
            //This one should make the cut as it has a future expiration date
            assertEquals(1, validateContentletTitlesContainingInternal(pageView, "Past Published - Future Expiration").matched);
            // This one should make the cut as it has no expiration date
            assertEquals(1, validateContentletTitlesContainingInternal(pageView, "Past Published - Never Expires").matched);
            // This one should make the cut as it has a future expiration date and was published today
            assertEquals(1, validateContentletTitlesContainingInternal(pageView, "Published Today - Future Expiration").matched);
            // This one should make the cut as it has no expiration date and was published today
            assertEquals(1, validateContentletTitlesContainingInternal(pageView, "Published Today - Never Expires").matched);
            // Edge case: Published yesterday, expired yesterday should not be present
            assertEquals(0, validateContentletTitlesContainingInternal(pageView, "Yesterday Published - Yesterday Expired").matched);

        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    /**
     * Creates a page with mixed content versions for testing future date queries.
     * - Contentlet A: Single LIVE version
     * - Contentlet B: LIVE version + scheduled future version
     *
     * @param queryDate The date for the query (before future publish)
     * @param futurePublishDate The scheduled publication date for Contentlet B's second version
     * @return PageInfo with the created page and contentlets
     * @throws DotDataException if there is an error creating the page
     * @throws DotSecurityException if there is an error creating the page
     * @throws WebAssetException if there is an error creating the page
     */
    PageInfo createPageWithMixedContentVersions(final Date queryDate, final Date futurePublishDate)
            throws DotDataException, DotSecurityException, WebAssetException {

        final User systemUser = APILocator.getUserAPI().getSystemUser();
        final long languageId = 1L;
        final ContentType blogLikeContentType = TestDataUtils.getBlogLikeContentType();

        final Structure structure = new StructureDataGen().nextPersisted();
        final Container myContainer = new ContainerDataGen()
                .withStructure(structure, "")
                .friendlyName("container-friendly-name" + System.currentTimeMillis())
                .title("container-title")
                .site(host)
                .nextPersisted();

        ContainerDataGen.publish(myContainer);

        final TemplateLayout templateLayout = TemplateLayoutDataGen.get()
                .withContainer(myContainer.getIdentifier())
                .next();

        final Template newTemplate = new TemplateDataGen()
                .drawedBody(templateLayout)
                .withContainer(myContainer.getIdentifier())
                .nextPersisted();

        final VersionableAPI versionableAPI = APILocator.getVersionableAPI();
        versionableAPI.setWorking(newTemplate);
        versionableAPI.setLive(newTemplate);

        final String myFolderName = "folder-" + System.currentTimeMillis();
        final Folder myFolder = new FolderDataGen().name(myFolderName).site(host).nextPersisted();
        final String myPageName = "my-mixed-versions-test-page-" + System.currentTimeMillis();
        final HTMLPageAsset myPage = new HTMLPageDataGen(myFolder, newTemplate)
                .languageId(languageId)
                .pageURL(myPageName)
                .title(myPageName)
                .nextPersisted();

        final ContentletAPI contentletAPI = APILocator.getContentletAPI();
        contentletAPI.publish(myPage, systemUser, false);

        assertNotNull(blogLikeContentType.publishDateVar());
        final MultiTreeAPI multiTreeAPI = APILocator.getMultiTreeAPI();

        // Create Contentlet A: Single LIVE version
        final Contentlet contentletA = new ContentletDataGen(blogLikeContentType.id())
                .languageId(languageId)
                .host(host)
                .setProperty("title", "Contentlet A - LIVE Version")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty(Contentlet.IS_TEST_MODE, true)
                .nextPersistedAndPublish();

        // Create Contentlet B: Start with the LIVE version
        final Contentlet contentletBV1 = new ContentletDataGen(blogLikeContentType.id())
                .languageId(languageId)
                .host(host)
                .setProperty("title", "Contentlet B - LIVE Version")
                .setProperty("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT)
                .setPolicy(IndexPolicy.WAIT_FOR)
                .setProperty(Contentlet.IS_TEST_MODE, true)
                .nextPersistedAndPublish();

        // Create Contentlet B Version 2: Scheduled for future publication
        final Map<String, Object> newProps = new HashMap<>();
        newProps.put("title", "Contentlet B - Future Version");
        newProps.put("body", TestDataUtils.BLOCK_EDITOR_DUMMY_CONTENT);
        newProps.put("publishDate", futurePublishDate);

        final Contentlet contentletBV2 = ContentletDataGen.createNewVersion(contentletBV1, VariantAPI.DEFAULT_VARIANT, newProps);

        // Don't publish V2 yet - it should be scheduled for the future
        assertFalse("Contentlet B V2 should not be live (scheduled for future)", contentletBV2.isLive());
        assertTrue("Contentlet B V1 should be live", contentletBV1.isLive());

        final String uuid = UUIDUtil.uuid();
        // Add both contentlets to the page
        final MultiTree multiTreeA = new MultiTree(myPage.getIdentifier(),
                myContainer.getIdentifier(), contentletA.getIdentifier(), uuid, 1);
        multiTreeAPI.saveMultiTree(multiTreeA);

        final MultiTree multiTreeB = new MultiTree(myPage.getIdentifier(),
                myContainer.getIdentifier(), contentletBV1.getIdentifier(), uuid, 2);
        multiTreeAPI.saveMultiTree(multiTreeB);

        final String myPagePath = String.format("/%s/%s", myFolderName, myPageName);
        Logger.info(this, "Mixed versions page created: " + myPagePath);
        Logger.info(this, "Query Date: " + queryDate);
        Logger.info(this, "Future Publish Date: " + futurePublishDate);
        Logger.info(this, "Contentlet A ID: " + contentletA.getIdentifier());
        Logger.info(this, "Contentlet B ID: " + contentletBV1.getIdentifier());

        return new PageInfo(myPagePath, contentletBV1.getIdentifier(),
                Set.of(contentletA.getInode(), contentletBV1.getInode(), contentletBV2.getInode()));
    }

    /**
     * Method to test: {@link PageResource#render}
     * Given Scenario: A page with a contentlet whose ContentType defines DOT_STYLE_EDITOR_SCHEMA,
     *                 rendered in EDIT_MODE with the style editor feature flag enabled.
     * Should: Return styleEditorSchemas populated inside the PageView, gated to EDIT_MODE.
     */
    @Test
    public void render_inEditMode_withSchemaContentType_returnsStyleEditorSchemas()
            throws DotDataException, DotSecurityException {
        final boolean originalFlag = Config.getBooleanProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);
        try {
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);

            ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final String schema = String.format(
                    "{\"contentType\":\"%s\",\"sections\":[]}", contentType.variable());
            contentType = ContentTypeBuilder.builder(contentType)
                    .metadata(Map.of("DOT_STYLE_EDITOR_SCHEMA", schema))
                    .build();
            contentType = APILocator.getContentTypeAPI(APILocator.systemUser()).save(contentType);

            final PageRenderTestUtil.PageRenderTest pageRenderTest =
                    PageRenderTestUtil.createPage(1, host);
            final Contentlet contentlet = new ContentletDataGen(contentType.id()).nextPersisted();
            pageRenderTest.addContent(pageRenderTest.getFirstContainer(), contentlet);

            when(initDataObject.getUser()).thenReturn(APILocator.systemUser());
            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);
            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.EDIT_MODE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER))
                    .thenReturn(APILocator.systemUser());

            final Response response = pageResource
                    .render(this.request, this.response, pageRenderTest.getPage().getURI(), null,
                            PageMode.EDIT_MODE.name(), null, "1", null, null);

            final PageView pageView = (PageView) ((ResponseEntityView<?>) response.getEntity()).getEntity();

            assertFalse("styleEditorSchemas should be present in EDIT_MODE when schema is defined",
                    pageView.getStyleEditorSchemas().isEmpty());
            assertEquals("Schema contentType should match the content type variable",
                    contentType.variable(),
                    pageView.getStyleEditorSchemas().get(0).get("contentType").asText());
        } finally {
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", originalFlag);
        }
    }

    /**
     * Method to test: {@link PageResource#render}
     * Given Scenario: A page with a contentlet whose ContentType defines DOT_STYLE_EDITOR_SCHEMA,
     *                 rendered in PREVIEW_MODE (any non-EDIT_MODE) with the style editor feature
     *                 flag enabled.
     * Should: Return no styleEditorSchemas — schemas are gated exclusively to EDIT_MODE to avoid
     *         unnecessary database queries on public/preview page loads.
     */
    @Test
    public void render_inNonEditMode_withSchemaContentType_doesNotReturnStyleEditorSchemas()
            throws DotDataException, DotSecurityException {
        final boolean originalFlag = Config.getBooleanProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);
        try {
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", true);

            ContentType contentType = new ContentTypeDataGen().nextPersisted();
            final String schema = String.format(
                    "{\"contentType\":\"%s\",\"sections\":[]}", contentType.variable());
            contentType = ContentTypeBuilder.builder(contentType)
                    .metadata(Map.of("DOT_STYLE_EDITOR_SCHEMA", schema))
                    .build();
            contentType = APILocator.getContentTypeAPI(APILocator.systemUser()).save(contentType);

            final PageRenderTestUtil.PageRenderTest pageRenderTest =
                    PageRenderTestUtil.createPage(1, host);
            // Publish the contentlet so LIVE mode containers are non-empty — this ensures the test
            // truly verifies that schemas are absent because of mode gating, not empty containers.
            final Contentlet contentlet = new ContentletDataGen(contentType.id()).nextPersisted();
            APILocator.getContentletAPI().publish(contentlet, APILocator.systemUser(), false);
            pageRenderTest.addContent(pageRenderTest.getFirstContainer(), contentlet);

            when(initDataObject.getUser()).thenReturn(APILocator.systemUser());
            HttpServletResponseThreadLocal.INSTANCE.setResponse(this.response);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(this.request);
            when(request.getAttribute(WebKeys.PAGE_MODE_PARAMETER)).thenReturn(PageMode.LIVE);
            when(request.getAttribute(com.liferay.portal.util.WebKeys.USER))
                    .thenReturn(APILocator.systemUser());

            final Response response = pageResource
                    .render(this.request, this.response, pageRenderTest.getPage().getURI(), null,
                            PageMode.LIVE.name(), null, "1", null, null);

            final PageView pageView = (PageView) ((ResponseEntityView<?>) response.getEntity()).getEntity();

            assertTrue("styleEditorSchemas should be empty in non-EDIT_MODE",
                    pageView.getStyleEditorSchemas().isEmpty());
        } finally {
            Config.setProperty("FEATURE_FLAG_UVE_STYLE_EDITOR", originalFlag);
        }
    }

}

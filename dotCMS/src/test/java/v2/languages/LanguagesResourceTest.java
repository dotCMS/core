package v2.languages;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

import com.dotcms.company.CompanyAPI;
import com.dotcms.languagevariable.business.LanguageVariable;
import com.dotcms.languagevariable.business.LanguageVariableAPI;
import com.dotcms.rest.AnonymousAccess;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.v2.languages.LanguageForm;
import com.dotcms.rest.api.v2.languages.LanguageVariablesHelper;
import com.dotcms.rest.api.v2.languages.MakeDefaultLangForm;
import com.dotcms.rest.api.v2.languages.PaginationContext;
import com.dotcms.rest.api.v2.languages.LanguageView;
import com.dotcms.rest.api.v2.languages.LanguagesResource;
import com.dotcms.rest.api.v2.languages.ResponseEntityLanguageMessagesView;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.LanguageBundleVersion;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.AlreadyExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.util.PortletID;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.core.Response;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

/**
 * @test LanguageResource
 */
public class LanguagesResourceTest {

    /** Build metadata stays at the envelope level even when a CMS translation has the same name. */
    @Test
    public void test_getAllMessages_returnsBuildMetadataOutsideTranslationKeys() throws Exception {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI variables = mock(LanguageVariableAPI.class);
        final CompanyAPI companyAPI = mock(CompanyAPI.class, RETURNS_DEEP_STUBS);
        when(companyAPI.getDefaultCompany().getLocale()).thenReturn(Locale.US);
        final Language language = mock(Language.class);
        when(language.getId()).thenReturn(1L);
        when(languageAPI.getLanguage("en", "US")).thenReturn(language);
        final LanguageVariable cmsVariable = mock(LanguageVariable.class);
        when(cmsVariable.key()).thenReturn("languageBundleVersion");
        when(cmsVariable.value()).thenReturn("CMS translation, not metadata");
        when(variables.findVariables(1L)).thenReturn(Collections.singletonList(cmsVariable));
        final LanguagesResource resource = new LanguagesResource(languageAPI, variables, mock(WebResource.class));
        final InitDataObject initData = mockInitDataObject();

        try (MockedStatic<APILocator> apis = mockStatic(APILocator.class);
             MockedStatic<LanguageUtil> messages = mockStatic(LanguageUtil.class);
             MockedStatic<LanguageAPI> languageSettings = mockStatic(LanguageAPI.class);
             MockedConstruction<WebResource.InitBuilder> builders = mockConstruction(
                     WebResource.InitBuilder.class, withSettings().defaultAnswer(RETURNS_SELF),
                     (builder, context) -> when(builder.init()).thenReturn(initData))) {
            apis.when(APILocator::getCompanyAPI).thenReturn(companyAPI);
            messages.when(LanguageUtil::getAvailableLocales).thenReturn(new Locale[]{Locale.US});
            messages.when(() -> LanguageUtil.getAllMessagesByLocale(Locale.US))
                    .thenReturn(Map.of("hello", "Hello"));
            languageSettings.when(LanguageAPI::isLocalizationEnhancementsEnabled).thenReturn(true);

            final Response result = resource.getAllMessages(request, response, "en_US");
            final ResponseEntityLanguageMessagesView view =
                    (ResponseEntityLanguageMessagesView) result.getEntity();
            final JsonNode json = new ObjectMapper().valueToTree(view);

            assertEquals(200, result.getStatus());
            assertEquals(LanguageBundleVersion.get(), json.get("languageBundleVersion").asText());
            assertEquals("CMS translation, not metadata",
                    json.get("entity").get("languageBundleVersion").asText());
            assertEquals("Hello", json.get("entity").get("hello").asText());
            assertEquals(2, json.get("entity").size());
            verify(builders.constructed().get(0)).requiredAnonAccess(AnonymousAccess.READ);
            verify(builders.constructed().get(0)).rejectWhenNoUser(false);
            verify(variables).findVariables(1L);
        }
    }

    /** An authorization refusal is propagated before either properties or CMS translations load. */
    @Test
    public void test_getAllMessages_preservesReadGateAndAuthorizationFailure() throws Exception {
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI variables = mock(LanguageVariableAPI.class);
        final LanguagesResource resource = new LanguagesResource(languageAPI, variables, mock(WebResource.class));
        final com.dotcms.rest.exception.SecurityException denied =
                new com.dotcms.rest.exception.SecurityException("Access denied", Response.Status.UNAUTHORIZED);

        try (MockedStatic<LanguageUtil> messages = mockStatic(LanguageUtil.class);
             MockedConstruction<WebResource.InitBuilder> builders = mockConstruction(
                     WebResource.InitBuilder.class, withSettings().defaultAnswer(RETURNS_SELF),
                     (builder, context) -> when(builder.init()).thenThrow(denied))) {
            try {
                resource.getAllMessages(mock(HttpServletRequest.class), mock(HttpServletResponse.class), "en_US");
                Assert.fail("Authorization denial must not be bypassed");
            } catch (com.dotcms.rest.exception.SecurityException actual) {
                Assert.assertSame(denied, actual);
                assertEquals(401, actual.getResponse().getStatus());
            }

            final WebResource.InitBuilder builder = builders.constructed().get(0);
            verify(builder).requiredAnonAccess(AnonymousAccess.READ);
            verify(builder).rejectWhenNoUser(false);
            verify(builder).init();
            verifyNoMoreInteractions(builder);
            verifyNoInteractions(languageAPI, variables);
            messages.verifyNoInteractions();
        }
    }

    @Test
    public void list() throws DotSecurityException, DotDataException {
        final HttpServletRequest request  = mock(HttpServletRequest.class);
        final HttpServletResponse httpServletResponse = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User user = new User();
        final List<Language> languages = CollectionsUtils.list(mock(Language.class));

        when(initDataObject.getUser()).thenReturn(user);
        when(webResource.init(request, httpServletResponse,true)).thenReturn(initDataObject);
        when(languageAPI.getLanguages()).thenReturn(languages);
        final LanguageView languageView = mock(LanguageView.class);

        final LanguagesResource languagesResource = spy(new LanguagesResource(languageAPI, languageVariableAPI, webResource));
        Mockito.doReturn((Function<Language, LanguageView>) language -> languageView)
                .when(languagesResource)
                .instanceLanguageView();
        final Response response = languagesResource.list(request, httpServletResponse, null, false);

        assertEquals(languages.size(), ((List) ((ResponseEntityView) response.getEntity()).getEntity()).size());
    }

    @Test
    public void test_when_contentInodeIsNotNull_should_listLanguageByInode() throws DotSecurityException, DotDataException {
        final HttpServletRequest request  = mock(HttpServletRequest.class);
        final HttpServletResponse httpServletResponse = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User user = new User();
        final List<Language> languages = CollectionsUtils.list(mock(Language.class));
        final LanguageView languageView = mock(LanguageView.class);

        when(initDataObject.getUser()).thenReturn(user);
        when(webResource.init(request, httpServletResponse,true)).thenReturn(initDataObject);
        when(languageAPI.getAvailableContentLanguages("2", user)).thenReturn(languages);
        when(languageAPI.getDefaultLanguage()).thenReturn(mock(Language.class));

        final LanguagesResource languagesResource = spy(new LanguagesResource(languageAPI, languageVariableAPI, webResource));
        Mockito.doReturn((Function<Language, LanguageView>) language -> languageView)
                .when(languagesResource)
                .instanceLanguageView();

        final Response response = languagesResource.list(request, httpServletResponse, "2", false);

        assertEquals(languages.size(), ((List) ((ResponseEntityView) response.getEntity()).getEntity()).size());
    }

    @Test(expected = DotDataException.class)
    public void test_when_contentInodeIsNotNull_and_throwDotDataException() throws DotSecurityException, DotDataException {
        final HttpServletRequest request  = mock(HttpServletRequest.class);
        final HttpServletResponse httpServletResponse = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User user = new User();
        final DotDataException exception = mock(DotDataException.class);

        when(initDataObject.getUser()).thenReturn(user);
        when(webResource.init(request, httpServletResponse, true)).thenReturn(initDataObject);
        when(languageAPI.getAvailableContentLanguages("2", user)).thenThrow(exception);
        when(languageAPI.getDefaultLanguage()).thenReturn(mock(Language.class));
        final LanguagesResource languagesResource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);

        languagesResource.list(request, httpServletResponse, "2", false);
    }

    @Test(expected = DotSecurityException.class)
    public void test_when_contentInodeIsNotNull_and_throwDotSecurityException() throws DotSecurityException, DotDataException {
        final HttpServletRequest request  = mock(HttpServletRequest.class);
        final HttpServletResponse httpServletResponse = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User user = new User();
        final DotSecurityException exception = mock(DotSecurityException.class);

        when(initDataObject.getUser()).thenReturn(user);
        when(webResource.init(request, httpServletResponse, true)).thenReturn(initDataObject);
        when(languageAPI.getAvailableContentLanguages("2", user)).thenThrow(exception);
        when(languageAPI.getDefaultLanguage()).thenReturn(mock(Language.class));
        final LanguagesResource languagesResource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);

        languagesResource.list(request, httpServletResponse, "2", false);
    }

    /**
     * Test that the language resource returns the language list with the count of language variables
     * Given scenario: The language resource is requested with the count of language variables
     * Expected result: The language list should contain the count of language variables for each language
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void test_when_countLangVarsIsNotNull() throws DotSecurityException, DotDataException {
        final HttpServletRequest request  = mock(HttpServletRequest.class);
        final HttpServletResponse httpServletResponse = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User user = new User();
        //Mock some languages
        final List<Language> languages = CollectionsUtils.list(
                new Language(1L, "en", "US", "English", "United States"),
                new Language(2L, "es", "ES", "Spanish", "Spain")
        );
        when(initDataObject.getUser()).thenReturn(user);
        when(webResource.init(request, httpServletResponse,true)).thenReturn(initDataObject);
        when(languageAPI.getAvailableContentLanguages("2", user)).thenReturn(languages);
        //Mock the default language
        when(languageAPI.getDefaultLanguage()).thenReturn(languages.get(0));

        final LanguagesResource languagesResource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        //Request the languages with the count of language variables
        final Response response = languagesResource.list(request, httpServletResponse, "2", true);

        final Object entity = ((ResponseEntityView) response.getEntity()).getEntity();
        List<LanguageView>  languageViews = (List<LanguageView>) entity;
        Assert.assertEquals(languages.size(), languageViews.size());
        Assert.assertTrue(languageViews.stream().allMatch(languageView -> languageView.getVariables() != null));
        //Verify that there's a default language
        final Optional<LanguageView> defaultLang = languageViews.stream()
                .filter(LanguageView::isDefaultLanguage).findFirst();
        Assert.assertTrue(defaultLang.isPresent());
        Assert.assertEquals(1L, defaultLang.get().getId());
        //Finally test that all the languages have a language variable count info
        Assert.assertTrue(languageViews.stream().allMatch(Objects::nonNull));

    }

    /**
     * Test that the language resource returns the language and country list
     * Given scenario: Simply call the language resource
     * Expected result: The language and country list We test that a few counties and languages are returned
     */
    @Test
    public void testISO() {
        final HttpServletRequest request  = mock(HttpServletRequest.class);
        final HttpServletResponse httpServletResponse = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User user = new User();
        when(initDataObject.getUser()).thenReturn(user);

        final LanguagesResource languagesResource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        final Response response = languagesResource.getIsoLanguagesAndCountries(
                request, httpServletResponse);

        final Object entity = ((ResponseEntityView) response.getEntity()).getEntity();
        Map<String,List<Map<String, String>>> map = (Map<String,List<Map<String, String>>>) entity;
        final List<Map<String, String>> languages = map.get("languages");
        final List<Map<String, String>> countries = map.get("countries");
        Assert.assertNotNull(languages);

        final Set<String> langCodes = languages.stream()
                .map(stringStringMap -> stringStringMap.get("code")).collect(Collectors.toSet());

        Assert.assertNotNull(countries);

        final Set<String> countryCodes = countries.stream()
                .map(stringStringMap -> stringStringMap.get("code")).collect(Collectors.toSet());

        Assert.assertTrue(langCodes.contains("en"));
        Assert.assertTrue(langCodes.contains("es"));

        Assert.assertTrue(countryCodes.contains("US"));
        Assert.assertTrue(countryCodes.contains("CR"));

    }

    // -------------------------------------------------------------------------
    // The language write endpoints require the Locales portlet, the only tool that manages
    // languages since the legacy Languages screen was removed (#38774)
    // -------------------------------------------------------------------------

    private static InitDataObject mockInitDataObject() {
        final InitDataObject initDataObject = mock(InitDataObject.class);
        when(initDataObject.getUser()).thenReturn(new User());
        return initDataObject;
    }

    /**
     * saveLanguage() must require the Locales portlet, the only tool that manages languages.
     * Refs: #34685
     */
    @Test
    public void test_saveLanguage_requiredPortlet_includesLocales() throws AlreadyExistException {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mockInitDataObject();

        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);
        when(languageAPI.getLanguage(anyString(), anyString())).thenReturn(null);
        when(languageAPI.getDefaultLanguage()).thenReturn(mock(Language.class));

        final LanguageForm form = new LanguageForm.Builder()
                .languageCode("fr").countryCode("FR").language("French").country("France").build();

        final LanguagesResource resource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        resource.saveLanguage(request, response, form);

        final ArgumentCaptor<WebResource.InitBuilder> captor = ArgumentCaptor.forClass(WebResource.InitBuilder.class);
        verify(webResource).init(captor.capture());
        final Set<String> portlets = captor.getValue().getRequiredPortlets();
        Assert.assertEquals("only the Locales portlet grants access",
                Set.of(PortletID.LOCALES.toString()), portlets);
    }

    /**
     * saveFromLanguageTag() must require the Locales portlet.
     * Refs: #34685
     */
    @Test
    public void test_saveFromLanguageTag_requiredPortlet_includesLocales() throws AlreadyExistException {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mockInitDataObject();

        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);
        when(languageAPI.getLanguage(anyString(), anyString())).thenReturn(null);
        when(languageAPI.getDefaultLanguage()).thenReturn(mock(Language.class));

        final LanguagesResource resource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        resource.saveFromLanguageTag(request, response, "fr-FR", false);

        final ArgumentCaptor<WebResource.InitBuilder> captor = ArgumentCaptor.forClass(WebResource.InitBuilder.class);
        verify(webResource).init(captor.capture());
        final Set<String> portlets = captor.getValue().getRequiredPortlets();
        Assert.assertEquals("only the Locales portlet grants access",
                Set.of(PortletID.LOCALES.toString()), portlets);
    }

    /**
     * updateLanguage() must require the Locales portlet.
     * Refs: #34685
     */
    @Test
    public void test_updateLanguage_requiredPortlet_includesLocales() throws AlreadyExistException {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mockInitDataObject();
        final Language existing = new Language(1L, "en", "US", "English", "United States");

        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);
        when(languageAPI.getLanguage("1")).thenReturn(existing);
        when(languageAPI.getLanguage(anyString(), anyString())).thenReturn(null);
        when(languageAPI.getDefaultLanguage()).thenReturn(mock(Language.class));

        final LanguageForm form = new LanguageForm.Builder()
                .languageCode("en").countryCode("US").language("English").country("United States").build();

        final LanguagesResource resource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        resource.updateLanguage(request, response, "1", form);

        final ArgumentCaptor<WebResource.InitBuilder> captor = ArgumentCaptor.forClass(WebResource.InitBuilder.class);
        verify(webResource).init(captor.capture());
        final Set<String> portlets = captor.getValue().getRequiredPortlets();
        Assert.assertEquals("only the Locales portlet grants access",
                Set.of(PortletID.LOCALES.toString()), portlets);
    }

    /**
     * deleteLanguage() must require the Locales portlet.
     * Refs: #34685
     */
    @Test
    public void test_deleteLanguage_requiredPortlet_includesLocales() throws AlreadyExistException {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mockInitDataObject();
        final Language existing = new Language(1L, "fr", "FR", "French", "France");

        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);
        when(languageAPI.getLanguage("1")).thenReturn(existing);

        final LanguagesResource resource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        resource.deleteLanguage(request, response, "1");

        final ArgumentCaptor<WebResource.InitBuilder> captor = ArgumentCaptor.forClass(WebResource.InitBuilder.class);
        verify(webResource).init(captor.capture());
        final Set<String> portlets = captor.getValue().getRequiredPortlets();
        Assert.assertEquals("only the Locales portlet grants access",
                Set.of(PortletID.LOCALES.toString()), portlets);
    }


    /**
     * makeDefault() must require the Locales portlet.
     * Refs: #38774
     */
    @Test
    public void test_makeDefault_requiredPortlet_includesLocales() throws Exception {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mockInitDataObject();
        final Language french = new Language(2L, "fr", "FR", "French", "France");

        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);
        when(languageAPI.getDefaultLanguage()).thenReturn(french);
        when(languageAPI.makeDefault(eq(2L), any(User.class))).thenReturn(french);
        when(request.getSession()).thenReturn(mock(HttpSession.class));

        final LanguagesResource resource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        resource.makeDefault(request, response, 2L, new MakeDefaultLangForm(false));

        final ArgumentCaptor<WebResource.InitBuilder> captor = ArgumentCaptor.forClass(WebResource.InitBuilder.class);
        verify(webResource).init(captor.capture());
        final Set<String> portlets = captor.getValue().getRequiredPortlets();
        Assert.assertEquals("only the Locales portlet grants access",
                Set.of(PortletID.LOCALES.toString()), portlets);
    }

    /**
     * getVariables() must require the Locales portlet.
     * Refs: #38774
     */
    @Test
    public void test_getVariables_requiredPortlet_includesLocales() throws Exception {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final LanguageAPI languageAPI = mock(LanguageAPI.class);
        final LanguageVariableAPI languageVariableAPI = mock(LanguageVariableAPI.class);
        final InitDataObject initDataObject = mockInitDataObject();

        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);

        final LanguagesResource resource = new LanguagesResource(languageAPI, languageVariableAPI, webResource);
        try (MockedConstruction<LanguageVariablesHelper> ignored = mockConstruction(LanguageVariablesHelper.class)) {
            resource.getVariables(request, response, true, mock(PaginationContext.class));
        }

        final ArgumentCaptor<WebResource.InitBuilder> captor = ArgumentCaptor.forClass(WebResource.InitBuilder.class);
        verify(webResource).init(captor.capture());
        final Set<String> portlets = captor.getValue().getRequiredPortlets();
        Assert.assertEquals("only the Locales portlet grants access",
                Set.of(PortletID.LOCALES.toString()), portlets);
    }

}

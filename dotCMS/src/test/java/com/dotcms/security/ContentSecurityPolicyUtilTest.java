package com.dotcms.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.mock.request.DotCMSMockRequestWithSession;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.WebKeys;
import com.liferay.portal.model.User;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class ContentSecurityPolicyUtilTest {

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html has a script block
     * Should: calculate a new nonce, set the Content-Secutiry-Policy header and set the nonce in the script blocks
     */
    @Test
    public void calculateContentSecurityPolicyWithSciptBlocks(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        ContentSecurityPolicyUtil.overwriteConfigValue("script-src {script-src nonce}");

        try{
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);
            final String hmlCode = "<script>console.log('This is a test')</script> <h1>This is a example</h1>";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String nonce = (String) request.getAttribute("NONCE_REQUEST_ATTRIBUTE");

            final String hmlCodeExpected = String.format(
                    "<script nonce='%s'>console.log('This is a test')</script> <h1>This is a example</h1>"
            , nonce);

            assertEquals(hmlCodeExpected, htmlCodeResult);

            verify(response)
                    .addHeader(
                        "Content-Security-Policy", String.format("script-src 'nonce-%s'", nonce));
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue(null);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }
    }


    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html has a style block
     * Should: calculate a new nonce, set the Content-Secutiry-Policy header and set the nonce in the styles blocks
     */
    @Test
    public void calculateContentSecurityPolicyWithStyleBlocks(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        ContentSecurityPolicyUtil.overwriteConfigValue("style-src {style-src nonce}");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        try{
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);

            final String hmlCode = "<style>.h1{background-color: red;}</style> <h1>This is a example</h1>";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String nonce = (String) request.getAttribute("NONCE_REQUEST_ATTRIBUTE");

            final String hmlCodeExpected = String.format(
                    "<style nonce='%s'>.h1{background-color: red;}</style> <h1>This is a example</h1>"
                    , nonce);

            assertEquals(hmlCodeExpected, htmlCodeResult);
            verify(response)
                    .addHeader(
                            "Content-Security-Policy", String.format("style-src 'nonce-%s'", nonce));
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue( previousValue);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html has a style and script blocks but the PageMODE is equals to {@link com.dotmarketing.util.PageMode#PREVIEW_MODE},
     * the ContentSecurityPolicy.header is set to style-src script-src {script-src nonce} {style-src nonce}
     * Should: not calculate a new nonce nor set the Content-Secutiry-Policy header neither
     */
    @Test
    public void noCalculateContentSecurityPolicyWHenPageModeIsDifferentThanLIVE(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        ContentSecurityPolicyUtil.overwriteConfigValue("style-src script-src {script-src nonce} {style-src nonce}");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        try{
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            request.setAttribute(WebKeys.PAGE_MODE_PARAMETER, PageMode.PREVIEW_MODE);

            final User user = mock(User.class);
            when(user.isBackendUser()).thenReturn(true);

            request.setAttribute(com.liferay.portal.util.WebKeys.USER, user);

            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);

            final String hmlCode = "<style>.h1{background-color: red;}</style><script>console.log('Test')</script><h1>This is a example</h1>";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String nonce = (String) request.getAttribute("NONCE_REQUEST_ATTRIBUTE");

            final String hmlCodeExpected = String.format(
                    "<style>.h1{background-color: red;}</style><script>console.log('Test')</script><h1>This is a example</h1>"
                    , nonce);

            assertEquals(hmlCodeExpected, htmlCodeResult);
            verify(response, never())
                    .addHeader(
                            "Content-Security-Policy", String.format("style-src 'nonce-%s'", nonce));
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue( previousValue);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html has more than one script block
     * Should: calculate a new nonce, set the Content-Secutiry-Policy header and set the nonce in each script blocks
     */
    @Test
    public void calculateContentSecurityPolicyWithMoreThanOneSciptBlocks(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        ContentSecurityPolicyUtil.overwriteConfigValue("script-src {script-src nonce}");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        try {
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);

            final String hmlCode = "<script>console.log('This is a test')</script> <h1>This is a example</h1> <script>console.log('This is a test 2')</script>";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String nonce = (String) request.getAttribute("NONCE_REQUEST_ATTRIBUTE");

            final String hmlCodeExpected = String.format(
                    "<script nonce='%s'>console.log('This is a test')</script> <h1>This is a example</h1> <script nonce='%s'>console.log('This is a test 2')</script>"
                    , nonce, nonce);

            assertEquals(hmlCodeExpected, htmlCodeResult);
            verify(response)
                    .addHeader(
                            "Content-Security-Policy",
                            String.format("script-src 'nonce-%s'", nonce));
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue(previousValue);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }

    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html has more than one style block
     * Should: calculate a new nonce, set the Content-Secutiry-Policy header and set the nonce in each style blocks
     */
    @Test
    public void calculateContentSecurityPolicyWithMoreThanOneStyleBlocks(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        ContentSecurityPolicyUtil.overwriteConfigValue("style-src {style-src nonce}");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        try {
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);

            final String hmlCode = "<style>.h1{background-color: red;}</style>  <h1>This is a example</h1> <style>.h1{background-color: blue;}</style> ";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String nonce = (String) request.getAttribute("NONCE_REQUEST_ATTRIBUTE");
            assertNotNull(nonce);

            final String hmlCodeExpected = String.format(
                    "<style nonce='%s'>.h1{background-color: red;}</style>  <h1>This is a example</h1> <style nonce='%s'>.h1{background-color: blue;}</style> "
                    , nonce, nonce);

            assertEquals(hmlCodeExpected, htmlCodeResult);
            verify(response)
                    .addHeader(
                            "Content-Security-Policy",
                            String.format("style-src 'nonce-%s'", nonce));
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue(previousValue);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }

    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html no has any script block
     * Should: calculate a new nonce and set the Content-Secutiry-Policy header
     */
    @Test
    public void calculateContentSecurityPolicyWithNoSciptBlocks(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        ContentSecurityPolicyUtil.overwriteConfigValue("script-src {script-src nonce}");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        try {
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);

            final String hmlCode = "<h1>This is a example</h1>";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String hmlCodeExpected = "<h1>This is a example</h1>";

            assertEquals(hmlCodeExpected, htmlCodeResult);
            verify(response).addHeader(eq("Content-Security-Policy"), any());
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue(previousValue);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addHeader(HttpServletResponse)} and {@link ContentSecurityPolicyUtil#apply(String)}
     * When: a html no has any style block
     * Should: calculate a new nonce and set the Content-Secutiry-Policy header
     */
    @Test
    public void calculateContentSecurityPolicyWithNoStyleBlocks(){
        final String previousValue = Config.getStringProperty("ContentSecurityPolicy.header");
        ContentSecurityPolicyUtil.overwriteConfigValue("style-src {style-src nonce}");
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();

        try {
            final HttpServletResponse response = mock(HttpServletResponse.class);
            final HttpSession session = mock(HttpSession.class);
            final DotCMSMockRequestWithSession request = new DotCMSMockRequestWithSession(session, false);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

            ContentSecurityPolicyUtil.init(request);

            final String hmlCode = "<h1>This is a example</h1>";
            final String htmlCodeResult = ContentSecurityPolicyUtil.apply(hmlCode);
            ContentSecurityPolicyUtil.addHeader(response);

            final String hmlCodeExpected = "<h1>This is a example</h1>";

            assertEquals(hmlCodeExpected, htmlCodeResult);
            verify(response).addHeader(eq("Content-Security-Policy"), any());
        }  finally {
            ContentSecurityPolicyUtil.overwriteConfigValue(previousValue);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
        }
    }

    private static final String ENABLED = "CONTENT_SECURITY_POLICY_BACKEND_ENABLED";
    private static final String REPORT_ONLY = "CONTENT_SECURITY_POLICY_BACKEND_REPORT_ONLY";
    private static final String DEFAULT_POLICY = "frame-ancestors 'self'; object-src 'none'";

    /**
     * Writes the back-end policy to a mock response while the given property holds the given
     * string, which is how Config returns a value read from the system table, where no
     * boolean parsing has happened.
     */
    private HttpServletResponse backendHeaderWith(final String property, final String value) {
        try (MockedStatic<Config> config = Mockito.mockStatic(Config.class)) {
            config.when(() -> Config.getStringProperty(any(), any())).thenAnswer(
                    invocation -> property.equals(invocation.getArgument(0))
                            ? value : invocation.getArgument(1));
            final HttpServletResponse response = mock(HttpServletResponse.class);
            ContentSecurityPolicyUtil.addBackendHeader(response);
            return response;
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addBackendHeader(HttpServletResponse)}
     * Given scenario: the on/off switch holds a misspelled value such as {@code flase}
     * Expected result: the switch falls back to enabled, so the policy is still sent
     */
    @Test
    public void addBackendHeader_whenEnabledValueMisspelled_shouldStillSendPolicy() {
        verify(backendHeaderWith(ENABLED, "flase")).setHeader("Content-Security-Policy", DEFAULT_POLICY);
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addBackendHeader(HttpServletResponse)}
     * Given scenario: the on/off switch holds {@code  FALSE } with different case and spaces
     * Expected result: the value is honoured and no header is sent
     */
    @Test
    public void addBackendHeader_whenEnabledValueFalseWithCaseAndSpaces_shouldSendNothing() {
        verify(backendHeaderWith(ENABLED, " FALSE "), never()).setHeader(any(), any());
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addBackendHeader(HttpServletResponse)}
     * Given scenario: the report-only switch holds a misspelled value
     * Expected result: it falls back to enforcing the policy
     */
    @Test
    public void addBackendHeader_whenReportOnlyValueMisspelled_shouldEnforcePolicy() {
        final HttpServletResponse response = backendHeaderWith(REPORT_ONLY, "ture");
        verify(response).setHeader("Content-Security-Policy", DEFAULT_POLICY);
        verify(response, never()).setHeader(eq("Content-Security-Policy-Report-Only"), any());
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addBackendHeader(HttpServletResponse)}
     * Given scenario: the report-only switch holds {@code True}
     * Expected result: the policy is sent as report-only
     */
    @Test
    public void addBackendHeader_whenReportOnlyValueTrue_shouldSendReportOnly() {
        verify(backendHeaderWith(REPORT_ONLY, "True"))
                .setHeader("Content-Security-Policy-Report-Only", DEFAULT_POLICY);
    }

    private static final String FILE_ASSET_ENABLED = "CONTENT_SECURITY_POLICY_FILE_ASSET_ENABLED";
    private static final String FILE_ASSET_POLICY = "CONTENT_SECURITY_POLICY_FILE_ASSET_HEADER";
    private static final String CSP = "Content-Security-Policy";

    /**
     * Applies the file asset policy for the given content type to a mock response while the
     * given property holds the given string; with a {@code null} property every property keeps
     * its default.
     */
    private HttpServletResponse fileAssetHeaderWith(final String property, final String value,
            final String contentType) {
        try (MockedStatic<Config> config = Mockito.mockStatic(Config.class)) {
            config.when(() -> Config.getStringProperty(any(), any())).thenAnswer(
                    invocation -> invocation.getArgument(0).equals(property)
                            ? value : invocation.getArgument(1));
            final HttpServletResponse response = mock(HttpServletResponse.class);
            ContentSecurityPolicyUtil.addFileAssetHeader(response, contentType);
            return response;
        }
    }

    /** Asserts that no {@code Content-Security-Policy} was written, whichever call writes it. */
    private static void assertNoPolicy(final HttpServletResponse response) {
        verify(response, never()).setHeader(eq(CSP), any());
        verify(response, never()).addHeader(eq(CSP), any());
    }

    private HttpServletResponse fileAssetHeaderFor(final String contentType) {
        return fileAssetHeaderWith(null, null, contentType);
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the file is served as {@code text/html}
     * Expected result: the default policy {@code sandbox} is sent
     */
    @Test
    public void addFileAssetHeader_whenHtml_shouldSendDefaultPolicy() {
        verify(fileAssetHeaderFor("text/html")).addHeader(CSP, "sandbox");
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the file is served as {@code image/svg+xml}
     * Expected result: the default policy {@code sandbox} is sent
     */
    @Test
    public void addFileAssetHeader_whenSvg_shouldSendDefaultPolicy() {
        verify(fileAssetHeaderFor("image/svg+xml")).addHeader(CSP, "sandbox");
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the file is served as {@code application/xhtml+xml}
     * Expected result: the default policy {@code sandbox} is sent
     */
    @Test
    public void addFileAssetHeader_whenXhtml_shouldSendDefaultPolicy() {
        verify(fileAssetHeaderFor("application/xhtml+xml")).addHeader(CSP, "sandbox");
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the file is served as {@code application/xml}, {@code text/xml} or {@code text/xsl}
     * Expected result: the default policy {@code sandbox} is sent for each
     */
    @Test
    public void addFileAssetHeader_whenXmlTypes_shouldSendDefaultPolicy() {
        for (final String type : new String[]{"application/xml", "text/xml", "text/xsl"}) {
            verify(fileAssetHeaderFor(type)).addHeader(CSP, "sandbox");
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the file is served as another structured {@code +xml} type
     * Expected result: the default policy {@code sandbox} is sent
     */
    @Test
    public void addFileAssetHeader_whenOtherXmlSuffixType_shouldSendDefaultPolicy() {
        for (final String type : new String[]{"application/rss+xml", "application/xslt+xml"}) {
            verify(fileAssetHeaderFor(type)).addHeader(CSP, "sandbox");
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the type is written in upper case and carries a charset parameter
     * Expected result: the default policy {@code sandbox} is sent
     */
    @Test
    public void addFileAssetHeader_whenTypeHasParametersAndUpperCase_shouldSendDefaultPolicy() {
        verify(fileAssetHeaderFor(" TEXT/HTML; charset=UTF-8")).addHeader(CSP, "sandbox");
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the file is an image, a PDF, plain text, a style sheet, a script, a video or
     * an unknown binary
     * Expected result: no header is set
     */
    @Test
    public void addFileAssetHeader_whenDisplayOnlyTypes_shouldSendNothing() {
        for (final String type : new String[]{"image/png", "image/jpeg", "application/pdf",
                "text/plain", "text/css", "application/javascript", "video/mp4",
                "application/octet-stream"}) {
            assertNoPolicy(fileAssetHeaderFor(type));
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the type only resembles an XML type ({@code application/xml-dtd}) or ends
     * in another suffix ({@code +json})
     * Expected result: no header is set
     */
    @Test
    public void addFileAssetHeader_whenTypeOnlyResemblesXml_shouldSendNothing() {
        for (final String type : new String[]{"application/xml-dtd", "application/vnd.example+json"}) {
            assertNoPolicy(fileAssetHeaderFor(type));
        }
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the type is {@code null} or blank
     * Expected result: no header is set and nothing is thrown
     */
    @Test
    public void addFileAssetHeader_whenTypeNullOrBlank_shouldSendNothing() {
        assertNoPolicy(fileAssetHeaderFor(null));
        assertNoPolicy(fileAssetHeaderFor("  "));
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the on/off switch holds {@code  FALSE } and the file is HTML
     * Expected result: the value is honoured and no header is sent
     */
    @Test
    public void addFileAssetHeader_whenSwitchFalseWithCaseAndSpaces_shouldSendNothing() {
        assertNoPolicy(fileAssetHeaderWith(FILE_ASSET_ENABLED, " FALSE ", "text/html"));
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the on/off switch holds a misspelled value and the file is HTML
     * Expected result: the switch falls back to enabled, so the policy is still sent
     */
    @Test
    public void addFileAssetHeader_whenSwitchMisspelled_shouldStillSendPolicy() {
        verify(fileAssetHeaderWith(FILE_ASSET_ENABLED, "flase", "text/html"))
                .addHeader(CSP, "sandbox");
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the policy property is blank and the file is HTML
     * Expected result: no header is sent
     */
    @Test
    public void addFileAssetHeader_whenPolicyBlank_shouldSendNothing() {
        assertNoPolicy(fileAssetHeaderWith(FILE_ASSET_POLICY, " ", "text/html"));
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the policy property holds an override with surrounding spaces and the file is SVG
     * Expected result: the trimmed override is sent
     */
    @Test
    public void addFileAssetHeader_whenPolicyOverridden_shouldSendOverride() {
        verify(fileAssetHeaderWith(FILE_ASSET_POLICY, " sandbox allow-downloads ", "image/svg+xml"))
                .addHeader(CSP, "sandbox allow-downloads");
    }

    /**
     * Applies the file asset policy for the given content type to a mock response that already
     * carries the given {@code Content-Security-Policy} value, as a response-header rule leaves it.
     */
    private HttpServletResponse fileAssetHeaderOver(final String existingPolicy,
            final String contentType) {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getHeaders(CSP)).thenReturn(java.util.List.of(existingPolicy));
        when(response.containsHeader(CSP)).thenReturn(true);
        when(response.getHeader(CSP)).thenReturn(existingPolicy);
        ContentSecurityPolicyUtil.addFileAssetHeader(response, contentType);
        return response;
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the response already carries a different policy and the file is HTML
     * Expected result: that policy is kept as it is and the default policy is sent next to it
     */
    @Test
    public void addFileAssetHeader_whenOtherPolicyPresent_shouldKeepItAndAddDefaultPolicy() {
        final HttpServletResponse response =
                fileAssetHeaderOver("default-src 'self'; frame-ancestors 'self'", "text/html");
        verify(response).addHeader(CSP, "sandbox");
        verify(response, never()).setHeader(eq(CSP), any());
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the response already carries exactly the default policy and the file is SVG
     * Expected result: the policy is not sent a second time and the existing one is kept
     */
    @Test
    public void addFileAssetHeader_whenSamePolicyPresent_shouldNotRepeatIt() {
        final HttpServletResponse response = fileAssetHeaderOver("sandbox", "image/svg+xml");
        assertNoPolicy(response);
    }

    /**
     * Method to test: {@link ContentSecurityPolicyUtil#addFileAssetHeader(HttpServletResponse, String)}
     * Given scenario: the response carries another policy and the default one with surrounding
     *                 spaces, and the file is HTML
     * Expected result: the default policy is recognised and not sent again
     */
    @Test
    public void addFileAssetHeader_whenSamePolicyPresentAmongOthersWithSpaces_shouldNotRepeatIt() {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getHeaders(CSP))
                .thenReturn(java.util.List.of("default-src 'self'", " sandbox "));
        ContentSecurityPolicyUtil.addFileAssetHeader(response, "text/html");
        assertNoPolicy(response);
    }

}

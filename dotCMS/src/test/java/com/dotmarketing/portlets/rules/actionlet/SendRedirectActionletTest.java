package com.dotmarketing.portlets.rules.actionlet;

import com.dotcms.UnitTestBase;
import com.dotmarketing.filters.CMSUrlUtil;
import com.dotmarketing.portlets.rules.actionlet.SendRedirectActionlet.REDIRECT_METHOD;
import com.dotmarketing.portlets.rules.conditionlet.VisitorsCurrentUrlConditionlet;
import com.dotmarketing.portlets.rules.model.ParameterModel;
import com.dotmarketing.portlets.rules.model.RuleAction;
import com.tngtech.java.junit.dataprovider.DataProvider;
import com.tngtech.java.junit.dataprovider.DataProviderRunner;
import com.tngtech.java.junit.dataprovider.UseDataProvider;

import javax.servlet.http.HttpServletRequest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.servlet.http.HttpServletResponse;

import static com.dotmarketing.filters.Constants.CMS_FILTER_URI_OVERRIDE;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(DataProviderRunner.class)
public class SendRedirectActionletTest extends UnitTestBase {

    private static final String URL_KEY = "URL";
    private static final String INPUT_REDIRECT_METHOD = "REDIRECT_METHOD";

    @Test
    public void testGeneralConfiguration() throws Exception {
        SendRedirectActionlet actionlet = new SendRedirectActionlet();
        assertThat(actionlet.getI18nKey(), is("api.system.ruleengine.actionlet.send_redirect"));
        assertThat("There is only one parameter.", actionlet.getParameterDefinitions().size(), is(2));
        assertThat(actionlet.getId(), is("SendRedirectActionlet"));
    }

    @Test
    @UseDataProvider("urlCases")
    public void testValidateParameters(SimpleUrlCase theCase) throws Exception {
        SendRedirectActionlet actionlet = new SendRedirectActionlet();
        ParameterModel paramURL = new ParameterModel(URL_KEY, theCase.url);
        ParameterModel paramRedirectMethod = new ParameterModel(INPUT_REDIRECT_METHOD, REDIRECT_METHOD.MOVED_PERM.name());
        List<ParameterModel> list = new ArrayList<>();
        list.add(paramURL);
        list.add(paramRedirectMethod);
        RuleAction actionInstance = new RuleAction();
        actionInstance.setParameters(list);
        Exception exception = null;
        try {
            actionlet.instanceFrom(actionInstance.getParameters());
        } catch (Exception e) {
            exception = e;
        }
        if(theCase.valid && exception != null){
            exception.printStackTrace();
        }
        assertThat(theCase.msg, exception, theCase.valid ? nullValue() : notNullValue());
    }

    @Test
    public void testExecuteAction() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        HttpServletRequest request = mock(HttpServletRequest.class);

        when(request.getAttribute(CMS_FILTER_URI_OVERRIDE)).thenReturn("/index");
        String url = "/foo";
        ParameterModel paramURL = new ParameterModel(URL_KEY, url);
        ParameterModel paramRedirectMethod = new ParameterModel(INPUT_REDIRECT_METHOD, REDIRECT_METHOD.MOVED_PERM.name());
        Map<String, ParameterModel> params = new HashMap<>();
        params.put(URL_KEY, paramURL);
        params.put(INPUT_REDIRECT_METHOD, paramRedirectMethod);

        SendRedirectActionlet actionlet = new SendRedirectActionlet();
        SendRedirectActionlet.Instance instance = actionlet.instanceFrom(params);
        actionlet.evaluate(request, response, instance);

        Mockito.verify(response).setStatus(301);
        Mockito.verify(response).setHeader("Location",url);

    }

    /**
     * A capture group that did not take part in the match (a repetition taken zero times, the
     * branch of an alternation that wasn't taken, an optional group that is absent) is substituted
     * with an empty string instead of failing the rewrite.
     */
    @Test
    @UseDataProvider("nonParticipatingGroupCases")
    public void testRewriteUrl_WhenGroupDoesNotParticipate_ShouldSubstituteEmpty(final RewriteCase theCase) {
        assertThat(theCase.msg, rewrite(theCase), is(theCase.expected));
    }

    /**
     * Rewrites that already worked before non-participating groups were handled come out the same.
     */
    @Test
    @UseDataProvider("unchangedRewriteCases")
    public void testRewriteUrl_WhenGroupsParticipateOrNoMatch_ShouldBehaveAsBefore(final RewriteCase theCase) {
        assertThat(theCase.msg, rewrite(theCase), is(theCase.expected));
    }

    /**
     * A redirect whose regex condition left a group unmatched is still issued, with the group
     * substituted as an empty string.
     */
    @Test
    public void testEvaluate_WhenGroupDoesNotParticipate_ShouldRedirect() {
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(CMS_FILTER_URI_OVERRIDE)).thenReturn("/a");
        when(request.getAttribute(VisitorsCurrentUrlConditionlet.CURRENT_URL_CONDITIONLET_MATCHER))
                .thenReturn(Pattern.compile("^(/a(/b)*)$"));

        final SendRedirectActionlet actionlet = new SendRedirectActionlet();
        actionlet.evaluate(request, response, actionlet.instanceFrom(params("$1/")));

        Mockito.verify(response).setStatus(301);
        Mockito.verify(response).setHeader("Location", "/a/");
    }

    /**
     * Rewrites where some capture group of the URL regex takes no part in the match.
     *
     * @return one {@link RewriteCase} per row
     */
    @DataProvider
    public static Object[][] nonParticipatingGroupCases() {
        return new RewriteCase[][]{
            {new RewriteCase("Repetition taken zero times", "^(/a(/b)*)$", "$1/", "/a", "/a/")},
            {new RewriteCase("Alternation branch not taken", "^/(?:(x)|(y))$", "/z/$1$2", "/y", "/z/y")},
            {new RewriteCase("Target references the absent group", "^(/a)(/b)?$", "$1$2/", "/a", "/a/")},
        };
    }

    /**
     * Rewrites that worked before the fix and must give the same result after it.
     *
     * @return one {@link RewriteCase} per row
     */
    @DataProvider
    public static Object[][] unchangedRewriteCases() {
        return new RewriteCase[][]{
            {new RewriteCase("Every group participates", "^(/a(/b)*)$", "$1/", "/a/b/b", "/a/b/b/")},
            {new RewriteCase("Group participates with an empty match", "^(/a)(x*)$", "$1$2/", "/a", "/a/")},
            {new RewriteCase("$n beyond the group count stays literal", "^(/a)$", "$1$3", "/a", "/a$3")},
            {new RewriteCase("No regex condition returns the target as is", null, "/foo", "/a", "/foo")},
            {new RewriteCase("Pattern that doesn't match leaves the URL unchanged", "^/b$", "/foo", "/a", "/a")},
        };
    }

    /**
     * Runs {@code rewriteUrl} for a case, with the case's regex as the URL condition's pattern
     * (none when the regex is {@code null}).
     *
     * @param theCase the case to run
     * @return the redirect target {@code rewriteUrl} produced
     */
    private static String rewrite(final RewriteCase theCase) {
        final SendRedirectActionlet.Instance instance =
                new SendRedirectActionlet().instanceFrom(params(theCase.target));
        return instance.rewriteUrl(theCase.url, Optional.ofNullable(theCase.regex).map(Pattern::compile));
    }

    /**
     * Builds the actionlet parameters for a 301 redirect to the given target.
     *
     * @param target the redirect URL, which may contain {@code $n} group references
     * @return the parameters keyed by name
     */
    private static Map<String, ParameterModel> params(final String target) {
        final Map<String, ParameterModel> params = new HashMap<>();
        params.put(URL_KEY, new ParameterModel(URL_KEY, target));
        params.put(INPUT_REDIRECT_METHOD, new ParameterModel(INPUT_REDIRECT_METHOD, REDIRECT_METHOD.MOVED_PERM.name()));
        return params;
    }

    /**
     * One {@code rewriteUrl} scenario: a URL regex, a redirect target, the requested URL and the
     * target expected back.
     */
    public static class RewriteCase {

        final String msg;
        final String regex;
        final String target;
        final String url;
        final String expected;

        /**
         * @param msg what the case shows, used as the assertion message and the test name
         * @param regex the URL condition's regex, or {@code null} for a rule without one
         * @param target the redirect URL configured on the action
         * @param url the URL that was requested
         * @param expected the redirect target {@code rewriteUrl} should return
         */
        public RewriteCase(final String msg, final String regex, final String target, final String url,
                final String expected) {
            this.msg = msg;
            this.regex = regex;
            this.target = target;
            this.url = url;
            this.expected = expected;
        }

        /**
         * Names the case after its message, so each data-provider row reads clearly in the test report.
         */
        @Override
        public String toString() {
            return msg;
        }
    }

    /**
     * Define some test cases for validating the URL. JUnit will run each of these cases as a separate test.
     * This is a great way to test a large number of allowed inputs... and also helps makes your test count look amazing.
     */
    @DataProvider
    public static Object[][] urlCases() {

        return new SimpleUrlCase[][]{
            {new SimpleUrlCase("Absolute url is valid", "https://www.google.com", true)},
            {new SimpleUrlCase("URL Relative to root is valid", "/some/path", true)},
            {new SimpleUrlCase("Relative URL using ../ notation is valid", "../../foo", true)},
//            {new SimpleUrlCase("Empty string is not valid", "", false)},
            {new SimpleUrlCase("'.' is not valid", ".", false)},
            {new SimpleUrlCase("Trailing \\ is not valid", "https://www.google.com\\", false)},
        };
    }

    public static class SimpleUrlCase {

        String msg;
        String url;
        boolean valid;

        public SimpleUrlCase(String msg, String url, boolean valid) {
            this.msg = msg;
            this.url = url;
            this.valid = valid;
        }
    }
}

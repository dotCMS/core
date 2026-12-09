package com.dotcms.rendering.velocity.viewtools.content;

import com.dotcms.IntegrationTestBase;
import com.dotcms.api.web.HttpServletRequestThreadLocal;

import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.model.type.FileAssetContentType;
import com.dotcms.mock.request.FakeHttpRequest;
import com.dotcms.mock.response.BaseResponse;
import com.dotcms.rendering.velocity.services.MacroCacheRefresherJob;
import org.apache.commons.io.FileUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.json.JSONException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.model.ContentletDependencies;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.VelocityUtil;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import com.liferay.util.SystemProperties;
import io.vavr.control.Try;
import org.apache.velocity.context.Context;
import org.apache.velocity.runtime.RuntimeConstants;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Arrays;

import static junit.framework.TestCase.assertEquals;

public class StoryBlockMapTest extends IntegrationTestBase {

    private HttpServletRequest previousThreadRequest;

    private static final String JSON =
            "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"dotContent\",\"attrs\":{\"data\":{\"hostName\":\"default\",\"modDate\":\"2021-12-06 17:14:41.847\",\"publishDate\":\"2021-12-06 17:14:41.847\",\"title\":\"test2\",\"body\":\"<p>test2</p>\",\"baseType\":\"CONTENT\",\"inode\":\"74329a5f-267b-470b-a403-8148dea85238\",\"archived\":false,\"host\":\"8a7d5e23-da1e-420a-b4f0-471e7da8ea2d\",\"working\":true,\"locked\":false,\"stInode\":\"2a3e91e4-fbbf-4876-8c5b-2233c1739b05\",\"contentType\":\"webPageContent\",\"live\":true,\"owner\":\"dotcms.org.1\",\"identifier\":\"2815d82dd8c37c4726479f5d37f47cf7\",\"languageId\":1,\"url\":\"/content.74329a5f-267b-470b-a403-8148dea85238\",\"titleImage\":\"TITLE_IMAGE_NOT_FOUND\",\"modUserName\":\"Admin User\",\"hasLiveVersion\":true,\"folder\":\"SYSTEM_FOLDER\",\"hasTitleImage\":false,\"sortOrder\":0,\"modUser\":\"dotcms.org.1\",\"__icon__\":\"contentIcon\",\"contentTypeIcon\":\"article\"}}},{\"type\":\"dotContent\",\"attrs\":{\"data\":{\"hostName\":\"default\",\"modDate\":\"2021-12-06 17:01:54.913\",\"publishDate\":\"2021-12-06 17:01:54.913\",\"title\":\"test1\",\"body\":\"<p>test1</p>\",\"baseType\":\"CONTENT\",\"inode\":\"0e31365a-30fb-46c9-b5b7-72e5943cb37b\",\"archived\":false,\"host\":\"8a7d5e23-da1e-420a-b4f0-471e7da8ea2d\",\"working\":true,\"locked\":false,\"stInode\":\"2a3e91e4-fbbf-4876-8c5b-2233c1739b05\",\"contentType\":\"webPageContent\",\"live\":true,\"owner\":\"dotcms.org.1\",\"identifier\":\"8be6bc4d1454e179379509c1fa0e9374\",\"languageId\":1,\"url\":\"/content.c3c2c819-730a-4114-8d27-cdc83b82929d\",\"titleImage\":\"TITLE_IMAGE_NOT_FOUND\",\"modUserName\":\"Admin User\",\"hasLiveVersion\":true,\"folder\":\"SYSTEM_FOLDER\",\"hasTitleImage\":false,\"sortOrder\":0,\"modUser\":\"dotcms.org.1\",\"__icon__\":\"contentIcon\",\"contentTypeIcon\":\"article\"}}},{\"type\":\"heading\",\"attrs\":{\"textAlign\":\"left\",\"level\":1},\"content\":[{\"type\":\"text\",\"marks\":[{\"type\":\"bold\"}],\"text\":\"heading 1\"}]},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"heading\",\"attrs\":{\"textAlign\":\"left\",\"level\":2},\"content\":[{\"type\":\"text\",\"marks\":[{\"type\":\"bold\"},{\"type\":\"underline\"}],\"text\":\"heading 2\"}]},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"heading\",\"attrs\":{\"textAlign\":\"left\",\"level\":3},\"content\":[{\"type\":\"text\",\"marks\":[{\"type\":\"italic\"},{\"type\":\"underline\"}],\"text\":\"heading 3\"}]},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"orderedList\",\"attrs\":{\"start\":1},\"content\":[{\"type\":\"listItem\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"one\"}]}]},{\"type\":\"listItem\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"marks\":[{\"type\":\"bold\"}],\"text\":\"two\"}]}]},{\"type\":\"listItem\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"tree\"}]}]}]},{\"type\":\"bulletList\",\"content\":[{\"type\":\"listItem\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"1\"}]}]},{\"type\":\"listItem\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"2\"}]}]},{\"type\":\"listItem\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"3\"}]}]}]},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}},{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"}}],\"render\":\"<p></p><dotcms-contentlet-block data=\\\"[object Object]\\\"></dotcms-contentlet-block><dotcms-contentlet-block data=\\\"[object Object]\\\"></dotcms-contentlet-block><h1><strong>heading 1</strong></h1><p></p><h2><strong><u>heading 2</u></strong></h2><p></p><h3><em><u>heading 3</u></em></h3><p></p><p></p><p></p><ol><li><p>one</p></li><li><p><strong>two</strong></p></li><li><p>tree</p></li></ol><ul><li><p>1</p></li><li><p>2</p></li><li><p>3</p></li></ul><p></p><p></p>\"}";

    private static final String JSON_PARAGRAPH =
            "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"this is paragraph\"}]}]}";

    private static final String JSON_CONTENTLET =
            "{\"type\":\"doc\",\"content\":[{\"type\":\"dotContent\",\"attrs\":{\"data\":{\"hostName\":\"default\",\"modDate\":\"2021-12-13 21:52:00.474\",\"publishDate\":\"2021-12-13 21:52:00.474\",\"title\":\"test2\",\"baseType\":\"CONTENT\",\"inode\":\"34b4f7d5-6fa5-4bb2-a38e-0409888f7660\",\"archived\":false,\"host\":\"8a7d5e23-da1e-420a-b4f0-471e7da8ea2d\",\"working\":true,\"locked\":false,\"stInode\":\"4b0fc95d691094f27d68667cdad439ac\",\"contentType\":\"StoryBlock\",\"live\":true,\"owner\":\"dotcms.org.1\",\"identifier\":\"3bd8d3da891d41c680edbf83126a02ce\",\"languageId\":1,\"url\":\"/content.7d947920-85f4-451d-8593-99afcaa83db0\",\"titleImage\":\"TITLE_IMAGE_NOT_FOUND\",\"modUserName\":\"Admin User\",\"hasLiveVersion\":true,\"folder\":\"SYSTEM_FOLDER\",\"hasTitleImage\":false,\"sortOrder\":0,\"modUser\":\"dotcms.org.1\",\"story\":\"{\\\"type\\\":\\\"doc\\\",\\\"content\\\":[{\\\"type\\\":\\\"paragraph\\\",\\\"attrs\\\":{\\\"textAlign\\\":\\\"left\\\"}}]}\",\"__icon__\":\"contentIcon\",\"contentTypeIcon\":\"event_note\"}}}]}";

    private static final String JSON_OLIST =
        "{\"type\":\"doc\",\"content\":[{\"type\":\"orderedList\",\"attrs\":{\"start\":1},\"content\":[{\"type\":\"listItem\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"one\"}]}]},{\"type\":\"listItem\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"two\"}]}]},{\"type\":\"listItem\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"tree\"}]}]}]}]}";

    private static final String JSON_ULIST =
            "{\"type\":\"doc\",\"content\":[{\"type\":\"bulletList\",\"content\":[{\"type\":\"listItem\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"1\"}]}]},{\"type\":\"listItem\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"2\"}]}]},{\"type\":\"listItem\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":[{\"type\":\"text\",\"text\":\"3\"}]}]}]}]}";

    private static final String JSON_SUB_SUP =
            "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"left\"},\"content\":["
                    + "{\"type\":\"text\",\"marks\":[{\"type\":\"superscript\"}],\"text\":\"sup\"},"
                    + "{\"type\":\"text\",\"text\":\" and \"},"
                    + "{\"type\":\"text\",\"marks\":[{\"type\":\"subscript\"}],\"text\":\"sub\"},"
                    + "{\"type\":\"text\",\"text\":\" and \"},"
                    + "{\"type\":\"text\",\"marks\":[{\"type\":\"bold\"},{\"type\":\"superscript\"}],\"text\":\"bold-sup\"}"
                    + "]}]}";

    /**
     * A doc as the Block Editor saves it when nothing optional is filled in: every attribute the
     * issue #38898 lists (table caption/aria, cell colwidth/scope, textAlign) is a JSON null. The
     * first header cell keeps an editor-set scope, which must still render.
     */
    private static final String JSON_NULL_ATTRIBUTES =
            "{\"type\":\"doc\",\"content\":["
                    + "{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null,\"indent\":0},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"plain paragraph\"}]},"
                    + "{\"type\":\"heading\",\"attrs\":{\"textAlign\":null,\"level\":2},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"plain heading\"}]},"
                    + "{\"type\":\"blockquote\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"plain quote\"}]}]},"
                    + "{\"type\":\"orderedList\",\"attrs\":{\"start\":1,\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"listItem\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"plain item\"}]}]}]},"
                    + "{\"type\":\"table\",\"attrs\":{\"caption\":null,\"ariaLabel\":null,\"ariaLabelledby\":null},"
                    + "\"content\":[{\"type\":\"tableRow\",\"content\":["
                    + "{\"type\":\"tableHeader\",\"attrs\":{\"colspan\":1,\"rowspan\":1,\"colwidth\":null,\"scope\":\"col\"},"
                    + "\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"Go\"}]}]},"
                    + "{\"type\":\"tableHeader\",\"attrs\":{\"colspan\":1,\"rowspan\":1,\"colwidth\":null,\"scope\":null},"
                    + "\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"Rust\"}]}]},"
                    + "{\"type\":\"tableCell\",\"attrs\":{\"colspan\":1,\"rowspan\":1,\"colwidth\":null},"
                    + "\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"text1\"}]}]}"
                    + "]}]}"
                    + "]}";

    /**
     * The same blocks with every optional attribute filled in, including characters that must be
     * HTML-escaped, to prove the null handling does not drop real values.
     */
    private static final String JSON_FILLED_ATTRIBUTES =
            "{\"type\":\"doc\",\"content\":["
                    + "{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":\"center\"},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"centered\"}]},"
                    + "{\"type\":\"table\",\"attrs\":{\"caption\":\"Langs & tools\",\"ariaLabel\":\"Say \\\"hi\\\"\",\"ariaLabelledby\":\"table-title\"},"
                    + "\"content\":[{\"type\":\"tableRow\",\"content\":["
                    + "{\"type\":\"tableHeader\",\"attrs\":{\"colspan\":1,\"rowspan\":1,\"colwidth\":[200],\"scope\":\"row\"},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"Go\"}]},"
                    + "{\"type\":\"tableCell\",\"attrs\":{\"colspan\":1,\"rowspan\":1,\"colwidth\":[150]},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"text1\"}]}"
                    + "]}]}"
                    + "]}";

    /**
     * A paragraph with two links: one with every optional attribute saved as JSON null (the editor
     * default), one with target, rel, title and aria-label filled in.
     */
    private static final String JSON_LINK_MARKS =
            "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"textAlign\":null},\"content\":["
                    + "{\"type\":\"text\",\"marks\":[{\"type\":\"link\",\"attrs\":{\"href\":\"/index\",\"target\":null,"
                    + "\"rel\":null,\"title\":null,\"aria-label\":null,\"class\":null}}],\"text\":\"plain link\"},"
                    + "{\"type\":\"text\",\"marks\":[{\"type\":\"link\",\"attrs\":{\"href\":\"https://example.com\",\"target\":\"_blank\","
                    + "\"rel\":\"noopener\",\"title\":\"Terms & conditions\",\"aria-label\":\"Read the terms\",\"class\":null}}],\"text\":\"filled link\"}"
                    + "]}]}";

    private static final String MACRO = "#macro(renderMarks $content)\n" +
            "\n" +
            "    #if($content.marks)\n" +
            "        #set($start = 0)\n" +
            "        #set($end = $content.marks.length())\n" +
            "        #set($end = $end - 1)\n" +
            "        #set($range = [$start..$end])\n" +
            "\n" +
            "        #foreach($i in $range)\n" +
            "            #set($mark = $content.marks.get($i))\n" +
            "            #if ($mark.type == \"bold\")\n" +
            "            <strong>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"italic\")\n" +
            "            <em>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"strike\")\n" +
            "            <s>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"underline\")\n" +
            "            <u>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"subscript\")\n" +
            "            <sub>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"superscript\")\n" +
            "            <sup>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"link\")\n" +
            "            <a href=\"$mark.attrs.href\" target=\"$mark.attrs.target\">\n" +
            "            #end\n" +
            "        #end\n" +
            "    #end\n" +
            "\n" +
            "    $!content.text\n" +
            "\n" +
            "    #if($content.marks)\n" +
            "        #set($range = [$end..$start])\n" +
            "        #foreach($i in $range)\n" +
            "            #set($mark = $content.marks.get($i))\n" +
            "            #if ($mark.type == \"bold\")\n" +
            "            </strong>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"italic\")\n" +
            "            </em>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"strike\")\n" +
            "            </s>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"underline\")\n" +
            "            </u>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"subscript\")\n" +
            "            </sub>\n" +
            "            #end\n" +
            "            #if ($mark.type == \"superscript\")\n" +
            "            </sup>\n" +
            "            #end\n" +
            "            #if($mark.type == \"link\")\n" +
            "            </a>\n" +
            "            #end\n" +
            "        #end\n" +
            "    #end\n" +
            "\n" +
            "#end";

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }

    @Before
    public void before () {

        final Host   host     = Try.of(()->APILocator.getHostAPI().findDefaultHost(
                APILocator.systemUser(), false)).getOrNull();
        final String hostname = null != host ? host.getHostname() : "dotcms.com"; // fake host
        final HttpServletRequest requestProxy = new FakeHttpRequest(hostname, null).request();
        final HttpServletResponse responseProxy = new BaseResponse().response();

        // The StoryBlock render path takes the request bound to the thread when there is one, so bind
        // this test's request (which carries a session) and restore whatever was bound before in @After.
        previousThreadRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        HttpServletRequestThreadLocal.INSTANCE.setRequest(requestProxy);

        final Context context = VelocityUtil.getInstance().getContext(requestProxy, responseProxy);
        final Reader reader   = new StringReader(MACRO);
        final StringWriter evalResult = new StringWriter();
        com.dotcms.rendering.velocity.util.VelocityUtil.getEngine().evaluate(context, evalResult, StringPool.BLANK, reader);
    }

    @After
    public void after () {

        HttpServletRequestThreadLocal.INSTANCE.setRequest(previousThreadRequest);
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Sends an invalid json
     * ExpectedResult: Expected a JSONException
     *
     */
    @Test(expected = com.dotmarketing.util.json.JSONException.class)
    public void test_empty_json_to_html() throws  JSONException {

        new StoryBlockMap("");
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Will parse the json and render the default olist html
     * ExpectedResult: The olist should be rendered
     *
     */
    @Test
    public void test_default_olist_render_to_html() throws  JSONException {

        final String velocityRoot   = VelocityUtil.getVelocityRootPath();
        final File velocityRootFile = new File(velocityRoot);

        Assert.assertTrue("the " + velocityRoot + "/static/storyblock/bulletList.vtl" + " should exists",
                new File(velocityRootFile, "static/storyblock/bulletList.vtl").exists());

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_OLIST);
        final String html = storyBlockMap.toHtml();
        Assert.assertTrue(html, html.contains("<ol>"));
        Assert.assertTrue(html + ": <li style=\"text-align: left", html.contains("<li style=\"text-align: left"));
        Assert.assertTrue(html.contains("one"));
        Assert.assertTrue(html.contains("two"));
        Assert.assertTrue(html.contains("tree"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Will parse the json and render the default ulist html
     * ExpectedResult: The ulist should be rendered
     *
     */
    @Test
    public void test_default_ulist_render_to_html() throws  JSONException {

        final String velocityRoot   = VelocityUtil.getVelocityRootPath();
        final File velocityRootFile = new File(velocityRoot);

        Assert.assertTrue("the " + velocityRoot + "/static/storyblock/orderedList.vtl" + " should exists",
                new File(velocityRootFile, "static/storyblock/orderedList.vtl").exists());

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_ULIST);
        final String html = storyBlockMap.toHtml();
        Assert.assertTrue(html.contains("<ul>"));
        Assert.assertTrue(html + ": does not contains <li style=\"text-align: left", html.contains("<li style=\"text-align: left"));
        Assert.assertTrue(html.contains("1"));
        Assert.assertTrue(html.contains("2"));
        Assert.assertTrue(html.contains("3"));
        Assert.assertTrue(html.contains("</li>"));
        Assert.assertTrue(html.contains("</ul>"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Will parse the json and render the default paragraph html
     * ExpectedResult: The paragraph should be rendered
     *
     */
    @Test
    public void test_default_paragraph_render_to_html() throws  JSONException {

        final String velocityRoot   = VelocityUtil.getVelocityRootPath();
        final File velocityRootFile = new File(velocityRoot);

        Assert.assertTrue("the " + velocityRoot + "/static/storyblock/paragraph.vtl" + " should exists",
                new File(velocityRootFile, "static/storyblock/paragraph.vtl").exists());

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_PARAGRAPH);
        final String html = storyBlockMap.toHtml();
        Assert.assertTrue(html.contains("<p style=\"text-align: left;\">"));
        Assert.assertTrue(html + ": does not contains this is paragraph", html.contains("this is paragraph"));
        Assert.assertTrue(html.contains("</p>"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Will parse the json and render the default contentlet html
     * ExpectedResult: The contentlet should be rendered
     *
     */
    @Test
    public void test_default_contentlet_render_to_html() throws  JSONException {

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_CONTENTLET);
        final String html = storyBlockMap.toHtml();
        Assert.assertTrue(html.contains("test2</h2>"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Will parse the json and render the default html
     * ExpectedResult: Expected result that the assertion is checking against
     *
     */
    @Test
    public void test_default_render_to_html() throws  JSONException {

        final String velocityRoot   = VelocityUtil.getVelocityRootPath();;
        final File velocityRootFile = new File(velocityRoot);

        Assert.assertTrue("the " + velocityRoot + "/static/storyblock/default.vtl" + " should exists",
                new File(velocityRootFile, "static/storyblock/default.vtl").exists());

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON);
        final String html = storyBlockMap.toHtml();
        Assert.assertTrue(html.contains("<h2>test2</h2>"));
        Assert.assertTrue(html.contains("<h2>test1</h2>"));
        Assert.assertTrue(html + ": does not contains <strong>", html.contains("<strong>"));
        Assert.assertTrue(html.contains("heading 1"));
        Assert.assertTrue(html.contains("<h2 style=\"text-align: left;\">"));
        Assert.assertTrue(html.contains("heading 2"));
        Assert.assertTrue(html.contains("</h2>"));

    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: A paragraph contains text with subscript, superscript, and a combined bold+superscript mark.
     * ExpectedResult: The rendered HTML wraps each text run in {@code <sub>} / {@code <sup>} tags, and combined
     *   marks nest with the correct closing order (e.g. {@code <strong><sup>bold-sup</sup></strong>}).
     */
    @Test
    public void test_subscript_and_superscript_marks_render_to_html() throws JSONException {

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_SUB_SUP);
        final String html = storyBlockMap.toHtml();
        // The inline MACRO registered in @Before pads tags with newlines/indent, so
        // strip whitespace before asserting on contiguous mark wrappings.
        final String normalized = html.replaceAll("\\s+", "");

        Assert.assertTrue(html + ": missing <sup>sup</sup>",
                normalized.contains("<sup>sup</sup>"));
        Assert.assertTrue(html + ": missing <sub>sub</sub>",
                normalized.contains("<sub>sub</sub>"));
        Assert.assertTrue(html + ": missing <strong><sup>bold-sup</sup></strong>",
                normalized.contains("<strong><sup>bold-sup</sup></strong>"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Will parse the json paragraph and render the custom html
     * ExpectedResult: The html rendered is the custom one
     *
     */
    @Test
    public void test_overridden_render_to_html() throws JSONException, DotDataException, DotSecurityException, IOException {

        final String fileName = "paragraph.vtl";
        final String storyBlockPath = "/application/storytest/blocks"+System.currentTimeMillis()+"/";
        final User user = APILocator.systemUser();
        final Host host = APILocator.getHostAPI().findDefaultHost(user, false);
        final Folder folder = APILocator.getFolderAPI().createFolders(storyBlockPath,
                host, user, false);

        if(!APILocator.getFileAssetAPI().fileNameExists(host, folder, fileName)) {

            final File tempTestFile = File
                    .createTempFile("paragraph" , ".vtl");
            FileUtils.writeStringToFile(tempTestFile,
                    "#foreach($element in $!item.content)" +
                            "<p> $element.text </p>" +
                          "#end");

            final String variable = "testFileAsset" + System.currentTimeMillis();
            final ContentType fileAssetContentType = APILocator.getContentTypeAPI(user).save(ContentTypeBuilder
                    .builder(FileAssetContentType.class).folder(FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(variable)
                    .owner(user.getUserId()).build());

            assertEquals(fileAssetContentType.baseType(), BaseContentType.FILEASSET);
            assertEquals(fileAssetContentType.variable().toLowerCase(), variable.toLowerCase());

            final Contentlet paragraphFileAsset = new Contentlet();
            paragraphFileAsset.setContentType(fileAssetContentType);
            paragraphFileAsset.setBinary(FileAssetContentType.FILEASSET_FILEASSET_FIELD_VAR, tempTestFile);
            paragraphFileAsset.setProperty(FileAssetContentType.FILEASSET_FILE_NAME_FIELD_VAR, fileName);
            paragraphFileAsset.setProperty(Contentlet.TITTLE_KEY, fileName);
            paragraphFileAsset.setProperty(Contentlet.HOST_KEY, host.getIdentifier());
            paragraphFileAsset.setProperty(Contentlet.FOLDER_KEY, folder.getIdentifier());
            paragraphFileAsset.setBoolProperty(Contentlet.DONT_VALIDATE_ME, true);

            final Contentlet checkinContentlet = APILocator.getContentletAPI().checkin(paragraphFileAsset,
                    new ContentletDependencies.Builder()
                            .modUser(user).indexPolicy(IndexPolicy.FORCE).build());

            APILocator.getContentletAPI().publish(checkinContentlet, user, false);
        }


        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_PARAGRAPH);
        final String html = storyBlockMap.toHtml(storyBlockPath);
        // expecting diff html here (not the default)
        Assert. assertTrue(html.contains("<p>"));
        Assert.assertTrue(html.contains("this is paragraph"));
        Assert.assertTrue(html.contains("</p>"));

    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml(String)}
     * Given Scenario: A {@code dotContent} block is nested inside a {@code gridBlock} (grid/columns)
     *   and a custom render template ({@code dotContent-{contentType}.vtl}) is provided via a base path.
     * ExpectedResult: The custom render is applied to the grid-nested contentlet, not just the default
     *   title-only template. This is the regression covered by issue #35884 - custom renders were being
     *   skipped for contentlets nested inside a grid because the grid recursion happens purely in Velocity
     *   and bypassed the custom-template lookup.
     */
    @Test
    public void test_overridden_render_inside_grid_block_to_html() throws JSONException, DotDataException, DotSecurityException, IOException {

        final String contentTypeVar = "gridCustom" + System.currentTimeMillis();
        final String fileName = "dotContent-" + contentTypeVar + ".vtl";
        final String storyBlockPath = "/application/storytest/gridblocks" + System.currentTimeMillis() + "/";
        final User user = APILocator.systemUser();
        final Host host = APILocator.getHostAPI().findDefaultHost(user, false);
        final Folder folder = APILocator.getFolderAPI().createFolders(storyBlockPath, host, user, false);

        // Custom render template for the nested contentlet's content type.
        final File tempTestFile = File.createTempFile("dotContent-grid", ".vtl");
        FileUtils.writeStringToFile(tempTestFile,
                "<div class=\"custom-grid-render\">$!item.attrs.data.body</div>");

        final String variable = "testGridFileAsset" + System.currentTimeMillis();
        final ContentType fileAssetContentType = APILocator.getContentTypeAPI(user).save(ContentTypeBuilder
                .builder(FileAssetContentType.class).folder(FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(variable)
                .owner(user.getUserId()).build());

        final Contentlet customTemplateFileAsset = new Contentlet();
        customTemplateFileAsset.setContentType(fileAssetContentType);
        customTemplateFileAsset.setBinary(FileAssetContentType.FILEASSET_FILEASSET_FIELD_VAR, tempTestFile);
        customTemplateFileAsset.setProperty(FileAssetContentType.FILEASSET_FILE_NAME_FIELD_VAR, fileName);
        customTemplateFileAsset.setProperty(Contentlet.TITTLE_KEY, fileName);
        customTemplateFileAsset.setProperty(Contentlet.HOST_KEY, host.getIdentifier());
        customTemplateFileAsset.setProperty(Contentlet.FOLDER_KEY, folder.getIdentifier());
        customTemplateFileAsset.setBoolProperty(Contentlet.DONT_VALIDATE_ME, true);

        final Contentlet checkinContentlet = APILocator.getContentletAPI().checkin(customTemplateFileAsset,
                new ContentletDependencies.Builder().modUser(user).indexPolicy(IndexPolicy.FORCE).build());
        APILocator.getContentletAPI().publish(checkinContentlet, user, false);

        // A doc containing a gridBlock whose first column holds a dotContent block of the custom content type.
        final String gridJson = "{\"type\":\"doc\",\"content\":[{\"type\":\"gridBlock\",\"attrs\":{\"columns\":[\"6\",\"6\"]},\"content\":["
                + "{\"type\":\"gridColumn\",\"content\":[{\"type\":\"dotContent\",\"attrs\":{\"data\":{"
                + "\"title\":\"grid title\",\"body\":\"grid-custom-body\",\"contentType\":\"" + contentTypeVar + "\","
                + "\"identifier\":\"2815d82dd8c37c4726479f5d37f47cf7\",\"inode\":\"74329a5f-267b-470b-a403-8148dea85238\","
                + "\"languageId\":1}}}]},"
                + "{\"type\":\"gridColumn\",\"content\":[]}"
                + "]}]}";

        final StoryBlockMap storyBlockMap = new StoryBlockMap(gridJson);
        final String html = storyBlockMap.toHtml(storyBlockPath);

        // The custom render must be applied to the grid-nested contentlet...
        Assert.assertTrue("Custom render not applied inside grid. "
                        + (html.contains("custom-grid-render") ? "" : describeTemplateLookupState(host,
                        storyBlockPath + fileName, checkinContentlet)) + " HTML: " + html,
                html.contains("custom-grid-render"));
        Assert.assertTrue("Custom render body missing. HTML: " + html,
                html.contains("grid-custom-body"));
        // ...instead of the default title-only template.
        Assert.assertFalse("Default title-only template was used inside grid. HTML: " + html,
                html.contains("<h2") && html.contains("grid title</h2>"));
    }

    /**
     * Describes how the lookups that {@code #dotParse} relies on resolve the custom template, so a failed
     * first attempt reports where the lookup diverged instead of only the rendered HTML. It is only
     * called when the custom render was not applied; every lookup is wrapped so a failure here cannot
     * mask the assertion that triggered it.
     *
     * @param defaultHost the default site, where the template was created
     * @param templatePath the full path of the custom template, including the file name
     * @param template the checked-in template contentlet
     * @return a one-line description of the request site, the identifier lookups by database and by cache,
     *         and the template's version info
     */
    private static String describeTemplateLookupState(final Host defaultHost, final String templatePath,
            final Contentlet template) {

        final Host requestHost = Try.of(() -> WebAPILocator.getHostWebAPI()
                .getHost(HttpServletRequestThreadLocal.INSTANCE.getRequest())).getOrNull();
        final StringBuilder state = new StringBuilder("Template lookup state: defaultHost=")
                .append(defaultHost.getHostname()).append('/').append(defaultHost.getIdentifier())
                .append(", requestHost=").append(null == requestHost ? "unresolved"
                        : requestHost.getHostname() + "/" + requestHost.getIdentifier());
        for (final Host site : new Host[] {defaultHost, requestHost}) {
            if (null == site) {
                continue;
            }
            state.append(", site ").append(site.getHostname())
                    .append(": identifierFromDb=").append(Try.of(() -> APILocator.getIdentifierAPI()
                            .find(site, templatePath).getId()).getOrElseGet(Throwable::toString))
                    .append(", identifierFromCache=").append(Try.of(() -> APILocator.getIdentifierAPI()
                            .loadFromCache(site, templatePath)).map(id -> null == id ? "none" : id.getId())
                            .getOrElseGet(Throwable::toString));
        }
        return state.append(", templateIdentifier=").append(template.getIdentifier())
                .append(", versionInfo=").append(Try.of(() -> APILocator.getVersionableAPI()
                        .getContentletVersionInfo(template.getIdentifier(), template.getLanguageId())
                        .map(info -> "working=" + info.getWorkingInode() + " live=" + info.getLiveInode())
                        .orElse("none")).getOrElseGet(Throwable::toString))
                .toString();
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml(String)}
     * Given Scenario: A {@code dotImage} block is nested inside a {@code gridBlock} and a type-level
     *   override template ({@code dotImage.vtl}) is provided via a base path.
     * ExpectedResult: The override is applied to the grid-nested block. {@code dotImage} and
     *   {@code dotVideo} are leaf branches in the recursive render macro that previously bypassed the
     *   base-path override lookup when nested in a grid (issue #35884); they now route through the same
     *   helper as {@code dotContent}.
     */
    @Test
    public void test_overridden_dotimage_render_inside_grid_block_to_html() throws JSONException, DotDataException, DotSecurityException, IOException {

        final String fileName = "dotImage.vtl";
        final String storyBlockPath = "/application/storytest/gridimage" + System.currentTimeMillis() + "/";
        final User user = APILocator.systemUser();
        final Host host = APILocator.getHostAPI().findDefaultHost(user, false);
        final Folder folder = APILocator.getFolderAPI().createFolders(storyBlockPath, host, user, false);

        final File tempTestFile = File.createTempFile("dotImage-grid", ".vtl");
        FileUtils.writeStringToFile(tempTestFile,
                "<figure class=\"custom-grid-image\">$!item.attrs.data.title</figure>");

        final String variable = "testGridImageFileAsset" + System.currentTimeMillis();
        final ContentType fileAssetContentType = APILocator.getContentTypeAPI(user).save(ContentTypeBuilder
                .builder(FileAssetContentType.class).folder(FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(variable)
                .owner(user.getUserId()).build());

        final Contentlet overrideFileAsset = new Contentlet();
        overrideFileAsset.setContentType(fileAssetContentType);
        overrideFileAsset.setBinary(FileAssetContentType.FILEASSET_FILEASSET_FIELD_VAR, tempTestFile);
        overrideFileAsset.setProperty(FileAssetContentType.FILEASSET_FILE_NAME_FIELD_VAR, fileName);
        overrideFileAsset.setProperty(Contentlet.TITTLE_KEY, fileName);
        overrideFileAsset.setProperty(Contentlet.HOST_KEY, host.getIdentifier());
        overrideFileAsset.setProperty(Contentlet.FOLDER_KEY, folder.getIdentifier());
        overrideFileAsset.setBoolProperty(Contentlet.DONT_VALIDATE_ME, true);

        final Contentlet checkinContentlet = APILocator.getContentletAPI().checkin(overrideFileAsset,
                new ContentletDependencies.Builder().modUser(user).indexPolicy(IndexPolicy.FORCE).build());
        APILocator.getContentletAPI().publish(checkinContentlet, user, false);

        final String gridJson = "{\"type\":\"doc\",\"content\":[{\"type\":\"gridBlock\",\"attrs\":{\"columns\":[\"6\",\"6\"]},\"content\":["
                + "{\"type\":\"gridColumn\",\"content\":[{\"type\":\"dotImage\",\"attrs\":{\"data\":{\"title\":\"grid-image-title\"}}}]},"
                + "{\"type\":\"gridColumn\",\"content\":[]}"
                + "]}]}";

        final StoryBlockMap storyBlockMap = new StoryBlockMap(gridJson);
        final String html = storyBlockMap.toHtml(storyBlockPath);

        Assert.assertTrue("dotImage override not applied inside grid. HTML: " + html,
                html.contains("custom-grid-image"));
        Assert.assertTrue("dotImage override content missing. HTML: " + html,
                html.contains("grid-image-title"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml(String)}
     * Given Scenario: A {@code dotVideo} block is nested inside a {@code gridBlock} and a type-level
     *   override template ({@code dotVideo.vtl}) is provided via a base path.
     * ExpectedResult: The override is applied to the grid-nested block. {@code dotVideo} is a separate
     *   elseif branch in the recursive render macro (issue #35884); even though it mirrors the
     *   {@code dotImage} branch, it is exercised independently here so the two cannot rot apart.
     */
    @Test
    public void test_overridden_dotvideo_render_inside_grid_block_to_html() throws JSONException, DotDataException, DotSecurityException, IOException {

        final String fileName = "dotVideo.vtl";
        final String storyBlockPath = "/application/storytest/gridvideo" + System.currentTimeMillis() + "/";
        final User user = APILocator.systemUser();
        final Host host = APILocator.getHostAPI().findDefaultHost(user, false);
        final Folder folder = APILocator.getFolderAPI().createFolders(storyBlockPath, host, user, false);

        final File tempTestFile = File.createTempFile("dotVideo-grid", ".vtl");
        FileUtils.writeStringToFile(tempTestFile,
                "<div class=\"custom-grid-video\">$!item.attrs.data.title</div>");

        final String variable = "testGridVideoFileAsset" + System.currentTimeMillis();
        final ContentType fileAssetContentType = APILocator.getContentTypeAPI(user).save(ContentTypeBuilder
                .builder(FileAssetContentType.class).folder(FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(variable)
                .owner(user.getUserId()).build());

        final Contentlet overrideFileAsset = new Contentlet();
        overrideFileAsset.setContentType(fileAssetContentType);
        overrideFileAsset.setBinary(FileAssetContentType.FILEASSET_FILEASSET_FIELD_VAR, tempTestFile);
        overrideFileAsset.setProperty(FileAssetContentType.FILEASSET_FILE_NAME_FIELD_VAR, fileName);
        overrideFileAsset.setProperty(Contentlet.TITTLE_KEY, fileName);
        overrideFileAsset.setProperty(Contentlet.HOST_KEY, host.getIdentifier());
        overrideFileAsset.setProperty(Contentlet.FOLDER_KEY, folder.getIdentifier());
        overrideFileAsset.setBoolProperty(Contentlet.DONT_VALIDATE_ME, true);

        final Contentlet checkinContentlet = APILocator.getContentletAPI().checkin(overrideFileAsset,
                new ContentletDependencies.Builder().modUser(user).indexPolicy(IndexPolicy.FORCE).build());
        APILocator.getContentletAPI().publish(checkinContentlet, user, false);

        final String gridJson = "{\"type\":\"doc\",\"content\":[{\"type\":\"gridBlock\",\"attrs\":{\"columns\":[\"6\",\"6\"]},\"content\":["
                + "{\"type\":\"gridColumn\",\"content\":[{\"type\":\"dotVideo\",\"attrs\":{\"data\":{\"title\":\"grid-video-title\"}}}]},"
                + "{\"type\":\"gridColumn\",\"content\":[]}"
                + "]}]}";

        final StoryBlockMap storyBlockMap = new StoryBlockMap(gridJson);
        final String html = storyBlockMap.toHtml(storyBlockPath);

        Assert.assertTrue("dotVideo override not applied inside grid. HTML: " + html,
                html.contains("custom-grid-video"));
        Assert.assertTrue("dotVideo override content missing. HTML: " + html,
                html.contains("grid-video-title"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: A Story Block field is rendered, then the Velocity resource cache is flushed
     *   (as happens on "Maintenance -> Flush Cache", a publish, or a deploy) and the field is
     *   re-rendered. This reproduces the conditions of issue #35984, where #renderContentBlock -
     *   registered only as a parse-time side effect of #parse("static/storyblock/render.vtl") - was
     *   not re-primed after a flush, and Velocity emitted the literal macro call as text.
     * ExpectedResult: (1) render.vtl is part of the velocimacro.library set that
     *   MacroCacheRefresherJob re-primes after every flush, and (2) neither render emits the literal
     *   string "#renderContentBlock"; both produce the real heading content.
     */
    @Test
    public void test_render_after_cache_flush_does_not_emit_literal_macro() throws JSONException {

        // Deterministic guard: render.vtl must be in the re-primed velocimacro.library list. This is
        // read exactly as MacroCacheRefresherJob.refreshSystemMacros() reads it, so if the fix is
        // reverted this assertion fails.
        final String[] macroLibraries = Config.getStringArrayProperty(RuntimeConstants.VM_LIBRARY,
                SystemProperties.getArray(RuntimeConstants.VM_LIBRARY));
        Assert.assertTrue("render.vtl must be registered as a velocimacro.library so #renderContentBlock "
                        + "is re-primed after a cache flush (issue #35984). Found: " + Arrays.toString(macroLibraries),
                Arrays.asList(macroLibraries).contains("static/storyblock/render.vtl"));

        final String htmlBefore = new StoryBlockMap(JSON).toHtml();
        Assert.assertFalse("Story Block emitted the literal macro call before flush: " + htmlBefore,
                htmlBefore.contains("#renderContentBlock"));
        Assert.assertTrue("Expected real heading content before flush: " + htmlBefore,
                htmlBefore.contains("heading 1"));

        // Simulate "Maintenance -> Flush Cache" / publish / deploy: flush the Velocity resource cache,
        // then run synchronously what clearCache() submits asynchronously so the assertion is stable.
        CacheLocator.getVeloctyResourceCache().clearCache();
        new MacroCacheRefresherJob().refreshSystemMacros();

        final String htmlAfter = new StoryBlockMap(JSON).toHtml();
        Assert.assertFalse("Story Block emitted the literal #renderContentBlock macro call after a cache "
                        + "flush (issue #35984): " + htmlAfter,
                htmlAfter.contains("#renderContentBlock"));
        Assert.assertTrue("Expected real heading content after flush: " + htmlAfter,
                htmlAfter.contains("heading 1"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Paragraph, heading, blockquote, ordered list and table blocks whose optional
     *   attributes (textAlign, caption, ariaLabel, ariaLabelledby, colwidth, scope) were saved as
     *   JSON null, which is what the Block Editor does by default (issue #38898).
     * ExpectedResult: The default templates leave those attributes and the caption out instead of
     *   printing the word "null", while the editor-set scope="col" on the first header still renders.
     */
    @Test
    public void test_null_attributes_are_left_out_of_default_render() throws JSONException {

        final String html = new StoryBlockMap(JSON_NULL_ATTRIBUTES).toHtml();

        assertNoNullAttributes(html);
        Assert.assertTrue(html, html.contains("scope=\"col\""));
        Assert.assertTrue(html, html.contains("plain paragraph"));
        Assert.assertTrue(html, html.contains("text1"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml(String)}
     * Given Scenario: The same null-attribute doc is rendered with a custom template path that holds
     *   no templates, so every block falls back to the default ones.
     * ExpectedResult: The fallback output also leaves the null attributes out.
     */
    @Test
    public void test_null_attributes_are_left_out_of_fallback_render() throws JSONException {

        final String html = new StoryBlockMap(JSON_NULL_ATTRIBUTES)
                .toHtml("/application/storyblock-no-custom-templates-" + System.currentTimeMillis() + "/");

        assertNoNullAttributes(html);
        Assert.assertTrue(html, html.contains("scope=\"col\""));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()} and {@link StoryBlockMap#getJson()}
     * Given Scenario: A doc with null attributes is rendered.
     * ExpectedResult: Rendering cleans a copy, so the JSON exposed to templates through getJson()
     *   still carries the saved nulls.
     */
    @Test
    public void test_render_does_not_change_the_saved_json() throws JSONException {

        final StoryBlockMap storyBlockMap = new StoryBlockMap(JSON_NULL_ATTRIBUTES);
        storyBlockMap.toHtml();

        final com.dotmarketing.util.json.JSONObject table =
                storyBlockMap.getJson().getJSONArray("content").getJSONObject(4);
        Assert.assertTrue(table.toString(), table.getJSONObject("attrs").has("caption"));
        Assert.assertTrue(table.toString(), table.getJSONObject("attrs").isNull("caption"));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()}
     * Given Scenario: Table, header, cell and paragraph attributes are filled in, some with
     *   characters that need escaping.
     * ExpectedResult: The values still render, and the text ones are HTML-escaped.
     */
    @Test
    public void test_filled_attributes_still_render_escaped() throws JSONException {

        final String html = new StoryBlockMap(JSON_FILLED_ATTRIBUTES).toHtml();

        Assert.assertTrue(html, html.contains("<p style=\"text-align: center;\">"));
        Assert.assertTrue(html, html.contains("<caption>Langs &amp; tools</caption>"));
        Assert.assertTrue(html, html.contains("aria-label=\"Say &quot;hi&quot;\""));
        Assert.assertTrue(html, html.contains("aria-labelledby=\"table-title\""));
        Assert.assertTrue(html, html.contains("scope=\"row\""));
        Assert.assertTrue(html, html.contains("colwidth=\"[200]\""));
        Assert.assertTrue(html, html.contains("colwidth=\"[150]\""));
    }

    /**
     * Method to test: {@link StoryBlockMap#toHtml()} with the real renderMarks macro from
     *   VM_global_library.vm (the @Before of this class registers a simplified copy instead).
     * Given Scenario: One link whose target, rel, title and aria-label were saved as JSON null, and
     *   one link with all of them filled in.
     * ExpectedResult: The first link renders as a bare anchor, so it opens in the same tab and has
     *   no "null" label; the second keeps every attribute, HTML-escaped.
     */
    @Test
    public void test_link_mark_null_attributes_are_left_out() throws JSONException, IOException {

        registerGlobalRenderMarksMacro();

        final String html = new StoryBlockMap(JSON_LINK_MARKS).toHtml();

        Assert.assertTrue(html, html.contains("<a href=\"/index\">"));
        Assert.assertFalse(html, html.contains("null"));
        Assert.assertTrue(html, html.contains("<a href=\"https://example.com\" target=\"_blank\""
                + " title=\"Terms &amp; conditions\" aria-label=\"Read the terms\" rel=\"noopener\">"));
    }

    /**
     * Asserts that none of the attributes issue #38898 reported as printed with a "null" value, nor
     * an empty caption or style, reach the rendered HTML.
     *
     * @param html the rendered Story Block
     */
    private static void assertNoNullAttributes(final String html) {
        Assert.assertFalse(html, html.contains("null"));
        Assert.assertFalse(html, html.contains("<caption"));
        Assert.assertFalse(html, html.contains("aria-label"));
        Assert.assertFalse(html, html.contains("colwidth"));
        Assert.assertFalse(html, html.contains("style="));
        Assert.assertTrue(html, html.contains("<table>"));
        Assert.assertTrue(html, html.contains("<ol>"));
    }

    /**
     * Registers the renderMarks macro exactly as shipped in VM_global_library.vm, replacing the
     * simplified copy the @Before of this class registers (which is put back before the next test).
     */
    private static void registerGlobalRenderMarksMacro() throws IOException {
        final String library = FileUtils.readFileToString(
                new File(VelocityUtil.getVelocityRootPath(), "VM_global_library.vm"), "UTF-8");
        final int start = library.indexOf("#macro(renderMarks");
        final int end = library.indexOf("#macro(editContentlet");
        Assert.assertTrue("renderMarks must precede editContentlet in VM_global_library.vm",
                start >= 0 && end > start);

        final HttpServletRequest request = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        final Context context = VelocityUtil.getInstance().getContext(request, new BaseResponse().response());
        com.dotcms.rendering.velocity.util.VelocityUtil.getEngine().evaluate(context, new StringWriter(),
                StringPool.BLANK, new StringReader(library.substring(start, end)));
    }

}

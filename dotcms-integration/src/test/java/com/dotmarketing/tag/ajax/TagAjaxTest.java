package com.dotmarketing.tag.ajax;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.IntegrationTestBase;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.util.Config;
import java.io.File;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Integration tests for how {@link TagAjax} sends tags to the browser.
 */
public class TagAjaxTest extends IntegrationTestBase {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Given: the DWR configuration in {@code WEB-INF/dwr.xml}
     * Expected: the converter for {@link Tag} leaves out the {@code userId} property
     */
    @Test
    public void test_dwrTagConverter_excludesUserId() throws Exception {
        // The integration build unpacks the dotCMS web app into TEST_WEBAPP_ROOT
        final File dwrXml = new File(Config.getStringProperty("TEST_WEBAPP_ROOT", "src/main/webapp"),
                "WEB-INF/dwr.xml");
        assertTrue("WEB-INF/dwr.xml should be found at " + dwrXml.getAbsolutePath(), dwrXml.isFile());

        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        final Document document = factory.newDocumentBuilder().parse(dwrXml);

        final NodeList converters = document.getElementsByTagName("convert");
        Element tagConverter = null;
        for (int i = 0; i < converters.getLength(); i++) {
            final Element converter = (Element) converters.item(i);
            if (Tag.class.getName().equals(converter.getAttribute("match"))) {
                tagConverter = converter;
            }
        }
        assertNotNull("dwr.xml should have a converter for Tag", tagConverter);

        final NodeList params = tagConverter.getElementsByTagName("param");
        boolean excludesUserId = false;
        for (int i = 0; i < params.getLength(); i++) {
            final Element param = (Element) params.item(i);
            if ("exclude".equals(param.getAttribute("name"))
                    && List.of(param.getAttribute("value").split("\\s*,\\s*")).contains("userId")) {
                excludesUserId = true;
            }
        }
        assertTrue("The Tag converter should exclude userId", excludesUserId);
    }
}

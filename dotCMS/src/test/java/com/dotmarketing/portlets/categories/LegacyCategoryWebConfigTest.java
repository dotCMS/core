package com.dotmarketing.portlets.categories;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Checks the webapp configuration in {@code WEB-INF} for the categories admin: the legacy category
 * edit and view screens are not registered. The categories list portlet and its
 * {@code /categoriesServlet} JSON endpoint stay, because this branch has no other categories list.
 */
class LegacyCategoryWebConfigTest {

    private static final String STRUTS_CONFIG_PATH = "src/main/webapp/WEB-INF/struts-config.xml";
    private static final String TILES_DEFS_PATH = "src/main/webapp/WEB-INF/tiles-defs.xml";

    private static List<String> actionPaths;
    private static List<String> tilesDefinitionNames;

    @BeforeAll
    static void loadConfiguration() throws Exception {
        actionPaths = values(STRUTS_CONFIG_PATH, "action", element -> element.getAttribute("path"));
        tilesDefinitionNames = values(TILES_DEFS_PATH, "definition",
                element -> element.getAttribute("name"));
    }

    /**
     * Method to test: the Struts action mappings in {@code struts-config.xml}
     * Given: the webapp Struts configuration
     * Expected: no action is mapped to the category edit or view screens
     */
    @Test
    void strutsConfig_mapsNoLegacyCategoryScreen() {
        final List<String> screens = actionPaths.stream()
                .filter(path -> path.startsWith("/ext/categories/")
                        && !path.equals("/ext/categories/view_categories"))
                .collect(Collectors.toList());
        assertTrue(screens.isEmpty(), "no category edit or view screen is mapped: " + screens);
    }

    /**
     * Method to test: the tiles definitions in {@code tiles-defs.xml}
     * Given: the webapp tiles configuration
     * Expected: no definition is named {@code portlet.ext.categories.edit_category} or
     * {@code portlet.ext.categories.view_category}
     */
    @Test
    void tilesDefs_defineNoLegacyCategoryScreen() {
        final List<String> categoryDefinitions = tilesDefinitionNames.stream()
                .filter(name -> name.equals("portlet.ext.categories.edit_category")
                        || name.equals("portlet.ext.categories.view_category"))
                .collect(Collectors.toList());
        assertTrue(categoryDefinitions.isEmpty(),
                "no legacy category tiles definition: " + categoryDefinitions);
    }

    /**
     * Reads one value from every element with the given tag name in a webapp XML file, without
     * loading the DTD named in its {@code DOCTYPE}. Values are trimmed.
     */
    private static List<String> values(final String path, final String tagName,
            final Function<Element, String> reader) throws Exception {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setExpandEntityReferences(false);
        final Document document = factory.newDocumentBuilder().parse(new File(path));

        final NodeList elements = document.getElementsByTagName(tagName);
        final List<String> values = new ArrayList<>();
        for (int i = 0; i < elements.getLength(); i++) {
            values.add(reader.apply((Element) elements.item(i)).trim());
        }
        assertFalse(values.isEmpty(), "no <" + tagName + "> element found in " + path);
        return values;
    }
}

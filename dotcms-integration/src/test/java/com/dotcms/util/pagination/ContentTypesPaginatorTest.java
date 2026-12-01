package com.dotcms.util.pagination;

import com.dotcms.content.elasticsearch.business.ContentletIndexAPI;
import com.dotcms.content.elasticsearch.business.IndexType;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.languagevariable.business.LanguageVariableAPI;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.startup.runonce.Task04210CreateDefaultLanguageVariable;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import com.tngtech.java.junit.dataprovider.DataProvider;
import com.tngtech.java.junit.dataprovider.DataProviderRunner;
import com.tngtech.java.junit.dataprovider.UseDataProvider;
import java.util.Objects;
import java.util.Set;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.liferay.util.StringPool.COMMA;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * This Integration Test verifies that the {@link ContentTypesPaginator} class performs as expected.
 *
 * @author Will Ezell
 * @since Jun 14th, 2018
 */
@RunWith(DataProviderRunner.class)
public class ContentTypesPaginatorTest {

    private static User user;
    private static ContentTypeAPI contentTypeApi;

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
        user = APILocator.systemUser();
        contentTypeApi = APILocator.getContentTypeAPI(user);
    }

    public static class TestCase {
        boolean caseSensitive;

        public TestCase(final boolean caseSensitive) {
            this.caseSensitive = caseSensitive;
        }
    }

    @DataProvider
    public static Object[] testCases(){
        return new TestCase[]{
                new TestCase(true),
                new TestCase(false)
        };
    }

    @Test
    public void test_getItems_WhenNoFilter_ReturnsAllContentTypes() {
        final ContentTypesPaginator paginator = new ContentTypesPaginator();
        final PaginatedArrayList<Map<String, Object>> result = paginator
                .getItems(user, null, -1, 0);

        assertTrue(UtilMethods.isSet(result));
    }

    /**
     * <ul>
     *     <li><b>Method to test:
     *     </b>{@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}</li>
     *     <li><b>Given Scenario: </b>Retrieve all Content Types of Base File Asset Type, ordered
     *     by name.</li>
     *     <li><b>Expected Result: </b>There must be at least one match for the File Asset
     *     Content Type.</li>
     * </ul>
     */
    @Test
    public void test_getItems_WhenFilterEqualsToBaseType_ReturnsAllChildrenContentTypes() {
        final Map<String, Object> extraParams = Map.of(ContentTypesPaginator.TYPE_PARAMETER_NAME,
                BaseContentType.FILEASSET.toString());
        final ContentTypesPaginator paginator = new ContentTypesPaginator();
        final PaginatedArrayList<Map<String, Object>> result = paginator
                .getItems(user, null, -1, 0, "name", OrderDirection.ASC, extraParams);

        assertTrue(UtilMethods.isSet(result));

        assertTrue(result.stream().anyMatch(contentType -> contentType.get("baseType").toString()
                .equals(BaseContentType.FILEASSET.name())));
    }

    /**
     * <ul>
     *     <li><b>Method to test:
     *     </b>{@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}</li>
     *     <li><b>Given Scenario: </b>Retrieve all Content Types of Base Persona Type, ordered
     *     by name.</li>
     *     <li><b>Expected Result: </b>All the results must be of type Persona.</li>
     * </ul>
     */
    @Test
    public void test_getItems_WhenFilterEqualsToBaseType_ReturnsAllRelatedContentTypes() {
        final Map<String, Object> extraParams = Map.of(ContentTypesPaginator.TYPE_PARAMETER_NAME, BaseContentType.PERSONA.toString());
        final ContentTypesPaginator paginator = new ContentTypesPaginator();
        final PaginatedArrayList<Map<String, Object>> result = paginator
                .getItems(user, null, -1, 0, "name", OrderDirection.ASC, extraParams);

        assertTrue(UtilMethods.isSet(result));

        assertTrue(result.stream().allMatch(contentType ->
                contentType.get("baseType").toString().equals(BaseContentType.PERSONA.name())
                        || contentType.get("name").toString().toLowerCase()
                        .contains(BaseContentType.PERSONA.name().toLowerCase())));
    }

    /**
     * Method to Test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     * When: A simple test to ensure we can a Collection of BaseTypes and get coherent results
     * Result: We validate that the items are within the set of baseTypes we passed
     */
    @Test
    public void test_getItems_WhenMultipleBaseTypesArePassed() {
        final Map<String, Object> extraParams = Map.of(
                ContentTypesPaginator.TYPE_PARAMETER_NAME,
                Set.of(BaseContentType.PERSONA.toString(), BaseContentType.FILEASSET.toString())
        );

        final ContentTypesPaginator paginator = new ContentTypesPaginator();
        final PaginatedArrayList<Map<String, Object>> result = paginator
                .getItems(user, null, -1, 0, "name", OrderDirection.ASC, extraParams);

        assertTrue(UtilMethods.isSet(result));

        // We're passing a couple of base types PERSONA o FILEASSET
        assertTrue(result.stream().allMatch(contentType -> {
            String baseType = contentType.get("baseType").toString();
            return BaseContentType.PERSONA.name().equals(baseType)
                    || BaseContentType.FILEASSET.name().equals(baseType);
        }));

        // validate we get one or the other
        boolean hasPersona = result.stream()
                .anyMatch(contentType -> BaseContentType.PERSONA.name()
                        .equals(contentType.get("baseType").toString()));
        boolean hasFile = result.stream()
                .anyMatch(contentType -> BaseContentType.FILEASSET.name()
                        .equals(contentType.get("baseType").toString()));

        assertTrue("Expected at least one PERSONA in results", hasPersona);
        assertTrue("Expected at least one FILEASSET in results", hasFile);
    }

    @UseDataProvider("testCases")
    @Test
    public void test_getItems_WhenFilterContainsContentTypeName_ReturnsTheContentTypeThatMatches(final TestCase testCase)
            throws DotSecurityException, DotDataException {

        ContentType type = null;
        final ContentTypesPaginator paginator = new ContentTypesPaginator();

        try {
            type = createContentType();

            final String contentTypeName = type.name();

            final PaginatedArrayList<Map<String, Object>> result = paginator
                    .getItems(user, testCase.caseSensitive?contentTypeName:contentTypeName.toLowerCase(), -1, 0);

            assertTrue(UtilMethods.isSet(result));
            assertEquals(1, result.size());
            assertEquals(1, result.getTotalResults());
            assertEquals(contentTypeName, result.get(0).get("name"));
        }finally{
            contentTypeApi.delete(type);
        }
    }

    /**
     * Method to Test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     * When: When the current indices are desactive or deleted
     * Should: Should return NA in the entries property
     *
     * @throws DotSecurityException
     * @throws DotDataException
     */
    @Test
    public void whenTheIndicesAreDeactivateShouldReturnNAInEntries() throws DotDataException, IOException {
        // Read the active pointers through the phase-aware getter, not loadIndicies(): the latter only
        // returns the legacy (non-versioned) rows, so from Phase 3 it reports nothing and
        // removeClusterIdFromName(null) degrades that into "" — an index named the empty string, which
        // then flows into deactivate/activate (issue #36360).
        final ContentletIndexAPI contentletIndexAPI = APILocator.getContentletIndexAPI();
        final String live = contentletIndexAPI.getActiveIndexName(IndexType.LIVE.getPrefix());
        final String working = contentletIndexAPI.getActiveIndexName(IndexType.WORKING.getPrefix());
        try {
            if (UtilMethods.isSet(live)) {
                contentletIndexAPI.deactivateIndex(live);
            }

            if (UtilMethods.isSet(working)) {
                contentletIndexAPI.deactivateIndex(working);
            }

            final ContentTypesPaginator paginator = new ContentTypesPaginator();

            final PaginatedArrayList<Map<String, Object>> items = paginator.getItems(user, "", -1, 0);

            for (final Map<String, Object> item : items) {
                assertEquals("N/A", item.get("nEntries"));
            }

        }finally {
            if (UtilMethods.isSet(live)) {
                contentletIndexAPI.activateIndex(live);
            }

            if (UtilMethods.isSet(working)) {
                contentletIndexAPI.activateIndex(working);
            }
        }
    }

    private ContentType createContentType() throws DotSecurityException, DotDataException {
        final long i = System.currentTimeMillis();
        final String contentTypeName = BaseContentType.FORM.name() + "Testing" + i;

        //Create a new content type
        final ContentTypeBuilder builder = ContentTypeBuilder.builder(BaseContentType.FORM.immutableClass())
                .description("description" + i)
                .expireDateVar(null).folder(FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST)
                .name(contentTypeName).owner("owner")
                .variable("velocityVarNameTesting" + i);

        return contentTypeApi.save(builder.build());
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: Get the complete list of Content Types without any pagination, ordered by their names.
     *
     * Expected Result: A list with 5 Content Type objects ordered by name.
     */
    @Test
    public void getAllAllowedContentTypesOrderedByName() {
        // Initialization
        final String DEFAULT_ORDER_BY = "UPPER(name)";
        final String NO_FILTER = StringPool.BLANK;
        final String contentTypeVars = "webPageContent,Vanityurl,DotAsset,htmlpageasset";
        final List<String> typeVarNames = Arrays.asList(contentTypeVars.split(COMMA));
        final Map<String, Object> extraParams = new HashMap<>();
        extraParams.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
        final ContentTypesPaginator paginator = new ContentTypesPaginator();

        // Test data generation
        final PaginatedArrayList<Map<String, Object>> contentTypes =
                paginator.getItems(user, NO_FILTER, -1, -1, DEFAULT_ORDER_BY, OrderDirection.ASC, extraParams);

        // Assertions
        assertEquals("There must be 4 Content Types returned by the paginator", 4, contentTypes.size());
        assertEquals("The 'Content (Generic)' type must come first", "Content (Generic)",
                contentTypes.get(0).get("name").toString());
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: Get the filtered list of Content Types with the letters "ent" without any pagination, ordered by
     * their names.
     *
     * Expected Result: A list with 2 Content Type objects ordered by name.
     */
    @Test
    public void getFilteredAllowedContentTypesOrderedByName() throws DotDataException {
        try {
            APILocator.getContentTypeAPI(APILocator.systemUser()).find(LanguageVariableAPI.LANGUAGEVARIABLE_VAR_NAME);
        }catch (Exception e){
            //Create LanguageVariable Content Type in case doesn't exist
            Task04210CreateDefaultLanguageVariable upgradeTaskCreateLanguageVariable = new Task04210CreateDefaultLanguageVariable();
            upgradeTaskCreateLanguageVariable.executeUpgrade();
        }
        // Initialization
        final String DEFAULT_ORDER_BY = "UPPER(name)";
        final String FILTER = "va";
        final String contentTypeVars = "webPageContent,Vanityurl,DotAsset,htmlpageasset,Languagevariable,vanityurl";
        final List<String> typeVarNames = Arrays.asList(contentTypeVars.split(COMMA));
        final Map<String, Object> extraParams = new HashMap<>();
        extraParams.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
        final ContentTypesPaginator paginator = new ContentTypesPaginator();

        // Test data generation
        final PaginatedArrayList<Map<String, Object>> contentTypes =
                paginator.getItems(user, FILTER, -1, -1, DEFAULT_ORDER_BY, OrderDirection.ASC, extraParams);

        // Assertions
        assertEquals("There must be 2 Content Types returned by the paginator", 2, contentTypes.size());
        assertEquals("The 'Language Variable' type must come first", "Language Variable",
                contentTypes.get(0).get("name").toString());
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: Get the filtered paginated list of Content Types with the letters "set",  ordered by their names.
     *
     * Expected Result: A list with 1 Content Type object must be returned, as we're excluding one result.
     */
    @Test
    public void getFilteredPaginatedAllowedContentTypesOrderedByName() {
        // Initialization
        final String DEFAULT_ORDER_BY = "UPPER(name)";
        final String FILTER = "set";
        final String contentTypeVars = "webPageContent,calendarEvent,Vanityurl,DotAsset,htmlpageasset";
        final List<String> typeVarNames = Arrays.asList(contentTypeVars.split(COMMA));
        final Map<String, Object> extraParams = new HashMap<>();
        extraParams.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
        final ContentTypesPaginator paginator = new ContentTypesPaginator();

        // Test data generation
        // Results must contain "DotAsset" and "htmlpageasset"
        final int offset = 0;
        final int limit = 4;
        final PaginatedArrayList<Map<String, Object>> contentTypes =
                paginator.getItems(user, FILTER, limit, offset, DEFAULT_ORDER_BY, OrderDirection.ASC, extraParams);

        // Assertions
        assertEquals("There must be two Content Types returned by the paginator", 2, contentTypes.size());
        assertEquals("The 'dotAsset' type must come first", "dotAsset", contentTypes.get(0).get("name").toString());
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: Get a paginated list of Content Types, ordered by their names.
     *
     * Expected Result: Get the second page of results, which holds the types that come after the
     * first three when all of them are sorted by name.
     */
    @Test
    public void getPaginatedAllowedContentTypesOrderedByName() throws DotDataException {
        // Initialization
        final String DEFAULT_ORDER_BY = "UPPER(name)";
        final String NO_FILTER = StringPool.BLANK;
        final String contentTypeVars = "webPageContent,calendarEvent,Vanityurl,DotAsset,htmlpageasset";
        final List<String> typeVarNames = Arrays.asList(contentTypeVars.split(COMMA));
        final Map<String, Object> extraParams =
                Map.of(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
        final ContentTypesPaginator paginator = new ContentTypesPaginator();
        // Offset and Limit are automatically adjusted by the PaginationUtil class. So, set them up as the class would
        // Get the result page #2, so set this to 3
        final int offset = 3;
        // And set a total of 3 items per page
        final int limit = 3;

        // Test data generation
        final PaginatedArrayList<Map<String, Object>> contentTypes =
                paginator.getItems(user, NO_FILTER, limit, offset, DEFAULT_ORDER_BY, OrderDirection.ASC, extraParams);

        // Assertions: the page is cut from the whole list after sorting it, not from the order the
        // variable names were given in
        final List<String> allNamesSorted = APILocator.getContentTypeAPI(user).findAll().stream()
                .filter(type -> typeVarNames.stream().anyMatch(type.variable()::equalsIgnoreCase))
                .map(ContentType::name)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .collect(Collectors.toList());
        assertEquals("The second page must hold the types after the first three, by name",
                allNamesSorted.subList(offset, allNamesSorted.size()),
                contentTypes.stream().map(type -> type.get("name").toString()).collect(Collectors.toList()));
        assertEquals("The total counts every type, not only this page",
                typeVarNames.size(), contentTypes.getTotalResults());
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: a list of five Content Type variable names is read from an offset past its
     * end, as PaginationUtil does for a page number beyond the last page.
     *
     * Expected Result: no Content Types, and a total that still counts all five (or, with a search
     * text, only the types that match it: one, or none), so the caller can tell how many pages
     * there really are.
     */
    @Test
    public void getPagePastTheEndOfAllowedContentTypesReportsTheTotal() {
        final List<String> typeVarNames =
                List.of("webPageContent", "calendarEvent", "Vanityurl", "DotAsset", "htmlpageasset");
        final Map<String, Object> extraParams =
                Map.of(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
        final ContentTypesPaginator paginator = new ContentTypesPaginator();

        final PaginatedArrayList<Map<String, Object>> contentTypes = paginator
                .getItems(user, StringPool.BLANK, 3, 30, "UPPER(name)", OrderDirection.ASC, extraParams);
        assertTrue("A page past the end must be empty", contentTypes.isEmpty());
        assertEquals("The total must count every type", typeVarNames.size(), contentTypes.getTotalResults());

        final PaginatedArrayList<Map<String, Object>> searched = paginator
                .getItems(user, "htmlpage", 3, 30, "UPPER(name)", OrderDirection.ASC, extraParams);
        assertTrue("A searched page past the end must be empty", searched.isEmpty());
        assertEquals("The total must count the one type that matches", 1, searched.getTotalResults());

        final PaginatedArrayList<Map<String, Object>> noMatch = paginator
                .getItems(user, "no type has this text", 3, 0, "UPPER(name)", OrderDirection.ASC, extraParams);
        assertTrue("A search that matches nothing must be empty", noMatch.isEmpty());
        assertEquals("A search that matches nothing must report no types", 0, noMatch.getTotalResults());
    }

    /**
     * Method to test: {@link BaseContentType#fromNames(List)}
     * Given Scenario: Test various scenarios for converting a list of names to BaseContentType set
     * Expected Result: Correct BaseContentType set based on valid names, ignoring invalid ones
     */
    @Test
    public void test_BaseContentType_fromNames() {
        // Test with null input
        Set<BaseContentType> result = BaseContentType.fromNames(null);
        assertEquals("Null input should return ANY", Set.of(BaseContentType.ANY), result);

        // Test with empty list
        result = BaseContentType.fromNames(List.of());
        assertEquals("Empty list should return ANY", Set.of(BaseContentType.ANY), result);

        // Test with valid single name
        result = BaseContentType.fromNames(List.of("CONTENT"));
        assertEquals("Valid single name should return correct type", Set.of(BaseContentType.CONTENT), result);

        // Test with valid multiple names
        result = BaseContentType.fromNames(List.of("CONTENT", "FORM", "PERSONA"));
        Set<BaseContentType> expected = Set.of(BaseContentType.CONTENT, BaseContentType.FORM, BaseContentType.PERSONA);
        assertEquals("Valid multiple names should return correct types", expected, result);

        // Test with case insensitive names
        result = BaseContentType.fromNames(List.of("content", "FORM", "Persona"));
        expected = Set.of(BaseContentType.CONTENT, BaseContentType.FORM, BaseContentType.PERSONA);
        assertEquals("Case insensitive names should work", expected, result);

        // Test with alternate names
        result = BaseContentType.fromNames(List.of("File", "Page", "Form"));
        expected = Set.of(BaseContentType.FILEASSET, BaseContentType.HTMLPAGE, BaseContentType.FORM);
        assertEquals("Alternate names should work", expected, result);

        // Test with null and blank entries
        result = BaseContentType.fromNames(Arrays.asList("CONTENT", null, "", "  ", "FORM"));
        expected = Set.of(BaseContentType.CONTENT, BaseContentType.FORM);
        assertEquals("Null and blank entries should be ignored", expected, result);

        // Test with names containing whitespace
        result = BaseContentType.fromNames(List.of("  CONTENT  ", " FORM "));
        expected = Set.of(BaseContentType.CONTENT, BaseContentType.FORM);
        assertEquals("Names with whitespace should be trimmed", expected, result);

        // Test with duplicate names
        result = BaseContentType.fromNames(List.of("CONTENT", "CONTENT", "FORM", "CONTENT"));
        expected = Set.of(BaseContentType.CONTENT, BaseContentType.FORM);
        assertEquals("Duplicate names should be deduplicated", expected, result);

        // Test with all BaseContentType values by name
        List<String> allTypeNames = Arrays.stream(BaseContentType.values())
                .filter(type -> type != BaseContentType.ANY)
                .map(BaseContentType::name)
                .collect(Collectors.toList());
        result = BaseContentType.fromNames(allTypeNames);
        Set<BaseContentType> allTypes = Arrays.stream(BaseContentType.values())
                .filter(type -> type != BaseContentType.ANY)
                .collect(Collectors.toSet());
        assertEquals("All valid type names should return all types", allTypes, result);

    }

    /**
     * Method to test: {@link BaseContentType#fromNames(List)}
     * Given Scenario: Test various scenarios for converting a list of names to BaseContentType set
     * Expected Result: Correct BaseContentType set based on valid names, ignoring invalid ones
     */
    @Test(expected = IllegalArgumentException.class)
    public void test_BaseContentType_fromNames_InvalidTypes_Expect_Exception() {
        // Test with invalid names (should throw an IllegalArgumentException)
        BaseContentType.fromNames(List.of("CONTENT", "INVALID_TYPE", "FORM"));
    }


        /**
         * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
         * Given Scenario: Create three Content Types with different Base Types and test filtering using Extra Params
         * with both Variable Names (types parameter) and Base Types (type parameter)
         * Expected Result: Validate that filtering works correctly for both parameters individually and combined
         */
    @Test
    public void test_getItems_ExtraParamsFiltering_VariableNamesAndBaseTypes() throws DotSecurityException, DotDataException {
        ContentType contentType1 = null;
        ContentType contentType2 = null;
        ContentType contentType3 = null;
        
        try {
            final long timestamp = System.currentTimeMillis();
            
            // Create three Content Types with different Base Types
            contentType1 = createContentTypeWithBaseType(BaseContentType.CONTENT, "TestContent" + timestamp);
            contentType2 = createContentTypeWithBaseType(BaseContentType.FORM, "TestForm" + timestamp);
            contentType3 = createContentTypeWithBaseType(BaseContentType.PERSONA, "TestPersona" + timestamp);
            
            final ContentTypesPaginator paginator = new ContentTypesPaginator();

            final List<String> variableNames = List.of(
                    Objects.requireNonNull(contentType1.variable()),
                    Objects.requireNonNull(contentType3.variable())
            );

            //Now Let's filter using only varNames
            final Map<String, Object> extraParams1 = new HashMap<>();
            extraParams1.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, variableNames);
            PaginatedArrayList<Map<String, Object>> result1 = paginator
                    .getItems(user, null, -1, 0, "name", OrderDirection.ASC, extraParams1);
            assertEquals("Result should not be empty when filtering by variable names", 2, result1.size());
            assertTrue("returned ct name must be contained within varNames Collection", result1.stream().anyMatch(contentType -> {
                final String varName = (String)contentType.get("variable");
                return variableNames.contains(varName);
            }));

            //Filter by variable-names and Base-type
            final Map<String, Object> extraParams2 = new HashMap<>();
            extraParams2.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, variableNames);
            extraParams2.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, Set.of(BaseContentType.FILEASSET.name()));
            
            final PaginatedArrayList<Map<String, Object>> result2 = paginator
                .getItems(user, null, -1, 0, "name", OrderDirection.ASC, extraParams2);
            //Even though we are passing a list of variableName, we should get none back because we are filtering by base type
            assertTrue("Result should not be empty when filtering by variable names", result2.isEmpty());

        } finally {
            // Cleanup created Content Types
            if (contentType1 != null) {
                contentTypeApi.delete(contentType1);
            }
            if (contentType2 != null) {
                contentTypeApi.delete(contentType2);
            }
            if (contentType3 != null) {
                contentTypeApi.delete(contentType3);
            }
        }
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: Multiple base types (CONTENT + WIDGET), each with one system and one regular
     * Content Type, filtered by a shared name token, exercising the multi-type UNION path.
     *
     * Expected Result:
     * <ul>
     *     <li>With the {@code system} param omitted, all 4 types are returned (backward compat):
     *     system types are still present, total is exact.</li>
     *     <li>With {@code system=false}, only the 2 regular types are returned; no system type
     *     appears and the total reflects the filter exactly (no client-side adjustment).</li>
     * </ul>
     */
    @Test
    public void test_getItems_multiType_systemParam_excludesSystemTypesAndKeepsExactCount() {
        final long ts = System.currentTimeMillis();
        final String token = "sysflag" + ts;
        ContentType contentReg = null;
        ContentType contentSys = null;
        ContentType widgetReg = null;
        ContentType widgetSys = null;

        try {
            contentReg = createTypeWithSystemFlag(BaseContentType.CONTENT, token + "ContentReg", token + "cr", false);
            contentSys = createTypeWithSystemFlag(BaseContentType.CONTENT, token + "ContentSys", token + "cs", true);
            widgetReg = createTypeWithSystemFlag(BaseContentType.WIDGET, token + "WidgetReg", token + "wr", false);
            widgetSys = createTypeWithSystemFlag(BaseContentType.WIDGET, token + "WidgetSys", token + "ws", true);

            final ContentTypesPaginator paginator = new ContentTypesPaginator();
            final Set<String> baseTypes = Set.of(BaseContentType.CONTENT.name(), BaseContentType.WIDGET.name());

            // Backward compat: system omitted -> all 4 present, system types included.
            final Map<String, Object> paramsDefault = new HashMap<>();
            paramsDefault.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, baseTypes);
            final PaginatedArrayList<Map<String, Object>> all =
                    paginator.getItems(user, token, -1, 0, "name", OrderDirection.ASC, paramsDefault);

            assertEquals("All 4 filtered types must be returned when system is omitted", 4, all.size());
            assertEquals("Total must include system types when system is omitted", 4, all.getTotalResults());
            assertTrue("System types must be present (backward compat)",
                    all.stream().anyMatch(ct -> Boolean.TRUE.equals(ct.get("system"))));

            // system=false -> only the 2 regular types, no system, exact total.
            final Map<String, Object> paramsNoSystem = new HashMap<>();
            paramsNoSystem.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, baseTypes);
            paramsNoSystem.put(ContentTypesPaginator.SYSTEM_PARAMETER_NAME, false);
            final PaginatedArrayList<Map<String, Object>> noSystem =
                    paginator.getItems(user, token, -1, 0, "name", OrderDirection.ASC, paramsNoSystem);

            assertEquals("Only the 2 regular types must be returned when system=false", 2, noSystem.size());
            assertEquals("Total must be exact when system=false (no client-side -1)", 2, noSystem.getTotalResults());
            assertTrue("No system type must be returned when system=false",
                    noSystem.stream().noneMatch(ct -> Boolean.TRUE.equals(ct.get("system"))));
        } finally {
            removeQuietly(contentReg);
            removeQuietly(contentSys);
            removeQuietly(widgetReg);
            removeQuietly(widgetSys);
        }
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: A single base type (CONTENT) with one system and one regular Content Type
     * sharing a name token, exercising the single-type path with {@code filter} + {@code system}.
     *
     * Expected Result: {@code system=false} combined with the name filter returns only the regular
     * type; the count is exact. This proves the single-type path honors the system predicate.
     */
    @Test
    public void test_getItems_singleType_filterAndSystemFalse_combine() {
        final long ts = System.currentTimeMillis();
        final String token = "sysflagsingle" + ts;
        ContentType regular = null;
        ContentType systemType = null;

        try {
            regular = createTypeWithSystemFlag(BaseContentType.CONTENT, token + "Reg", token + "reg", false);
            systemType = createTypeWithSystemFlag(BaseContentType.CONTENT, token + "Sys", token + "sys", true);

            final ContentTypesPaginator paginator = new ContentTypesPaginator();
            final Set<String> singleBaseType = Set.of(BaseContentType.CONTENT.name());

            // system omitted -> both present.
            final Map<String, Object> paramsDefault = new HashMap<>();
            paramsDefault.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, singleBaseType);
            final PaginatedArrayList<Map<String, Object>> both =
                    paginator.getItems(user, token, -1, 0, "name", OrderDirection.ASC, paramsDefault);
            assertEquals("Both types must be returned when system is omitted", 2, both.size());
            assertEquals(2, both.getTotalResults());

            // filter + system=false -> only the regular type.
            final Map<String, Object> paramsNoSystem = new HashMap<>();
            paramsNoSystem.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, singleBaseType);
            paramsNoSystem.put(ContentTypesPaginator.SYSTEM_PARAMETER_NAME, false);
            final PaginatedArrayList<Map<String, Object>> noSystem =
                    paginator.getItems(user, token, -1, 0, "name", OrderDirection.ASC, paramsNoSystem);

            assertEquals("Only the regular type must be returned for filter + system=false", 1, noSystem.size());
            assertEquals("Total must be exact for filter + system=false", 1, noSystem.getTotalResults());
            assertFalse("The returned type must not be a system type",
                    Boolean.TRUE.equals(noSystem.get(0).get("system")));
        } finally {
            removeQuietly(regular);
            removeQuietly(systemType);
        }
    }

    private ContentType createTypeWithSystemFlag(final BaseContentType baseType, final String name,
            final String varName, final boolean system) {
        return new ContentTypeDataGen()
                .baseContentType(baseType)
                .name(name)
                .velocityVarName(varName)
                .system(system)
                .nextPersisted();
    }

    private void removeQuietly(final ContentType contentType) {
        if (null != contentType) {
            ContentTypeDataGen.remove(contentType);
        }
    }

    /**
     * Method to test: {@link ContentTypesPaginator#getItems(User, String, int, int, String, OrderDirection, Map)}
     *
     * Given Scenario: A regular (non-system) Content Type whose {@code structure.system} column is
     * forced to {@code NULL} at the DB level (the column is a nullable boolean, so legacy/externally
     * created rows may be NULL), queried with {@code system=false}.
     *
     * Expected Result: The Content Type is still returned. The system predicate uses
     * {@code coalesce(system, false)} (so a NULL {@code system} is treated as non-system and not
     * silently dropped by a plain {@code system = false} equality), and the DB-to-object transform
     * maps a NULL {@code system} to {@code false} instead of throwing.
     */
    @Test
    public void test_getItems_systemFalse_includesTypeWithNullSystemColumn() throws Exception {
        final long ts = System.currentTimeMillis();
        final String token = "nullsys" + ts;
        ContentType contentType = null;

        try {
            contentType = createTypeWithSystemFlag(BaseContentType.CONTENT, token + "Reg",
                    token + "reg", false);

            // Simulate a row whose system column is NULL (nullable boolean, no NOT NULL constraint).
            final DotConnect dc = new DotConnect();
            dc.setSQL("update structure set system = null where inode = ?");
            dc.addParam(contentType.inode());
            dc.loadResult();

            final Map<String, Object> params = new HashMap<>();
            params.put(ContentTypesPaginator.TYPE_PARAMETER_NAME,
                    Set.of(BaseContentType.CONTENT.name()));
            params.put(ContentTypesPaginator.SYSTEM_PARAMETER_NAME, false);

            final ContentTypesPaginator paginator = new ContentTypesPaginator();
            final PaginatedArrayList<Map<String, Object>> result =
                    paginator.getItems(user, token, -1, 0, "name", OrderDirection.ASC, params);

            assertEquals("A Content Type with a NULL system column must not be dropped by system=false",
                    1, result.size());
            assertEquals(1, result.getTotalResults());
            assertEquals(token + "Reg", result.get(0).get("name"));
        } finally {
            removeQuietly(contentType);
        }
    }

    /**
     * Helper method to create a Content Type with a specific Base Type
     */
    private ContentType createContentTypeWithBaseType(BaseContentType baseType, String name)
            throws DotSecurityException, DotDataException {
        final long timestamp = System.currentTimeMillis();
        final String variable = "velocityVar" + name + timestamp;
        
        final ContentTypeBuilder builder = ContentTypeBuilder.builder(baseType.immutableClass())
                .description("Test description for " + name)
                .expireDateVar(null)
                .folder(FolderAPI.SYSTEM_FOLDER)
                .host(Host.SYSTEM_HOST)
                .name(name)
                .owner("owner")
                .variable(variable);
        
        return contentTypeApi.save(builder.build());
    }

}

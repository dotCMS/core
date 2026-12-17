package com.dotcms.rendering.velocity.viewtools.content;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.dotcms.IntegrationTestBase;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.content.index.IndexContentletScroll;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.business.FieldAPI;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.RelationshipField;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.model.type.ContentTypeBuilder;
import com.dotcms.contenttype.model.type.SimpleContentType;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.MultiTreeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.HTMLPageDataGen;
import com.dotcms.datagen.LanguageDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.util.CollectionsUtils;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.RelationshipAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.common.model.ImmutableContentletSearch;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.PaginatedContentList;
import com.dotmarketing.util.WebKeys.Relationship.RELATIONSHIP_CARDINALITY;
import com.google.common.base.Throwables;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import com.liferay.util.StringPool;
import com.tngtech.java.junit.dataprovider.DataProvider;
import com.tngtech.java.junit.dataprovider.DataProviderRunner;
import com.tngtech.java.junit.dataprovider.UseDataProvider;

import io.vavr.control.Try;
import java.io.StringWriter;
import java.util.Calendar;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.context.Context;
import org.apache.velocity.exception.MethodInvocationException;
import org.apache.velocity.tools.view.context.ViewContext;
import org.jetbrains.annotations.NotNull;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(DataProviderRunner.class)
public class ContentToolTest extends IntegrationTestBase {

    @org.junit.Rule
    public final com.dotcms.junit.SystemUserScopeRule systemUserScope = new com.dotcms.junit.SystemUserScopeRule();
    public static final String QUERY_BY_STRUCTURE_NAME = "+structureName:%s";
    public static final String SYS_PUBLISH_DATE = "sysPublishDate";
    public static final String SYS_EXPIRE_DATE = "sysExpireDate";

    private static final String SCROLL_LOOP = "#foreach($item in $dotcontent.scroll($query, $batchSize, $sort))";
    private static final String SCROLL_INODES = SCROLL_LOOP + "${item.inode}\n#end";
    private static final String SCROLL_QUERY = "+contentType:scrollFixture";

    private static ContentletAPI contentletAPI;
    private static ContentTypeAPI contentTypeAPI;
    private static FieldAPI fieldAPI;
    private static Host defaultHost;
    private static HostAPI hostAPI;
    private static Language defaultLanguage;
    private static LanguageAPI languageAPI;
    private static RelationshipAPI relationshipAPI;
    private static UserAPI userAPI;
    private static User user;
    private static ContentType scrollContentType;

	@BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();

        hostAPI = APILocator.getHostAPI();
        userAPI = APILocator.getUserAPI();
        user    = userAPI.getSystemUser();

        contentletAPI  = APILocator.getContentletAPI();
        contentTypeAPI = APILocator.getContentTypeAPI(user);
        fieldAPI       = APILocator.getContentTypeFieldAPI();
        languageAPI    = APILocator.getLanguageAPI();

        relationshipAPI = APILocator.getRelationshipAPI();
        defaultHost     = hostAPI.findDefaultHost(user, false);
        defaultLanguage = languageAPI.getDefaultLanguage();
	}

    /** Removes the content type and content created for the anonymous render. */
    @AfterClass
    public static void removeScrollContentType() {
        ContentTypeDataGen.remove(scrollContentType, false);
    }

    public static class TestCase {
        int cardinality;
        Class parentExpectedType;
        Class childExpectedType;
        boolean selfRelated;

        public TestCase(final int cardinality, final Class parentExpectedType,
                final Class childExpectedType, final boolean selfRelated) {
            this.cardinality = cardinality;
            this.parentExpectedType = parentExpectedType;
            this.childExpectedType = childExpectedType;
            this.selfRelated = selfRelated;
        }
    }

    @DataProvider
    public static Object[] testCases(){
        return new TestCase[]{
                new TestCase(RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal(), List.class,
                        List.class, false),
                new TestCase(RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal(), ContentMap.class,
                        List.class, false),
                new TestCase(RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal(), ContentMap.class,
                        ContentMap.class, false),
                new TestCase(RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal(), List.class,
                        List.class, true),
                new TestCase(RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal(), ContentMap.class,
                        List.class, true),
                new TestCase(RELATIONSHIP_CARDINALITY.ONE_TO_ONE.ordinal(), ContentMap.class,
                        ContentMap.class, true)
        };
    }

    @Test
    public void testPullMultiLanguage() throws Exception { // https://github.com/dotCMS/core/issues/11172

    	// Test uses Spanish language
    	final long languageId = TestDataUtils.getSpanishLanguage().getId();

        // Get "News" content-type
        final ContentType contentType = TestDataUtils.getNewsLikeContentType();

        // Create dummy "News" content in Spanish language
        final ContentletDataGen contentletDataGen = new ContentletDataGen(contentType.inode()).host(defaultHost).languageId(languageId);

        contentletDataGen.setProperty("title", "El Titulo");
        contentletDataGen.setProperty("byline", "El Sub Titulo");
        contentletDataGen.setProperty("story", "EL Relato");
        contentletDataGen.setProperty("sysPublishDate", new Date());
        contentletDataGen.setProperty("urlTitle", "/news/el-titulo");

        // Persist dummy "News" contents to ensure at least one result will be returned
        contentletDataGen.nextPersisted();

        final ContentTool contentTool = getContentTool(languageId);

        // Query contents through Content Tool
        final List<ContentMap> results = contentTool.pull(
                "+structurename:" + contentType.variable() + " +(conhost:" + defaultHost
                        .getIdentifier() + " conhost:system_host) +working:true", 6,
                "score " + contentType.variable() + ".sysPublishDate desc"
        );

        // Ensure that every returned content is in Spanish Language
        Assert.assertFalse(results.isEmpty());
        for (ContentMap cm : results) {
            Assert.assertEquals(cm.getContentObject().getLanguageId(), languageId);
        }
    }

    @Test
    public void testPullRelated() throws DotDataException, DotSecurityException {

        final long time = System.currentTimeMillis();

        //creates parent content type
        ContentType parentContentType = createAndSaveSimpleContentType("parentContentType" + time);

        //creates child content type
        ContentType childContentType = createAndSaveSimpleContentType("childContentType" + time);

        Field field = createField(childContentType.variable(), parentContentType.id(),
                childContentType.variable(),
                String.valueOf(RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal()));

        //One side of the relationship is set parentContentType --> childContentType
        field = fieldAPI.save(field, user);

        //creates a new parent contentlet and publishes it
        ContentletDataGen contentletDataGen = new ContentletDataGen(parentContentType.id());

        final Contentlet parentContentlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();
        ContentletDataGen.publish(parentContentlet);

        //creates children contentlets and publishes them
        contentletDataGen = new ContentletDataGen(childContentType.id());
        final Contentlet childContentlet1 = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        final Contentlet childContentlet2 = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        ContentletDataGen.publish(childContentlet1);
        ContentletDataGen.publish(childContentlet2);

        final String fullFieldVar =
                parentContentType.variable() + StringPool.PERIOD + field.variable();

        final Relationship relationship = relationshipAPI.byTypeValue(fullFieldVar);

        //relates parent contentlet with the child contentlet
        contentletAPI.relateContent(parentContentlet, relationship,
                CollectionsUtils.list(childContentlet1, childContentlet2), user, false);

        //refresh relationships in the ES index
        contentletAPI.reindex(parentContentlet);
        contentletAPI.reindex(childContentlet1);
        contentletAPI.reindex(childContentlet2);

        final ContentTool contentTool = getContentTool(defaultLanguage.getId());

        final List<ContentMap> result = contentTool
                .pullRelated(relationship.getRelationTypeValue(),
                        parentContentlet.getIdentifier(), "+live:true", false, -1, null);

        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.stream().map(elem -> elem.getContentObject().getIdentifier())
                .allMatch(identifier -> identifier.equals(childContentlet1.getIdentifier())
                        || identifier.equals(childContentlet2.getIdentifier())));
    }

    @Test
    public void testPullRelatedField_success() throws DotDataException, DotSecurityException {

        final long time = System.currentTimeMillis();

        //creates parent content type
        ContentType parentContentType = createAndSaveSimpleContentType("parentContentType" + time);

        //creates child content type
        ContentType childContentType = createAndSaveSimpleContentType("childContentType" + time);

        Field field = createField(childContentType.variable(), parentContentType.id(),
                childContentType.variable(),
                String.valueOf(RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal()));

        //One side of the relationship is set parentContentType --> childContentType
        field = fieldAPI.save(field, user);

        //creates a new parent contentlet
        ContentletDataGen contentletDataGen = new ContentletDataGen(parentContentType.id());
        final Contentlet parentContentlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        ContentletDataGen.publish(parentContentlet);

        //creates a new child contentlet
        contentletDataGen = new ContentletDataGen(childContentType.id());
        final Contentlet childContentlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        ContentletDataGen.publish(childContentlet);

        final String fullFieldVar =
                parentContentType.variable() + StringPool.PERIOD + field.variable();

        final Relationship relationship = relationshipAPI.byTypeValue(fullFieldVar);

        //relates parent contentlet with the child contentlet
        contentletAPI.relateContent(parentContentlet, relationship,
                CollectionsUtils.list(childContentlet), user, false);

        //refresh relationships in the ES index
        contentletAPI.reindex(parentContentlet);
        contentletAPI.reindex(childContentlet);

        final ContentTool contentTool = getContentTool(defaultLanguage.getId());

        final List<ContentMap> result = contentTool
                .pullRelatedField(
                        parentContentlet.getIdentifier(), fullFieldVar, "+working:true");

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(childContentlet.getIdentifier(),
                result.get(0).getContentObject().getIdentifier());
    }

    @Test(expected = RuntimeException.class)
    public void testPullRelatedField_whenInvalidFieldIsSent_throwsAnException()
            throws DotDataException, DotSecurityException {

        final long time = System.currentTimeMillis();

        //creates parent content type
        ContentType parentContentType = createAndSaveSimpleContentType("parentContentType" + time);

        //creates child content type
        ContentType childContentType = createAndSaveSimpleContentType("childContentType" + time);

        Field field = createField(childContentType.variable(), parentContentType.id(),
                childContentType.variable(),
                String.valueOf(RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal()));

        //One side of the relationship is set parentContentType --> childContentType
        field = fieldAPI.save(field, user);

        //creates a new parent contentlet
        ContentletDataGen contentletDataGen = new ContentletDataGen(parentContentType.id());
        final Contentlet parentContenlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        final ContentTool contentTool = getContentTool(defaultLanguage.getId());

        contentTool.pullRelatedField(
                parentContenlet.getIdentifier(), field.variable(), "+working:true");
    }

    @Test
    @UseDataProvider("testCases")
    public void testPullRelatedContent_whenRelationshipFieldExists(final TestCase testCase)
            throws DotSecurityException, DotDataException {

        final long time = System.currentTimeMillis();

        //creates parent content type
        ContentType parentContentType = createAndSaveSimpleContentType("parentContentType" + time);

        //creates child content type
        ContentType childContentType = testCase.selfRelated? parentContentType: createAndSaveSimpleContentType("childContentType" + time);

        Field parentField = createField(childContentType.variable(), parentContentType.id(),
                childContentType.variable(), String.valueOf(testCase.cardinality));

        //One side of the relationship is set parentContentType --> childContentType
        parentField = fieldAPI.save(parentField, user);

        final String fullFieldVar =
                parentContentType.variable() + StringPool.PERIOD + parentField.variable();

        Field childField = createField(parentContentType.variable(), childContentType.id(),
                fullFieldVar, String.valueOf(testCase.cardinality));

        //The other side of the relationship is set childContentType --> parentContentType
        childField = fieldAPI.save(childField, user);

        final Relationship relationship = relationshipAPI.byTypeValue(fullFieldVar);

        //creates a new parent contentlet
        ContentletDataGen contentletDataGen = new ContentletDataGen(parentContentType.id());
        Contentlet parentContentlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        //creates a new child contentlet
        contentletDataGen = new ContentletDataGen(childContentType.id());
        Contentlet childContentlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        //relates parent contentlet with the child contentlet
        contentletAPI.relateContent(parentContentlet, relationship,
                CollectionsUtils.list(childContentlet), user, false);

        //refresh relationships in the ES index
        contentletAPI.reindex(parentContentlet);
        contentletAPI.reindex(childContentlet);

        //pull and validate child
        validateRelationshipSide(testCase.childExpectedType, parentField, parentContentlet,
                childContentlet);

        //pull and validate parent
        validateRelationshipSide(testCase.parentExpectedType, childField, childContentlet,
                parentContentlet);
    }

    private void validateRelationshipSide(final Class expectedType, final Field field,
            final Contentlet leftSideContentlet, final Contentlet rightSideContentlet) {
        final ContentTool contentTool = getContentTool(defaultLanguage.getId());


        final List<ContentMap> result = contentTool
                .pull("+identifier:" + leftSideContentlet.getIdentifier() + " +working:true", 1,
                        null);
        assertNotNull(result);
        assertEquals(1, result.size());

        //lazy load related contentlet
        final Object relatedContent = result.get(0).get(field.variable());
        assertNotNull(relatedContent);
        assertTrue(expectedType.isInstance(relatedContent));

        if (expectedType.equals(List.class)){
            final List relatedContentList = (List)relatedContent;
            assertEquals(1, relatedContentList.size());
            assertEquals(rightSideContentlet.getIdentifier(),
                    ((ContentMap) relatedContentList.get(0)).get("identifier"));
        }
    }

    private ContentType createAndSaveSimpleContentType(final String name) throws DotSecurityException, DotDataException {
        return contentTypeAPI.save(ContentTypeBuilder.builder(SimpleContentType.class).folder(
                FolderAPI.SYSTEM_FOLDER).host(Host.SYSTEM_HOST).name(name)
                .owner(user.getUserId()).build());
    }


    private Field createField(String fieldName, String contentTypeId, String relationType, String cardinality){
        return FieldBuilder.builder(RelationshipField.class).name(fieldName)
                .contentTypeId(contentTypeId).values(cardinality)
                .relationType(relationType).required(false).build();
    }

    private ContentTool getContentTool(final long languageId) {
	    return getContentTool(languageId, PageMode.PREVIEW_MODE);
    }

    private ContentTool getContentTool(final long languageId, final PageMode pageMode){
        // Mock ContentTool to retrieve content in Spanish language
        final ViewContext viewContext = mock(ViewContext.class);
        final Context velocityContext = mock(Context.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);

        when(viewContext.getVelocityContext()).thenReturn(velocityContext);
        when(viewContext.getRequest()).thenReturn(request);
        when(request.getParameter("host_id")).thenReturn(defaultHost.getInode());
        when(request.getParameter("language_id")).thenReturn(String.valueOf(languageId));
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(request.getParameter(com.dotmarketing.util.WebKeys.PAGE_MODE_PARAMETER)).thenReturn(pageMode.name());
        when(session.getAttribute(com.dotmarketing.util.WebKeys.CMS_USER)).thenReturn(user);

        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final ContentTool contentTool = new ContentTool();
        contentTool.init(viewContext);
        return contentTool;
    }

    /*


    /**
     * Method to test: {@link ContentTool#pullPerPage(String, int, int, String)} 
     * When: there is a content with a publish date in the future and the time machine parameter in null
     * Should: Not return the content
     */
    @Test
    public void whenTheTimeMachineDateIsNullAndPublishDateInFutureShouldNotReturnAnything() {
        final Calendar contentPublishDate = Calendar.getInstance();
        contentPublishDate.add(Calendar.DATE, 1);

        final ContentType contentType = TestDataUtils.getNewsLikeContentType();
        new ContentletDataGen(contentType.id())
                .setPolicy(IndexPolicy.FORCE)
                .setProperty(SYS_PUBLISH_DATE, contentPublishDate.getTime())
                .nextPersisted();

        final String query = String.format(QUERY_BY_STRUCTURE_NAME, contentType.variable());

        final ContentTool contentTool = getContentTool(null);

        final PaginatedContentList<ContentMap> contents = contentTool.pullPerPage(query, 1, 2, null);
        assertFalse(Try.of(()->contents.get(0).isLive()).getOrElse(false));
    }

    /**
     * Method to test: {@link ContentTool#pullPerPage(String, int, int, String)}
     * When: there is a content with a publish date set to tomorrow and the time machine date is the date after tomorrow
     * Should: return one content
     */
    @Test
    public void whenTheTimeMachineDateAndPublishDateAreTomorrowShouldReturnOneContent() {
        final Calendar publishDate = Calendar.getInstance();
        publishDate.add(Calendar.DATE, 1);

        final Calendar timeMachine = Calendar.getInstance();
        timeMachine.add(Calendar.DATE, 2);

        final ContentType contentType = TestDataUtils.getNewsLikeContentType();
        final Contentlet contentlet = new ContentletDataGen(contentType.id())
                .setProperty(SYS_PUBLISH_DATE, publishDate.getTime())
                .languageId(1)
                .nextPersisted();

        final String query = String.format(QUERY_BY_STRUCTURE_NAME, contentType.variable());

        final ContentTool contentTool = getContentTool(timeMachine);

        final PaginatedContentList<ContentMap> contents = contentTool.pullPerPage(query, 1, 2, null);

        assertEquals(1  , contents.size());
        assertEquals(1  , contents.getTotalResults());
        assertEquals(contentlet.getIdentifier(), contents.get(0).getContentObject().getIdentifier());
    }

    @NotNull
    private ContentTool getContentTool(Calendar timeMachine) {
        final ContentTool contentTool  = new ContentTool();

        final String time = timeMachine != null ? Long.toString(timeMachine.getTime().getTime()) : null;

        final HttpSession session = mock(HttpSession.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(request.getAttribute(WebKeys.USER)).thenReturn(APILocator.systemUser());

        when(session.getAttribute("tm_date")).thenReturn(time);

        final ViewContext viewContext = mock(ViewContext.class);
        when(viewContext.getRequest()).thenReturn(request);

        contentTool.init(viewContext);
        return contentTool;
    }

    /**
     * Method to test: {@link ContentTool#pullPerPage(String, int, int, String)}
     * When: there is a content with a expire  date set to tomorrow and the time machine date is the date after tomorrow
     * Should: return a empty list
     */
    @Test
    public void whenTheTimeMachineDateIsAfterTomorrowAndExpireDateIsTomorrowShouldNotReturnContent() {
        final Calendar expireDate = Calendar.getInstance();
        expireDate.add(Calendar.DATE, 1);

        final ContentType contentType = TestDataUtils.getNewsLikeContentType();
        new ContentletDataGen(contentType.id())
                .setPolicy(IndexPolicy.FORCE)
                .setProperty(SYS_EXPIRE_DATE, expireDate.getTime())
                .nextPersisted();

        final Calendar afterTomorrow = Calendar.getInstance();
        afterTomorrow.add(Calendar.DATE, 2);

        final String query = String.format(QUERY_BY_STRUCTURE_NAME, contentType.variable());

        final ContentTool contentTool = getContentTool(afterTomorrow);

        final PaginatedContentList<ContentMap> contents = contentTool.pullPerPage(query, 1, 2, null);

        assertTrue(contents.isEmpty());
    }

    /**
     * Method to test: {@link ContentTool#pullPerPage(String, int, int, String)}
     * When: there is a content with a publish date set to tomorrow and expire date set in the future
     * and the time machine date is set to after tomorrow
     * Should: return one content
     */
    @Test
    public void whenTheTimeMachineDateIsAfterTomorrowAndExpireDateIsInFutureShouldReturnContent() {
        final Calendar publishDate = Calendar.getInstance();
        publishDate.add(Calendar.DATE, 1);

        final Calendar expireDate = Calendar.getInstance();
        expireDate.add(Calendar.DATE, 3);

        final ContentType contentType = TestDataUtils.getNewsLikeContentType();
        final Contentlet contentlet = new ContentletDataGen(contentType.id())
                .setPolicy(IndexPolicy.FORCE)
                .setProperty(SYS_PUBLISH_DATE, publishDate.getTime())
                .setProperty(SYS_EXPIRE_DATE, expireDate.getTime())
                .nextPersisted();

        final Calendar timeMachine = Calendar.getInstance();
        timeMachine.add(Calendar.DATE, 2);

        final String query = String.format(QUERY_BY_STRUCTURE_NAME, contentType.variable());

        final ContentTool contentTool = getContentTool(timeMachine);
        final PaginatedContentList<ContentMap> contents = contentTool.pullPerPage(query, 1, 2, null);

        assertEquals(1, contents.size());
        assertEquals(contentlet.getIdentifier(), contents.get(0).getContentObject().getIdentifier());
    }

    /**
     * Method to test: {@link ContentTool#pullPerPage(String, int, int, String)}
     * When: there is a content with a publish date set to tomorrow and expire date set to after tomorrow
     * and the time machine date set after that
     * Should: return no one content
     */
    @Test
    public void whenPublishAndExpireDatesAreInTheFutureAndTimeMachineIsAfterBoth() {
        final Calendar publishDate = Calendar.getInstance();
        publishDate.add(Calendar.DATE, 1);

        final Calendar expireDate = Calendar.getInstance();
        expireDate.add(Calendar.DATE, 2);

        final ContentType contentType = TestDataUtils.getNewsLikeContentType();
        new ContentletDataGen(contentType.id())
                .setPolicy(IndexPolicy.FORCE)
                .setProperty(SYS_PUBLISH_DATE, publishDate.getTime())
                .setProperty(SYS_EXPIRE_DATE, expireDate.getTime())
                .nextPersisted();

        final Calendar timeMachine = Calendar.getInstance();
        timeMachine.add(Calendar.DATE, 3);

        final String query = String.format(QUERY_BY_STRUCTURE_NAME, contentType.variable());

        final ContentTool contentTool = getContentTool(timeMachine);
        final PaginatedContentList<ContentMap> contents = contentTool.pullPerPage(query, 1, 2, null);

        assertEquals(0, contents.size());
    }

    /**
     * Method to Test: {@link ContentTool#pull(String, int, String)}
     * When:
     * - With the PageMode in {@link PageMode#PREVIEW_MODE} and {@link PageMode#EDIT_MODE}
     * - Create a {@link Relationship}
     * - Create a parent content and publish it
     * - Create one child and publish it
     * - Create another child and just save not publish it
     * - Create a third child and publish it, later create a different working version
     * - Use the pull method to get the parent related content.
     * - Later try to get the child using the parent content properties
     * Should: Return all the child with the working version
     * 
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testPullRelatedParentContentType() throws DotDataException, DotSecurityException {

        final ContentType parentContentType = new ContentTypeDataGen().nextPersisted();
        final ContentType childContentType = new ContentTypeDataGen().nextPersisted();

        Field field = createField(
                childContentType.variable(),
                parentContentType.id(),
                childContentType.variable(),
                String.valueOf(RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()));

        field = fieldAPI.save(field, user);

        //creates a new parent contentlet and publishes it
        final Contentlet parentContentlet = new ContentletDataGen(parentContentType.id())
                .nextPersisted();
        ContentletDataGen.publish(parentContentlet);

        //creates children contentlets and publishes them
        final Contentlet childContentlet1 = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .nextPersisted();

        final Contentlet childContentlet2 = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .nextPersisted();

        Contentlet childContentlet3Live = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .nextPersisted();

        ContentletDataGen.publish(childContentlet1);
        ContentletDataGen.publish(childContentlet3Live);

        final Contentlet checkout = ContentletDataGen.checkout(childContentlet3Live);
        final Contentlet childContentlet3Working = ContentletDataGen.checkin(checkout);

        final String fullFieldVar =
                parentContentType.variable() + StringPool.PERIOD + field.variable();

        final Relationship relationship = relationshipAPI.byTypeValue(fullFieldVar);

        //relates parent contentlet with the child contentlet
        contentletAPI.relateContent(parentContentlet, relationship,
                CollectionsUtils.list(childContentlet1, childContentlet2, childContentlet3Working),
                user, false);

        //refresh relationships in the ES index
        contentletAPI.reindex(parentContentlet);
        contentletAPI.reindex(childContentlet1);
        contentletAPI.reindex(childContentlet2);
        contentletAPI.reindex(childContentlet3Working);

        final PageMode[] pageModes = {PageMode.PREVIEW_MODE, PageMode.EDIT_MODE};

        for (final PageMode pageMode : pageModes) {

            final ContentTool contentTool = getContentTool(defaultLanguage.getId(), pageMode);

            final String query = String.format("+contentType:%s", parentContentType.variable());
            final List<ContentMap> parentContent = contentTool.pull(query, 10, "modDate desc");

            assertNotNull(parentContent);
            assertEquals(1, parentContent.size());

            final Collection<ContentMap> relatedContent = (Collection) parentContent.get(0).get(field.variable());

            assertEquals(3, relatedContent.size());
            assertTrue(
                    relatedContent.stream()
                            .map(contentlet -> contentlet.get("inode"))
                            .allMatch(inode -> inode.equals(childContentlet1.getInode())
                                    || inode.equals(childContentlet2.getInode())
                                    || inode.equals(childContentlet3Working.getInode())
                            ));
        }
    }

    /**
     * Method to Test: {@link ContentTool#pull(String, int, String)}
     * When:
     * - With the PageMode in {@link PageMode#LIVE}
     * - Create a {@link Relationship}
     * - Create a parent content and publish it
     * - Create one child and publish it
     * - Create another child and just save not publish it
     * - Create a third child and publish it, later create a different working version
     * - Use the pull method to get the parent related content.
     * - Later try to get the child using the parent content properties
     * Should: Return just two childs with the live version
     *
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Test
    public void testPullRelatedParentContentTypeInLiveMode() throws DotDataException, DotSecurityException {

        final ContentType parentContentType = new ContentTypeDataGen().nextPersisted();
        final ContentType childContentType = new ContentTypeDataGen().nextPersisted();

        Field field = createField(
                childContentType.variable(),
                parentContentType.id(),
                childContentType.variable(),
                String.valueOf(RELATIONSHIP_CARDINALITY.ONE_TO_MANY.ordinal()));

        field = fieldAPI.save(field, user);

        //creates a new parent contentlet and publishes it
        final Contentlet parentContentlet = new ContentletDataGen(parentContentType.id())
                .nextPersisted();
        ContentletDataGen.publish(parentContentlet);

        //creates children contentlets and publishes them
        final Contentlet childContentlet1 = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .nextPersisted();

        final Contentlet childContentlet2 = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .nextPersisted();

        Contentlet childContentlet3Live = new ContentletDataGen(childContentType.id())
                .languageId(defaultLanguage.getId())
                .nextPersisted();

        ContentletDataGen.publish(childContentlet1);
        ContentletDataGen.publish(childContentlet3Live);

        final Contentlet checkout = ContentletDataGen.checkout(childContentlet3Live);
        final Contentlet childContentlet3Working = ContentletDataGen.checkin(checkout);

        final String fullFieldVar =
                parentContentType.variable() + StringPool.PERIOD + field.variable();

        final Relationship relationship = relationshipAPI.byTypeValue(fullFieldVar);

        //relates parent contentlet with the child contentlet
        contentletAPI.relateContent(parentContentlet, relationship,
                CollectionsUtils.list(childContentlet1, childContentlet2, childContentlet3Working),
                user, false);

        //refresh relationships in the ES index
        contentletAPI.reindex(parentContentlet);
        contentletAPI.reindex(childContentlet1);
        contentletAPI.reindex(childContentlet2);
        contentletAPI.reindex(childContentlet3Working);

        final ContentTool contentTool = getContentTool(defaultLanguage.getId(), PageMode.LIVE);

        final String query = String.format("+contentType:%s", parentContentType.variable());
        final List<ContentMap> parentContent = contentTool.pull(query, 10, "modDate desc");

        assertNotNull(parentContent);
        assertEquals(1, parentContent.size());

        final Collection<ContentMap> relatedContent = (Collection) parentContent.get(0).get(field.variable());

        assertEquals(2, relatedContent.size());
        assertTrue(
                relatedContent.stream()
                        .map(contentlet -> contentlet.get("inode"))
                        .allMatch(inode -> inode.equals(childContentlet1.getInode())
                                || inode.equals(childContentlet3Live.getInode())
                        ));
    }

    /**
     * Method to Test: {@link ContentTool#pullRelated(String, String, String, boolean, int, String)} (String, int, String)}
     * When: pulling related content in different languages passing a condition which includes all langs (languageId:*)
     * Should: Return all contents in all languages
     *
     */

    @Test
    public void testPullRelated_MultiLangContent() throws DotDataException, DotSecurityException {

        final long time = System.currentTimeMillis();

        // creates second language
        final Language secondLang = new LanguageDataGen().nextPersisted();

        //creates parent content type
        ContentType parentContentType = createAndSaveSimpleContentType("parentContentType" + time);

        //creates child content type
        ContentType childContentType = createAndSaveSimpleContentType("childContentType" + time);

        Field field = createField(childContentType.variable(), parentContentType.id(),
                childContentType.variable(),
                String.valueOf(RELATIONSHIP_CARDINALITY.MANY_TO_MANY.ordinal()));

        //One side of the relationship is set parentContentType --> childContentType
        field = fieldAPI.save(field, user);

        //creates a new parent contentlet and publishes it
        ContentletDataGen contentletDataGen = new ContentletDataGen(parentContentType.id());

        final Contentlet parentContentlet = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();
        ContentletDataGen.publish(parentContentlet);

        //creates 2 children contentlets in defaultLang and 1 in secondLang
        contentletDataGen = new ContentletDataGen(childContentType.id());
        final Contentlet childContentlet1 = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        final Contentlet childContentlet2 = contentletDataGen.languageId(defaultLanguage.getId())
                .nextPersisted();

        final Contentlet childContentlet3 = contentletDataGen.languageId(secondLang.getId())
                .nextPersisted();

        ContentletDataGen.publish(childContentlet1);
        ContentletDataGen.publish(childContentlet2);
        ContentletDataGen.publish(childContentlet3);

        final List<Contentlet> children = CollectionsUtils.list(childContentlet1, childContentlet2,
                childContentlet3);

        final String fullFieldVar =
                parentContentType.variable() + StringPool.PERIOD + field.variable();

        final Relationship relationship = relationshipAPI.byTypeValue(fullFieldVar);

        //relates parent contentlet with the child contentlet
        contentletAPI.relateContent(parentContentlet, relationship, children, user, false);

        //refresh relationships in the ES index
        contentletAPI.refresh(parentContentlet);
        contentletAPI.refresh(childContentlet1);
        contentletAPI.refresh(childContentlet2);
        contentletAPI.refresh(childContentlet3);

        final ContentTool contentTool = getContentTool(defaultLanguage.getId());

        final List<ContentMap> result = contentTool
                .pullRelated(relationship.getRelationTypeValue(),
                        parentContentlet.getIdentifier(), "+languageId:*", false, -1, null);

        List<Contentlet> pullRelatedContent = result.stream().map((ContentMap::getContentObject)).collect(
                Collectors.toList());

        assertNotNull(result);
        assertEquals(3, result.size());
        assertTrue("Unexpected related content pulled",
                children.containsAll(pullRelatedContent));


    }

    /**
     * Method to Test: {@link ContentTool#pull(String, int, int, String)}}
     * When: pulling content and having more than one content
     * Should: Return the total under the key "totalResults"
     *
     */
    @Test
    public void testPull_includeTotal() {
        final ContentType blogLikeType = TestDataUtils.getBlogLikeContentType();

        final ContentletDataGen contentletDataGen = new ContentletDataGen(blogLikeType.inode()).host(defaultHost);
        IntStream.range(0, 10).forEach(i -> contentletDataGen.nextPersisted());

        final ContentTool contentTool = getContentTool(defaultLanguage.getId());

        final PaginatedArrayList<ContentMap> results = contentTool.pull(
                "+contentType:" + blogLikeType.variable(), 0, 0,
                "modDate desc"
        );

        Assert.assertEquals(10, results.getTotalResults());
    }

    /**
     * Method to Test: {@link ContentTool#findHydrated(String)}
     * When: Creates a Blog type and retrieves it as raw and hydrated
     * Should: The hydrated should contain more properties
     *
     */
    @Test
    public void test_find_hydrated() {
        final ContentType blogLikeType = TestDataUtils.getBlogLikeContentType();

        final ContentletDataGen contentletDataGen = new ContentletDataGen(blogLikeType.inode()).host(defaultHost);
        final Contentlet contentlet = contentletDataGen.nextPersisted();
        final ContentTool contentTool = getContentTool(defaultLanguage.getId());
        final ContentMap rawContentlet = contentTool.find(contentlet.getIdentifier());
        final ContentMap hydratedContentlet = contentTool.findHydrated(contentlet.getIdentifier());

        Assert.assertNotNull(rawContentlet);
        Assert.assertNotNull(hydratedContentlet);
        Assert.assertEquals(rawContentlet.getContentObject().getIdentifier(), hydratedContentlet.getContentObject().getIdentifier());
        Assert.assertEquals(rawContentlet.getContentObject().getLanguageId(), hydratedContentlet.getContentObject().getLanguageId());
        Assert.assertEquals(rawContentlet.getContentObject().getTitle(), hydratedContentlet.getContentObject().getTitle());
        Assert.assertTrue(hydratedContentlet.getContentObject().getMap().containsKey("url"));
        Assert.assertTrue(hydratedContentlet.getContentObject().getMap().size() > rawContentlet.getContentObject().getMap().size());
    }

    /**
     * Method to Test: {@link ContentTool#pullHydrated(String, int, int, String)}
     * When: Creates a Blog type and generates a few of them, the pull
     * Should: The hydrated should contain at least the url as an extra
     *
     */
    @Test
    public void test_pull_hydrated() {
        final ContentType blogLikeType = TestDataUtils.getBlogLikeContentType();

        for (int i=1;i<10;++i) {
            new ContentletDataGen(blogLikeType.inode()).host(defaultHost).nextPersisted();
        }

        final ContentTool contentTool = getContentTool(defaultLanguage.getId());
        final  PaginatedArrayList<ContentMap> contentMaps = contentTool.pullHydrated("+contentType: " + blogLikeType.variable(),  0, 20, "modDate desc");

        Assert.assertNotNull(contentMaps);
        Assert.assertFalse(contentMaps.isEmpty());
        final ContentMap hydratedContentlet = contentMaps.get(0);

        Assert.assertNotNull(hydratedContentlet);
        Assert.assertTrue(hydratedContentlet.getContentObject().getMap().containsKey("url"));
    }

    /**
     * Method to Test: {@link ContentTool#find(String)} with addStylePropertiesFromMultiTree
     * When: Content is loaded via find() in a page/container context (HTMLPAGE_IDENTIFIER,
     * CONTAINER_IDENTIFIER, CONTAINER_UNIQUE_ID set in velocity context) and the contentlet
     * has style properties stored in the MultiTree (from UVE style editor)
     * Should: Add dotStyleProperties to the contentlet map, accessible via get("dotStyleProperties")
     */
    @Test
    public void testFind_WhenPageContainerContext_AddsDotStylePropertiesFromMultiTree()
            throws DotDataException {
        final Host host = new SiteDataGen().nextPersisted();
        final Template template = new TemplateDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(host, template).nextPersisted();
        final Container container = new ContainerDataGen().nextPersisted();
        final ContentType contentType = new ContentTypeDataGen().nextPersisted();
        final Contentlet contentlet = new ContentletDataGen(contentType.id())
                .host(host)
                .languageId(defaultLanguage.getId())
                .nextPersisted();
        ContentletDataGen.publish(contentlet);

        final Map<String, Object> styleProperties = new HashMap<>();
        styleProperties.put("fontSize", "20px");
        styleProperties.put("color", "#ff0000");

        MultiTree multiTree = new MultiTreeDataGen()
                .setPage(page)
                .setContainer(container)
                .setContentlet(contentlet)
                .setInstanceID("1")
                .next();
        multiTree = multiTree.setStyleProperties(styleProperties);
        APILocator.getMultiTreeAPI().saveMultiTree(multiTree);

        final ContentTool contentTool = getContentToolWithPageContext(
                defaultLanguage.getId(),
                host,
                page.getIdentifier(),
                container.getIdentifier()
        );

        final ContentMap contentMap = contentTool.find(contentlet.getIdentifier());
        assertNotNull(contentMap);

        final Map<String, Object> result = (Map<String, Object>) contentMap.get(Contentlet.STYLE_PROPERTIES_KEY);
        assertNotNull(result);
        assertEquals("20px", result.get("fontSize"));
        assertEquals("#ff0000", result.get("color"));
    }

    /**
     * Method to Test: {@link ContentTool#load(String)} (LazyLoaderContentMap)
     * When: Same as testFind_WhenPageContainerContext - content with style props in MultiTree
     * Should: LazyLoaderContentMap.get("dotStyleProperties") returns the style properties
     */
    @Test
    public void testLoad_WhenPageContainerContext_ReturnsDotStylePropertiesInLazyLoaderContentMap()
            throws DotDataException, DotSecurityException {
        final Host host = new SiteDataGen().nextPersisted();
        final Template template = new TemplateDataGen().nextPersisted();
        final HTMLPageAsset page = new HTMLPageDataGen(host, template).nextPersisted();
        final Container container = new ContainerDataGen().nextPersisted();
        final ContentType contentType = new ContentTypeDataGen().nextPersisted();
        final Contentlet contentlet = new ContentletDataGen(contentType.id())
                .host(host)
                .languageId(defaultLanguage.getId())
                .nextPersisted();
        ContentletDataGen.publish(contentlet);

        final Map<String, Object> styleProperties = new HashMap<>();
        styleProperties.put("fontSize", "16px");

        MultiTree multiTree = new MultiTreeDataGen()
                .setPage(page)
                .setContainer(container)
                .setContentlet(contentlet)
                .setInstanceID("1")
                .next();
        multiTree = multiTree.setStyleProperties(styleProperties);
        APILocator.getMultiTreeAPI().saveMultiTree(multiTree);

        final ContentTool contentTool = getContentToolWithPageContext(
                defaultLanguage.getId(),
                host,
                page.getIdentifier(),
                container.getIdentifier()
        );

        final LazyLoaderContentMap lazyMap = contentTool.load(contentlet.getIdentifier());
        assertNotNull(lazyMap);

        final Map<String, Object> result = (Map<String, Object>) lazyMap.get(Contentlet.STYLE_PROPERTIES_KEY);
        assertNotNull(result);
        assertEquals("16px", result.get("fontSize"));
    }

    /** Renders more than the search result window without loading later batches up front. */
    @Test
    public void scrollRendersInBatches() throws Exception {
        final int total = 40_000;
        final int batchSize = 500;
        final String sort = "inode asc";
        final StringWriter output = new StringWriter();
        final AtomicInteger position = new AtomicInteger();
        final IndexContentletScroll cursor = mock(IndexContentletScroll.class);
        when(cursor.hasMoreResults()).thenAnswer(call -> position.get() <= total);
        when(cursor.getTotalHits()).thenReturn((long) total);
        when(cursor.nextBatch()).thenAnswer(call -> {
            final int start = position.getAndAdd(batchSize);
            if (start > 0) {
                assertTrue("A later batch was fetched before the template emitted any items",
                        output.getBuffer().length() > 0);
            }
            return IntStream.range(start, Math.min(start + batchSize, total))
                    .mapToObj(ContentToolTest::scrollHit).collect(Collectors.toList());
        });

        final ContentletAPI api = scrollAPI(cursor);
        // Recording every per-item service lookup would retain the render in the test double.
        try (var locator = mockStatic(APILocator.class, withSettings().stubOnly().defaultAnswer(CALLS_REAL_METHODS))) {
            locator.when(APILocator::getContentletAPI).thenReturn(api);
            renderScroll(SCROLL_INODES, SCROLL_QUERY, batchSize, sort, null, output);
        }

        final String expected = IntStream.range(0, total)
                .mapToObj(i -> "inode-" + i + "\n").collect(Collectors.joining());
        assertEquals(expected, output.toString());
        verify(api).createScrollQuery(anyString(), any(), anyBoolean(), eq(batchSize), eq(sort));
        verify(api, times(total / batchSize)).findContentlets(argThat(inodes -> inodes.size() == batchSize));
        verify(cursor).close();
    }

    /** Anonymous renders include live public content, not restricted content or drafts. */
    @Test
    public void scrollRespectsAnonymousRead() throws Exception {
        scrollContentType = new ContentTypeDataGen().host(defaultHost).nextPersisted();
        final ContentletDataGen data = new ContentletDataGen(scrollContentType.id()).host(defaultHost)
                .languageId(defaultLanguage.getId()).setPolicy(IndexPolicy.FORCE);
        final PermissionAPI permissions = APILocator.getPermissionAPI();
        final String anonymousRole = APILocator.getRoleAPI().loadCMSAnonymousRole().getId();
        permissions.save(new Permission(scrollContentType.getPermissionId(), anonymousRole,
                PermissionAPI.PERMISSION_READ, true), scrollContentType, user, false);
        final Contentlet visible = data.nextPersisted();
        final Contentlet draft = data.nextPersisted();
        final Contentlet restricted = data.nextPersisted();

        for (final Contentlet content : List.of(visible, draft, restricted)) {
            permissions.permissionIndividually(permissions.findParentPermissionable(content), content, user);
            final int read = content == restricted ? 0 : PermissionAPI.PERMISSION_READ;
            permissions.save(new Permission(content.getPermissionId(), anonymousRole, read, true),
                    content, user, false);
        }
        ContentletDataGen.publish(visible);
        ContentletDataGen.publish(restricted);

        final User anonymous = userAPI.getAnonymousUser();
        assertTrue(permissions.doesUserHavePermission(visible, PermissionAPI.PERMISSION_READ, anonymous, true));
        assertFalse(permissions.doesUserHavePermission(restricted, PermissionAPI.PERMISSION_READ, anonymous, true));

        final String query = "+contentType:" + scrollContentType.variable();
        final List<Contentlet> live = contentletAPI.search(query + " +live:true", 2, 0, "", user, false);
        assertTrue(live.stream().anyMatch(content -> restricted.getInode().equals(content.getInode())));

        // The class rule binds the system user on this thread, so render on an unscoped thread.
        final FutureTask<String> render = new FutureTask<>(() -> {
            final StringWriter output = new StringWriter();
            renderScroll(SCROLL_INODES, query, 1, "", null, output);
            return output.toString();
        });
        Thread.ofVirtual().start(render);
        try {
            assertEquals(visible.getInode() + "\n", render.get(30, TimeUnit.SECONDS));
        } finally {
            render.cancel(true);
        }
    }

    /** Breaking or dropping a sequence leaves no cursor from that render open. */
    @Test
    public void scrollClosesOnEarlyExit() throws Exception {
        final IndexContentletScroll cursor = mock(IndexContentletScroll.class);
        when(cursor.hasMoreResults()).thenReturn(true);
        when(cursor.getTotalHits()).thenReturn(3L);
        when(cursor.nextBatch()).thenReturn(List.of(scrollHit(0), scrollHit(1)), List.of(scrollHit(2)));
        final IndexContentletScroll unused = mock(IndexContentletScroll.class);
        final AtomicBoolean openedUnused = new AtomicBoolean();
        final ContentletAPI api = scrollAPI(cursor);
        when(api.createScrollQuery(argThat(query -> query != null && query.contains("Unused")),
                any(), anyBoolean(), anyInt(), eq("moddate desc"))).thenAnswer(call -> {
                    openedUnused.set(true);
                    return unused;
                });

        try (var locator = mockStatic(APILocator.class, CALLS_REAL_METHODS)) {
            locator.when(APILocator::getContentletAPI).thenReturn(api);
            final StringWriter first = new StringWriter();
            renderScroll(SCROLL_LOOP + "${item.inode}#break#end", SCROLL_QUERY, 2, "", null, first);
            assertEquals("inode-0", first.toString());
            verify(cursor).close();

            final StringWriter second = new StringWriter();
            renderScroll("#set($items = $dotcontent.scroll($query, $batchSize, $sort))"
                            + "#if($items)assigned#end", SCROLL_QUERY + "Unused", 2, "", null, second);
            assertEquals("assigned", second.toString());
            if (openedUnused.get()) {
                verify(unused).close();
            }
        }
    }

    /** A failed continuation aborts the render even after earlier items were written. */
    @Test
    public void scrollFailsOnLaterBatch() throws Exception {
        final IndexContentletScroll cursor = mock(IndexContentletScroll.class);
        final DotDataException searchFailure = new DotDataException("Unable to fetch the next batch");
        when(cursor.hasMoreResults()).thenReturn(true);
        when(cursor.getTotalHits()).thenReturn(3L);
        when(cursor.nextBatch()).thenReturn(List.of(scrollHit(0), scrollHit(1))).thenThrow(searchFailure);
        final ContentletAPI api = scrollAPI(cursor);
        final StringWriter output = new StringWriter();

        try (var locator = mockStatic(APILocator.class, CALLS_REAL_METHODS)) {
            locator.when(APILocator::getContentletAPI).thenReturn(api);
            final RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> renderScroll(SCROLL_INODES, SCROLL_QUERY, 2, "", null, output));
            assertTrue(Throwables.getCausalChain(failure).contains(searchFailure));
        }

        assertTrue("The first item should be written before the failure", output.toString().startsWith("inode-0\n"));
        verify(cursor).close();
    }

    /** Invalid batch sizes and historical renders fail before reaching search. */
    @Test
    public void scrollRejectsBeforeOpening() throws Exception {
        final ContentletAPI api = mock(ContentletAPI.class);
        try (var locator = mockStatic(APILocator.class, CALLS_REAL_METHODS)) {
            locator.when(APILocator::getContentletAPI).thenReturn(api);
            for (final int invalidSize : List.of(0, 1_001)) {
                assertThrows(MethodInvocationException.class, () -> renderScroll(SCROLL_INODES,
                        SCROLL_QUERY, invalidSize, "", null, new StringWriter()));
            }
            assertThrows(MethodInvocationException.class, () -> renderScroll(SCROLL_INODES,
                    SCROLL_QUERY, 1, "", Long.toString(System.currentTimeMillis()), new StringWriter()));
        }
        verifyNoInteractions(api);
    }

    /** Gives the render real Velocity and an anonymous request without starting a servlet. */
    private static void renderScroll(final String vtl, final String query, final int batchSize,
            final String sort, final String timeMachineDate, final StringWriter output) {
        final Context context = new VelocityContext();
        final ViewContext view = mock(ViewContext.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);
        when(view.getVelocityContext()).thenReturn(context);
        when(view.getRequest()).thenReturn(request);
        when(request.getParameter("host_id")).thenReturn(defaultHost.getInode());
        when(request.getParameter("language_id")).thenReturn(Long.toString(defaultLanguage.getId()));
        when(request.getSession()).thenReturn(session);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(session.getAttribute("tm_date")).thenReturn(timeMachineDate);

        final HttpServletRequestThreadLocal requests = HttpServletRequestThreadLocal.INSTANCE;
        final HttpServletRequest previous = requests.getRequest();
        try {
            requests.setRequest(request);
            final ContentTool tool = new ContentTool();
            tool.init(view);
            context.put("dotcontent", tool);
            context.put("query", query);
            context.put("batchSize", batchSize);
            context.put("sort", sort);
            VelocityUtil.getEngine().evaluate(context, output, "content scroll test", vtl);
        } finally {
            requests.setRequest(previous);
        }
    }

    /** Supplies deterministic hits at the search boundary without indexing 40,000 test records. */
    private static ContentletSearch scrollHit(final int i) {
        final String inode = "inode-" + i;
        return ImmutableContentletSearch.builder().inode(inode).identifier(inode).build();
    }

    /** Returns hydrated content in a different order from the search hits, as a database may. */
    private static ContentletAPI scrollAPI(final IndexContentletScroll cursor) throws Exception {
        final ContentletAPI api = mock(ContentletAPI.class);
        when(api.createScrollQuery(anyString(), any(), anyBoolean(), anyInt(), anyString())).thenReturn(cursor);
        when(api.findContentlets(anyList())).thenAnswer(call -> {
            final List<String> inodes = call.getArgument(0);
            return inodes.stream().sorted(Comparator.reverseOrder()).map(inode -> {
                final Contentlet content = new Contentlet();
                content.setInode(inode);
                content.setIdentifier(inode);
                content.setContentTypeId(defaultHost.getContentTypeId());
                return content;
            }).collect(Collectors.toList());
        });
        return api;
    }

    private ContentTool getContentToolWithPageContext(final long languageId, final Host host,
            final String pageId, final String containerId) {
        final ViewContext viewContext = mock(ViewContext.class);
        final Context velocityContext = mock(Context.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpSession session = mock(HttpSession.class);

        when(viewContext.getVelocityContext()).thenReturn(velocityContext);
        when(viewContext.getRequest()).thenReturn(request);
        when(request.getParameter("host_id")).thenReturn(host.getInode());
        when(request.getParameter("language_id")).thenReturn(String.valueOf(languageId));
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(request.getSession()).thenReturn(session);
        when(request.getParameter(com.dotmarketing.util.WebKeys.PAGE_MODE_PARAMETER))
                .thenReturn(PageMode.PREVIEW_MODE.name());
        when(session.getAttribute(com.dotmarketing.util.WebKeys.CMS_USER)).thenReturn(user);

        when(velocityContext.get("HTMLPAGE_IDENTIFIER")).thenReturn(pageId);
        when(velocityContext.get("CONTAINER_IDENTIFIER")).thenReturn(containerId);
        when(velocityContext.get("CONTAINER_UNIQUE_ID")).thenReturn("1");

        HttpServletRequestThreadLocal.INSTANCE.setRequest(request);

        final ContentTool contentTool = new ContentTool();
        contentTool.init(viewContext);
        return contentTool;
    }

}

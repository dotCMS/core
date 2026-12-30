package com.dotcms.rendering.velocity.viewtools.content;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.domain.NeutralSearchFixtures;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.IdentifierAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.VersionableAPI;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.cache.FieldsCache;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.util.PageMode;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Renders the same template over a raw {@link Contentlet}, what {@code $estool.esSearch} returns, and over the
 * {@link ContentMap} {@code $estool.search} returns for the same content, to check that a template moved from one
 * call to the other prints the same text. The engine uses dotCMS's secure introspector, as production does.
 */
public class ContentMapContentletParityTest {

    private static final String CONTENT_TYPE_INODE = "ct-inode";
    private static final String IMAGE_ID = "e483016d364032870f9041b635011723";

    private static final VelocityEngine ENGINE = NeutralSearchFixtures.newEngine(secureIntrospector());

    private MockedStatic<APILocator> apiLocator;
    private MockedStatic<FieldsCache> fieldsCache;
    private ContentletAPI contentletAPI;

    /**
     * Opens the static mocks a {@link ContentMap} needs to be built and read without a running dotCMS.
     */
    @Before
    public void setUp() {
        contentletAPI = mock(ContentletAPI.class);
        apiLocator = Mockito.mockStatic(APILocator.class);
        apiLocator.when(APILocator::getContentletAPI).thenReturn(contentletAPI);
        apiLocator.when(APILocator::getPermissionAPI).thenReturn(mock(PermissionAPI.class));
        fieldsCache = Mockito.mockStatic(FieldsCache.class);
        fieldsCache.when(() -> FieldsCache.getFieldsByStructureInode(anyString())).thenReturn(List.of(
                field("headline", Field.FieldType.TEXT),
                field("stringProperty", Field.FieldType.TEXT),
                field("contentTypeId", Field.FieldType.TEXT),
                field("count", Field.FieldType.TEXT),
                field("image", Field.FieldType.IMAGE),
                field("file", Field.FieldType.FILE),
                options(field("color", Field.FieldType.SELECT)),
                options(field("size", Field.FieldType.RADIO)),
                options(field("colors", Field.FieldType.MULTI_SELECT)),
                options(field("flags", Field.FieldType.CHECKBOX))));
        // A text field resolves to its stored value, as ContentletAPI.getFieldValue does for it
        when(contentletAPI.getFieldValue(any(Contentlet.class), any(Field.class))).thenAnswer(call ->
                ((Contentlet) call.getArgument(0)).getMap().get(((Field) call.getArgument(1)).getVelocityVarName()));
    }

    /**
     * Closes the static mocks.
     */
    @After
    public void tearDown() {
        fieldsCache.close();
        apiLocator.close();
    }

    /**
     * Method to test: {@link ContentMap#getStringProperty(String)}, {@link ContentMap#getLongProperty(String)},
     * {@link ContentMap#getBoolProperty(String)} and {@link ContentMap#getDateProperty(String)}
     * When: a template written for {@code $estool.esSearch} reads typed values with the content's own methods
     * Should: print on a content map what it printed on the content, including an image field's stored identifier
     */
    @Test
    public void typedPropertyCalls_printTheSameOnAContentMapAsOnTheContent() {
        final String vtl = "[$c.getStringProperty(\"headline\")]"
                + "[$c.getStringProperty(\"image\")]"
                + "[$c.getLongProperty(\"count\")]"
                + "[$c.getBoolProperty(\"featured\")]"
                + "[$c.getDateProperty(\"modDate\")]"
                + "[$c.getStringProperty(\"identifier\")]";
        final Contentlet content = blog();

        final String onContent = render(vtl, content);

        assertEquals("[Hello][" + IMAGE_ID + "][42][true][" + content.getModDate() + "][blog-id]", onContent);
        assertEquals(onContent, render(vtl, contentMap(content)));
    }

    /**
     * Method to test: {@link ContentMap#getIdentifier()}, {@link ContentMap#getInode()},
     * {@link ContentMap#getLanguageId()} and {@link ContentMap#getModDate()}
     * When: a template calls the content's getters explicitly, or reads them as properties
     * Should: print the same on a content map as on the content, both ways
     */
    @Test
    public void reservedPropertyGetters_printTheSameOnAContentMapAsOnTheContent() {
        final String vtl = "[$c.getIdentifier()][$c.identifier][$c.getInode()][$c.inode]"
                + "[$c.getLanguageId()][$c.languageId][$c.getModDate()][$c.modDate]";
        final Contentlet content = blog();

        final String onContent = render(vtl, content);

        assertEquals("[blog-id][blog-id][blog-inode][blog-inode][1][1]["
                + content.getModDate() + "][" + content.getModDate() + "]", onContent);
        assertEquals(onContent, render(vtl, contentMap(content)));
    }

    /**
     * Method to test: Velocity's resolution of {@code $c.name} on {@link ContentMap}
     * When: the content type has fields named like the new methods ({@code stringProperty}) and like a content
     *       getter that was deliberately not added ({@code contentTypeId})
     * Should: still print each field's own value, as before the methods were added: a method that takes an argument
     *         is never chosen for {@code $c.name}
     */
    @Test
    public void fieldsNamedLikeContentMethods_keepResolvingToTheField() {
        final String vtl = "[$c.stringProperty][$c.contentTypeId]";

        assertEquals("[field value][3]", render(vtl, contentMap(blog())));
    }

    /**
     * Method to test: {@link ContentMap#get(String)}
     * When: a template prints an image field as a property, the case the content map resolves into an object
     * Should: not be changed by the delegating methods: the content still prints the stored identifier and the
     *         content map still hands out the resolved field (here {@code null}, as no asset is found)
     */
    @Test
    public void resolvedFields_areNotChangedByTheDelegatingMethods() {
        final Contentlet content = blog();

        assertEquals("[" + IMAGE_ID + "]", render("[$c.image]", content));
        assertEquals("[]", render("[$!c.image]", contentMap(content)));
    }

    /**
     * Method to test: {@link BinaryMap#toString()} for the asset an image field points to
     * When: a template prints an image field that points to a dotAsset, alone or inside a link
     * Should: print the identifier the field stores, as the content does, while the content map still hands out the
     *         resolved asset for {@code $c.image.shortyUrl} and the rest
     */
    @Test
    public void imageFieldPointingToADotAsset_printsTheStoredIdentifier() throws Exception {
        final Contentlet asset = assetFound(IMAGE_ID);
        when(asset.isDotAsset()).thenReturn(true);
        final ContentType dotAssetType = mock(ContentType.class);
        when(dotAssetType.fieldMap()).thenReturn(Map.of("asset",
                mock(com.dotcms.contenttype.model.field.Field.class)));
        when(asset.getContentType()).thenReturn(dotAssetType);
        final String vtl = "[$c.image][/dA/$c.image][$c.getStringProperty(\"image\")]";
        final Contentlet content = blog();
        final ContentMap contentMap = contentMap(content);

        final String onContent = render(vtl, content);

        assertEquals("[" + IMAGE_ID + "][/dA/" + IMAGE_ID + "][" + IMAGE_ID + "]", onContent);
        assertEquals(onContent, render(vtl, contentMap));
        assertTrue("The content map still resolves the asset", contentMap.get("image") instanceof BinaryMap);
    }

    /**
     * Method to test: {@link FileAssetMap#toString()} for the file asset a file field points to
     * When: a template prints a file field that points to a file asset
     * Should: print the identifier the field stores, as the content does, while the content map still hands out the
     *         resolved file asset
     */
    @Test
    public void fileFieldPointingToAFileAsset_printsTheStoredIdentifier() throws Exception {
        final String fileId = "f00dfeed";
        final Contentlet asset = assetFound(fileId);
        when(asset.isFileAsset()).thenReturn(true);
        final FileAssetAPI fileAssetAPI = mock(FileAssetAPI.class);
        apiLocator.when(APILocator::getFileAssetAPI).thenReturn(fileAssetAPI);
        when(fileAssetAPI.fromContentlet(asset)).thenReturn(mock(FileAsset.class));
        when(fileAssetAPI.fromFileAsset(any(FileAsset.class))).thenAnswer(call -> new FileAssetMap());
        final Contentlet content = blog();
        content.getMap().put("file", fileId);
        final ContentMap contentMap = contentMap(content);

        final String onContent = render("[$c.file][/dA/$c.file]", content);

        assertEquals("[" + fileId + "][/dA/" + fileId + "]", onContent);
        assertEquals(onContent, render("[$c.file][/dA/$c.file]", contentMap));
        assertTrue("The content map still resolves the file asset", contentMap.get("file") instanceof FileAssetMap);
    }

    /**
     * Method to test: {@link ContentMap#get(String)} on select, radio, multi-select and checkbox fields
     * When: a template reads option fields from a content map
     * Should: keep resolving them to their option helpers and leave a comparison with the stored value as it is
     *         today (no match). Printing these fields as the stored value would change what existing
     *         {@code $dotcontent} templates render, so this gap stays documented rather than closed
     */
    @Test
    public void optionFields_keepTheirResolvedHelpers() {
        final ContentMap contentMap = contentMap(blog());

        assertEquals("[blue][s][[red, blue]][[a, b]]",
                render("[$c.color.selectValue][$c.size.selectValue][$c.colors.selectedValues][$c.flags.selectedValues]",
                        contentMap));
        assertEquals("", render("#if($c.color == \"blue\")[blue selected]#end", contentMap));
        assertEquals("[blue selected]",
                render("#if($c.contentObject.getStringProperty(\"color\") == \"blue\")[blue selected]#end",
                        contentMap));
    }

    /**
     * Method to test: {@link FileAssetMap#toString()}
     * When: a file asset map is printed or logged outside an image or file field
     * Should: print a short description with the content type, identifier, inode and title, not every property
     */
    @Test
    public void fileAssetMap_printsAShortDescriptionOutsideAField() throws Exception {
        apiLocator.when(APILocator::getFileAssetAPI).thenReturn(mock(FileAssetAPI.class));
        final FileAssetMap file = new FileAssetMap();
        file.setContentTypeId("type-1");
        file.setIdentifier("id-1");
        file.setInode("inode-1");
        file.setTitle("Logo");

        final String printed = file.toString();

        assertTrue(printed, printed.endsWith("[contentType=type-1,identifier=id-1,inode=inode-1,title=Logo]"));
        assertEquals("id-1", new FileAssetMap().printingStoredValue("id-1").toString());
    }

    /**
     * Mocks the lookups that lead an image or file field from the identifier it stores to the live version of
     * the asset, and returns that asset.
     *
     * @param assetId the identifier the field stores
     * @return the asset, for the test to say what kind it is
     */
    private Contentlet assetFound(final String assetId) throws Exception {
        final IdentifierAPI identifierAPI = mock(IdentifierAPI.class);
        final Identifier identifier = new Identifier();
        identifier.setId(assetId);
        when(identifierAPI.find(assetId)).thenReturn(identifier);
        apiLocator.when(APILocator::getIdentifierAPI).thenReturn(identifierAPI);
        final ContentletVersionInfo versionInfo = new ContentletVersionInfo();
        versionInfo.setLiveInode("asset-inode");
        final VersionableAPI versionableAPI = mock(VersionableAPI.class);
        when(versionableAPI.getContentletVersionInfo(eq(assetId), anyLong())).thenReturn(Optional.of(versionInfo));
        apiLocator.when(APILocator::getVersionableAPI).thenReturn(versionableAPI);
        apiLocator.when(APILocator::getUserAPI).thenReturn(mock(UserAPI.class));
        final Contentlet asset = mock(Contentlet.class);
        when(asset.getInode()).thenReturn("asset-inode");
        when(asset.getIdentifier()).thenReturn(assetId);
        when(contentletAPI.find(eq("asset-inode"), any(), eq(true))).thenReturn(asset);
        return asset;
    }

    /**
     * @return a blog post, as the index returns it, with the stored values the tests print
     */
    private static Contentlet blog() {
        final Contentlet content = new Contentlet();
        content.setIdentifier("blog-id");
        content.setInode("blog-inode");
        content.setLanguageId(1L);
        content.setModDate(new Timestamp(1_700_000_000_000L));
        final Map<String, Object> map = content.getMap();
        map.put("headline", "Hello");
        map.put("stringProperty", "field value");
        map.put("contentTypeId", "3");
        map.put("count", 42L);
        map.put("featured", true);
        map.put("image", IMAGE_ID);
        map.put("color", "blue");
        map.put("size", "s");
        map.put("colors", "red,blue");
        map.put("flags", "a,b");
        return content;
    }

    /**
     * @return the content map {@code $estool.search} would hand the template for {@code content}
     */
    private static ContentMap contentMap(final Contentlet content) {
        final Contentlet typed = Mockito.spy(content);
        when(typed.getStructureInode()).thenReturn(CONTENT_TYPE_INODE);
        return new ContentMap(typed, null, PageMode.LIVE, null, new VelocityContext());
    }

    /**
     * @return a legacy field definition with the given variable name and type
     */
    private static Field field(final String variable, final Field.FieldType type) {
        final Field field = new Field();
        field.setVelocityVarName(variable);
        field.setFieldType(type.toString());
        field.setInode("field-" + variable);
        return field;
    }

    /**
     * Gives an option field a list of choices, as the content type editor stores it.
     *
     * @return the same field
     */
    private static Field options(final Field field) {
        field.setValues("Red|red\r\nBlue|blue");
        return field;
    }

    /**
     * Renders {@code vtl} with {@code item} bound to {@code $c}.
     */
    private static String render(final String vtl, final Object item) {
        return NeutralSearchFixtures.render(ENGINE, "parity-test", vtl, Map.of("c", item));
    }

    /**
     * @return engine settings that install the introspector production templates run under
     */
    private static Properties secureIntrospector() {
        final Properties props = new Properties();
        props.setProperty("runtime.introspector.uberspect",
                "org.apache.velocity.util.introspection.SecureUberspector");
        return props;
    }
}

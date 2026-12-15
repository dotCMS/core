package com.dotcms.rendering.velocity.viewtools.content;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.domain.NeutralSearchFixtures;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.cache.FieldsCache;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.util.PageMode;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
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
                field("image", Field.FieldType.IMAGE)));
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

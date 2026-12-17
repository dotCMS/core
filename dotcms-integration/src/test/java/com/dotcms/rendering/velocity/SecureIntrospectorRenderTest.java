package com.dotcms.rendering.velocity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.dotcms.business.SystemTable;
import com.dotcms.datagen.ContainerDataGen;
import com.dotcms.datagen.TestDataUtils;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FieldDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotmarketing.portlets.workflows.actionlet.MoveContentActionlet;
import com.dotcms.datagen.WorkflowStepDataGen;
import com.dotcms.datagen.WorkflowDataGen;
import com.dotcms.datagen.WorkflowActionDataGen;
import com.dotcms.datagen.WorkflowActionClassDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.ai.util.VelocityContextFactory;
import com.dotcms.contenttype.model.field.DateTimeField;
import com.dotcms.contenttype.model.field.KeyValueField;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.rendering.velocity.services.VelocityResourceKey;
import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotcms.rendering.velocity.viewtools.WorkflowTool;
import com.dotcms.rendering.velocity.viewtools.content.BinaryMap;
import com.dotcms.rendering.velocity.viewtools.content.ContentMap;
import com.dotcms.rendering.velocity.viewtools.content.LazyLoaderContentMap;
import com.dotmarketing.portlets.fileassets.business.FileAssetAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UUIDGenerator;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.FactoryLocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.portlets.workflows.actionlet.BatchAction;
import com.dotmarketing.portlets.workflows.actionlet.SaveContentActionlet;
import com.dotmarketing.portlets.workflows.actionlet.WorkFlowActionlet;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import com.dotcms.contenttype.model.field.JSONField;
import com.dotcms.datagen.FieldVariableDataGen;
import java.util.concurrent.ConcurrentMap;
import com.dotmarketing.portlets.workflows.model.WorkflowAction;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClass;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowActionletParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowHistory;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.portlets.workflows.model.WorkflowTask;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.transform.strategy.RenderFieldStrategy;
import com.dotmarketing.portlets.templates.model.Template;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.servlet.ServletRequest;
import javax.servlet.ServletRequestWrapper;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpSession;
import javax.servlet.http.Part;
import org.apache.commons.io.FileUtils;
import org.apache.velocity.context.Context;
import org.apache.velocity.tools.generic.MathTool;
import org.apache.velocity.tools.generic.SortTool;
import org.apache.velocity.tools.view.context.ViewContext;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.Mockito;

/**
 * Render-time counterpart of {@code SecureIntrospectorImplTest}: verifies that the Velocity
 * engine actually applies the restricted-class coverage when merging a template. A template
 * that receives a {@link File} or {@link Path} through the context must not be able to resolve
 * file-system methods on it, so the introspector guard is proven to be wired into the engine,
 * not just correct in isolation.
 */
public class SecureIntrospectorRenderTest {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Control: an ordinary value method still resolves, confirming the engine renders normally
     * and the assertions below are about the guard, not a broken setup.
     */
    @Test
    public void ordinary_value_methods_still_render() throws Exception {
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("greeting", "Hello World");
        assertEquals("HELLO WORLD", VelocityUtil.eval("$greeting.toUpperCase()", ctx).trim());
    }

    /**
     * A template that gets hold of the company, here through {@code $UtilMethods}, which every context carries,
     * must not read its key in any form, while the company's other values still render.
     */
    @Test
    public void company_key_does_not_render() throws Exception {
        final Company company = APILocator.getCompanyAPI().getDefaultCompany();
        assertTrue("the default company holds a key", company.getKey() != null);

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("math", new MathTool());
        ctx.put("sorter", new SortTool());
        final String rendered = VelocityUtil.eval("#set($c = $UtilMethods.getDefaultCompany())"
                + "#set($m = $UtilMethods.toMap($c))"
                + "#set($probe = {'key': 'rO0AB'})"
                + "[$!c.key][$!c.getKey()][$!c.keyObj][$!m.key][$!m.get('key')]"
                + "[$!math.getTotal([$c], 'key.bytes[0]')][$!sorter.sort([$c, $probe], 'key')]"
                + "[$!c.emailAddress]", ctx).trim();

        // Compared without printing the output, so a failure does not write a key to the build log
        assertTrue("the template must not read the key",
                ("[][][][][][][][" + company.getEmailAddress() + "]").equals(rendered));
    }

    /**
     * A {@link File} in the context must not expose its file-system path to a template: the
     * denied method does not resolve, so the real path never appears in the rendered output.
     */
    @Test
    public void file_methods_do_not_resolve_at_render_time() throws Exception {
        final File secret = File.createTempFile("dotcms-introspector-render", ".txt");
        secret.deleteOnExit();
        final String realPath = secret.getCanonicalPath();

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("file", secret);

        final String rendered = VelocityUtil.eval("[$file.getCanonicalPath()]", ctx);
        assertFalse("File path must not be reachable from a template; rendered: " + rendered,
                rendered.contains(realPath));
    }

    /**
     * A concrete platform {@link Path} implementation (e.g. the JDK's internal Path type) must
     * also be blocked — this is the case only the hierarchy-aware check covers.
     */
    @Test
    public void concrete_path_methods_do_not_resolve_at_render_time() throws Exception {
        final File secret = File.createTempFile("dotcms-introspector-render-path", ".txt");
        secret.deleteOnExit();
        final String realPath = secret.getCanonicalPath();
        final Path path = Paths.get(realPath);
        // Guard the premise: this is a concrete platform implementation, not the Path interface.
        Assert.assertNotEquals(Path.class, path.getClass());

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("path", path);

        final String rendered = VelocityUtil.eval("[$path.toString()][$path.toFile()]", ctx);
        assertFalse("Concrete Path methods must not be reachable from a template; rendered: "
                + rendered, rendered.contains(realPath));
    }

    /**
     * A template cannot unwrap {@code $request} or {@code $response} to reach the object the
     * dotCMS wrapper delegates to, with either method or property syntax.
     */
    @Test
    public void template_cannot_unwrap_request_or_response() throws Exception {
        final HttpServletRequest request = containerRequest();
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        final String rendered = VelocityUtil.eval(
                "#if($request.getRequest())reached#{else}refused#end"
                        + "|#if($request.request)reached#{else}refused#end"
                        + "|#if($response.getResponse())reached#{else}refused#end", ctx);

        assertEquals("refused|refused|refused", rendered.trim());
    }

    /**
     * Writes made after unwrapping {@code $request} never reach the request or session underneath,
     * neither for an ordinary key nor for one only dotCMS may set.
     */
    @Test
    public void unwrapped_request_writes_do_not_reach_the_container() throws Exception {
        final HttpServletRequest request = containerRequest();
        final HttpSession session = request.getSession();
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        VelocityUtil.eval("$request.getRequest().setAttribute('unwrapRequestMarker', 'set')"
                + "$request.getRequest().getSession().setAttribute('unwrapSessionMarker', 'set')"
                + "$request.getRequest().getSession().setAttribute('" + WebKeys.USER_ID + "', 'someone')"
                + "$request.getRequest().setAttribute('" + WebKeys.USER + "', 'someone')", ctx);

        assertNull(request.getAttribute("unwrapRequestMarker"));
        assertNull(session.getAttribute("unwrapSessionMarker"));
        assertNull(session.getAttribute(WebKeys.USER_ID));
        assertNull(request.getAttribute(WebKeys.USER));
    }

    /**
     * Regression: the wrapped session still reads and writes an ordinary key, and the write lands
     * in the real session.
     */
    @Test
    public void wrapped_session_still_reads_and_writes_allowed_keys() throws Exception {
        final HttpServletRequest request = containerRequest();
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        final String rendered = VelocityUtil.eval(
                "$request.getSession().setAttribute('wrappedSessionKey', 'wrappedValue')"
                        + "$request.getSession().getAttribute('wrappedSessionKey')", ctx);

        assertEquals("wrappedValue", rendered.trim());
        assertEquals("wrappedValue", request.getSession().getAttribute("wrappedSessionKey"));
    }

    /**
     * Regression: the wrapped request and session still refuse a key only dotCMS may set.
     */
    @Test
    public void wrapped_request_and_session_still_refuse_reserved_keys() throws Exception {
        final HttpServletRequest request = containerRequest();
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        VelocityUtil.eval("$request.getSession().setAttribute('" + WebKeys.USER_ID + "', 'someone')"
                + "$request.setAttribute('" + WebKeys.USER + "', 'someone')", ctx);

        assertNull(request.getSession().getAttribute(WebKeys.USER_ID));
        assertNull(request.getAttribute(WebKeys.USER));
    }

    /**
     * Regression: Java code still unwraps the request a template sees. A RequestDispatcher include
     * or forward walks the wrapper chain through {@link ServletRequestWrapper#getRequest()} the same
     * way {@link ServletRequestWrapper#isWrapperFor(ServletRequest)} does, so both must still reach
     * the request underneath.
     */
    @Test
    public void java_code_still_unwraps_the_template_request() throws Exception {
        final HttpServletRequest request = containerRequest();
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        final ServletRequestWrapper templateRequest = (ServletRequestWrapper) ctx.get("request");
        assertSame(request, templateRequest.getRequest());
        assertTrue(templateRequest.isWrapperFor(request));
    }

    /**
     * Regression: templates still read the request's parameter map through the wrapper, by key and
     * by iterating its keys. That the container's own map class stays readable is covered by
     * {@code SecureIntrospectorImplTest}, since Tomcat's classes are not on this module's classpath.
     */
    @Test
    public void parameter_map_still_renders() throws Exception {
        final Map<String, String[]> parameters = new HashMap<>();
        parameters.put("q", new String[] {"dotcms"});
        final HttpServletRequest request = new HttpServletRequestWrapper(containerRequest()) {
            @Override
            public Map<String, String[]> getParameterMap() {
                return parameters;
            }
        };
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        final String rendered = VelocityUtil.eval("$request.getParameterMap().get('q').get(0)"
                + "|#foreach($key in $request.getParameterMap().keySet())$key#end", ctx);

        assertEquals("dotcms|q", rendered.trim());
    }

    /**
     * Template code that holds the content object the content API hands out cannot change it: not
     * with a setter, a property assignment, the field map or a binary lookup. The next reader still
     * sees the saved values.
     */
    @Test
    public void template_cannot_change_a_content_object() throws Exception {
        final Contentlet saved = newContent();
        final Contentlet content = findContent(saved.getInode());
        // The premise: the content API hands every caller the same instance.
        assertSame(content, findContent(saved.getInode()));
        final String modUser = content.getModUser();
        final String title = content.getTitle();

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        VelocityUtil.eval("$c.setModUser('someone-else')"
                + "#set($c.modUser = 'someone-else')"
                + "$c.map.put('modUser', 'someone-else')"
                + "$c.getMap().put('modUser', 'someone-else')"
                + "$c.setProperty('title', 'changed-title')"
                + "$c.setStringProperty('title', 'changed-title')"
                + "$c.getMap().remove('title')"
                + "$c.getBinary('title')"
                + "$c.getBinary('modUser')", ctx);

        final Contentlet reread = findContent(saved.getInode());
        assertEquals(modUser, reread.getModUser());
        assertEquals(title, reread.getStringProperty("title"));
    }

    /**
     * Template code that holds the live container the versionable API hands out, as
     * {@code $webapi.getLiveFileAsset} does, cannot change the code the container renders.
     */
    @Test
    public void template_cannot_change_a_container_object() throws Exception {
        final Container saved = new ContainerDataGen().preLoop("ORIGINAL-PRE").code("ORIGINAL-CODE")
                .postLoop("ORIGINAL-POST").nextPersisted();
        ContainerDataGen.publish(saved);
        final Container container = (Container) findLive(saved.getIdentifier());
        assertSame(container, findLive(saved.getIdentifier()));

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("con", container);
        VelocityUtil.eval("$con.setPreLoop('CHANGED')$con.setCode('CHANGED')$con.setPostLoop('CHANGED')"
                + "#set($con.preLoop = 'CHANGED')$con.setModUser('someone-else')", ctx);

        final Container reread = (Container) findLive(saved.getIdentifier());
        assertEquals("ORIGINAL-PRE", reread.getPreLoop());
        assertEquals("ORIGINAL-CODE", reread.getCode());
        assertEquals("ORIGINAL-POST", reread.getPostLoop());
        assertEquals(saved.getModUser(), reread.getModUser());
    }

    /**
     * Template code that holds the live template object cannot change the body it renders.
     */
    @Test
    public void template_cannot_change_a_template_object() throws Exception {
        final Template saved = new TemplateDataGen().body("ORIGINAL-BODY").nextPersisted();
        TemplateDataGen.publish(saved);
        final Template template = (Template) findLive(saved.getIdentifier());
        assertSame(template, findLive(saved.getIdentifier()));
        final String drawedBody = template.getDrawedBody();
        final String headCode = template.getHeadCode();

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("t", template);
        VelocityUtil.eval("$t.setBody('CHANGED')$t.setDrawedBody('CHANGED')$t.setHeadCode('CHANGED')"
                + "#set($t.body = 'CHANGED')$t.setModUser('someone-else')", ctx);

        final Template reread = (Template) findLive(saved.getIdentifier());
        assertEquals("ORIGINAL-BODY", reread.getBody());
        assertEquals(drawedBody, reread.getDrawedBody());
        assertEquals(headCode, reread.getHeadCode());
        assertEquals(saved.getModUser(), reread.getModUser());
    }

    /**
     * Regression: a render for a back-end user without the Scripting Developer role still reads the
     * content object's values, by property, by getter and through its field map.
     */
    @Test
    public void template_still_reads_a_content_object() throws Exception {
        final Contentlet saved = newContent();
        final Contentlet content = findContent(saved.getInode());
        final User viewer = new UserDataGen().nextPersisted();
        final HttpServletRequest request = containerRequest();
        request.setAttribute(WebKeys.USER, viewer);

        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());
        ctx.put("c", content);
        final String rendered = VelocityUtil.eval(
                "[$c.title][$c.getTitle()][$c.map.title][$c.getMap().get('title')][$c.modUser]"
                        + "#set($m = $c.map)#set($ignored = $m.put('note', 'local'))[$m.get('note')]", ctx);

        final String title = content.getTitle();
        assertEquals("[" + title + "][" + title + "][" + title + "][" + title + "]["
                + content.getModUser() + "][local]", rendered.trim());
        assertNull("a local change to the map stays local", findContent(saved.getInode()).get("note"));
    }

    /**
     * Template code cannot change a mutable value a model object holds, a date or a map or list nested in its
     * field map, through any read: the field map, {@code get}, the typed field getters or a date property. What it
     * reads is its own copy, which it may still change locally.
     */
    @Test
    public void template_cannot_change_values_a_model_object_holds() throws Exception {
        final Date modDate = new Date(1_000_000L);
        final Map<String, Object> keyValue = new LinkedHashMap<>();
        keyValue.put("k", "original");
        keyValue.put("list", new ArrayList<>(List.of("original")));
        final Contentlet content = new Contentlet();
        content.setModDate(modDate);
        content.getMap().put("kv", keyValue);
        content.setDisabledWysiwyg(new ArrayList<>(List.of("original")));
        final Identifier identifier = new Identifier();
        final Date createDate = new Date(2_000_000L);
        identifier.setCreateDate(createDate);

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        ctx.put("id", identifier);
        final String rendered = VelocityUtil.eval("$c.modDate.setTime(0)"
                + "$c.getModDate().setTime(0)"
                + "$c.getDateProperty('modDate').setTime(0)"
                + "$c.map.modDate.setTime(0)"
                + "$c.get('kv').put('k', 'changed')"
                + "$c.getKeyValueProperty('kv').put('k', 'changed')"
                + "$c.map.kv.put('k', 'changed')"
                + "$c.getMap().get('kv').get('list').add('changed')"
                + "$c.get('kv').list.clear()"
                + "$c.disabledWysiwyg.add('changed')"
                + "$id.createDate.setTime(0)"
                + "#set($local = $c.get('kv'))#if($local.put('k', 'local'))#end|$local.k", ctx);

        assertTrue("a template still changes its own copy; rendered: " + rendered, rendered.trim().endsWith("|local"));
        assertEquals(1_000_000L, content.getModDate().getTime());
        assertSame(modDate, content.getModDate());
        assertEquals("original", keyValue.get("k"));
        assertEquals(List.of("original"), keyValue.get("list"));
        assertEquals(List.of("original"), content.getDisabledWysiwyg());
        assertEquals(2_000_000L, identifier.getCreateDate().getTime());
    }

    /**
     * Reading a content object's field map, which is a map bound to its content object that marks the content as
     * changed when a value is replaced, returns a plain copy: copying the date and list it holds does not mark the
     * stored content as changed, and changing the copy does not reach it.
     */
    @Test
    public void reading_the_field_map_does_not_mark_the_content_changed() throws Exception {
        final Date modDate = new Date(1_000_000L);
        final List<String> list = new ArrayList<>(List.of("original"));
        final Contentlet content = new Contentlet();
        content.setModDate(modDate);
        content.getMap().put("list", list);
        content.getMap().put("title", "original");
        content.markAsReindexed();

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        VelocityUtil.eval("#set($m = $c.map)#set($m2 = $c.getMap())"
                + "#if($m.put('title', 'local'))#end#if($m2.list.add('local'))#end", ctx);

        final Object copy = ctx.get("m");
        assertFalse("copy: " + copy.getClass(), copy instanceof Contentlet.ContentletHashMap);
        assertFalse("copy: " + ctx.get("m2").getClass(), ctx.get("m2") instanceof Contentlet.ContentletHashMap);
        assertEquals("local", ((Map<?, ?>) copy).get("title"));
        assertFalse(content.needsReindex());
        assertEquals("original", content.get("title"));
        assertSame(list, content.get("list"));
        assertEquals(List.of("original"), list);
        assertSame(modDate, content.getModDate());
    }

    /**
     * What a template reads from a model object's typed array, sorted map, sorted set or linked list is a copy that
     * keeps the original's class, so the class's own methods ({@code firstKey}, {@code first}, {@code peek}) and the
     * sorted order still render. An array whose elements are copied to a class its type cannot hold, such as a
     * {@link ConcurrentHashMap}, is read as an array of objects instead of failing the read.
     */
    @Test
    public void template_reads_typed_arrays_and_sorted_values_a_model_object_holds() throws Exception {
        final TreeMap<String, String> sorted = new TreeMap<>(Map.of("b", "2", "a", "1"));
        final ConcurrentHashMap<String, String> concurrent = new ConcurrentHashMap<>(Map.of("k", "original"));
        final Contentlet content = new Contentlet();
        content.getMap().put("sorted", sorted);
        content.getMap().put("sortedSet", new TreeSet<>(List.of("y", "x")));
        content.getMap().put("queue", new LinkedList<>(List.of("p", "q")));
        content.getMap().put("sortedArray", new TreeMap[] {sorted});
        content.getMap().put("concurrentArray", new ConcurrentHashMap[] {concurrent});
        content.getMap().put("nested", new String[][] {{"s"}});

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        final String rendered = VelocityUtil.eval("[$c.get('sorted').firstKey()][$c.get('sortedSet').first()]"
                + "[$c.get('queue').peek()][$c.get('sortedArray').get(0).firstKey()][$c.get('sortedArray').get(0)]"
                + "[$c.get('concurrentArray').get(0).k][$c.get('nested').get(0).get(0)]"
                + "#set($sortedCopy = $c.get('sortedArray'))#set($concurrentCopy = $c.get('concurrentArray'))", ctx);

        assertEquals("[a][x][p][a][{a=1, b=2}][original][s]", rendered.trim());
        final Object sortedCopy = ctx.get("sortedCopy");
        assertTrue("copy: " + sortedCopy, sortedCopy instanceof TreeMap[]);
        assertNotSame(sorted, ((TreeMap<?, ?>[]) sortedCopy)[0]);
        final Object concurrentCopy = ctx.get("concurrentCopy");
        assertEquals(Object[].class, concurrentCopy.getClass());
        assertEquals(Map.of("k", "original"), ((Object[]) concurrentCopy)[0]);
        assertNotSame(concurrent, ((Object[]) concurrentCopy)[0]);
    }

    /**
     * Template code cannot change an array a model object holds, including an array of numbers, nor a sorted map or
     * set reached through one.
     */
    @Test
    public void template_cannot_change_arrays_a_model_object_holds() throws Exception {
        final int[] numbers = {1, 2};
        final String[] names = {"original"};
        final TreeMap<String, String> sorted = new TreeMap<>(Map.of("a", "1"));
        final TreeSet<String> sortedSet = new TreeSet<>(List.of("x"));
        final Contentlet content = new Contentlet();
        content.getMap().put("numbers", numbers);
        content.getMap().put("names", names);
        content.getMap().put("sortedArray", new TreeMap[] {sorted});
        content.getMap().put("sortedSet", sortedSet);

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        VelocityUtil.eval("#if($c.get('numbers').set(0, 9))#end#if($c.get('names').set(0, 'changed'))#end"
                + "#if($c.get('sortedArray').get(0).put('a', 'changed'))#end"
                + "#if($c.get('sortedSet').add('changed'))#end", ctx);

        assertEquals(1, numbers[0]);
        assertEquals("original", names[0]);
        assertEquals(Map.of("a", "1"), sorted);
        assertEquals(Set.of("x"), sortedSet);
    }

    /**
     * An array a model object's value holds twice is copied once: both places in the copy hold the same copied array,
     * of the original's type, and an outer array of that type keeps its type too. An array of objects that holds
     * itself is copied as an array that holds its copy. An array of a primitive type held twice is also copied once.
     */
    @Test
    public void array_held_twice_is_copied_once_with_its_type() throws Exception {
        final String[] row = {"s"};
        final Contentlet content = new Contentlet();
        content.getMap().put("grid", new String[][] {row, row});
        content.getMap().put("rows", new ArrayList<>(List.of(row, row)));
        final Object[] loop = new Object[1];
        loop[0] = loop;
        content.getMap().put("loop", loop);
        final int[] numbers = {1};
        content.getMap().put("numbers", new ArrayList<>(List.of(numbers, numbers)));

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        VelocityUtil.eval("#set($grid = $c.get('grid'))#set($rows = $c.get('rows'))"
                + "#set($loop = $c.get('loop'))#set($numbers = $c.get('numbers'))", ctx);

        final Object grid = ctx.get("grid");
        assertTrue("copy: " + grid, grid instanceof String[][]);
        assertNotSame(row, ((String[][]) grid)[0]);
        assertSame(((String[][]) grid)[0], ((String[][]) grid)[1]);
        final List<?> rows = (List<?>) ctx.get("rows");
        assertTrue("copy: " + rows.get(0), rows.get(0) instanceof String[]);
        assertNotSame(row, rows.get(0));
        assertSame(rows.get(0), rows.get(1));
        final Object[] loopCopy = (Object[]) ctx.get("loop");
        assertNotSame(loop, loopCopy);
        assertSame(loopCopy, loopCopy[0]);
        final List<?> numbersCopy = (List<?>) ctx.get("numbers");
        assertTrue("copy: " + numbersCopy.get(0), numbersCopy.get(0) instanceof int[]);
        assertNotSame(numbers, numbersCopy.get(0));
        assertSame(numbersCopy.get(0), numbersCopy.get(1));
    }

    /**
     * With the switch on, template code changes model objects as it did before.
     */
    @Test
    public void switch_lets_template_change_a_content_object() throws Exception {
        final Contentlet content = new Contentlet();
        content.setModUser("before");
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);

        Config.setProperty(FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS, true);
        try {
            VelocityUtil.eval("$c.setModUser('after')$c.map.put('note', 'set')", ctx);
        } finally {
            Config.setProperty(FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS, false);
        }

        assertEquals("after", content.getModUser());
        assertEquals("set", content.get("note"));
    }

    /**
     * A change to the switch made at runtime, here through the system table, applies to the next render without a
     * restart, in both directions.
     */
    @Test
    public void switch_change_at_runtime_applies_to_the_next_render() throws Exception {
        final Contentlet content = new Contentlet();
        content.setModUser("before");
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("c", content);
        final SystemTable systemTable = APILocator.getSystemAPI().getSystemTable();

        try {
            VelocityUtil.eval("$c.setModUser('refused')", ctx);
            assertEquals("before", content.getModUser());

            systemTable.set(FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS, "true");
            VelocityUtil.eval("$c.setModUser('allowed')", ctx);
            assertEquals("allowed", content.getModUser());

            systemTable.delete(FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS);
            VelocityUtil.eval("$c.setModUser('refused-again')", ctx);
            assertEquals("allowed", content.getModUser());
        } finally {
            systemTable.delete(FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS);
        }
    }

    /**
     * Template code may change the one object an open {@link TemplateEditableObject} scope names, and only that
     * instance; the innermost scope wins, closing it restores the one before, and no scope outlives its block, even
     * when the block throws.
     */
    @Test
    public void editable_scope_allows_only_the_named_object() throws Exception {
        final Contentlet outer = new Contentlet();
        final Contentlet inner = new Contentlet();
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("outer", outer);
        ctx.put("inner", inner);
        final String change = "$outer.setModUser('changed')$inner.setModUser('changed')";

        try (TemplateEditableObject ignored = TemplateEditableObject.open(outer)) {
            VelocityUtil.eval(change, ctx);
            assertEquals("changed", outer.getModUser());
            assertNull(inner.getModUser());

            outer.setModUser("reset");
            try (TemplateEditableObject nested = TemplateEditableObject.open(inner)) {
                VelocityUtil.eval(change + "$inner.map.put('note', 'set')", ctx);
            }
            assertEquals("the inner scope hides the outer one", "reset", outer.getModUser());
            assertEquals("changed", inner.getModUser());
            assertEquals("the named object's own map is handed out", "set", inner.get("note"));

            assertTrue("closing the inner scope restores the outer one", TemplateEditableObject.isEditable(outer));
        }
        assertFalse(TemplateEditableObject.isEditable(outer));

        try (TemplateEditableObject ignored = TemplateEditableObject.open(outer)) {
            throw new IllegalStateException("thrown inside the scope");
        } catch (final IllegalStateException expected) {
            assertFalse("a scope never outlives its block", TemplateEditableObject.isEditable(outer));
        }
    }

    /**
     * Template code cannot change a value the content object holds through {@code $dotContentMap}, the content
     * wrapper templates receive: not a date field, a date or map that is not a field, nor the map a key/value field
     * holds, whether read as a property or with {@code get}. The wrapper the content tool's {@code load} hands out
     * behaves the same. The template can still change its own copy.
     */
    @Test
    public void template_cannot_change_values_through_the_content_map() throws Exception {
        final Contentlet content = findContent(newContentWithDateAndKeyValue().getInode());
        assertSame(content, findContent(content.getInode()));
        final Date posted = (Date) content.get("posted");
        final long postedTime = posted.getTime();
        final Date modDate = content.getModDate();
        final long modTime = modDate.getTime();
        final Map<String, Object> note = new LinkedHashMap<>(Map.of("k", "original"));
        content.getMap().put("note", note);

        final Context ctx = VelocityContextFactory.getMockContext(content);
        ctx.put("lazy", new LazyLoaderContentMap(() -> (ContentMap) ctx.get("dotContentMap")));
        final String rendered = VelocityUtil.eval("$dotContentMap.posted.setTime(0)"
                + "$dotContentMap.get('posted').setTime(0)"
                + "$dotContentMap.modDate.setTime(0)"
                + "$dotContentMap.get('modDate').setTime(0)"
                + "$dotContentMap.note.put('k', 'changed')"
                + "$dotContentMap.get('note').put('k', 'changed')"
                + "$dotContentMap.kv.map.put('a', 'changed')"
                + "$lazy.posted.setTime(0)$lazy.get('note').put('k', 'changed')"
                + "#set($local = $dotContentMap.note)#if($local.put('k', 'local'))#end|$local.k", ctx);

        assertTrue("a template still changes its own copy; rendered: " + rendered, rendered.trim().endsWith("|local"));
        assertEquals(postedTime, posted.getTime());
        assertEquals(modTime, modDate.getTime());
        assertEquals("original", note.get("k"));
        final Contentlet reread = findContent(content.getInode());
        assertEquals(postedTime, ((Date) reread.get("posted")).getTime());
        assertFalse("stored key/value: " + reread.get("kv"), String.valueOf(reread.get("kv")).contains("changed"));
    }

    /**
     * Regression: what {@code $dotContentMap} renders for a date, a key/value field and a value that is not a field
     * is unchanged, including the key/value field's own text form.
     */
    @Test
    public void content_map_values_still_render() throws Exception {
        final Contentlet content = findContent(newContentWithDateAndKeyValue().getInode());
        final Context ctx = VelocityContextFactory.getMockContext(content);
        final ContentMap map = (ContentMap) ctx.get("dotContentMap");
        final String expected = "[" + map.get("posted") + "][" + map.get("kv") + "][" + map.get("modDate") + "]["
                + ((Map<?, ?>) map.get("kv")).get("a") + "]";

        final String rendered = VelocityUtil.eval(
                "[$dotContentMap.posted][$dotContentMap.kv][$dotContentMap.modDate][$dotContentMap.kv.a]", ctx);

        assertEquals(expected, rendered.trim());
    }

    /**
     * Within a workflow action's editable scope, template code still changes the values the content object holds
     * through {@code $dotContentMap}, as it did before.
     */
    @Test
    public void editable_scope_still_changes_values_through_the_content_map() throws Exception {
        final Contentlet content = newContentWithDateAndKeyValue();
        final Map<String, Object> note = new LinkedHashMap<>(Map.of("k", "original"));
        content.getMap().put("note", note);
        final Date posted = (Date) content.get("posted");
        final Context ctx = VelocityContextFactory.getMockContext(content);

        try (TemplateEditableObject ignored = TemplateEditableObject.open(content)) {
            VelocityUtil.eval("$dotContentMap.posted.setTime(5)$dotContentMap.get('note').put('k', 'changed')", ctx);
        }

        assertEquals(5L, posted.getTime());
        assertEquals("changed", note.get("k"));
    }

    /**
     * A field value that the content transformers render as Velocity cannot change its content, even while a workflow
     * action's editing scope names that content: the value was written by whoever edited the content, not by the
     * workflow.
     */
    @Test
    public void rendered_field_value_cannot_change_content_inside_an_editable_scope() throws Exception {
        final Contentlet content = newContent();

        final Object rendered;
        try (TemplateEditableObject ignored = TemplateEditableObject.open(content)) {
            rendered = RenderFieldStrategy.renderFieldValue(null, null,
                    "field-ran$!content.setProperty('title', 'changed by a field')", content, "title");
        }

        assertEquals("field-ran", rendered);
        assertEquals("Original title", content.getStringProperty("title"));
    }

    /**
     * A field's resource merged with {@code VelocityUtil.mergeTemplate}, as the content renderers do, cannot change
     * the content a workflow action's editing scope names: the field's Velocity was written by whoever edited the
     * field's content item.
     */
    @Test
    public void merged_field_resource_cannot_change_content_inside_an_editable_scope() throws Exception {
        final Contentlet holder = newContent("field-ran$!content.setProperty('title', 'changed by a field')");
        final Contentlet content = newContent();
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("content", content);
        final String path = new VelocityResourceKey(holder.getContentType().fieldMap().get("title"),
                Optional.of(holder), PageMode.PREVIEW_MODE).path;

        final String rendered;
        try (TemplateEditableObject ignored = TemplateEditableObject.open(content)) {
            rendered = VelocityUtil.mergeTemplate(path, ctx);
        }

        assertEquals("field-ran", rendered.trim());
        assertEquals("Original title", content.getStringProperty("title"));
    }

    /**
     * The objects a workflow processor hands to templates (its user, the next role to assign, the action, step,
     * scheme, task, history entries and action classes) cannot be changed by Velocity that runs with nothing
     * editable, such as a field's value read during a workflow action, and the user's time zone is read as a copy.
     * Outside such a scope the same calls still change them.
     */
    @Test
    public void workflow_objects_cannot_be_changed_while_nothing_is_editable() throws Exception {
        final User user = new User();
        user.setTimeZoneId("UTC");
        final Role role = new Role();
        final WorkflowAction action = new WorkflowAction();
        final WorkflowStep step = new WorkflowStep();
        final WorkflowScheme scheme = new WorkflowScheme();
        final WorkflowTask task = new WorkflowTask();
        final WorkflowHistory history = new WorkflowHistory();
        final WorkflowActionClass actionClass = new WorkflowActionClass();
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("u", user);
        ctx.put("role", role);
        ctx.put("action", action);
        ctx.put("step", step);
        ctx.put("scheme", scheme);
        ctx.put("task", task);
        ctx.put("history", history);
        ctx.put("actionClass", actionClass);
        final String change = "$u.setFirstName('changed')$role.setName('changed')$action.setName('changed')"
                + "$step.setName('changed')$scheme.setName('changed')$task.setTitle('changed')"
                + "$history.setChangeDescription('changed')$actionClass.setClazz('changed')"
                + "$u.timeZone.setRawOffset(3600000)";
        final Supplier<List<String>> values = () -> Arrays.asList(user.getFirstName(), role.getName(),
                action.getName(), step.getName(), scheme.getName(), task.getTitle(), history.getChangeDescription(),
                actionClass.getClazz());

        try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
            VelocityUtil.eval(change, ctx);
        }
        assertTrue("values after the change with nothing editable: " + values.get(),
                values.get().stream().noneMatch("changed"::equals));
        assertEquals("the user's own time zone is read as a copy", 0, user.getTimeZone().getRawOffset());

        VelocityUtil.eval(change, ctx);
        assertTrue("values after the change outside any scope: " + values.get(),
                values.get().stream().allMatch("changed"::equals));
        assertEquals(3600000, user.getTimeZone().getRawOffset());
    }

    /**
     * A macro defined in a container's code behaves as that code does when it is rendered directly: it runs with
     * nothing editable wherever it is called, so even with no scope open it cannot change a user, which the template
     * calling it could.
     */
    @Test
    public void a_container_macro_cannot_change_a_user_with_no_scope_open() throws Exception {
        final String macro = "containerUserMacro" + System.nanoTime();
        final Container container = new ContainerDataGen().maxContentlets(0)
                .code("#macro(" + macro + ")$u.setFirstName('changed')#end").nextPersisted();
        try {
            ContainerDataGen.publish(container);
            VelocityUtil.mergeTemplate(new VelocityResourceKey(container, Container.LEGACY_RELATION_TYPE,
                    PageMode.PREVIEW_MODE).path, VelocityUtil.getBasicContext());
            final User user = new User();
            user.setFirstName("original");
            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("u", user);

            VelocityUtil.eval("#" + macro + "()", ctx);

            assertEquals("original", user.getFirstName());
        } finally {
            ContainerDataGen.remove(container);
        }
    }

    /**
     * A macro defined in a widget's code, which is stored on the widget's content type, behaves as stored code does:
     * it runs with nothing editable wherever it is called, so even with no scope open it cannot change a user.
     */
    @Test
    public void a_widget_macro_cannot_change_a_user_with_no_scope_open() throws Exception {
        final String macro = "widgetUserMacro" + System.nanoTime();
        final ContentType widgetType = TestDataUtils.getWidgetLikeContentType(
                "WidgetMacroType" + System.currentTimeMillis(), null,
                () -> "#macro(" + macro + ")$u.setFirstName('changed')#end");
        try {
            final Contentlet widget = new ContentletDataGen(widgetType.id())
                    .setProperty("widgetTitle", "a_widget_macro_cannot_change_a_user_with_no_scope_open")
                    .setProperty("code", "widget")
                    .nextPersisted();
            WidgetRenderer.getInstance().renderWithDetails(new MockSessionRequest(new MockAttributeRequest(
                            new MockHttpRequestIntegrationTest("localhost", "/").request()).request()).request(),
                    new MockHttpResponse().response(), widget);
            final User user = new User();
            user.setFirstName("original");
            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("u", user);

            VelocityUtil.eval("#" + macro + "()", ctx);

            assertEquals("original", user.getFirstName());
        } finally {
            ContentTypeDataGen.remove(widgetType);
        }
    }

    /**
     * A macro defined by a string evaluated with no scope open behaves as that string's code: called with no scope
     * open it can change a user, as the inline code can; called inside a scope that names a content item it can change
     * nothing, neither that content item nor a user.
     */
    @Test
    public void a_macro_from_a_string_with_no_scope_behaves_as_that_string() throws Exception {
        final String macro = "unscopedMacro" + System.nanoTime();
        VelocityUtil.eval("#macro(" + macro + ")$u.setFirstName('changed')$!content.setInode('changed')#end",
                VelocityUtil.getBasicContext());
        final User user = new User();
        user.setFirstName("original");
        final Contentlet content = new Contentlet();
        content.setInode("original");
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("u", user);

        VelocityUtil.eval("#" + macro + "()", ctx);
        assertEquals("called with no scope open", "changed", user.getFirstName());

        user.setFirstName("original");
        ctx.put("content", content);
        try (TemplateEditableObject ignored = TemplateEditableObject.open(content)) {
            VelocityUtil.eval("#" + macro + "()", ctx);
        }
        assertEquals("called inside a content scope", "original", user.getFirstName());
        assertEquals("called inside a content scope", "original", content.getInode());
    }

    /**
     * An actionlet a workflow action class hands to templates cannot be run, and the parameter list it shares with
     * every other instance of its class cannot be changed, by Velocity that runs with nothing editable, such as a
     * field's value read during a workflow action. Outside such a scope the same calls still run.
     */
    @Test
    public void actionlets_cannot_be_run_or_changed_while_nothing_is_editable() throws Exception {
        final RecordingActionlet actionlet = new RecordingActionlet();
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("actionlet", actionlet);
        final String run = "$actionlet.executeAction($noProcessor, {})$actionlet.executePreAction($noProcessor, {})";

        try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
            VelocityUtil.eval("$actionlet.parameters.clear()" + run, ctx);
        }
        assertEquals("runs with nothing editable", 0, actionlet.runs.get());
        assertEquals("the shared parameter list is read as a copy", 1, RecordingActionlet.PARAMETERS.size());

        VelocityUtil.eval(run, ctx);
        assertEquals("runs outside any scope", 2, actionlet.runs.get());
    }

    /**
     * The batch steps of an actionlet that runs in a batch, such as Push Publish, and the checkout the Save Content
     * actionlet offers do work like running the actionlet, so Velocity that runs with nothing editable, such as a
     * field's value read during a workflow action, cannot call them. A workflow script, which runs with the processed
     * content editable, still can.
     */
    @Test
    public void actionlet_batch_steps_and_checkout_cannot_be_run_while_nothing_is_editable() throws Exception {
        final RecordingBatchActionlet batch = new RecordingBatchActionlet();
        final RecordingSaveActionlet save = new RecordingSaveActionlet();
        final Contentlet content = newContent();
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("batch", batch);
        ctx.put("save", save);
        ctx.put("content", content);
        final String run = "$batch.preBatchAction($noProcessor, $noActionClass, {})"
                + "$batch.executeBatchAction($noUser, $noMap, $noActionClass, {})$save.checkout($content, $noUser)";

        try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
            VelocityUtil.eval(run, ctx);
        }
        assertEquals("batch steps run with nothing editable", 0, batch.runs.get());
        assertEquals("checkouts run with nothing editable", 0, save.checkouts.get());

        try (TemplateEditableObject ignored = TemplateEditableObject.open(content)) {
            VelocityUtil.eval(run, ctx);
        }
        assertEquals("batch steps run by a workflow script", 2, batch.runs.get());
        assertEquals("checkouts run by a workflow script", 1, save.checkouts.get());
    }

    /**
     * The workflow view tool's methods that run a workflow action ({@code fire}, {@code fireWorkflowPreCheckin},
     * {@code fireWorkflowPostCheckin} and {@code fireWorkflowNoCheckin}) are a supported way for front-end Velocity to
     * run an action through the workflow API, so they run as they always did: with nothing editable, which is the
     * scope a widget's code and a field's text run in, and outside any scope. The action saves content in both
     * cases, and the tool's lookups work.
     */
    @Test
    public void workflow_tool_still_runs_actions_from_read_only_velocity() throws Exception {
        final ContentType type = new ContentTypeDataGen().field(new FieldDataGen().name("title")
                .velocityVarName("title").next()).nextPersisted();
        final String title = "workflow tool " + System.nanoTime();
        final HttpServletRequest request = containerRequest();
        request.setAttribute(WebKeys.USER, TestUserUtils.getAdminUser());
        final ViewContext viewContext = Mockito.mock(ViewContext.class);
        Mockito.when(viewContext.getRequest()).thenReturn(request);
        final CountingWorkflowTool tool = new CountingWorkflowTool();
        tool.init(viewContext);

        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("workflow", tool);
        ctx.put("props", new HashMap<>(Map.of("contentType", type.variable(), "title", title)));
        final String run = "$workflow.fire($props, 'b9d89c803d')"
                + "$workflow.fireWorkflowPreCheckin($noContent, $noUser)"
                + "$workflow.fireWorkflowPostCheckin($noProcessor)"
                + "$workflow.fireWorkflowNoCheckin($noContent, $noUser)";
        final String lookup = "$workflow.findSchemes(false).size()";

        try {
            try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
                VelocityUtil.eval(run, ctx);
                assertTrue("a lookup still returns its value",
                        Integer.parseInt(VelocityUtil.eval(lookup, ctx).trim()) > 0);
            }
            assertEquals("the action ran with nothing editable", 1, savedOfType(type));
            assertEquals("the tool's other methods ran with nothing editable", 3, tool.runs.get());

            VelocityUtil.eval(run, ctx);
            assertEquals("the tool's other methods ran outside any scope", 6, tool.runs.get());
            assertEquals("the action ran outside any scope", 2, savedOfType(type));
        } finally {
            ContentTypeDataGen.remove(type);
        }
    }

    /**
     * A date a template reads from a workflow task or a history entry, by getter or by property, is a copy while
     * nothing is editable, so {@code setTime} on it leaves the task's and the entry's own dates as they were.
     */
    @Test
    public void dates_read_from_workflow_objects_are_copies_while_nothing_is_editable() throws Exception {
        final WorkflowTask task = new WorkflowTask();
        task.setModDate(new Date(1_000_000L));
        task.setCreationDate(new Date(2_000_000L));
        task.setDueDate(new Date(3_000_000L));
        final WorkflowHistory history = new WorkflowHistory();
        history.setCreationDate(new Date(4_000_000L));
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("task", task);
        ctx.put("history", history);

        try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
            VelocityUtil.eval("$task.modDate.setTime(0)$task.getModDate().setTime(0)$task.creationDate.setTime(0)"
                    + "$task.dueDate.setTime(0)$history.creationDate.setTime(0)$history.getCreationDate().setTime(0)",
                    ctx);
        }

        assertEquals(1_000_000L, task.getModDate().getTime());
        assertEquals(2_000_000L, task.getCreationDate().getTime());
        assertEquals(3_000_000L, task.getDueDate().getTime());
        assertEquals(4_000_000L, history.getCreationDate().getTime());
    }

    /**
     * The parameters of a workflow action class that {@code $workflow.findParamsForActionClass} returns cannot be
     * changed while nothing is editable. Every lookup loads the parameters from the database again, so the change
     * could only ever reach the template's own copy and the next lookup; the test checks both the parameter the
     * template holds and a fresh lookup through the workflow API. Outside such a scope the parameter can be changed.
     */
    @Test
    public void workflow_action_class_parameters_cannot_be_changed_while_nothing_is_editable() throws Exception {
        final WorkflowScheme scheme = new WorkflowDataGen().nextPersisted();
        try {
            final WorkflowStep step = new WorkflowStepDataGen(scheme.getId()).nextPersisted();
            final WorkflowAction action = new WorkflowActionDataGen(scheme.getId(), step.getId()).nextPersisted();
            final WorkflowActionClass actionClass = new WorkflowActionClassDataGen(action.getId())
                    .actionClass(MoveContentActionlet.class).nextPersisted();
            final WorkflowActionClassParameter saved = new WorkflowActionClassParameter();
            saved.setActionClassId(actionClass.getId());
            saved.setKey(MoveContentActionlet.PATH_KEY);
            saved.setValue("original");
            APILocator.getWorkflowAPI().saveWorkflowActionClassParameters(List.of(saved), APILocator.systemUser());

            final HttpServletRequest request = containerRequest();
            request.setAttribute(WebKeys.USER, TestUserUtils.getAdminUser());
            final ViewContext viewContext = Mockito.mock(ViewContext.class);
            Mockito.when(viewContext.getRequest()).thenReturn(request);
            final WorkflowTool tool = new WorkflowTool();
            tool.init(viewContext);
            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("workflow", tool);
            ctx.put("actionClass", actionClass);
            final String lookup = "#set($p = $workflow.findParamsForActionClass($actionClass).get('path'))";

            try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
                assertEquals("the parameter is still read and its change is ignored", "original|path",
                        VelocityUtil.eval(lookup + "$p.setValue('changed')$p.setKey('other')$p.value|$p.key", ctx)
                                .trim());
            }
            final WorkflowActionClassParameter reread = APILocator.getWorkflowAPI()
                    .findParamsForActionClass(actionClass).get(MoveContentActionlet.PATH_KEY);
            assertEquals("a fresh lookup is unchanged", "original", reread.getValue());

            assertEquals("outside any scope the parameter can be changed", "changed",
                    VelocityUtil.eval(lookup + "$p.setValue('changed')$p.value", ctx).trim());
        } finally {
            WorkflowDataGen.remove(scheme);
        }
    }

    /**
     * The content type a content object hands out is the instance the content type cache holds for every caller, and
     * so are its fields. Template code cannot replace the fields a content type or the variables a field loaded,
     * or change the lists read from them, while nothing is editable; reading them works.
     */
    @Test
    public void cached_content_type_cannot_be_changed_from_read_only_velocity() throws Exception {
        final Field title = new FieldDataGen().name("title").velocityVarName("title").next();
        final ContentType created = new ContentTypeDataGen().field(title).nextPersisted();
        try {
            new FieldVariableDataGen().field(created.fieldMap().get("title")).key("hint").value("shown")
                    .nextPersisted();
            // A cached field whose variables nothing has read yet takes whatever it is given first
            final ContentTypeAPI typeAPI = APILocator.getContentTypeAPI(APILocator.systemUser());
            CacheLocator.getContentTypeCache2().remove(created);
            final ContentType cached = typeAPI.find(created.id());
            assertSame("the content type cache hands out one instance", cached, typeAPI.find(created.id()));
            final Field cachedTitle = cached.fieldMap().get("title");
            final int fieldCount = cached.fields().size();
            final long typeTime = cached.modDate().getTime();
            final long fieldTime = cachedTitle.modDate().getTime();
            final int variableCount = FactoryLocator.getFieldFactory().loadVariables(cachedTitle).size();
            assertTrue("the field has a variable to lose", variableCount > 0);
            final long variableTime = cachedTitle.fieldVariables().get(0).modDate().getTime();

            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("type", cached);
            ctx.put("field", cachedTitle);
            try (TemplateEditableObject ignored = TemplateEditableObject.open(null)) {
                VelocityUtil.eval("$type.constructWithFields([])$field.constructFieldVariables([])"
                        + "$type.modDate().setTime(0)$field.modDate().setTime(0)"
                        + "$type.fields().clear()$type.fieldMap().clear()"
                        + "$field.fieldVariables().get(0).modDate().setTime(0)"
                        + "$field.fieldVariablesMap().get('hint').modDate().setTime(0)", ctx);
                assertEquals("types and fields are still read", created.name() + "|title|" + fieldCount,
                        VelocityUtil.eval("$type.name()|$field.variable()|$type.fields().size()", ctx).trim());
            }

            // Read back from the content type cache, not from the object the template had
            final ContentType reread = typeAPI.find(created.id());
            assertSame(cached, reread);
            assertEquals("the fields are unchanged", fieldCount, reread.fields().size());
            assertEquals("the field map is unchanged", fieldCount, reread.fieldMap().size());
            assertEquals("the type's date is unchanged", typeTime, reread.modDate().getTime());
            assertEquals("the field's date is unchanged", fieldTime, reread.fieldMap().get("title").modDate().getTime());
            assertEquals("the field's variables are unchanged", variableCount,
                    reread.fieldMap().get("title").fieldVariables().size());
            assertEquals("the field variable's date is unchanged", variableTime,
                    reread.fieldMap().get("title").fieldVariables().get(0).modDate().getTime());
        } finally {
            ContentTypeDataGen.remove(created);
        }
    }

    /** Counts the content items of a type, read from the database. */
    private static int savedOfType(final ContentType type) throws Exception {
        return APILocator.getContentletAPI().findByStructure(type.inode(), APILocator.systemUser(), false, 10, 0)
                .size();
    }

    /**
     * A workflow view tool whose {@code fireWorkflowPreCheckin}, {@code fireWorkflowPostCheckin} and
     * {@code fireWorkflowNoCheckin} only count the calls that reach them; {@code fire} is the real one.
     */
    public static class CountingWorkflowTool extends WorkflowTool {
        final AtomicInteger runs = new AtomicInteger();

        @Override public WorkflowProcessor fireWorkflowPreCheckin(final Contentlet contentlet, final User user) {
            runs.incrementAndGet();
            return null;
        }
        @Override public void fireWorkflowPostCheckin(final WorkflowProcessor wflow) { runs.incrementAndGet(); }
        @Override public WorkflowProcessor fireWorkflowNoCheckin(final Contentlet contentlet, final User user) {
            runs.incrementAndGet();
            return null;
        }
    }

    /**
     * JSON values a template reads from a content object or the content map render as JSON text, as they did before
     * reads were copied: a field's variables as JSON, a JSON field's value, and a JSON object holding a JSON array that
     * the content's map holds. The copies are still independent of the originals.
     */
    @Test
    public void json_values_read_from_content_still_render_as_json() throws Exception {
        final Field title = new FieldDataGen().name("title").velocityVarName("title").next();
        final Field data = new FieldDataGen().defaultValue(null).type(JSONField.class).name("data")
                .velocityVarName("data").next();
        final ContentType type = new ContentTypeDataGen().fields(List.of(title, data)).nextPersisted();
        new FieldVariableDataGen().field(type.fieldMap().get("title")).key("hint").value("shown").nextPersisted();
        final Contentlet content = findContent(new ContentletDataGen(type).setProperty("title", "Original title")
                .setProperty("data", "{\"a\":[1,2]}").nextPersisted().getInode());
        final JSONObject note = new JSONObject();
        note.put("list", new JSONArray(List.of("x", "y")));
        content.getMap().put("note", note);
        final Context ctx = VelocityContextFactory.getMockContext(content);
        ctx.put("content", content);
        final ContentMap map = (ContentMap) ctx.get("dotContentMap");
        final String variables = map.getFieldVariablesJson("title").toString();
        final String json = map.get("data").toString();
        assertTrue("the field variable is set up: " + variables, variables.contains("\"hint\""));
        assertTrue("the JSON field is set up: " + json, json.contains("a"));

        final String rendered = VelocityUtil.eval("[$dotContentMap.getFieldVariablesJson('title')]"
                + "[$dotContentMap.data][$content.map.note]#set($ignored = $content.map.note.getJSONArray('list').put('z'))",
                ctx);

        assertEquals("[" + variables + "][" + json + "][" + note + "]", rendered.trim());
        assertEquals("the original JSON array is unchanged", 2, note.getJSONArray("list").length());
    }

    /**
     * A template that asks a content object for the binary under a name whose value is not a file leaves that value in
     * place, even when the assets folder holds a file under that name for the content. The stored file is still
     * returned, as checkin relies on it.
     */
    @Test
    public void reading_a_binary_keeps_a_value_that_is_not_a_file() throws Exception {
        final String inode = UUIDGenerator.generateUuid();
        final Contentlet content = new Contentlet();
        content.setInode(inode);
        content.setModUser("someone");
        final File contentFolder = Paths.get(APILocator.getFileAssetAPI().getRealAssetsRootPath(),
                inode.substring(0, 1), inode.substring(1, 2), inode).toFile();
        final File binaryFolder = new File(contentFolder, "modUser");
        try {
            assertTrue(binaryFolder.mkdirs());
            Files.writeString(new File(binaryFolder, "stored.txt").toPath(), "stored");
            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("c", content);

            final String rendered = VelocityUtil.eval("[$!c.getBinary('modUser')]", ctx);

            assertTrue("the stored file is returned; rendered: " + rendered, rendered.trim().endsWith("stored.txt]"));
            assertEquals("someone", content.getMap().get("modUser"));
        } finally {
            FileUtils.deleteDirectory(contentFolder);
        }
    }

    /**
     * A template that asks a content object for a binary whose value is missing, or is a file that no longer exists,
     * gets the stored file from the assets folder and leaves the content object's values exactly as they were.
     */
    @Test
    public void reading_a_binary_with_no_current_file_leaves_the_content_unchanged() throws Exception {
        final String inode = UUIDGenerator.generateUuid();
        final Contentlet content = new Contentlet();
        content.setInode(inode);
        content.setBinary("stale", new File("/no/such/folder/gone.txt"));
        final File contentFolder = Paths.get(APILocator.getFileAssetAPI().getRealAssetsRootPath(),
                inode.substring(0, 1), inode.substring(1, 2), inode).toFile();
        try {
            for (final String field : List.of("missing", "stale")) {
                final File binaryFolder = new File(contentFolder, field);
                assertTrue(binaryFolder.mkdirs());
                Files.writeString(new File(binaryFolder, field + "-stored.txt").toPath(), "stored");
            }
            final Map<String, Object> before = new HashMap<>(content.getMap());
            final Context ctx = VelocityUtil.getBasicContext();
            ctx.put("c", content);

            final String rendered = VelocityUtil.eval("[$!c.getBinary('missing')][$!c.getBinary('stale')]", ctx);

            assertTrue("the stored files are returned; rendered: " + rendered,
                    rendered.contains("missing-stored.txt]") && rendered.contains("stale-stored.txt]"));
            assertEquals(before, new HashMap<>(content.getMap()));
        } finally {
            FileUtils.deleteDirectory(contentFolder);
        }
    }

    /**
     * Template code cannot change a file's stored metadata through the binary wrapper a content map hands out for a
     * binary field.
     */
    @Test
    public void template_cannot_change_binary_metadata() throws Exception {
        final Contentlet file = FileAssetDataGen.createFileAsset(
                APILocator.getFolderAPI().findSystemFolder(), "binary-map-meta", ".txt");
        final Context ctx = VelocityUtil.getBasicContext();
        ctx.put("b", new BinaryMap(file, file.getContentType().fieldMap().get(FileAssetAPI.BINARY_FIELD), ctx));

        VelocityUtil.eval("$b.meta.put('templateMarker', 'changed')$b.getMeta().put('templateMarker', 'changed')", ctx);

        assertNull(file.getBinaryMetadata(FileAssetAPI.BINARY_FIELD).getMap().get("templateMarker"));
    }

    /** Saves a content item with a date field ({@code posted}) and a key/value field ({@code kv}). */
    private static Contentlet newContentWithDateAndKeyValue() {
        final Field title = new FieldDataGen().name("title").velocityVarName("title").next();
        final Field posted = new FieldDataGen().defaultValue(null).type(DateTimeField.class).name("posted")
                .velocityVarName("posted").next();
        final Field keyValue = new FieldDataGen().defaultValue(null).type(KeyValueField.class).name("kv")
                .velocityVarName("kv").next();
        final ContentType type = new ContentTypeDataGen().fields(List.of(title, posted, keyValue)).nextPersisted();
        return new ContentletDataGen(type).setProperty("title", "Original title")
                .setProperty("posted", new Date(3_000_000L))
                .setProperty("kv", "{\"a\":\"1\"}").nextPersisted();
    }

    /**
     * Saves a content item of a type without Story Block fields, which the content API hands out as the instance it
     * holds in its cache.
     */
    private static Contentlet newContent() {
        return newContent("Original title");
    }

    /**
     * Same as {@link #newContent()} with the given title.
     *
     * @param titleValue the content's title
     * @return the saved content
     */
    private static Contentlet newContent(final String titleValue) {
        final Field title = new FieldDataGen().name("title").velocityVarName("title").next();
        final ContentType type = new ContentTypeDataGen().field(title).nextPersisted();
        return new ContentletDataGen(type).setProperty("title", titleValue).nextPersisted();
    }

    /** Looks a content item up the way the content view tools do. */
    private static Contentlet findContent(final String inode) throws Exception {
        return APILocator.getContentletAPI().find(inode, APILocator.systemUser(), false);
    }

    /** Looks a live version up the way {@code $webapi.getLiveFileAsset} does. */
    private static Object findLive(final String identifier) throws Exception {
        return APILocator.getVersionableAPI().findLiveVersion(
                APILocator.getIdentifierAPI().find(identifier), APILocator.systemUser(), false);
    }

    /**
     * A template can read an uploaded part but cannot write it to a file or delete it.
     */
    @Test
    public void uploaded_part_cannot_be_written_or_deleted() throws Exception {
        final RecordingPart part = new RecordingPart();
        final HttpServletRequest request = new HttpServletRequestWrapper(containerRequest()) {
            @Override
            public Part getPart(final String name) {
                return "upload".equals(name) ? part : null;
            }
        };
        final Context ctx = VelocityUtil.getWebContext(request, new MockHttpResponse());

        final String rendered = VelocityUtil.eval(
                "$request.getPart('upload').write('/tmp/dotcms-template-part')"
                        + "|$request.getPart('upload').delete()"
                        + "|$request.getPart('upload').getSubmittedFileName()", ctx);

        assertEquals("write calls; rendered: " + rendered, 0, part.writes.get());
        assertEquals("delete calls; rendered: " + rendered, 0, part.deletes.get());
        assertTrue("part name must still render; rendered: " + rendered, rendered.trim().endsWith("|photo.png"));
    }

    /**
     * An actionlet that counts how often it runs and, like several of the product's actionlets, hands every instance
     * the same parameter list.
     */
    public static class RecordingActionlet extends WorkFlowActionlet {
        static final List<WorkflowActionletParameter> PARAMETERS = new ArrayList<>(
                List.of(new WorkflowActionletParameter("key", "Key", "", false)));
        final AtomicInteger runs = new AtomicInteger();

        @Override public List<WorkflowActionletParameter> getParameters() { return PARAMETERS; }
        @Override public String getName() { return "Recording"; }
        @Override public String getHowTo() { return ""; }
        @Override public void executePreAction(final WorkflowProcessor processor,
                final Map<String, WorkflowActionClassParameter> params) { runs.incrementAndGet(); }
        @Override public void executeAction(final WorkflowProcessor processor,
                final Map<String, WorkflowActionClassParameter> params) { runs.incrementAndGet(); }
    }

    /** An actionlet that runs in a batch and counts how often its batch steps run. */
    public static class RecordingBatchActionlet extends RecordingActionlet implements BatchAction<Object> {
        @Override public void preBatchAction(final WorkflowProcessor processor, final WorkflowActionClass actionClass,
                final Map<String, WorkflowActionClassParameter> params) { runs.incrementAndGet(); }
        @Override public void executeBatchAction(final User user, final ConcurrentMap<String, Object> actionsContext,
                final WorkflowActionClass actionClass, final Map<String, WorkflowActionClassParameter> params) {
            runs.incrementAndGet();
        }
    }

    /** A Save Content actionlet that counts checkouts instead of checking content out. */
    public static class RecordingSaveActionlet extends SaveContentActionlet {
        final AtomicInteger checkouts = new AtomicInteger();

        @Override public Contentlet checkout(final Contentlet contentlet, final User user) {
            checkouts.incrementAndGet();
            return contentlet;
        }
    }

    /** An uploaded part that counts write and delete calls instead of touching the file system. */
    public static class RecordingPart implements Part {
        final AtomicInteger writes = new AtomicInteger();
        final AtomicInteger deletes = new AtomicInteger();

        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public String getContentType() { return "image/png"; }
        @Override public String getName() { return "upload"; }
        @Override public String getSubmittedFileName() { return "photo.png"; }
        @Override public long getSize() { return 0; }
        @Override public void write(final String fileName) { writes.incrementAndGet(); }
        @Override public void delete() { deletes.incrementAndGet(); }
        @Override public String getHeader(final String name) { return null; }
        @Override public Collection<String> getHeaders(final String name) { return List.of(); }
        @Override public Collection<String> getHeaderNames() { return List.of(); }
    }

    /**
     * A request chain standing in for what the servlet container hands dotCMS: a real session and
     * request attributes underneath the wrapper that templates receive.
     */
    private static HttpServletRequest containerRequest() {
        final HttpServletRequest request = new MockSessionRequest(
                new MockAttributeRequest(
                        new MockHttpRequestIntegrationTest("localhost", "/").request()
                ).request()).request();
        request.getSession();
        return request;
    }
}
